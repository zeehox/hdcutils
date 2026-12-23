package com.arter.hdcudid

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Debug-signs HAPs with the user's own Huawei developer account, mirroring DevEco Studio's
 * auto-signing: one debug cert per team (kept locally), one debug profile per bundle + device.
 */
class AutoSigner(context: Context, private val api: HwApi, private val log: (String) -> Unit) {

    private val signer = HapSigner(context)
    private val dir = File(context.filesDir, "sign").apply { mkdirs() }
    private val p12 = File(dir, "debug.p12")
    private val cer = File(dir, "debug.cer")
    private val identity = File(dir, "identity.json")
    private val profiles = File(dir, "profiles").apply { mkdirs() }

    val available: Boolean get() = signer.available

    /** Signs [inputs] (all .hap/.hsp of possibly several bundles) for [udid]; returns signed files in [outDir]. */
    fun sign(inputs: List<File>, udid: String, outDir: File, onStep: (String) -> Unit): List<File> {
        val byBundle = inputs.groupBy { bundleName(it) }
        onStep("正在连接华为开发者服务 …")
        val team = api.teamId()
        api.acceptAgreement()
        val certId = ensureCert(team, onStep)
        onStep("正在登记调试设备 …")
        val deviceId = api.deviceId(team, udid, "hdcudid_" + udid.takeLast(6).lowercase())

        outDir.mkdirs()
        return byBundle.flatMap { (bundle, files) ->
            val acls = files.flatMap { aclPermissions(it) }.distinct().sorted()
            val p7b = ensureProfile(team, certId, deviceId, udid, bundle, acls, onStep)
            files.map { input ->
                onStep("正在签名 ${input.name} …")
                val out = File(outDir, input.nameWithoutExtension + "_signed." + input.extension)
                signer.signApp(p12, cer, p7b, input, out)
                log("已签名 ${input.name}（$bundle）")
                out
            }
        }
    }

    private fun ensureCert(team: String, onStep: (String) -> Unit): String {
        val name = "hdcudid_$team"
        val saved = runCatching { JSONObject(identity.readText()) }.getOrNull()
        val remote = api.findCert(team, name)
        if (saved != null && saved.optString("team") == team && p12.isFile && cer.isFile &&
            remote != null && remote.optString("id") == saved.optString("certId")
        ) {
            log("复用已有调试证书 $name")
            return saved.getString("certId")
        }

        onStep("正在申请调试证书 …")
        // A same-named cert whose private key is not on this device is unusable, replace it.
        remote?.optString("id")?.takeIf { it.isNotEmpty() }?.let {
            log("删除无法复用的旧证书 $name")
            runCatching { api.deleteCert(team, it) }
        }
        val csr = File(dir, "debug.csr")
        signer.generateKey(p12)
        signer.generateCsr(p12, csr)
        api.createCert(team, name, csr.readText())
        val created = api.findCert(team, name) ?: throw IOException("申请后未找到调试证书")
        api.download(team, created.getString("certObjectId"), cer)
        identity.writeText(JSONObject().put("team", team).put("certId", created.getString("id")).toString())
        profiles.listFiles()?.forEach { it.delete() }
        log("已申请调试证书 $name")
        return created.getString("id")
    }

    private fun ensureProfile(
        team: String, certId: String, deviceId: String, udid: String, bundle: String, acls: List<String>,
        onStep: (String) -> Unit,
    ): File {
        val p7b = File(profiles, "$bundle.p7b")
        val meta = File(profiles, "$bundle.json")
        val m = runCatching { JSONObject(meta.readText()) }.getOrNull()
        val aclText = acls.joinToString(",")
        if (p7b.isFile && m != null && m.optString("udid").equals(udid, true) && m.optString("certId") == certId &&
            m.optString("acls") == aclText && System.currentTimeMillis() - m.optLong("time") < PROFILE_REUSE_MS
        ) {
            log("复用 $bundle 的调试 Profile")
            return p7b
        }
        onStep("正在生成 $bundle 的调试 Profile …")
        if (acls.isNotEmpty()) log("$bundle 申请受限权限：" + acls.joinToString("、") { it.removePrefix("ohos.permission.") })
        api.createProfile(team, certId, deviceId, bundle, acls, p7b)
        meta.writeText(
            JSONObject().put("udid", udid).put("certId", certId).put("acls", aclText)
                .put("time", System.currentTimeMillis()).toString(),
        )
        log("已生成 $bundle 的调试 Profile")
        return p7b
    }

    companion object {
        private const val PROFILE_REUSE_MS = 7L * 24 * 3600 * 1000

        /**
         * Restricted (system_basic, ACL-grantable) permissions a debug profile must list for the install to pass.
         * Only ones third-party apps actually ship are listed; the cloud may refuse names it does not allow.
         */
        private val ACL_PERMISSIONS = setOf(
            "ohos.permission.ACCESS_VIRTUAL_SCREEN",
        )

        fun bundleName(hap: File): String = appInfo(hap).getString("bundleName")

        /** The `app` object of the package's module.json (bundleName, versionName, ...). */
        fun appInfo(hap: File): JSONObject = moduleJson(hap).getJSONObject("app")

        fun aclPermissions(hap: File): List<String> {
            val requested = moduleJson(hap).optJSONObject("module")?.optJSONArray("requestPermissions") ?: return emptyList()
            return (0 until requested.length()).mapNotNull { requested.optJSONObject(it)?.optString("name") }
                .filter { it in ACL_PERMISSIONS }
        }

        private fun moduleJson(hap: File): JSONObject = ZipFile(hap).use { zip ->
            val entry = zip.getEntry("module.json") ?: throw IOException("${hap.name} 不是有效的鸿蒙安装包（缺少 module.json）")
            JSONObject(zip.getInputStream(entry).bufferedReader().readText())
        }
    }
}
