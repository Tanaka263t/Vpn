package app.sshvpn

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Logger {
    private val buf = ArrayList<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    @Volatile var listener: ((String) -> Unit)? = null

    @Synchronized
    fun init(context: Context) {
        if (buf.isNotEmpty()) return
        val saved = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)
            .getString("logs", "") ?: ""
        buf.addAll(saved.lineSequence().filter { it.isNotBlank() }.toList().takeLast(500))
    }

    @Synchronized
    fun log(msg: String) {
        val line = "${fmt.format(Date())}  $msg"
        buf.add(line)
        if (buf.size > 500) buf.removeAt(0)
        persist()
        listener?.invoke(line)
    }

    @Synchronized fun all(): List<String> = buf.toList()
    private var appContext: Context? = null

    @Synchronized
    fun clear() {
        buf.clear()
        appContext?.getSharedPreferences("runtime", Context.MODE_PRIVATE)?.edit()?.remove("logs")?.apply()
    }

    @Synchronized
    fun setContext(context: Context) {
        appContext = context.applicationContext
        init(context)
    }

    private fun persist() {
        val context = appContext ?: return
        context.getSharedPreferences("runtime", Context.MODE_PRIVATE).edit()
            .putString("logs", buf.joinToString("\n")).apply()
    }
}

object Bus {
    @Volatile var state = "Disconnected"
    @Volatile var listener: ((String) -> Unit)? = null

    fun set(s: String) {
        state = s
        listener?.invoke(s)
    }
}
