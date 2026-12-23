package com.arter.hdcudid

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Huawei developer cloud APIs used by DevEco Studio's auto-signing (unofficial, may change).
 * Login token is obtained by [LoginActivity].
 */
class HwApi(context: Context) {

    class TokenExpired : IOException("华为账号登录已失效，请重新登录")
    class NotDeveloper(msg: String) : IOException(msg)
    class ApiError(val code: String, msg: String) : IOException(msg)

    private val prefs = context.getSharedPreferences("hw_account", Context.MODE_PRIVATE)

    val loggedIn: Boolean get() = prefs.getString("access_token", null) != null
    val userName: String? get() = prefs.getString("user_name", null)

    fun logout() = prefs.edit().clear().apply()

    /** Exchanges the tempToken delivered to the login callback for long-lived tokens. */
    fun completeLogin(tempToken: String) {
        val jwt = text(
            "GET", "$BASE/authrouter/auth/api/temptoken/check?" + form(
                mapOf("tempToken" to tempToken, "site" to "CN", "version" to LOGIN_VERSION, "appid" to APP_ID)
            )
        ).trim()
        val data = JSONObject(text("GET", "$BASE/authrouter/auth/api/jwToken/check", mapOf("jwtToken" to jwt, "refresh" to "false")))
        if (!data.optBoolean("status")) throw IOException("登录校验失败：$data")
        val claims = JSONObject(String(Base64.decode(jwt.split('.')[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)))
        val user = data.getJSONObject("userInfo")
        prefs.edit()
            .putString("access_token", user.getString("accessToken"))
            .putString("jwt", jwt)
            .putString("user_id", claims.optString("userId"))
            .putString("user_name", claims.optString("userName"))
            .apply()
    }

    private fun refresh() {
        val jwt = prefs.getString("jwt", null) ?: throw TokenExpired()
        val data = runCatching {
            JSONObject(text("GET", "$BASE/authrouter/auth/api/jwToken/check", mapOf("jwtToken" to jwt, "refresh" to "true")))
        }.getOrNull()
        if (data == null || !data.optBoolean("status")) {
            logout()
            throw TokenExpired()
        }
        prefs.edit().putString("access_token", data.getJSONObject("userInfo").getString("accessToken")).apply()
    }

    // ---------------- business calls ----------------

    fun teamId(): String {
        val r = try {
            request("GET", "/api/ups/user-permission-service/v1/user-team-list")
        } catch (e: ApiError) {
            if (e.code == ERR_NOT_HARMONY_USER) throw NotDeveloper("该华为账号还不是开发者") else throw e
        }
        val teams = r.optJSONArray("teams")
        if (teams == null || teams.length() == 0) throw NotDeveloper("该华为账号还不是开发者，或尚未完成实名认证")
        return teams.getJSONObject(0).getString("id")
    }

    fun acceptAgreement() {
        runCatching { request("POST", "/authrouter/unrealname/agreement", "", JSONObject(), form = true) }
    }

    fun listCerts(team: String): List<JSONObject> =
        request("GET", "/api/cps/harmony-cert-manage/v1/cert/list", team).optJSONArray("certList")?.objects().orEmpty()

    fun findCert(team: String, name: String): JSONObject? = listCerts(team).firstOrNull { it.optString("certName") == name }

    fun createCert(team: String, name: String, csr: String) {
        val r = request(
            "POST", "/api/cps/harmony-cert-manage/v1/cert/add", team,
            JSONObject().put("csr", csr).put("certName", name).put("certType", "1"), form = true,
        )
        if (code(r) == ERR_CERT_EXCEED_LIMIT) {
            throw ApiError(ERR_CERT_EXCEED_LIMIT, "调试证书数量已达上限，请到 AppGallery Connect「证书、APP ID和Profile」中删除不用的调试证书后重试")
        }
        requireOk(r, "申请调试证书")
    }

    fun deleteCert(team: String, id: String) {
        val r = request("DELETE", "/api/cps/harmony-cert-manage/v1/cert/delete", team, JSONObject().put("certIds", JSONArray().put(id)))
        requireOk(r, "删除证书")
    }

    /** Registers the device if needed and returns its cloud device id. */
    fun deviceId(team: String, udid: String, deviceName: String): String {
        findDevice(team, udid)?.let { return it }
        val r = request(
            "POST", "/api/cps/device-manage/v1/device/add", team,
            JSONObject().put("udid", udid).put("deviceType", "4").put("deviceName", deviceName), form = true,
        )
        when (code(r)) {
            "0", "", ERR_DEVICE_DUPLICATE, ERR_DEVICE_UDID_DUPLICATE -> Unit
            ERR_DEVICE_EXCEED_LIMIT -> throw ApiError(ERR_DEVICE_EXCEED_LIMIT, "调试设备数量已达上限，请到 AppGallery Connect「设备管理」删除不用的设备")
            else -> requireOk(r, "登记调试设备")
        }
        return findDevice(team, udid) ?: throw IOException("登记后未在调试设备列表中找到该设备")
    }

    private fun findDevice(team: String, udid: String): String? =
        listDevices(team).firstOrNull { it.optString("udid").equals(udid, true) }?.getString("id")

    fun listDevices(team: String): List<JSONObject> = paged { page ->
        request(
            "GET", "/api/cps/device-manage/v1/device/list", team,
            JSONObject().put("encodeFlag", "0").put("start", page.toString()).put("pageSize", "100"),
        ).optJSONArray("list")?.objects().orEmpty()
    }

    fun listProfiles(team: String): List<JSONObject> = paged { page ->
        request(
            "GET", "/api/cps/provision-manage/v1/provision/list", team,
            JSONObject().put("start", page.toString()).put("pageSize", "100"),
        ).let { r -> (r.optJSONArray("list") ?: r.optJSONArray("provisionList"))?.objects().orEmpty() }
    }

    fun deleteProfile(team: String, id: String) {
        val r = request("DELETE", "/api/cps/provision-manage/v1/provision/delete?" + form(mapOf("id" to id)), team, JSONObject())
        requireOk(r, "删除 Profile")
    }

    private fun paged(fetch: (page: Int) -> List<JSONObject>): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        for (page in 1..20) {
            val list = fetch(page)
            all += list
            if (list.size < 100) break
        }
        return all
    }

    /**
     * Creates a debug profile, downloads it to [dest], then removes the cloud copy to save quota.
     * [acls] are restricted permissions the package declares; without them in the profile the install is refused.
     */
    fun createProfile(team: String, certId: String, deviceId: String, bundle: String, acls: List<String>, dest: File) {
        val r = request(
            "POST", "/api/cps/provision-manage/v1/ide/test/provision/add", team,
            JSONObject()
                .put("certList", JSONArray().put(certId))
                .put("packageName", bundle)
                .put("deviceList", JSONArray().put(deviceId))
                .put("provisionName", bundle)
                .put("aclPermissionList", JSONArray(acls)),
        )
        if (code(r) == ERR_PROVISION_EXCEED_LIMIT || code(r) == ERR_PROVISION_EXCEED_LIMIT_2) {
            throw ApiError(code(r), "调试 Profile 数量已达上限，请到 AppGallery Connect 删除不用的 Profile")
        }
        requireOk(r, "生成调试 Profile")
        val url = r.optString("provisionFileUrl")
        if (url.isEmpty()) throw IOException("Profile 响应缺少下载地址")
        try {
            download(team, url, dest)
        } finally {
            r.optString("id").takeIf { it.isNotEmpty() }?.let { id ->
                runCatching {
                    request("DELETE", "/api/cps/provision-manage/v1/provision/delete?" + form(mapOf("id" to id)), team, JSONObject())
                }
            }
        }
    }

    fun download(team: String, source: String, dest: File) {
        val r = request(
            "POST", "/api/amis/app-manage/v1/objects/url/reapply", team,
            JSONObject().put("sourceUrls", source), form = true,
        )
        val url = r.optJSONArray("urlsInfo")?.optJSONObject(0)?.optString("newUrl").orEmpty()
        if (url.isEmpty()) throw IOException("下载地址为空")
        dest.writeBytes(send("GET", url, emptyMap(), null, null))
    }

    // ---------------- transport ----------------

    private fun request(method: String, path: String, team: String = "", payload: JSONObject? = null, form: Boolean = false): JSONObject {
        repeat(2) { attempt ->
            val headers = linkedMapOf(
                "oauth2Token" to (prefs.getString("access_token", null) ?: throw TokenExpired()),
                "uid" to prefs.getString("user_id", "")!!,
                "User-Agent" to USER_AGENT,
                "Accept-Language" to "zh-CN",
            )
            if (team.isNotEmpty()) headers["teamId"] = team
            if (path.startsWith("/authrouter/")) headers["accessToken"] = headers["oauth2Token"]!!
            var url = (if (path.startsWith("/authrouter/")) BASE else CLOUD) + path
            var body: String? = null
            var type: String? = null
            if (payload != null) {
                when {
                    method == "GET" -> url += "?" + form(payload.flat())
                    form -> { body = form(payload.flat()); type = "application/x-www-form-urlencoded" }
                    else -> { body = payload.toString(); type = "application/json" }
                }
            }
            try {
                val r = JSONObject(String(send(method, url, headers, body, type)))
                if (code(r) == ERR_TOKEN_INVALID) throw TokenExpired()
                return r
            } catch (e: TokenExpired) {
                if (attempt > 0) throw e
                refresh()
            }
        }
        throw TokenExpired()
    }

    private fun text(method: String, url: String, headers: Map<String, String> = emptyMap()) =
        String(send(method, url, headers, null, null))

    private fun send(method: String, url: String, headers: Map<String, String>, body: String?, type: String?): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (type != null) conn.setRequestProperty("Content-Type", type)
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = conn.responseCode
            if (status == 401) throw TokenExpired()
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            if (status !in 200..299) throw IOException("HTTP $status: ${String(bytes).take(300)}")
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    private fun requireOk(r: JSONObject, what: String) {
        val c = code(r)
        if (c != "0") {
            val ret = r.optJSONObject("ret") ?: r
            throw ApiError(c, "$what 失败（$c）：${ret.optString("msg", ret.optString("message", r.toString().take(200)))}")
        }
    }

    private fun code(r: JSONObject): String = (r.optJSONObject("ret") ?: r).optString("code")

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.flat(): Map<String, String> = keys().asSequence().associateWith { optString(it) }

    companion object {
        const val BASE = "https://devecostudio.huawei.com"
        const val CLOUD = "https://connect-api.cloud.huawei.com"
        const val APP_ID = "1007"
        const val LOGIN_VERSION = "5.0.5"
        const val USER_AGENT = "Chrome/49.0.2623.75"

        const val ERR_NOT_HARMONY_USER = "205389904"
        const val ERR_CERT_EXCEED_LIMIT = "205389872"
        const val ERR_DEVICE_EXCEED_LIMIT = "205389859"
        const val ERR_DEVICE_DUPLICATE = "205389857"
        const val ERR_DEVICE_UDID_DUPLICATE = "205389858"
        const val ERR_PROVISION_EXCEED_LIMIT = "205389938"
        const val ERR_PROVISION_EXCEED_LIMIT_2 = "205389845"
        const val ERR_TOKEN_INVALID = "4000"

        fun form(data: Map<String, String>): String =
            data.entries.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }

        fun loginUrl(port: Int, csrf: String): String =
            "$BASE/console/DevEcoIDE/apply?" + form(mapOf("port" to port.toString(), "appid" to APP_ID, "code" to csrf))
    }
}
