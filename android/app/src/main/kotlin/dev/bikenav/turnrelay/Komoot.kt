package dev.bikenav.turnrelay

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * The Komoot "BLE Connect" protocol, as the T-Display firmware reads it
 * (src/NavFormat.h, src/Connection.cpp in this repo).
 */
object Komoot {
    val SERVICE_UUID: UUID = UUID.fromString("71C1E128-D92F-4FA8-A2B2-0F171DB3436C")
    val NAV_CHAR_UUID: UUID = UUID.fromString("503DD605-9BCB-4F6E-B235-270A57483026")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** The firmware wraps and cuts long streets anyway; this keeps every read short. */
    const val MAX_STREET_BYTES = 120

    /** Read value: id (UInt32 LE) | direction (UInt8) | distance in m (UInt32 LE) | street (UTF-8). */
    fun packet(id: Long, direction: Int, distanceM: Long, street: String): ByteArray {
        val streetBytes = utf8Prefix(street, MAX_STREET_BYTES)
        return ByteBuffer.allocate(9 + streetBytes.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(id.toInt())
            .put(direction.toByte())
            .putInt(distanceM.coerceIn(0L, 0xFFFF_FFFFL).toInt())
            .put(streetBytes)
            .array()
    }

    /** Notification value: only the id. The firmware reads the full value when the id changes. */
    fun idBytes(id: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(id.toInt()).array()

    /** UTF-8 bytes of [s], cut at a character boundary so no character is split. */
    fun utf8Prefix(s: String, maxBytes: Int): ByteArray {
        val all = s.toByteArray(Charsets.UTF_8)
        if (all.size <= maxBytes) return all
        var end = maxBytes
        while (end > 0 && (all[end].toInt() and 0xC0) == 0x80) end-- // don't cut inside a character
        return all.copyOf(end)
    }
}

/** Direction byte = index into nav_symbols[] in src/symbols.cpp. */
object Dir {
    const val UNKNOWN = 0          // no arrow: the firmware draws "?" and the code
    const val STRAIGHT = 1
    const val START = 2
    const val FINISH = 3
    const val SLIGHT_LEFT = 4      // ic_nav_arrow_keep_left
    const val LEFT = 5
    const val SHARP_LEFT = 6
    const val SHARP_RIGHT = 7
    const val RIGHT = 8
    const val SLIGHT_RIGHT = 9     // ic_nav_arrow_keep_right
    const val FORK_RIGHT = 10
    const val FORK_LEFT = 11
    const val U_TURN = 12
    const val ROUNDABOUT_EXIT_CW = 15
    const val ROUNDABOUT_EXIT_CCW = 16
    // 17..22 counter-clockwise, 23..28 clockwise: exit 1 of 1, 1 of 2, 1 of 3, 2 of 2, 2 of 3, 3 of 3
    const val ROUNDABOUT_CCW_1_OF_3 = 19
    const val ROUNDABOUT_CCW_2_OF_3 = 21
    const val ROUNDABOUT_CCW_3_OF_3 = 22
    const val ROUNDABOUT_CW_1_OF_3 = 25
    const val ROUNDABOUT_CW_2_OF_3 = 27
    const val ROUNDABOUT_CW_3_OF_3 = 28
    const val ROUNDABOUT = 29      // fallback symbol, no exit shown
    const val OUT_OF_ROUTE = 30

    fun name(code: Int): String = when (code) {
        UNKNOWN -> "unknown"
        STRAIGHT -> "straight"
        START -> "start"
        FINISH -> "finish"
        SLIGHT_LEFT -> "slight left"
        LEFT -> "left"
        SHARP_LEFT -> "sharp left"
        SHARP_RIGHT -> "sharp right"
        RIGHT -> "right"
        SLIGHT_RIGHT -> "slight right"
        FORK_RIGHT -> "fork right"
        FORK_LEFT -> "fork left"
        U_TURN -> "u-turn"
        ROUNDABOUT_EXIT_CW -> "leave roundabout (cw)"
        ROUNDABOUT_EXIT_CCW -> "leave roundabout (ccw)"
        in 17..22 -> "roundabout ccw " + listOf("1/1", "1/2", "1/3", "2/2", "2/3", "3/3")[code - 17]
        in 23..28 -> "roundabout cw " + listOf("1/1", "1/2", "1/3", "2/2", "2/3", "3/3")[code - 23]
        ROUNDABOUT -> "roundabout"
        OUT_OF_ROUTE -> "out of route"
        else -> "code $code"
    }
}
