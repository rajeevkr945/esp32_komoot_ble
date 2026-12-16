package dev.bikenav.turnrelay

/**
 * Recognises Google Maps maneuver arrows by shape.
 *
 * The arrow is cropped to its visible pixels, centred in a square and sampled on a 32×32 grid,
 * so the result doesn't depend on the icon's size or colour. It is then compared with
 * reference shapes (intersection over union). The references come from real Maps arrows
 * saved by TurnRelay; tools/arrow_masks.py makes new ones with the same algorithm.
 */
object ArrowShapes {
    const val GRID = 32
    private const val SUB = 4            // 4×4 sample points per grid cell
    private const val MIN_SCORE = 0.80   // below this the arrow counts as unknown
    private const val MIN_MARGIN = 0.05  // best must beat the next different direction by this

    class Ref(val dir: Int, val source: String, hex: String) {
        val mask: BooleanArray = fromHex(hex)
    }

    data class Match(val dir: Int, val score: Double, val source: String)

    /** Maps 26.49 on Android 16, 113×113 large icons, captured 2026-12-15. */
    val REFERENCES = listOf(
        Ref(Dir.FINISH, "156dec28b527.png", "000000000000c0010000f80f0000fc1f00003e3f00000f7800800770008003f00080c3e100c0e3e100c0e3e300c0c3e1008003e0008003f00080077000000778f0390f38f0790e3cf0791c1cf8ff3c0ef8ff380ff8fff907fcf9f303fcf9e303fcf9c701feff8700feff0700feff0700fff90f00fff90f00fff00f0000000000"),
        Ref(Dir.START, "206076e529f6.png", "008001000080010000c0030000f00f0000f00f0000f81f0000fe7f0000fe7f0000ffff00c0dffb03c0cff303e0c7e307c0c3c30380c1830100c0030000c0030000c0030000c0030000c0030000c0030000c0030000c003000000000000c0030000c0030000c0030000c003000000000000c0030000c0030000c0030000c00300"),
        Ref(Dir.RIGHT, "265349d17c9d.png", "0000000000000000000060000000f0000000f0010000f0030000e0070000c00f0000801f0000003fe0ffff7ff8fffffffcffff7ffeffff3f3e00001f1f00800f0f00c0070f00e0030f00f0010f00f0000f0060000f0000000f0000000f0000000f0000000f0000000f0000000f0000000f0000000f0000000000000000000000"),
        Ref(Dir.STRAIGHT, "5411e65b0b8c.png", "008001000080010000c0030000f00f0000f00f0000f81f0000fe7f0000fe7f0000ffff00c0dffb03c0cff303e0c7e307c0c3c30380c1830100c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c0030000c00300"),
        Ref(Dir.U_TURN, "c675b76102a4.png", "0018000080ff0100e0ff0700f0ff0f00f8ff1f00fc813f007c003e003e007c001e0078001f00f8001f00f8001f00f8001f00f8001f00f8001f00f8001f70f8701ff0f8f81ff8f9fc1ff0fb7e1fe0ff3f1fc0ff1f1f80ff0f1f00ff071f00fe031f00fc011f00f8001f0070001f0020001f0000001f0000001f0000000f000000"),
        Ref(Dir.LEFT, "e7d9b47a97f2.png", "000000000000000000060000000f0000800f0000c00f0000e0070000f0030000f8010000fc000000feffff07ffffff1ffeffff3ffcffff7ff800007cf00100f8e00300f0c00700f0800f00f0000f00f0000600f0000000f0000000f0000000f0000000f0000000f0000000f0000000f0000000f0000000f00000000000000000"),
    )

    /** Start (dashed tail) and straight differ only in the tail: either is a fine answer. */
    private val EQUIVALENT = setOf(setOf(Dir.START, Dir.STRAIGHT))

    /** [alpha]: one alpha value (0..255) per pixel, row by row. Same steps as tools/arrow_masks.py. */
    fun normalizedMask(alpha: IntArray, w: Int, h: Int): BooleanArray {
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (alpha[y * w + x] >= 128) {
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
            }
        }
        val out = BooleanArray(GRID * GRID)
        if (x1 < 0) return out
        val side = maxOf(x1 - x0 + 1, y1 - y0 + 1).toDouble()
        val sx = (x0 + x1 + 1) / 2.0 - side / 2.0
        val sy = (y0 + y1 + 1) / 2.0 - side / 2.0
        val cell = side / GRID
        for (j in 0 until GRID) for (i in 0 until GRID) {
            var hits = 0
            for (b in 0 until SUB) for (a in 0 until SUB) {
                val px = (sx + (i + (a + 0.5) / SUB) * cell).toInt()
                val py = (sy + (j + (b + 0.5) / SUB) * cell).toInt()
                if (px in 0 until w && py in 0 until h && alpha[py * w + px] >= 128) hits++
            }
            out[j * GRID + i] = hits * 2 >= SUB * SUB
        }
        return out
    }

    /** Alpha channel of ARGB pixels. */
    fun alphaOf(argb: IntArray): IntArray = IntArray(argb.size) { (argb[it] ushr 24) and 0xFF }

    fun iou(a: BooleanArray, b: BooleanArray): Double {
        var inter = 0; var union = 0
        for (i in a.indices) {
            if (a[i] && b[i]) inter++
            if (a[i] || b[i]) union++
        }
        return if (union == 0) 0.0 else inter.toDouble() / union
    }

    /** Best reference if it is clearly the best; null when the arrow is unknown. */
    fun classify(mask: BooleanArray): Match? {
        val scored = REFERENCES.map { Match(it.dir, iou(mask, it.mask), it.source) }.sortedByDescending { it.score }
        val best = scored.firstOrNull() ?: return null
        if (best.score < MIN_SCORE) return null
        val rival = scored.drop(1).firstOrNull { it.dir != best.dir && setOf(it.dir, best.dir) !in EQUIVALENT }
        if (rival != null && best.score - rival.score < MIN_MARGIN) return null
        return best
    }

    fun toHex(mask: BooleanArray): String {
        val bytes = ByteArray(mask.size / 8)
        for (i in mask.indices) if (mask[i]) bytes[i / 8] = (bytes[i / 8].toInt() or (1 shl (i % 8))).toByte()
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun fromHex(hex: String): BooleanArray {
        val mask = BooleanArray(hex.length * 4)
        for (k in 0 until hex.length / 2) {
            val byte = hex.substring(2 * k, 2 * k + 2).toInt(16)
            for (bit in 0 until 8) mask[k * 8 + bit] = (byte shr bit) and 1 == 1
        }
        return mask
    }
}
