package com.arter.hdcudid

import android.content.Context
import java.io.File
import java.io.IOException

/** The bundled C++ hap-sign-tool (libhapsign.so). */
class HapSigner(context: Context) : NativeTool(context, "libhapsign.so") {

    fun generateKey(p12: File) {
        p12.delete()
        check(
            "生成密钥", run(
                "generate-keypair", "-keyAlias", ALIAS, "-keyPwd", PWD, "-keyAlg", "ECC", "-keySize", "NIST-P-256",
                "-keystoreFile", p12.absolutePath, "-keystorePwd", PWD,
            )
        )
    }

    fun generateCsr(p12: File, csr: File) {
        csr.delete()
        check(
            "生成证书请求", run(
                "generate-csr", "-keyAlias", ALIAS, "-keyPwd", PWD, "-subject", "C=CN,O=HdcUdid,CN=DebugKey",
                "-signAlg", "SHA256withECDSA", "-keystoreFile", p12.absolutePath, "-keystorePwd", PWD,
                "-outFile", csr.absolutePath,
            )
        )
    }

    fun signApp(p12: File, cer: File, p7b: File, input: File, output: File) {
        output.delete()
        check(
            "签名", run(
                "sign-app", "-mode", "localSign", "-keyAlias", ALIAS, "-keyPwd", PWD,
                "-appCertFile", cer.absolutePath, "-profileFile", p7b.absolutePath,
                "-inFile", input.absolutePath, "-signAlg", "SHA256withECDSA",
                "-keystoreFile", p12.absolutePath, "-keystorePwd", PWD,
                "-outFile", output.absolutePath, "-compatibleVersion", "10", "-signCode", "1",
                timeoutMs = 300_000,
            )
        )
        if (!output.isFile) throw IOException("签名失败：没有生成签名后的文件")
    }

    private fun check(what: String, r: Result) {
        if (r.exitCode != 0 || r.output.contains(" failed") || r.output.contains("ERROR")) {
            throw IOException("$what 失败：${r.output.lines().takeLast(3).joinToString(" ")}")
        }
    }

    private companion object {
        const val ALIAS = "debugKey"
        // Only protects a local debug key inside the app's private dir.
        const val PWD = "123456"
    }
}
