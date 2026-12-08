package ir.musictag.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AccentColorTest {
    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
    private fun dist(a: Int, b: Int): Int {
        var d = 0
        for (sh in listOf(16, 8, 0)) d += abs(((a shr sh) and 0xFF) - ((b shr sh) and 0xFF))
        return d
    }

    @Test fun invalidSavedValueFallsBackToViolet() {
        for (bad in listOf(null, "", "purple", "custom:", "custom:#12", "custom:#GGHHII", "custom:#1234567", "BLUE ", "wallpaper-x")) {
            val n = AccentColor.normalize(bad)
            if (bad == "BLUE ") continue
            assertEquals("value=$bad", AccentColor.VIOLET, n)
        }
        assertEquals("blue", AccentColor.normalize("blue"))
        assertTrue(AccentColor.isValid("custom:#2f6fed")); assertEquals(0xFF2F6FED.toInt(), AccentColor.seedOf(null, AccentColor.normalize("custom:#2f6fed")))
        assertEquals(if (AccentColor.isWallpaperSupported()) AccentColor.WALLPAPER else AccentColor.VIOLET, AccentColor.normalize("wallpaper"))
    }

    @Test fun hexParsingIsManualAndSafe() {
        assertEquals(0xFF2F6FED.toInt(), AccentColor.parseHex("#2F6FED"))
        assertEquals(0xFF2F6FED.toInt(), AccentColor.parseHex("2f6fed"))
        assertEquals(0xFFAABBCC.toInt(), AccentColor.parseHex("#abc"))
        for (bad in listOf(null, "", "#", "#12", "#12345", "#1234567", "xyzxyz", "(a+)+", "[a-")) assertNull(bad, AccentColor.parseHex(bad))
    }

    @Test fun blueDeepTonesApproximateV2ConnectReference() {
        val blue = AccentColor.PRESETS.first { it.id == "blue" }.seed
        val t = AccentColor.deepTones(blue)
        println("blue deep: top=${hex(t.gradTop)} mid=${hex(t.gradMid)} bottom=${hex(t.gradBottom)} text=${hex(t.accentText)} chip=${hex(t.chipFill)} hl=${hex(t.highlight)}")
        assertTrue("top ${hex(t.gradTop)}", dist(t.gradTop, 0x3A6399) < 60)
        assertTrue("mid ${hex(t.gradMid)}", dist(t.gradMid, 0x1B3149) < 60)
        assertTrue("bottom ${hex(t.gradBottom)}", dist(t.gradBottom, 0x192B43) < 60)
        assertTrue("text ${hex(t.accentText)}", dist(t.accentText, 0x6AA3EA) < 70)
        assertTrue("chip ${hex(t.chipFill)}", dist(t.chipFill, 0x1C314C) < 60)
    }

    @Test fun everyPresetIsDeepAndReadableInDark() {
        for (p in AccentColor.PRESETS) {
            val t = AccentColor.deepTones(p.seed)
            val r = AccentColor.roles(p.seed, dark = true)
            assertTrue(t.deep)
            val whiteOnTop = AccentColor.contrast(0xFFFFFFFF.toInt(), t.gradTop)
            val textOnBlack = AccentColor.contrast(r.primary, 0xFF000000.toInt())
            println("${p.id}: top=${hex(t.gradTop)} white/top=%.2f primary=${hex(r.primary)} primary/black=%.2f".format(whiteOnTop, textOnBlack))
            assertTrue("${p.id} white on button top $whiteOnTop", whiteOnTop >= 3.0)
            assertTrue("${p.id} accent text on black $textOnBlack", textOnBlack >= 7.0)
            val rl = AccentColor.roles(p.seed, dark = false)
            assertTrue("${p.id} light primary vs white", AccentColor.contrast(rl.primary, 0xFFFFFFFF.toInt()) >= 4.5)
        }
    }

    @Test fun tonesForVioletLightKeepsLightLook() {
        assertFalse(AccentColor.tonesFor(null, dark = false, saved = "violet").deep)
        assertTrue(AccentColor.tonesFor(null, dark = true, saved = "violet").deep)
        assertTrue(AccentColor.tonesFor(null, dark = true, saved = "garbage").deep)
        assertNotNull(AccentColor.tonesFor(null, dark = false, saved = "custom:#FF0000"))
    }
}
