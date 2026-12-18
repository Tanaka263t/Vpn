package app.sshvpn

import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

class XrayEngine(
    private val filesDir: File,
    private val nativeLibraryDir: String,
    private val config: Config
) {
    @Volatile private var process: Process? = null

    fun start() {
        val executable = File(nativeLibraryDir, "libxray.so")
        if (!executable.canExecute()) {
            throw IOException("Xray engine is missing for this device (${executable.name})")
        }
        val configFile = File(filesDir, "xray-runtime.json")
        configFile.writeText(XrayConfig.create(config.protocol, config.profile))
        Logger.log("Starting ${config.protocol} engine")
        val child = ProcessBuilder(executable.absolutePath, "run", "-c", configFile.absolutePath)
            .redirectErrorStream(true)
            .start()
        process = child
        Thread({
            child.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> if (line.isNotBlank()) Logger.log("Xray: $line") }
            }
        }, "xray-log-reader").apply { isDaemon = true; start() }
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (!child.isAlive) {
                process = null
                throw IOException("${config.protocol} engine exited during startup (code ${child.exitValue()})")
            }
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", 1080), 150) }
                Logger.log("${config.protocol} engine started")
                return
            } catch (_: IOException) {
                Thread.sleep(100)
            }
        }
        terminate(child)
        process = null
        throw IOException("${config.protocol} engine did not open its local SOCKS port")
    }

    fun stop() {
        val child = process ?: return
        process = null
        terminate(child)
        Logger.log("Xray engine stopped")
    }

    private fun terminate(child: Process) {
        child.destroy()
        try {
            if (!child.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) child.destroyForcibly()
        } catch (_: InterruptedException) {
            child.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }
}
