package dev.bikenav.turnrelay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * App-wide state: takes navigation updates (from Google Maps or the demo), turns them into
 * Komoot packets and feeds the BLE peripheral. All state changes happen on the main thread.
 */
@SuppressLint("StaticFieldLeak") // holds the application context only
object Relay {
    const val TAG = "TurnRelay"
    private const val KEEPALIVE_MS = 2000L   // Komoot repeats every 2 s; the firmware drops the link after 5 s
    private const val END_GRACE_MS = 4000L   // Maps may remove and re-post its notification

    enum class Source { IDLE, MAPS, DEMO }

    private lateinit var app: Context
    lateinit var arrows: ArrowMemory; private set
    lateinit var peripheral: KomootPeripheral; private set
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    var source = Source.IDLE; private set
    var listenerConnected = false
    var leftHandTraffic = false

    // Last Maps notification, as received
    var mapsTitle = ""; private set
    var mapsText = ""; private set
    var mapsSubText = ""; private set
    var arrow: Bitmap? = null; private set
    var arrowHash: String? = null; private set

    // Last packet sent
    var packetId = 0L; private set
    var direction = Dir.UNKNOWN; private set
    var directionFrom = ""; private set   // "text", "arrow" or "none"
    var distanceM = 0L; private set
    var street = ""; private set
    var value: ByteArray = Komoot.packet(0, Dir.UNKNOWN, 0, ""); private set

    val logLines = ArrayDeque<String>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        arrows = ArrowMemory(app)
        peripheral = KomootPeripheral(app, ::log) { main.post(::changed) }
        val country = app.getSystemService(TelephonyManager::class.java)?.networkCountryIso?.uppercase().orEmpty()
            .ifEmpty { Locale.getDefault().country }
        leftHandTraffic = country in NavParser.LEFT_HAND_TRAFFIC
        log("Started; country '$country' → roundabouts ${if (leftHandTraffic) "clockwise" else "counter-clockwise"}")
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.forEach { it() }

    fun log(msg: String) {
        Log.i(TAG, msg)
        val line = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date()) + "  " + msg
        main.post {
            logLines.addFirst(line)
            while (logLines.size > 40) logLines.removeLast()
            changed()
        }
    }

    /** A Google Maps navigation notification was posted or updated. */
    fun onMaps(title: String, text: String, subText: String, icon: Bitmap?) {
        main.removeCallbacks(endNavigation)
        if (source == Source.DEMO) stopDemo()
        if (source != Source.MAPS) log("Google Maps navigation found")
        source = Source.MAPS
        mapsTitle = title; mapsText = text; mapsSubText = subText; arrow = icon

        val r = NavParser.parse(title, text, leftHandTraffic)
        var dir = r.direction
        var from = if (dir != Dir.UNKNOWN) "text" else "none"
        arrowHash = null
        if (icon != null) {
            // Trust order: known arrow shape > arrow learned from an explicit text > the text.
            // The text is often just a street name, or "Stay on X" next to a turn arrow.
            val mask = runCatching { arrowMask(icon) }.getOrNull()
            if (mask != null) {
                val hash = ArrowMemory.hashMask(mask)
                arrowHash = hash
                val match = ArrowShapes.classify(mask)
                val learned = arrows.lookup(hash)
                when {
                    match != null -> {
                        if (ArrowMemory.isExplicit(r.direction) && r.direction != match.dir) {
                            log("Text says ${Dir.name(r.direction)}, arrow says ${Dir.name(match.dir)}: using the arrow")
                        }
                        dir = match.dir
                        from = "arrow %.2f".format(match.score)
                    }
                    learned != null -> { dir = learned; from = "learned arrow" }
                    arrows.learn(hash, r.direction) -> log("Learned arrow $hash = ${Dir.name(r.direction)}")
                }
                arrows.record(hash, icon, dir, from, title, r.instruction)
            }
        }
        // No distance in the notification (empty title): keep the last one for the same instruction
        val dist = r.distanceM ?: if (dir == direction && r.street == street) distanceM else 0L
        send(dir, from, dist, r.street)
    }

    private fun arrowMask(bitmap: Bitmap): BooleanArray {
        val bmp = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return ArrowShapes.normalizedMask(ArrowShapes.alphaOf(px), bmp.width, bmp.height)
    }

    /** The Maps navigation notification went away. */
    fun onMapsRemoved() {
        if (source == Source.MAPS) main.postDelayed(endNavigation, END_GRACE_MS)
    }

    private val endNavigation = Runnable {
        log("Google Maps navigation ended")
        stopRelay()
    }

    fun stopRelay() {
        stopDemo()
        source = Source.IDLE
        main.removeCallbacks(keepAlive)
        // Closing the server disconnects the T-Display: it rescans and sleeps after 200 s, as with Komoot.
        peripheral.stop()
        changed()
    }

    private fun send(dir: Int, from: String, dist: Long, newStreet: String) {
        val changedData = dir != direction || dist != distanceM || newStreet != street || packetId == 0L
        direction = dir; directionFrom = from; distanceM = dist; street = newStreet
        if (changedData) {
            // A new id makes the firmware read at once; with the same id it reads only every ~3 s.
            packetId++
            value = Komoot.packet(packetId, dir, dist, newStreet)
            peripheral.value = value
            Log.d(TAG, "id $packetId dir $dir (${Dir.name(dir)}, $from) $dist m '$newStreet'")
        }
        ensureRunning()
        if (changedData) peripheral.notifyId(Komoot.idBytes(packetId))
        changed()
    }

    /** Starts the BLE peripheral and the 2 s keepalive if navigation is active. */
    fun ensureRunning() {
        if (source == Source.IDLE) return
        if (!peripheral.running && !peripheral.start()) return
        // Schedule only if not pending: rescheduling on every update would postpone the
        // keepalive forever while Maps (or the demo) updates faster than every 2 s.
        if (!main.hasCallbacks(keepAlive)) main.postDelayed(keepAlive, KEEPALIVE_MS)
    }

    private val keepAlive = object : Runnable {
        override fun run() {
            if (source == Source.IDLE) return
            peripheral.notifyId(Komoot.idBytes(packetId))
            main.postDelayed(this, KEEPALIVE_MS)
        }
    }

    // ---- Demo: a fixed route, for testing with the T-Display without Google Maps ----

    private class Step(val dir: Int, val startM: Long, val street: String)

    private val demoSteps = listOf(
        Step(Dir.START, 120, "Demo Road"),
        Step(Dir.SLIGHT_RIGHT, 2464, "Infopark-Edachira road, MDR"),
        Step(Dir.LEFT, 950, "Königsallee"),
        Step(Dir.RIGHT, 1960, "Rue de l'Église"),
        Step(Dir.ROUNDABOUT_CW_2_OF_3, 310, "Kreisverkehr Süd"),
        Step(Dir.SHARP_LEFT, 60, "Am Weißen Stein"),
        Step(Dir.U_TURN, 30, ""),
        Step(Dir.FINISH, 0, "Destination"),
    )
    private const val DEMO_TICKS_PER_STEP = 6
    private var demoTick = 0

    fun startDemo() {
        if (source == Source.MAPS) { log("Google Maps is navigating: demo not started"); return }
        source = Source.DEMO
        demoTick = 0
        log("Demo started")
        main.removeCallbacks(demoRunnable)
        main.post(demoRunnable)
    }

    fun stopDemo() {
        if (source != Source.DEMO) return
        main.removeCallbacks(demoRunnable)
        log("Demo stopped")
        source = Source.IDLE
    }

    private val demoRunnable = object : Runnable {
        override fun run() {
            if (source != Source.DEMO) return
            val step = demoSteps[(demoTick / DEMO_TICKS_PER_STEP) % demoSteps.size]
            val left = DEMO_TICKS_PER_STEP - demoTick % DEMO_TICKS_PER_STEP
            mapsTitle = ""; mapsText = "(demo)"; mapsSubText = ""; arrow = null; arrowHash = null
            send(step.dir, "demo", step.startM * left / DEMO_TICKS_PER_STEP, step.street)
            demoTick++
            main.postDelayed(this, 1000)
        }
    }
}
