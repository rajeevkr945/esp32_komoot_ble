package dev.bikenav.turnrelay

import kotlin.math.roundToLong

/**
 * Turns the Google Maps navigation notification text into Komoot fields.
 *
 * Seen on Maps 26.49 / Android 16 (2026-12-15):
 *   android.title   = "0 m"                → distance to the next turn
 *   android.text    = "Head west"          → instruction, e.g. "Turn left onto MG Road"
 *   android.subText = "2 hr 8 min · 76 km · 8:23 pm ETA"
 * Older Maps versions put "0 yd - High St" in the title, so both layouts are handled.
 *
 * The direction comes from the English instruction text. Other phone languages give
 * Dir.UNKNOWN here; the arrow memory (ArrowMemory) can still fill those in.
 */
object NavParser {

    data class Result(
        val distanceM: Long?,     // null: no distance found
        val direction: Int,       // Dir.*
        val street: String,       // what the T-Display shows under the arrow
        val instruction: String,  // the instruction text the direction was read from
        val roundaboutExit: Int?, // 1, 2, 3, … when the instruction names an exit
    )

    private const val NUM = """(\d{1,3}(?:,\d{3})+|\d+(?:[.,]\d+)?)"""
    private const val UNIT = """(km|mi|m|ft|yd)"""
    private val DISTANCE = Regex("""$NUM\s*$UNIT\b""", RegexOption.IGNORE_CASE)
    private val DISTANCE_ONLY = Regex("""^\s*$NUM\s*$UNIT\s*$""", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex("""^[\s\-–—·:,]+|[\s\-–—·:,]+$""")

    fun parse(title: String?, text: String?, leftHandTraffic: Boolean): Result {
        val t = clean(title)
        val x = clean(text)
        val distance: Long?
        val instruction: String
        when {
            DISTANCE_ONLY.matches(t) -> { distance = parseDistance(t); instruction = x }
            DISTANCE_ONLY.matches(x) -> { distance = parseDistance(x); instruction = t }
            DISTANCE.containsMatchIn(t) -> {
                // "0 yd - High St": distance and instruction share the title
                distance = parseDistance(t)
                instruction = DISTANCE.replaceFirst(t, "").replace(SEPARATORS, "").ifEmpty { x }
            }
            else -> { distance = parseDistance(x); instruction = if (x.isNotEmpty()) x else t }
        }
        val exit = roundaboutExit(instruction)
        val direction = classify(instruction, leftHandTraffic, exit)
        var street = street(instruction, direction)
        if (direction == Dir.ROUNDABOUT && exit != null) street = "Exit $exit: $street"
        return Result(distance, direction, street, instruction, exit)
    }

    /** "150 m" → 150, "1.2 km" / "1,2 km" → 1200, "0.3 mi" → 483, "1,000 ft" → 305; null if none. */
    fun parseDistance(s: String?): Long? {
        val m = DISTANCE.find(clean(s)) ?: return null
        val raw = m.groupValues[1]
        val number = if (Regex("""\d{1,3}(,\d{3})+""").matches(raw)) raw.replace(",", "") else raw.replace(',', '.')
        val value = number.toDoubleOrNull() ?: return null
        val metres = when (m.groupValues[2].lowercase()) {
            "km" -> value * 1000.0
            "mi" -> value * 1609.344
            "ft" -> value * 0.3048
            "yd" -> value * 0.9144
            else -> value
        }
        return metres.roundToLong()
    }

    fun classify(instruction: String, leftHandTraffic: Boolean, exit: Int? = roundaboutExit(instruction)): Int {
        val s = instruction.lowercase()
        // The verb part, before the street: "turn left" in "turn left onto MG Road at …"
        val head = s.substring(0, firstKeyword(s, HEAD_ENDS)?.first ?: s.length)

        fun side(text: String): Char? {
            val l = Regex("""\bleft\b""").containsMatchIn(text)
            val r = Regex("""\bright\b""").containsMatchIn(text)
            return if (l && !r) 'L' else if (r && !l) 'R' else null
        }

        return when {
            s.contains("rerout") -> Dir.OUT_OF_ROUTE
            s.startsWith("starting navigation") -> Dir.START
            Regex("""\barriv|\bdestination\b|you have reached""").containsMatchIn(s) -> Dir.FINISH
            Regex("""roundabout|traffic circle|\brotary\b""").containsMatchIn(s) -> when {
                Regex("""\b(exit|leave) the (roundabout|traffic circle|rotary)""").containsMatchIn(s) ->
                    if (leftHandTraffic) Dir.ROUNDABOUT_EXIT_CW else Dir.ROUNDABOUT_EXIT_CCW
                exit == 1 -> if (leftHandTraffic) Dir.ROUNDABOUT_CW_1_OF_3 else Dir.ROUNDABOUT_CCW_1_OF_3
                exit == 2 -> if (leftHandTraffic) Dir.ROUNDABOUT_CW_2_OF_3 else Dir.ROUNDABOUT_CCW_2_OF_3
                exit == 3 -> if (leftHandTraffic) Dir.ROUNDABOUT_CW_3_OF_3 else Dir.ROUNDABOUT_CCW_3_OF_3
                else -> Dir.ROUNDABOUT
            }
            Regex("""\bu-?\s?turn""").containsMatchIn(s) -> Dir.U_TURN
            s.contains("fork") && side(head) != null -> if (side(head) == 'L') Dir.FORK_LEFT else Dir.FORK_RIGHT
            Regex("""\bsharp(ly)?\b""").containsMatchIn(head) && side(head) != null ->
                if (side(head) == 'L') Dir.SHARP_LEFT else Dir.SHARP_RIGHT
            Regex("""\b(slight(ly)?|bear|keep|stay|merge)\b""").containsMatchIn(head) && side(head) != null ->
                if (side(head) == 'L') Dir.SLIGHT_LEFT else Dir.SLIGHT_RIGHT
            Regex("""\b(exit|ramp)\b""").containsMatchIn(head) -> when (side(s)) {
                'L' -> Dir.SLIGHT_LEFT
                'R' -> Dir.SLIGHT_RIGHT
                else -> if (leftHandTraffic) Dir.SLIGHT_LEFT else Dir.SLIGHT_RIGHT // exits are on the kerb side
            }
            side(head) == 'L' -> Dir.LEFT
            side(head) == 'R' -> Dir.RIGHT
            Regex("""^head\b""").containsMatchIn(s) -> Dir.START
            Regex("""\b(continue|straight|merge|stay on|follow)\b""").containsMatchIn(s) -> Dir.STRAIGHT
            else -> Dir.UNKNOWN
        }
    }

    /** "take the 2nd exit" → 2, "take the third exit" → 3; null when no exit number is named. */
    fun roundaboutExit(instruction: String): Int? {
        val s = instruction.lowercase()
        Regex("""\b(\d+)(st|nd|rd|th)\s+exit""").find(s)?.let { return it.groupValues[1].toIntOrNull() }
        val words = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth")
        Regex("""\b(${words.joinToString("|")})\s+exit""").find(s)?.let { return words.indexOf(it.groupValues[1]) + 1 }
        return null
    }

    /** "Turn left onto MG Road" → "MG Road"; "Head west on NH 66 toward X" → "NH 66"; else the whole text. */
    fun street(instruction: String, direction: Int): String {
        if (direction == Dir.FINISH || direction == Dir.OUT_OF_ROUTE) return instruction
        val padded = " $instruction" // so a leading "towards X" matches " towards "
        val (pos, keyword) = firstKeyword(padded.lowercase(), STREET_STARTS) ?: return instruction
        var rest = padded.substring(pos + keyword.length)
        firstKeyword(rest.lowercase(), listOf(" toward ", " towards "))?.let { rest = rest.substring(0, it.first) }
        return rest.replace(SEPARATORS, "").ifEmpty { instruction }
    }

    private val STREET_STARTS = listOf(" onto ", " on ", " into ", " toward ", " towards ")
    private val HEAD_ENDS = STREET_STARTS + listOf(" at ", " to stay ", " to continue ", " and ")

    /** Earliest occurrence of any keyword: (index, keyword). */
    private fun firstKeyword(s: String, keywords: List<String>): Pair<Int, String>? =
        keywords.mapNotNull { k -> s.indexOf(k).takeIf { it >= 0 }?.let { it to k } }.minByOrNull { it.first }

    /** Maps uses non-breaking and thin spaces between number and unit. */
    private fun clean(s: String?): String =
        (s ?: "").replace(' ', ' ').replace(' ', ' ').replace(' ', ' ').replace('…', ' ').trim()

    /** Countries that drive on the left: their roundabouts turn clockwise. */
    val LEFT_HAND_TRAFFIC = setOf(
        "IN", "GB", "IE", "AU", "NZ", "JP", "ZA", "PK", "BD", "LK", "NP", "BT", "MY", "SG", "TH", "ID",
        "HK", "MO", "KE", "UG", "TZ", "ZM", "ZW", "MZ", "MW", "BW", "NA", "LS", "SZ", "MU", "CY", "MT",
        "JM", "TT", "BB", "BS", "GY", "SR", "FJ", "PG", "BN", "TL", "MV", "SC", "KN", "LC", "VC", "AG",
        "DM", "GD", "KY", "BM", "VG", "VI", "AI", "MS", "TC", "FK", "IM", "JE", "GG", "SB", "TO", "WS",
        "KI", "TV", "NR", "CK", "NU", "SH",
    )
}
