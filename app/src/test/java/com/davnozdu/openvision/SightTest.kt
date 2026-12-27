package com.davnozdu.openvision

import com.davnozdu.openvision.sight.Read
import com.davnozdu.openvision.sight.Reading
import com.davnozdu.openvision.sight.Spot
import com.davnozdu.openvision.sight.Spots
import com.davnozdu.openvision.sight.Turn
import com.davnozdu.openvision.sight.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SightTest {
    private fun line(x: Float, y: Float, long: Float, high: Float) = Spot(x, y, 1f, 0f, long, high)
    private fun read(text: String, sure: Float = 0.99f, x: Float = 100f, y: Float = 100f, high: Float = 20f) = Read(line(x, y, text.length * high * 0.6f, high), text, sure)
    private fun map(width: Int, height: Int, ink: (Int, Int) -> Float) = FloatArray(width * height) { ink(it % width, it / width) }

    @Test fun aLineIsFoundAndGrowsToItsLetters() {
        val s = Spots.of(map(200, 100) { x, y -> if (x in 50..149 && y in 40..49) 0.9f else 0f }, 200, 100).single()
        assertEquals(99.5f, s.x, 0.6f); assertEquals(44.5f, s.y, 0.6f)
        // 100 by 10: 1.4 times the area by the way around is 6.4 on each side.
        assertEquals(112.7f, s.long, 0.5f); assertEquals(22.7f, s.high, 0.5f)
    }

    @Test fun aSlantingLineRunsAlongItsSlant() {
        val s = Spots.of(map(300, 200) { x, y -> if (x in 50..250 && abs(y - (60 + 0.2f * (x - 50))) < 6) 0.8f else 0f }, 300, 200).single()
        assertEquals(0.2f, s.dy / s.dx, 0.03f)
        assertTrue(s.dx > 0 && s.long > 6 * s.high)
    }

    @Test fun faintAndTinySpecksAreNoLines() {
        assertTrue(Spots.of(map(100, 50) { x, y -> if (x in 10..60 && y in 10..20) 0.3f else 0f }, 100, 50).isEmpty())
        assertTrue(Spots.of(map(100, 50) { x, y -> if (x in 10..11 && y in 10..11) 0.9f else 0f }, 100, 50).isEmpty())
        assertTrue(Spots.of(FloatArray(5000), 100, 50).isEmpty())
    }

    @Test fun theShapeOfTheLinesTellsWhetherTheyLieOnTheirSide() {
        assertEquals(false, Spots.sideways(listOf(line(50f, 50f, 200f, 20f))))
        assertEquals(true, Spots.sideways(listOf(line(50f, 50f, 20f, 200f), line(90f, 50f, 20f, 100f))))
        assertNull(Spots.sideways(listOf(line(50f, 50f, 30f, 25f))))
        assertNull(Spots.sideways(emptyList()))
    }

    @Test fun theCloserLookGoesWhereTheTextIs() {
        assertEquals(Zone(740, 830, 1260, 1170), Spots.zone(listOf(line(1000f, 1000f, 200f, 20f)), 4000, 3000)?.copy(top = 830, bottom = 1170))
        assertNull(Spots.zone(emptyList(), 4000, 3000))
        val edge = Spots.zone(listOf(line(10f, 10f, 100f, 20f)), 400, 300)!!
        assertTrue(edge.left == 0 && edge.top == 0)
    }

    @Test fun theCameraComesCloserOnlyAsFarAsItHelpsAndFits() {
        // Small and in the middle: until the letters are large enough.
        assertEquals(3.3f, Spots.closer(listOf(line(500f, 500f, 100f, 5f)), 1000, 1000, 4000, 20f), 0.01f)
        // At the edge it would go out of the picture.
        assertEquals(1f, Spots.closer(listOf(line(900f, 500f, 100f, 5f)), 1000, 1000, 4000, 20f), 0f)
        // A screen in the middle, and some keys at the edges, which may go.
        val screen = List(10) { line(450f, 350f + 12 * it, 300f, 8f) }
        assertEquals(2f, Spots.closer(screen + line(30f, 700f, 30f, 10f) + line(960f, 700f, 40f, 10f), 1000, 1000, 4000, 20f), 0.01f)
        // Two halves of a menu: both are needed.
        assertEquals(1f, Spots.closer(List(5) { line(200f, 100f + 200 * it, 300f, 8f) } + List(5) { line(800f, 100f + 200 * it, 300f, 8f) }, 1000, 1000, 4000, 20f), 0f)
        // Large already.
        assertEquals(1f, Spots.closer(listOf(line(500f, 500f, 300f, 40f)), 1000, 1000, 4000, 20f), 0f)
        assertEquals(1f, Spots.closer(emptyList(), 1000, 1000, 4000, 20f), 0f)
        assertEquals(2f, Spots.closer(listOf(line(500f, 500f, 100f, 5f)), 1000, 1000, 4000, 2f), 0.01f)
    }

    @Test fun repeatedStepsAreOneLetterAndAGapPartsTwo() {
        val abc = listOf("А", "Б")
        assertEquals("АББ А" to 0.5f, Reading.letters(intArrayOf(0, 1, 1, 2, 0, 2, 3, 1), FloatArray(8) { 0.5f }, abc))
        assertEquals("" to 0f, Reading.letters(intArrayOf(0, 0), FloatArray(2), abc))
    }

    @Test fun aPriceStaysWithItsDish() {
        val r = Reading(listOf(read("350", x = 600f, y = 103f), read("Чай", y = 140f), read("Борщ", y = 100f), read("120", x = 600f, y = 142f)), true, null)
        assertEquals("Борщ   350\nЧай   120", r.text())
        assertTrue(r.clear && r.russian)
    }

    @Test fun whatIsDoubtfulIsMarkedAndGarbageLeftOut() {
        val r = Reading(listOf(read("Аптека"), read("Арпем", 0.9f, y = 200f), read("OO", 0.3f, y = 300f), read("•", 0.99f, y = 400f)), true, null)
        assertEquals("Аптека\nАрпем (?)", r.text())
        assertFalse(r.clear)
        assertFalse(Reading(listOf(read("Аптека")), false, null).clear)
        assertFalse(Reading(emptyList(), true, null).clear)
        // Of a long line only two letters were read.
        assertFalse(Reading.certain(Read(line(0f, 0f, 400f, 20f), "ок", 0.99f)))
    }

    @Test fun onlyRussianIsReadAloudByHerself() {
        assertFalse(Reading(listOf(read("Vrátit zboží")), true, null).russian)
        assertFalse(Reading(listOf(read("Їжа та напої")), true, null).russian)
        assertFalse(Reading(listOf(read("12 345")), true, null).russian)
        assertTrue(Reading(listOf(read("Ещё 5 %")), true, null).russian)
    }

    @Test fun manyLinesTooSmallToRead() {
        assertTrue(Reading(List(6) { read("абвг", 0.7f, y = it * 30f, high = 15f) }, true, null).small)
        assertFalse(Reading(List(6) { read("абвг", 0.7f, y = it * 90f, high = 60f) }, true, null).small)
        assertFalse(Reading(List(6) { read("абвг", 0.99f, y = it * 30f, high = 15f) }, true, null).small)
    }

    private fun heic(orientation: Int, turned: Boolean = false): ByteArray {
        fun box(name: String, body: ByteArray) = byteArrayOf(0, 0, 0, (8 + body.size).toByte()) + name.toByteArray() + body
        val exif = "Exif\u0000\u0000".toByteArray() + "II*\u0000".toByteArray() + byteArrayOf(8, 0, 0, 0, 1, 0, 0x12, 1, 3, 0, 1, 0, 0, 0, orientation.toByte(), 0, 0, 0)
        return box("ftyp", "heicmif1".toByteArray()) + box("mdat", exif) + box("meta", if (turned) box("irot", byteArrayOf(1)) else ByteArray(4))
    }

    @Test fun theTurnOfTheGlassesIsReadFromTheFile() {
        assertEquals(90, Turn.of(heic(6))); assertEquals(270, Turn.of(heic(8))); assertEquals(180, Turn.of(heic(3))); assertEquals(0, Turn.of(heic(1)))
        // Android turns this one itself.
        assertEquals(0, Turn.of(heic(6, turned = true)))
        assertEquals(0, Turn.of(byteArrayOf(-1, -40, 0, 0)))
        assertEquals(0, Turn.of(heic(6).copyOf(30)))
    }
}
