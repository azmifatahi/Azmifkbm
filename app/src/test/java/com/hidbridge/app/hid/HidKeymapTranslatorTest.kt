package com.hidbridge.app.hid

import com.hidbridge.app.hid.HidKeymapTranslator.KeyStroke
import com.hidbridge.app.hid.HidKeymapTranslator.TargetLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the bilingual (US QWERTY + Arabic 101) character → HID usage
 * translation, including the lam-alef ligature and Arabic-Indic digits.
 */
class HidKeymapTranslatorTest {

    private val t = HidKeymapTranslator

    // ----- English layout -------------------------------------------------

    @Test
    fun englishLowercaseMapsToBaseKey() {
        val r = t.translate("a", TargetLayout.ENGLISH)
        assertEquals(listOf(KeyStroke(0x04, false)), r.strokes)
        assertTrue(r.unmapped.isEmpty())
    }

    @Test
    fun englishUppercaseAddsShift() {
        val r = t.translate("A", TargetLayout.ENGLISH)
        assertEquals(listOf(KeyStroke(0x04, true)), r.strokes)
    }

    @Test
    fun englishDigitRow() {
        // '1' is usage 0x1E … '9' is 0x26, '0' is 0x27 (US layout).
        assertEquals(listOf(KeyStroke(0x1E, false)), t.translate("1", TargetLayout.ENGLISH).strokes)
        assertEquals(listOf(KeyStroke(0x26, false)), t.translate("9", TargetLayout.ENGLISH).strokes)
        assertEquals(listOf(KeyStroke(0x27, false)), t.translate("0", TargetLayout.ENGLISH).strokes)
    }

    @Test
    fun englishShiftedDigitSymbols() {
        // '@' lives on the '2' key (usage 0x1F) with Shift held.
        assertEquals(listOf(KeyStroke(0x1F, true)), t.translate("@", TargetLayout.ENGLISH).strokes)
        // '!' lives on the '1' key with Shift.
        assertEquals(listOf(KeyStroke(0x1E, true)), t.translate("!", TargetLayout.ENGLISH).strokes)
        // ')' lives on the '0' key (usage 0x27) with Shift.
        assertEquals(listOf(KeyStroke(0x27, true)), t.translate(")", TargetLayout.ENGLISH).strokes)
    }

    @Test
    fun whitespaceAndPunctuation() {
        assertEquals(listOf(KeyStroke(0x2C, false)), t.translate(" ", TargetLayout.ENGLISH).strokes)
        assertEquals(listOf(KeyStroke(0x28, false)), t.translate("\n", TargetLayout.ENGLISH).strokes)
        assertEquals(listOf(KeyStroke(0x36, false)), t.translate(",", TargetLayout.ENGLISH).strokes)
        assertEquals(listOf(KeyStroke(0x36, true)), t.translate("<", TargetLayout.ENGLISH).strokes)
    }

    @Test
    fun englishTextTranslatesFully() {
        val r = t.translate("Hi!", TargetLayout.ENGLISH)
        assertEquals(3, r.strokes.size)
        assertTrue(r.unmapped.isEmpty())
        // H (0x0B) + shift, i (0x0C), ! (0x1E) + shift
        assertEquals(KeyStroke(0x0B, true), r.strokes[0])
        assertEquals(KeyStroke(0x0C, false), r.strokes[1])
        assertEquals(KeyStroke(0x1E, true), r.strokes[2])
    }

    // ----- Arabic layout --------------------------------------------------

    @Test
    fun arabicLettersMapToArabicPhysicalKeys() {
        // ض is the Q key (0x14), ب is the F key (0x09), ء is the X key (0x1B).
        assertEquals(listOf(KeyStroke(0x14, false)), t.translate("ض", TargetLayout.ARABIC).strokes)
        assertEquals(listOf(KeyStroke(0x09, false)), t.translate("ب", TargetLayout.ARABIC).strokes)
        assertEquals(listOf(KeyStroke(0x1B, false)), t.translate("ء", TargetLayout.ARABIC).strokes)
        // ش is the A key (0x04).
        assertEquals(listOf(KeyStroke(0x04, false)), t.translate("ش", TargetLayout.ARABIC).strokes)
    }

    @Test
    fun arabicShiftLayer() {
        // fatha is ض + Shift → Q + Shift (0x14).
        assertEquals(listOf(KeyStroke(0x14, true)), t.translate("َ", TargetLayout.ARABIC).strokes)
        // kasra is ش + Shift → A + Shift (0x04).
        assertEquals(listOf(KeyStroke(0x04, true)), t.translate("ِ", TargetLayout.ARABIC).strokes)
    }

    @Test
    fun lamAlefLigatureIsSingleKeyInArabicMode() {
        val r = t.translate("لا", TargetLayout.ARABIC)
        assertEquals(1, r.strokes.size)
        assertEquals(KeyStroke(0x05, false), r.strokes[0]) // lam-alef occupies B
        assertTrue(r.unmapped.isEmpty())
    }

    @Test
    fun lamAlefExpandsToTwoKeysInEnglishMode() {
        val r = t.translate("لا", TargetLayout.ENGLISH)
        assertEquals(2, r.strokes.size) // lam + alef separately
    }

    @Test
    fun arabicAndWesternDigitsSharePhysicalKeys() {
        val western = t.translate("5", TargetLayout.ARABIC).strokes
        val arabicIndic = t.translate("٥", TargetLayout.ARABIC).strokes
        assertEquals(listOf(KeyStroke(0x22, false)), western) // '5' key = usage 34
        assertEquals(western, arabicIndic)
        // '٠' sits on the '0' key (0x27) just like Western '0'.
        assertEquals(
            t.translate("0", TargetLayout.ARABIC).strokes,
            t.translate("٠", TargetLayout.ARABIC).strokes
        )
    }

    @Test
    fun arabicModeKeepsAsciiPunctuation() {
        val r = t.translate("؟،!", TargetLayout.ARABIC)
        assertEquals(3, r.strokes.size)
        assertTrue(r.unmapped.isEmpty())
    }

    // ----- Fallbacks ------------------------------------------------------

    @Test
    fun latinFallsBackToEnglishUnderArabicLayout() {
        val r = t.translate("z", TargetLayout.ARABIC)
        assertEquals(listOf(KeyStroke(0x1D, false)), r.strokes) // Z key
    }

    @Test
    fun unmappedCharactersAreCollectedNotCrashing() {
        val r = t.translate("€", TargetLayout.ENGLISH)
        assertTrue(r.strokes.isEmpty())
        assertEquals(listOf('€'), r.unmapped)
    }

    @Test
    fun batchTranslationPreservesOrder() {
        val r = t.translate("abc", TargetLayout.ENGLISH)
        assertEquals(
            listOf(
                KeyStroke(0x04, false),
                KeyStroke(0x05, false),
                KeyStroke(0x06, false)
            ),
            r.strokes
        )
    }
}
