package app.sshvpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.net.TrafficStats
import hev.htproxy.TProxyService
import java.io.File

class TunnelVpnService : VpnService() {
    companion object {
        const val ACTION_STOP = "app.sshvpn.STOP"
        private const val CONF = """
tunnel:
  mtu: 8500
  ipv4: 198.18.0.1
socks5:
  port: 1080
  address: 127.0.0.1
mapdns:
  address: 198.18.0.2
  port: 53
  network: 100.64.0.0
  netmask: 255.192.0.0
  cache-size: 10000
misc:
  log-level: warn
"""
    }

    private var tunnel: SshTunnel? = null
    private var xray: XrayEngine? = null
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var active = false
    @Volatile private var engineStarted = false

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == ACTION_STOP) { stopVpn(); return START_NOT_STICKY }
        if (active) return START_STICKY
        Logger.setContext(this)
        ThroughputTracker.init(this)
        ThroughputTracker.resetBaseline()
        active = true
        startFg()
        Bus.set("Connecting…")
        Thread { runVpn() }.start()
        return START_STICKY
    }

    private fun runVpn() {
        try {
            val cfg = Config.load(this)
            if (cfg.protocol == Config.SSH) {
                val t = SshTunnel(cfg, { protect(it) }, { stopVpn() })
                tunnel = t
                t.start()
                if (!active) { t.stop(); return }
            } else {
                val engine = XrayEngine(filesDir, applicationInfo.nativeLibraryDir, cfg)
                xray = engine
                engine.start()
                if (!active) { engine.stop(); return }
            }

            val b = Builder()
                .setSession("SSH Setup")
                .setMtu(8500)
                .addAddress("198.18.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("198.18.0.2")
            b.addDisallowedApplication(packageName)
            val fd = b.establish() ?: throw IllegalStateException("VPN permission was revoked")
            tun = fd

            val f = File(filesDir, "tproxy.yml")
            f.writeText(CONF.trimStart())
            TProxyService.TProxyStartService(f.absolutePath, fd.fd)
            engineStarted = true
            Bus.set("Connected")
            Logger.log("VPN is up")
            updateThroughputNotification(ThroughputTracker.snapshot())
            startStatsMonitor()
        } catch (e: Exception) {
            connectionFailed(e)
        } catch (e: LinkageError) {
            connectionFailed(e)
        }
    }

    private fun connectionFailed(e: Throwable) {
        val detail = e.message ?: e.javaClass.simpleName
        Logger.log("Connection failed: $detail (${e.javaClass.simpleName})")
        val intent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val failure = Notification.Builder(this, "vpn-events")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("SSH Setup couldn't connect")
            .setContentText(detail.take(120))
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(2, failure)
        stopVpn()
    }

    private fun startStatsMonitor() {
        Thread({
            var lastNotificationAt = 0L
            while (active) {
                try {
                    Thread.sleep(1000)
                    val rx = TrafficStats.getTotalRxBytes()
                    val tx = TrafficStats.getTotalTxBytes()
                    val snapshot = ThroughputTracker.sample(rx, tx)
                    val now = System.currentTimeMillis()
                    if (now - lastNotificationAt >= 5000) {
                        updateThroughputNotification(snapshot)
                        lastNotificationAt = now
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (e: RuntimeException) {
                    Logger.log("Throughput sampling failed: ${e.message ?: e.javaClass.simpleName}")
                    break
                }
            }
        }, "vpn-throughput").apply { isDaemon = true; start() }
    }

    @Synchronized
    private fun stopVpn() {
        if (!active && tun == null && tunnel == null && xray == null) return
        active = false
        if (engineStarted) {
            try {
                TProxyService.TProxyStopService()
            } catch (e: Exception) {
                Logger.log("Tunnel engine shutdown failed: ${e.message ?: e.javaClass.simpleName}")
            } catch (e: LinkageError) {
                Logger.log("Tunnel engine unavailable during shutdown: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        engineStarted = false
        xray?.stop(); xray = null
        tunnel?.stop(); tunnel = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        ThroughputTracker.resetBaseline()
        Bus.set("Disconnected")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() { stopVpn() }
    override fun onDestroy() { stopVpn(); super.onDestroy() }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vpn", "VPN status", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("vpn-events", "VPN connection alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val n = buildOngoingNotification("Connecting…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun buildOngoingNotification(text: String): Notification {
        val intent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "vpn")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("SSH Setup")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(intent)
            .build()
    }

    private fun updateThroughputNotification(snapshot: ThroughputSnapshot) {
        val current = snapshot.downloadBps + snapshot.uploadBps
        val text = "Now ${ThroughputTracker.formatRate(current)} · peak " +
            "${ThroughputTracker.formatRate(snapshot.peakBps)} at ${ThroughputTracker.formatTime(snapshot.peakAt)}"
        getSystemService(NotificationManager::class.java)
            .notify(1, buildOngoingNotification(text))
    }
}
