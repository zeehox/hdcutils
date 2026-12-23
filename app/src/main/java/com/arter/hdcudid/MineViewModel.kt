package com.arter.hdcudid

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CloudKind { Cert, Profile, Device }

data class CloudItem(val kind: CloudKind, val id: String, val title: String, val details: List<String>, val ours: Boolean = false)

data class MineState(
    val account: String? = null,
    val team: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val notDeveloper: Boolean = false,
    val certs: List<CloudItem> = emptyList(),
    val profiles: List<CloudItem> = emptyList(),
    val devices: List<CloudItem> = emptyList(),
)

/** Account center: lists and deletes the logged-in developer's debug certs / profiles, lists devices. */
class MineViewModel(app: Application) : AndroidViewModel(app) {

    private val api = HwApi(app)
    private val _state = MutableStateFlow(MineState(account = accountLabel()))
    val state: StateFlow<MineState> = _state
    private var job: Job? = null
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)

    private fun accountLabel(): String? = if (api.loggedIn) api.userName?.ifBlank { null } ?: "已登录" else null

    fun onAccountChanged() {
        job?.cancel()
        _state.value = MineState(account = accountLabel())
        if (api.loggedIn) refresh()
    }

    fun refresh() {
        if (!api.loggedIn) return
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, error = null) }
            guard {
                val team = api.teamId()
                val certs = api.listCerts(team).map(::certItem)
                val profiles = api.listProfiles(team).map(::profileItem)
                val devices = api.listDevices(team).map(::deviceItem)
                _state.update {
                    it.copy(team = team, certs = certs, profiles = profiles, devices = devices, notDeveloper = false)
                }
            }
            _state.update { it.copy(loading = false) }
        }
    }

    fun delete(item: CloudItem) {
        val team = _state.value.team ?: return
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loading = true, error = null) }
            val ok = guard {
                when (item.kind) {
                    CloudKind.Cert -> api.deleteCert(team, item.id)
                    CloudKind.Profile -> api.deleteProfile(team, item.id)
                    CloudKind.Device -> Unit
                }
            }
            _state.update { it.copy(loading = false) }
            if (ok) refresh()
        }
    }

    private inline fun guard(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: HwApi.NotDeveloper) {
        _state.update { it.copy(notDeveloper = true, error = e.message) }
        false
    } catch (e: HwApi.TokenExpired) {
        api.logout()
        _state.value = MineState(error = e.message)
        false
    } catch (e: Exception) {
        _state.update { it.copy(error = e.message ?: e.toString()) }
        false
    }

    private fun certItem(o: JSONObject): CloudItem {
        val name = o.optString("certName")
        return CloudItem(
            CloudKind.Cert, o.optString("id"), name,
            listOfNotNull(
                certType(o.optString("certType")),
                date(o, "expireTime")?.let { "有效期至 $it" },
            ),
            ours = name.startsWith("hdcudid_"),
        )
    }

    private fun profileItem(o: JSONObject): CloudItem = CloudItem(
        CloudKind.Profile, o.optString("id"), o.optString("provisionName").ifEmpty { o.optString("packageName") },
        listOfNotNull(
            o.optString("packageName").takeIf { it.isNotEmpty() }?.let { "包名 $it" },
            profileType(o.optString("provisionType")),
            date(o, "expireTime")?.let { "有效期至 $it" },
        ),
    )

    private fun deviceItem(o: JSONObject): CloudItem = CloudItem(
        CloudKind.Device, o.optString("id"), o.optString("deviceName"),
        listOfNotNull(o.optString("udid").takeIf { it.isNotEmpty() }),
        ours = o.optString("deviceName").startsWith("hdcudid_"),
    )

    private fun certType(t: String) = when (t) {
        "1" -> "调试证书"
        "2" -> "发布证书"
        else -> null
    }

    private fun profileType(t: String) = when (t) {
        "1" -> "调试"
        "2" -> "发布"
        else -> null
    }

    private fun date(o: JSONObject, key: String): String? {
        val v = o.optString(key)
        val ms = v.toLongOrNull() ?: return v.takeIf { it.isNotEmpty() }
        return dateFmt.format(Date(ms))
    }
}
