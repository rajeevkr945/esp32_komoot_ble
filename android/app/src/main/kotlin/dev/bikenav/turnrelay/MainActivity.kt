package dev.bikenav.turnrelay

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Status screen: permissions, BLE state, the last Maps notification and the packet sent. */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var arrowView: ImageView
    private lateinit var logView: TextView
    private lateinit var accessButton: Button
    private lateinit var btButton: Button
    private lateinit var batteryButton: Button
    private lateinit var demoButton: Button
    private lateinit var roundaboutButton: Button

    private val render: () -> Unit = { runOnUiThread(::update) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Relay.init(this)
        val pad = dp(16)

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = "Google Maps turn-by-turn → T-Display, over the Komoot BLE protocol"
            setPadding(0, 0, 0, dp(12))
        })

        accessButton = button("Allow notification access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        btButton = button("Allow Bluetooth (Nearby devices)") {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 1)
        }
        batteryButton = button("Don't battery-optimise TurnRelay") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        listOf(accessButton, btButton, batteryButton).forEach(column::addView)

        status = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, dp(8))
        }
        arrowView = ImageView(this).apply {
            adjustViewBounds = true
            maxHeight = dp(120)
            scaleType = ImageView.ScaleType.FIT_START
        }
        column.addView(status)
        column.addView(arrowView)

        demoButton = button("Start demo route") {
            if (Relay.source == Relay.Source.DEMO) Relay.stopRelay() else Relay.startDemo()
        }
        roundaboutButton = button("") {
            Relay.leftHandTraffic = !Relay.leftHandTraffic
            Relay.log("Roundabouts now ${if (Relay.leftHandTraffic) "clockwise" else "counter-clockwise"}")
        }
        column.addView(demoButton)
        column.addView(roundaboutButton)
        column.addView(button("Stop relay (disconnects the T-Display)") { Relay.stopRelay() })

        column.addView(TextView(this).apply {
            text = "Log"
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(12), 0, 0)
        })
        logView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }
        column.addView(logView)

        val scroll = ScrollView(this).apply { addView(column) }
        // targetSdk 35+ draws edge to edge: keep the content clear of the status and navigation bars
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom)
            insets
        }
        setContentView(scroll)
        handleCommand(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleCommand(intent)
    }

    /** For testing from a PC: adb shell am start -n dev.bikenav.turnrelay/.MainActivity --es cmd demo|stop */
    private fun handleCommand(intent: Intent?) {
        when (intent?.getStringExtra("cmd")) {
            "demo" -> Relay.startDemo()
            "stop" -> Relay.stopRelay()
        }
    }

    override fun onStart() {
        super.onStart()
        Relay.addListener(render)
        update()
    }

    override fun onStop() {
        Relay.removeListener(render)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        update() // permissions may have changed in Settings
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Relay.ensureRunning()
        update()
    }

    private fun update() {
        val access = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, MapsListener::class.java))
        val btPermission = Relay.peripheral.hasPermissions()
        val btOn = getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        val batteryFree = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val p = Relay.peripheral

        accessButton.visibility = if (access) View.GONE else View.VISIBLE
        btButton.visibility = if (btPermission) View.GONE else View.VISIBLE
        batteryButton.visibility = if (batteryFree) View.GONE else View.VISIBLE
        demoButton.text = if (Relay.source == Relay.Source.DEMO) "Stop demo route" else "Start demo route"
        roundaboutButton.text = "Roundabouts: " +
            if (Relay.leftHandTraffic) "clockwise (left-hand traffic)" else "counter-clockwise (right-hand traffic)"

        status.text = buildString {
            appendLine("Notification access  ${yes(access)}")
            appendLine("Bluetooth permission ${yes(btPermission)}   Bluetooth ${if (btOn) "on" else "OFF"}")
            appendLine("Battery optimisation ${if (batteryFree) "off (good)" else "on"}")
            appendLine("Source               ${Relay.source.name.lowercase()}")
            appendLine("Peripheral           ${if (!p.running) "stopped" else if (p.advertising) "advertising" else "starting"}")
            appendLine("T-Display            ${p.connected.size} connected, ${p.subscribed.size} subscribed")
            appendLine("Learned arrows       ${Relay.arrows.count()}")
            appendLine()
            appendLine("Maps title    ${Relay.mapsTitle}")
            appendLine("Maps text     ${Relay.mapsText}")
            appendLine("Maps subtext  ${Relay.mapsSubText}")
            appendLine("Arrow hash    ${Relay.arrowHash ?: "-"}")
            appendLine()
            appendLine("Sent id       ${Relay.packetId}")
            appendLine("Direction     ${Relay.direction} = ${Dir.name(Relay.direction)} (from ${Relay.directionFrom.ifEmpty { "-" }})")
            appendLine("Distance      ${Relay.distanceM} m")
            appendLine("Street        ${Relay.street}")
            append("Bytes         ${Relay.value.joinToString(" ") { "%02x".format(it) }}")
        }
        arrowView.setImageBitmap(Relay.arrow)
        logView.text = Relay.logLines.joinToString("\n")
    }

    private fun yes(b: Boolean) = if (b) "yes" else "NO"

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
