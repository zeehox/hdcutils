package com.arter.hdcudid

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs one of the executables shipped in jniLibs (extracted to nativeLibraryDir). */
open class NativeTool(context: Context, libName: String) {

    data class Result(val exitCode: Int, val output: String, val timedOut: Boolean)

    private val exe = File(context.applicationInfo.nativeLibraryDir, libName)
    protected val home: File = context.filesDir
    private val tmp = context.cacheDir

    val available: Boolean get() = exe.canExecute()

    protected open fun env(env: MutableMap<String, String>) {}

    fun run(vararg args: String, timeoutMs: Long = 20_000): Result {
        val pb = ProcessBuilder(listOf(exe.absolutePath) + args)
            .directory(home)
            .redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", home.absolutePath)
            put("TMPDIR", tmp.absolutePath)
            env(this)
        }
        val proc = pb.start()
        proc.outputStream.close()

        val out = StringBuffer()
        // A forked background server may keep inherited fds, so never block on EOF.
        val reader = thread(isDaemon = true) {
            runCatching {
                proc.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        out.append(buf, 0, n)
                    }
                }
            }
        }
        val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) proc.destroyForcibly()
        reader.join(1_000)
        return Result(if (finished) proc.exitValue() else -1, out.toString().trim(), !finished)
    }
}
