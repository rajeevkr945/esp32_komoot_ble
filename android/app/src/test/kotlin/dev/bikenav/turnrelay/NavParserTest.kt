package dev.bikenav.turnrelay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavParserTest {

    @Test fun distances() {
        assertEquals(0L, NavParser.parseDistance("0 m"))
        assertEquals(150L, NavParser.parseDistance("150 m"))
        assertEquals(150L, NavParser.parseDistance("150 m"))
        assertEquals(150L, NavParser.parseDistance("150 m"))
        assertEquals(1200L, NavParser.parseDistance("1.2 km"))
        assertEquals(1200L, NavParser.parseDistance("1,2 km"))
        assertEquals(483L, NavParser.parseDistance("0.3 mi"))
        assertEquals(152L, NavParser.parseDistance("500 ft"))
        assertEquals(305L, NavParser.parseDistance("1,000 ft"))
        assertEquals(0L, NavParser.parseDistance("0 yd - High St"))
        assertNull(NavParser.parseDistance("Head west"))
        assertNull(NavParser.parseDistance("2 hr 8 min"))
    }

    private fun dir(s: String, leftHand: Boolean = true) = NavParser.classify(s, leftHand)

    @Test fun directions() {
        assertEquals(Dir.START, dir("Head west"))
        assertEquals(Dir.START, dir("Head west on NH 66 toward Kakkanad"))
        assertEquals(Dir.LEFT, dir("Turn left onto MG Road"))
        assertEquals(Dir.RIGHT, dir("Turn right"))
        assertEquals(Dir.RIGHT, dir("Turn right to stay on MG Road"))
        assertEquals(Dir.SLIGHT_LEFT, dir("Slight left onto Church Road"))
        assertEquals(Dir.SLIGHT_RIGHT, dir("Turn slightly right"))
        assertEquals(Dir.SHARP_LEFT, dir("Sharp left"))
        assertEquals(Dir.SHARP_RIGHT, dir("Turn sharp right onto Market Road"))
        assertEquals(Dir.FORK_LEFT, dir("Keep left at the fork"))
        assertEquals(Dir.FORK_RIGHT, dir("Keep right at the fork, follow signs for Aluva"))
        assertEquals(Dir.SLIGHT_RIGHT, dir("Keep right to continue on NH 66"))
        assertEquals(Dir.U_TURN, dir("Make a U-turn"))
        assertEquals(Dir.STRAIGHT, dir("Continue straight"))
        assertEquals(Dir.STRAIGHT, dir("Continue onto Seaport-Airport Road"))
        assertEquals(Dir.STRAIGHT, dir("Merge onto NH 544"))
        assertEquals(Dir.FINISH, dir("Destination will be on the right"))
        assertEquals(Dir.FINISH, dir("Arrive at Lulu Mall"))
        assertEquals(Dir.OUT_OF_ROUTE, dir("Rerouting…"))
        assertEquals(Dir.SLIGHT_LEFT, dir("Take the exit toward Aluva", leftHand = true))
        assertEquals(Dir.SLIGHT_RIGHT, dir("Take the exit toward Aluva", leftHand = false))
        assertEquals(Dir.SLIGHT_LEFT, dir("Take exit 12 on the left", leftHand = false))
        assertEquals(Dir.UNKNOWN, dir("Biegen Sie links ab"))
    }

    @Test fun roundabouts() {
        assertEquals(Dir.ROUNDABOUT_CW_2_OF_3, dir("At the roundabout, take the 2nd exit onto MG Road", leftHand = true))
        assertEquals(Dir.ROUNDABOUT_CCW_2_OF_3, dir("At the roundabout, take the 2nd exit onto MG Road", leftHand = false))
        assertEquals(Dir.ROUNDABOUT_CW_1_OF_3, dir("At the roundabout, take the first exit"))
        assertEquals(Dir.ROUNDABOUT_CW_3_OF_3, dir("At the roundabout, take the 3rd exit"))
        assertEquals(Dir.ROUNDABOUT, dir("At the roundabout, take the 5th exit"))
        assertEquals(Dir.ROUNDABOUT, dir("At the roundabout, continue straight"))
        assertEquals(Dir.ROUNDABOUT_EXIT_CW, dir("Exit the roundabout onto NH 66", leftHand = true))
        assertEquals(Dir.ROUNDABOUT_EXIT_CCW, dir("Exit the roundabout onto NH 66", leftHand = false))
        assertEquals(5, NavParser.roundaboutExit("At the roundabout, take the 5th exit"))
        assertNull(NavParser.roundaboutExit("Turn left"))
    }

    @Test fun streets() {
        fun st(s: String) = NavParser.street(s, NavParser.classify(s, true))
        assertEquals("MG Road", st("Turn left onto MG Road"))
        assertEquals("NH 66", st("Head west on NH 66 toward Kakkanad"))
        assertEquals("NH 66", st("Keep right to continue on NH 66"))
        assertEquals("Seaport-Airport Rd", st("At the roundabout, take the 2nd exit onto Seaport-Airport Rd"))
        assertEquals("Aluva", st("Take the exit toward Aluva"))
        assertEquals("Head west", st("Head west"))
        assertEquals("Make a U-turn", st("Make a U-turn"))
        assertEquals("Destination will be on the right", st("Destination will be on the right"))
    }

    @Test fun wholeNotification() {
        // Maps 26.49 on Android 16, captured with adb on 2026-12-15
        val start = NavParser.parse("0 m", "Head west", leftHandTraffic = true)
        assertEquals(0L, start.distanceM)
        assertEquals(Dir.START, start.direction)
        assertEquals("Head west", start.street)

        val turn = NavParser.parse("150 m", "Turn right onto MG Road", leftHandTraffic = true)
        assertEquals(150L, turn.distanceM)
        assertEquals(Dir.RIGHT, turn.direction)
        assertEquals("MG Road", turn.street)

        // Fields swapped
        val swapped = NavParser.parse("Turn left onto MG Road", "1.2 km", leftHandTraffic = true)
        assertEquals(1200L, swapped.distanceM)
        assertEquals(Dir.LEFT, swapped.direction)

        // Older Maps layout: "distance - street" in the title, destination in the text
        val old = NavParser.parse("0 yd - High St", "Campton - 11:48 ETA", leftHandTraffic = false)
        assertEquals(0L, old.distanceM)
        assertEquals("High St", old.street)

        val farExit = NavParser.parse("200 m", "At the roundabout, take the 4th exit onto Ring Road", leftHandTraffic = true)
        assertEquals(Dir.ROUNDABOUT, farExit.direction)
        assertEquals("Exit 4: Ring Road", farExit.street)
    }

    @Test fun packetLayout() {
        // id | dir | distance LE | street: what the firmware and tools/komoot_phone_sim.py use
        val p = Komoot.packet(0x01020304, Dir.RIGHT, 1960, "Rue")
        assertArrayEquals(
            byteArrayOf(4, 3, 2, 1, 8, 0xA8.toByte(), 0x07, 0, 0, 'R'.code.toByte(), 'u'.code.toByte(), 'e'.code.toByte()),
            p,
        )
        assertArrayEquals(byteArrayOf(7, 0, 0, 0), Komoot.idBytes(7))
    }

    @Test fun longStreetIsCutAtCharacterBoundary() {
        val street = "Ä".repeat(100) // 2 bytes each in UTF-8
        val p = Komoot.packet(1, Dir.LEFT, 10, street)
        assertEquals(9 + 120, p.size)
        val cut = Komoot.utf8Prefix("aÄ", 2) // must not split the Ä
        assertArrayEquals(byteArrayOf('a'.code.toByte()), cut)
    }

    // ---- Arrow shapes: real Maps 26.49 icons in src/test/resources/arrows ----

    private fun loadAlpha(name: String, size: Int? = null): Triple<IntArray, Int, Int> {
        var img = javax.imageio.ImageIO.read(javaClass.getResource("/arrows/$name")!!)
        if (size != null) {
            val scaled = java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val g = scaled.createGraphics()
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(img, 0, 0, size, size, null)
            g.dispose()
            img = scaled
        }
        val argb = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        return Triple(ArrowShapes.alphaOf(argb), img.width, img.height)
    }

    private fun shape(name: String, size: Int? = null): BooleanArray {
        val (a, w, h) = loadAlpha(name, size)
        return ArrowShapes.normalizedMask(a, w, h)
    }

    @Test fun realMapsArrowsAreRecognised() {
        val expected = mapOf(
            "156dec28b527.png" to Dir.FINISH, "206076e529f6.png" to Dir.START, "265349d17c9d.png" to Dir.RIGHT,
            "5411e65b0b8c.png" to Dir.STRAIGHT, "c675b76102a4.png" to Dir.U_TURN, "e7d9b47a97f2.png" to Dir.LEFT,
        )
        for ((file, dir) in expected) {
            val m = ArrowShapes.classify(shape(file))
            assertEquals(file, dir, m?.dir)
            assert(m!!.score > 0.97) { "$file scored ${m.score}: Kotlin and tools/arrow_masks.py disagree" }
        }
    }

    @Test fun navigationChevronIsNotAManeuver() {
        assertNull(ArrowShapes.classify(shape("4368b00c9ff7.png")))
    }

    @Test fun arrowsAtOtherSizesStillMatch() {
        for (size in listOf(56, 84, 150)) {
            assertEquals(Dir.RIGHT, ArrowShapes.classify(shape("265349d17c9d.png", size))?.dir)
            assertEquals(Dir.LEFT, ArrowShapes.classify(shape("e7d9b47a97f2.png", size))?.dir)
            assertEquals(Dir.U_TURN, ArrowShapes.classify(shape("c675b76102a4.png", size))?.dir)
            val start = ArrowShapes.classify(shape("206076e529f6.png", size))?.dir
            assert(start == Dir.START || start == Dir.STRAIGHT) { "start arrow at $size px gave $start" }
        }
    }

    @Test fun mirroredLeftIsRight() {
        val left = shape("e7d9b47a97f2.png")
        val n = ArrowShapes.GRID
        val mirrored = BooleanArray(left.size) { left[(it / n) * n + (n - 1 - it % n)] }
        assertEquals(Dir.RIGHT, ArrowShapes.classify(mirrored)?.dir)
    }

    @Test fun arrowHashIsStableAndShapeSpecific() {
        val right = shape("265349d17c9d.png")
        assertEquals(ArrowMemory.hashMask(right), ArrowMemory.hashMask(shape("265349d17c9d.png")))
        assertNotEquals(ArrowMemory.hashMask(right), ArrowMemory.hashMask(shape("e7d9b47a97f2.png")))
    }

    @Test fun onlyExplicitTextsTeachArrows() {
        assert(ArrowMemory.isExplicit(Dir.LEFT))
        assert(ArrowMemory.isExplicit(Dir.ROUNDABOUT_CW_2_OF_3))
        assert(!ArrowMemory.isExplicit(Dir.STRAIGHT)) // "Stay on NH 544" came with a left arrow
        assert(!ArrowMemory.isExplicit(Dir.START))
        assert(!ArrowMemory.isExplicit(Dir.UNKNOWN))
        assert(!ArrowMemory.isExplicit(Dir.OUT_OF_ROUTE))
    }

    @Test fun textsFromARealTrip() {
        // Maps 26.49, two-wheeler mode, 2026-12-15: the text often has no maneuver at all
        val junction = NavParser.parse("", "Pump Jct onto Aluva - Munnar Rd", leftHandTraffic = true)
        assertEquals(Dir.UNKNOWN, junction.direction)
        assertEquals("Aluva - Munnar Rd", junction.street)
        assertNull(junction.distanceM)
        assertEquals("Inkel Business Pk Rd", NavParser.parse("", "towards Inkel Business Pk Rd", true).street)
        assertEquals("W Morakkala Rd", NavParser.parse("", "W Morakkala Rd", true).street)
        assertEquals(Dir.START, NavParser.classify("Starting navigation", true))
        assertEquals(Dir.OUT_OF_ROUTE, NavParser.classify("Rerouting...", true))
    }
}
