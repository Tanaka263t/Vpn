package app.sshvpn

import android.content.Context
import android.net.TrafficStats
import java.util.Locale

data class ThroughputSnapshot(
    val downloadBps: Long = 0,
    val uploadBps: Long = 0,
    val peakBps: Long = 0,
    val peakAt: Long = 0
)

object ThroughputTracker {
    @Volatile var listener: ((ThroughputSnapshot) -> Unit)? = null

    private var context: Context? = null
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastAt = 0L

    @Synchronized
    fun init(context: Context) {
        this.context = context.applicationContext
    }

    @Synchronized
    fun resetBaseline() {
        lastRx = -1L
        lastTx = -1L
        lastAt = 0L
        listener?.invoke(snapshot())
    }

    @Synchronized
    fun sample(rxBytes: Long = TrafficStats.getTotalRxBytes(),
               txBytes: Long = TrafficStats.getTotalTxBytes(),
               now: Long = System.currentTimeMillis()): ThroughputSnapshot {
        val saved = snapshot()
        if (rxBytes < 0 || txBytes < 0) return saved.also { listener?.invoke(it) }
        if (lastAt <= 0 || rxBytes < lastRx || txBytes < lastTx) {
            lastRx = rxBytes
            lastTx = txBytes
            lastAt = now
            return saved.also { listener?.invoke(it) }
        }

        val elapsed = (now - lastAt).coerceAtLeast(1L)
        val download = ((rxBytes - lastRx) * 1000L / elapsed).coerceAtLeast(0L)
        val upload = ((txBytes - lastTx) * 1000L / elapsed).coerceAtLeast(0L)
        lastRx = rxBytes
        lastTx = txBytes
        lastAt = now

        val prefs = context?.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        val currentPeak = prefs?.getLong("peak_bps", 0L) ?: 0L
        val measuredPeak = download + upload
        val peak = maxOf(currentPeak, measuredPeak)
        val peakAt = if (measuredPeak > currentPeak) now else (prefs?.getLong("peak_at", 0L) ?: 0L)
        if (peak != currentPeak) {
            prefs?.edit()?.putLong("peak_bps", peak)?.putLong("peak_at", peakAt)?.apply()
            Logger.log("New throughput record: ${formatRate(peak)} at ${formatTime(peakAt)}")
        }
        val result = ThroughputSnapshot(download, upload, peak, peakAt)
        listener?.invoke(result)
        return result
    }

    @Synchronized
    fun snapshot(): ThroughputSnapshot {
        val prefs = context?.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        return ThroughputSnapshot(
            peakBps = prefs?.getLong("peak_bps", 0L) ?: 0L,
            peakAt = prefs?.getLong("peak_at", 0L) ?: 0L
        )
    }

    fun formatRate(bytesPerSecond: Long): String {
        val bits = bytesPerSecond * 8.0
        return when {
            bits >= 1_000_000 -> String.format(Locale.US, "%.2f Mbps", bits / 1_000_000)
            bits >= 1_000 -> String.format(Locale.US, "%.0f Kbps", bits / 1_000)
            else -> String.format(Locale.US, "%.0f bps", bits)
        }
    }

    fun formatTime(time: Long): String =
        if (time <= 0L) "No record yet" else java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(time)
}
