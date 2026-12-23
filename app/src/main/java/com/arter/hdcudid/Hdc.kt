package com.arter.hdcudid

import android.content.Context

/** The bundled hdc client (libhdc.so). */
class Hdc(context: Context) : NativeTool(context, "libhdc.so") {

    data class Target(val key: String, val connType: String, val status: String, val devName: String)

    override fun env(env: MutableMap<String, String>) {
        env["OHOS_HDC_SERVER_PORT"] = SERVER_PORT.toString()
    }

    fun listTargets(): List<Target> =
        run("list", "targets", "-v", timeoutMs = 10_000).output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[Empty]") }
            .mapNotNull { line ->
                val cols = line.split('\t').filter { it.isNotEmpty() }
                if (cols.size >= 3) Target(cols[0], cols[1], cols[2], cols.getOrElse(3) { "" }) else null
            }
            .toList()

    companion object {
        // Avoid clashing with a stock hdc server on the default 8710.
        const val SERVER_PORT = 18710
    }
}
