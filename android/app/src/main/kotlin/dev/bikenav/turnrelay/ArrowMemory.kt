package dev.bikenav.turnrelay

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Remembers arrows that ArrowShapes doesn't know yet (roundabouts, forks, ramps, …).
 *
 * An unknown arrow is stored with the direction from the instruction text, but only when the
 * text names the maneuver explicitly ("Turn left", "Take the 2nd exit"). Texts like
 * "Stay on NH 544" or a bare street name often come with a turn arrow, so they never teach.
 *
 * Every arrow seen is also saved as a PNG with an index line, for new references:
 *   adb pull /sdcard/Android/data/dev.bikenav.turnrelay/files/arrows
 *   python3 tools/arrow_masks.py arrows/<hash>.png=LEFT …
 */
class ArrowMemory(context: Context) {
    // "arrows" held mappings learned from non-explicit texts by version 0.1.0: discard them
    private val prefs = context.getSharedPreferences("arrows2", Context.MODE_PRIVATE)
    private val dir = File(context.getExternalFilesDir(null), "arrows").apply { mkdirs() }
    private val seen = HashSet<String>()

    init {
        context.deleteSharedPreferences("arrows")
    }

    fun lookup(hash: String): Int? = prefs.getInt(hash, -1).takeIf { it >= 0 }

    /** Stores hash → direction for an explicit maneuver text. Returns true when it changed. */
    fun learn(hash: String, direction: Int): Boolean {
        if (!isExplicit(direction) || lookup(hash) == direction) return false
        prefs.edit().putInt(hash, direction).apply()
        return true
    }

    /** Saves the picture once per hash, and logs every hash/direction/text combination seen. */
    fun record(hash: String, bitmap: Bitmap, direction: Int, from: String, title: String, instruction: String) {
        val png = File(dir, "$hash.png")
        if (!png.exists()) runCatching { png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val line = listOf(hash, direction, Dir.name(direction), from, title, instruction)
            .joinToString("\t") { it.toString().replace('\t', ' ') }
        if (seen.add(line)) {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
            runCatching { File(dir, "index.tsv").appendText("$time\t$line\n") }
        }
    }

    fun count(): Int = prefs.all.size

    companion object {
        /** Directions a text names explicitly enough to teach an arrow. */
        fun isExplicit(direction: Int): Boolean = direction in setOf(
            Dir.LEFT, Dir.RIGHT, Dir.SLIGHT_LEFT, Dir.SLIGHT_RIGHT, Dir.SHARP_LEFT, Dir.SHARP_RIGHT,
            Dir.FORK_LEFT, Dir.FORK_RIGHT, Dir.U_TURN, Dir.FINISH,
        ) || direction in Dir.ROUNDABOUT_EXIT_CW..Dir.ROUNDABOUT

        /** Size-independent id of an arrow: hash of its normalised shape. */
        fun hashMask(mask: BooleanArray): String {
            val digest = MessageDigest.getInstance("SHA-1").digest(ArrowShapes.toHex(mask).toByteArray())
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }
    }
}
