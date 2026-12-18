package app.sshvpn

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * TLS (custom SNI) -> optional HTTP payload -> SSH -> local SOCKS5 on 127.0.0.1:1080
 */
class SshTunnel(
    private val cfg: Config,
    private val protect: (Socket) -> Unit,
    private val onDrop: () -> Unit
) {
    private var session: Session? = null
    private var server: ServerSocket? = null
    @Volatile private var stopped = false

    fun start() {
        val factory = object : SocketFactory {
            override fun createSocket(host: String, port: Int): Socket = openEdge()
            override fun getInputStream(s: Socket): InputStream = s.getInputStream()
            override fun getOutputStream(s: Socket): OutputStream = s.getOutputStream()
        }
        val ssh = JSch().getSession(cfg.user, "127.0.0.1", 22)
        ssh.setPassword(cfg.pass)
        ssh.setConfig("StrictHostKeyChecking", "no")
        ssh.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        ssh.setSocketFactory(factory)
        ssh.setServerAliveInterval(30000)
        Logger.log("Starting SSH handshake")
        ssh.connect(25000)
        session = ssh
        Logger.log("SSH authenticated as ${cfg.user}")

        val ss = ServerSocket(1080, 50, InetAddress.getByName("127.0.0.1"))
        server = ss
        Thread {
            while (!stopped) {
                val c = try { ss.accept() } catch (e: IOException) { break }
                Thread { handle(c) }.start()
            }
        }.start()
        Logger.log("SOCKS5 ready on 127.0.0.1:1080")

        Thread {
            while (!stopped) {
                Thread.sleep(3000)
                if (session?.isConnected != true && !stopped) {
                    Logger.log("SSH connection dropped")
                    onDrop()
                    break
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun openEdge(): Socket {
        val sniName = cfg.sni.ifBlank { cfg.host }
        Logger.log("Connecting to ${cfg.host}:${cfg.port}")
        val raw = Socket()
        protect(raw)
        raw.connect(InetSocketAddress(cfg.host, cfg.port), 15000)
        raw.tcpNoDelay = true
        val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
            .createSocket(raw, sniName, cfg.port, true) as SSLSocket
        val p = ssl.sslParameters
        p.serverNames = listOf(SNIHostName(sniName))
        ssl.sslParameters = p
        ssl.startHandshake()
        Logger.log("TLS up (SNI $sniName)")

        if (cfg.payload.isNotBlank()) {
            val text = cfg.payload.replace("[crlf]", "\r\n").replace("[host]", cfg.host)
            ssl.outputStream.write(text.toByteArray())
            ssl.outputStream.flush()
            val head = readHeaders(ssl.inputStream)
            val first = head.lineSequence().firstOrNull().orEmpty()
            Logger.log("Edge replied: $first")
            if (!first.contains(" 101") && !first.contains(" 200")) throw IOException("Edge refused payload: $first")
        }
        return ssl
    }

    private fun readHeaders(i: InputStream): String {
        val sb = StringBuilder()
        while (sb.length < 8192) {
            val c = i.read()
            if (c < 0) throw IOException("Edge closed during handshake")
            sb.append(c.toChar())
            if (sb.endsWith("\r\n\r\n")) break
        }
        return sb.toString()
    }

    private fun handle(client: Socket) {
        try {
            val inp = client.getInputStream()
            val out = client.getOutputStream()
            if (inp.read() != 5) return
            repeat(inp.read()) { inp.read() }
            out.write(byteArrayOf(5, 0)); out.flush()
            if (inp.read() != 5) return
            val cmd = inp.read()
            inp.read()
            val host = when (inp.read()) {
                1 -> InetAddress.getByAddress(ByteArray(4).also { inp.readFully(it) }).hostAddress
                3 -> String(ByteArray(inp.read()).also { inp.readFully(it) })
                4 -> InetAddress.getByAddress(ByteArray(16).also { inp.readFully(it) }).hostAddress
                else -> return
            }
            val port = (inp.read() shl 8) or inp.read()
            if (cmd != 1) {
                out.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0)); return
            }
            val s = session ?: return
            val ch = s.openChannel("direct-tcpip") as ChannelDirectTCPIP
            ch.setHost(host)
            ch.setPort(port)
            ch.setInputStream(inp)
            ch.setOutputStream(out)
            ch.connect(10000)
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            while (!ch.isClosed && !stopped) Thread.sleep(150)
        } catch (e: Exception) {
            // per-connection errors are normal; keep the log readable
        } finally {
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun InputStream.readFully(b: ByteArray) {
        var n = 0
        while (n < b.size) {
            val r = read(b, n, b.size - n)
            if (r < 0) throw IOException("eof")
            n += r
        }
    }

    fun stop() {
        stopped = true
        try { server?.close() } catch (_: Exception) {}
        try { session?.disconnect() } catch (_: Exception) {}
        Logger.log("Tunnel stopped")
    }
}
