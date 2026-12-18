package app.sshvpn

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.ArrayAdapter

class MainActivity : Activity() {
    private lateinit var scrollView: ScrollView
    private lateinit var settingsAnchor: View
    private lateinit var logsAnchor: View
    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var throughputView: TextView
    private lateinit var connectBtn: Button
    private lateinit var protocolSpinner: Spinner
    private lateinit var profileInput: EditText
    private lateinit var sshFields: LinearLayout
    private val fields = LinkedHashMap<String, EditText>()
    private var exportPw = CharArray(0)
    private var importData: ByteArray? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun applyGlass(view: View, radiusDp: Int = 22) {
        view.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.argb(76, 255, 255, 255), Color.argb(24, 255, 255, 255))
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), Color.argb(100, 255, 255, 255))
        }
        view.elevation = dp(12).toFloat()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val shell = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(8, 12, 9))
        }
        setContentView(shell)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(112))
        }
        scrollView = ScrollView(this).apply {
            clipToPadding = false
            addView(root)
        }
        shell.addView(scrollView, FrameLayout.LayoutParams(-1, -1))

        Logger.setContext(this)
        ThroughputTracker.init(this)
        root.addView(TextView(this).apply {
            text = "SSH SETUP"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(56, 220, 111))
        })
        val connectionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        statusView = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, dp(8))
        }
        connectionCard.addView(statusView)
        connectBtn = Button(this).apply {
            setOnClickListener { onConnect() }
            setTextColor(Color.BLACK)
            background = GradientDrawable().apply {
                setColor(Color.rgb(56, 220, 111))
                cornerRadius = dp(18).toFloat()
            }
        }
        connectionCard.addView(connectBtn)
        applyGlass(connectionCard)
        root.addView(connectionCard)

        val throughputCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        throughputCard.addView(TextView(this).apply {
            text = "THROUGHPUT"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(56, 220, 111))
            setPadding(0, 0, 0, dp(4))
        })
        throughputView = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        throughputCard.addView(throughputView)
        applyGlass(throughputCard)
        root.addView(throughputCard)

        settingsAnchor = TextView(this).apply {
            text = "VPN SETTINGS"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(56, 220, 111))
            setPadding(0, dp(18), 0, dp(4))
        }
        root.addView(settingsAnchor)
        val settingsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        settingsPanel.addView(TextView(this).apply {
            text = "VPN protocol"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, dp(4))
        })
        protocolSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Config.protocols)
        }
        settingsPanel.addView(protocolSpinner)

        val c = Config.load(this)
        protocolSpinner.setSelection(Config.protocols.indexOf(c.protocol).coerceAtLeast(0))
        sshFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        addField(sshFields, "host", "Edge server", c.host)
        addField(sshFields, "port", "Port", c.port.toString(), number = true)
        addField(sshFields, "sni", "SNI", c.sni)
        addField(sshFields, "payload", "Payload (empty = none)", c.payload)
        addField(sshFields, "user", "SSH username", c.user)
        addField(sshFields, "pass", "SSH password", c.pass, password = true)
        applyGlass(sshFields, 18)
        settingsPanel.addView(sshFields)

        settingsPanel.addView(TextView(this).apply {
            text = "Server profile"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(10), 0, 0)
        })
        profileInput = EditText(this).apply {
            setText(c.profile)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setHint("Paste a VMess/VLESS link or a complete Xray JSON profile")
            minLines = 4
            gravity = android.view.Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        settingsPanel.addView(profileInput)
        settingsPanel.addView(Button(this).apply {
            text = "Load profile file"
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, 4)
            }
        })
        applyGlass(settingsPanel)
        root.addView(settingsPanel)
        protocolSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                sshFields.visibility = if (Config.protocols[position] == Config.SSH) View.VISIBLE else View.GONE
                profileInput.hint = when (Config.protocols[position]) {
                    Config.VMESS -> "Paste a vmess:// link"
                    Config.VLESS -> "Paste a vless:// link"
                    else -> "Paste a VMess/VLESS link or a complete Xray JSON profile"
                }
            }
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply { text = "Export locked"; setOnClickListener { onExport() } },
            LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Button(this).apply { text = "Import"; setOnClickListener { onImport() } },
            LinearLayout.LayoutParams(0, -2, 1f))
        settingsPanel.addView(row)

        val logsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val logHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logHead.addView(TextView(this).apply {
            text = "Connection logs"
            textSize = 18f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        logHead.addView(Button(this).apply {
            text = "Clear"
            setOnClickListener { Logger.clear(); logView.text = "" }
        })
        logsCard.addView(logHead)

        logView = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 12f
            setTextColor(Color.LTGRAY)
            setTextIsSelectable(true)
            text = Logger.all().asReversed().joinToString("\n")
            setPadding(0, dp(8), 0, 0)
        }
        logsCard.addView(logView)
        applyGlass(logsCard)
        logsAnchor = logsCard
        root.addView(logsCard)

        root.addView(TextView(this).apply {
            text = "Built by Tanaka"
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(24), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Message on Telegram: @brendontanaka"
            textSize = 14f
            setTextColor(Color.rgb(56, 220, 111))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/brendontanaka")))
                } catch (_: android.content.ActivityNotFoundException) {
                    toast("No app can open Telegram links")
                }
            }
        })

        val bottomTab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        applyGlass(bottomTab, 32)
        val tabButtons = mutableListOf<TextView>()
        fun selectTab(index: Int) {
            tabButtons.forEachIndexed { i, tab ->
                tab.setTextColor(if (i == index) Color.rgb(56, 220, 111) else Color.WHITE)
            }
        }
        fun addTab(title: String, index: Int, action: () -> Unit) {
            val tab = TextView(this).apply {
                text = title
                textSize = 14f
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectTab(index)
                    action()
                }
            }
            tabButtons.add(tab)
            bottomTab.addView(tab, LinearLayout.LayoutParams(0, -1, 1f))
        }
        addTab("VPN", 0) { scrollView.smoothScrollTo(0, 0) }
        addTab("Settings", 1) { scrollView.smoothScrollTo(0, settingsAnchor.top) }
        addTab("Logs", 2) { scrollView.smoothScrollTo(0, logsAnchor.top) }
        selectTab(0)
        val bottomParams = FrameLayout.LayoutParams(-1, dp(64), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        bottomParams.setMargins(dp(22), 0, dp(22), dp(18))
        shell.addView(bottomTab, bottomParams)

        Logger.listener = { line ->
            runOnUiThread { logView.text = (line + "\n" + logView.text).take(8000) }
        }
        ThroughputTracker.listener = { snapshot ->
            runOnUiThread { showThroughput(snapshot) }
        }
        Bus.listener = { runOnUiThread { refreshState() } }
        showThroughput(ThroughputTracker.snapshot())
        refreshState()

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 10)
    }

    override fun onDestroy() {
        Logger.listener = null
        ThroughputTracker.listener = null
        Bus.listener = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (::logView.isInitialized) logView.text = Logger.all().asReversed().joinToString("\n")
        if (::throughputView.isInitialized) showThroughput(ThroughputTracker.snapshot())
        if (::statusView.isInitialized) refreshState()
    }

    private fun showThroughput(s: ThroughputSnapshot) {
        val now = s.downloadBps + s.uploadBps
        throughputView.text = "Now: ${ThroughputTracker.formatRate(now)}  " +
            "(↓ ${ThroughputTracker.formatRate(s.downloadBps)}  ↑ ${ThroughputTracker.formatRate(s.uploadBps)})\n" +
            "Highest: ${ThroughputTracker.formatRate(s.peakBps)} at ${ThroughputTracker.formatTime(s.peakAt)}"
    }

    private fun addField(root: LinearLayout, key: String, label: String, value: String,
                         number: Boolean = false, password: Boolean = false) {
        root.addView(TextView(this).apply { text = label; textSize = 13f; setPadding(0, dp(10), 0, 0) })
        val e = EditText(this).apply {
            setText(value); setSingleLine(true)
            inputType = when {
                number -> InputType.TYPE_CLASS_NUMBER
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
        }
        fields[key] = e
        root.addView(e)
    }

    private fun readConfig() = Config(
        Config.protocols[protocolSpinner.selectedItemPosition],
        fields["host"]!!.text.toString().trim(),
        fields["port"]!!.text.toString().toIntOrNull() ?: 443,
        fields["sni"]!!.text.toString().trim(),
        fields["payload"]!!.text.toString(),
        fields["user"]!!.text.toString().trim(),
        fields["pass"]!!.text.toString(),
        profileInput.text.toString().trim()
    )

    private fun fill(c: Config) {
        protocolSpinner.setSelection(Config.protocols.indexOf(c.protocol).coerceAtLeast(0))
        fields["host"]!!.setText(c.host); fields["port"]!!.setText(c.port.toString())
        fields["sni"]!!.setText(c.sni); fields["payload"]!!.setText(c.payload)
        fields["user"]!!.setText(c.user); fields["pass"]!!.setText(c.pass)
        profileInput.setText(c.profile)
    }

    private fun refreshState() {
        statusView.text = "Status: ${Bus.state}"
        statusView.setTextColor(if (Bus.state == "Connected") Color.rgb(56, 220, 111) else Color.LTGRAY)
        connectBtn.text = if (Bus.state == "Disconnected") "Connect" else "Disconnect"
    }

    private fun onConnect() {
        if (Bus.state != "Disconnected") {
            startService(Intent(this, TunnelVpnService::class.java).setAction(TunnelVpnService.ACTION_STOP))
            return
        }
        val config = readConfig()
        if (config.protocol != Config.SSH && config.profile.isBlank()) {
            toast("Paste or load a profile for ${config.protocol}")
            return
        }
        config.save(this)
        val prep = VpnService.prepare(this)
        if (prep != null) startActivityForResult(prep, 1) else launchVpn()
    }

    private fun launchVpn() {
        Logger.log("Connect tapped")
        startForegroundService(Intent(this, TunnelVpnService::class.java))
    }

    private fun askPassword(title: String, done: (CharArray) -> Unit) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ ->
                val pw = et.text.toString().toCharArray()
                if (pw.size < 4) toast("Use at least 4 characters") else done(pw)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun onExport() {
        readConfig().save(this)
        askPassword("Lock export with a password") { pw ->
            exportPw = pw
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, "sshvpn.lock")
            }, 2)
        }
    }

    private fun onImport() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }, 3)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK) return
        when (req) {
            1 -> launchVpn()
            2 -> try {
                val bytes = Vault.lock(readConfig().toJson(), exportPw)
                contentResolver.openOutputStream(data!!.data!!)!!.use { it.write(bytes) }
                Logger.log("Exported locked file")
                toast("Locked file saved")
            } catch (e: Exception) { toast("Export failed: ${e.message}") }
            3 -> try {
                importData = contentResolver.openInputStream(data!!.data!!)!!.use { it.readBytes() }
                askPassword("Password for this file") { pw ->
                    try {
                        val c = Config.fromJson(Vault.unlock(importData!!, pw))
                        fill(c); c.save(this)
                        Logger.log("Imported locked file")
                    } catch (e: Exception) { toast("Wrong password or bad file") }
                }
            } catch (e: Exception) { toast("Import failed: ${e.message}") }
            4 -> try {
                profileInput.setText(contentResolver.openInputStream(data!!.data!!)!!.bufferedReader().use { it.readText() })
                Logger.log("Loaded profile file")
            } catch (e: Exception) { toast("Profile load failed: ${e.message}") }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
