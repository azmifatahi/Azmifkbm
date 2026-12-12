package com.hidbridge.app.hid

/**
 * Translates Unicode text (Arabic + English + digits + symbols) into
 * standard HID keyboard usage codes plus the required modifier bits.
 *
 * ### Why physical key positions?
 * HID keyboards send **physical key positions**, never characters. The host
 * OS interprets those positions through its active layout. Therefore:
 *
 *  - English text  → positions on the US QWERTY layout.
 *  - Arabic text   → positions on the **Arabic 101** layout (the layout used
 *    by Windows / macOS / Linux / Android), so the host must currently have
 *    the Arabic layout active (use the in-app "send layout switch" button
 *    — Alt+Shift / Win+Space — before typing Arabic).
 *
 * The mapping tables below were verified against the standard Arabic 101
 * layout: Q→ض, W→ص, A→ش, H→ا, B→لا, `/`→ظ … plus the full Shift layer
 * (tashkeel َ ً ُ ِ ْ ّ, punctuation ، ؛ ؟, hamza forms أ إ آ …).
 */
object HidKeymapTranslator {

    /** One translated physical keystroke. */
    data class KeyStroke(val usage: Int, val shift: Boolean)

    /** Result of translating a full text. */
    data class Translation(
        val strokes: List<KeyStroke>,
        /** Characters that could not be represented — dropped with a log. */
        val unmapped: List<Char>
    )

    // ---------------------------------------------------------------------------------
    // HID usages — keyboard page (0x07)
    // ---------------------------------------------------------------------------------
    private const val USAGE_A = 0x04
    private const val USAGE_1 = 0x1E
    private const val USAGE_ENTER = 0x28
    private const val USAGE_ESC = 0x29
    private const val USAGE_BACKSPACE = 0x2A
    private const val USAGE_TAB = 0x2B
    private const val USAGE_SPACE = 0x2C
    private const val USAGE_MINUS = 0x2D
    private const val USAGE_EQUAL = 0x2E
    private const val USAGE_LBRACKET = 0x2F
    private const val USAGE_RBRACKET = 0x30
    private const val USAGE_BACKSLASH = 0x31
    private const val USAGE_SEMICOLON = 0x33
    private const val USAGE_APOSTROPHE = 0x34
    private const val USAGE_GRAVE = 0x35
    private const val USAGE_COMMA = 0x36
    private const val USAGE_PERIOD = 0x37
    private const val USAGE_SLASH = 0x38
    private const val USAGE_CAPS = 0x39
    private const val USAGE_RIGHT = 0x4F
    private const val USAGE_LEFT = 0x50
    private const val USAGE_DOWN = 0x51
    private const val USAGE_UP = 0x52
    private const val USAGE_HOME = 0x4A
    private const val USAGE_PAGE_UP = 0x4B
    private const val USAGE_DELETE = 0x4C
    private const val USAGE_END = 0x4D
    private const val USAGE_PAGE_DOWN = 0x4E

    // ---------------------------------------------------------------------------------
    // US QWERTY (English) — char → (usage, needsShift)
    // ---------------------------------------------------------------------------------
    private val englishMap: Map<Char, KeyStroke> = buildMap {
        put('a', KeyStroke(0x04, false)); put('b', KeyStroke(0x05, false))
        put('c', KeyStroke(0x06, false)); put('d', KeyStroke(0x07, false))
        put('e', KeyStroke(0x08, false)); put('f', KeyStroke(0x09, false))
        put('g', KeyStroke(0x0A, false)); put('h', KeyStroke(0x0B, false))
        put('i', KeyStroke(0x0C, false)); put('j', KeyStroke(0x0D, false))
        put('k', KeyStroke(0x0E, false)); put('l', KeyStroke(0x0F, false))
        put('m', KeyStroke(0x10, false)); put('n', KeyStroke(0x11, false))
        put('o', KeyStroke(0x12, false)); put('p', KeyStroke(0x13, false))
        put('q', KeyStroke(0x14, false)); put('r', KeyStroke(0x15, false))
        put('s', KeyStroke(0x16, false)); put('t', KeyStroke(0x17, false))
        put('u', KeyStroke(0x18, false)); put('v', KeyStroke(0x19, false))
        put('w', KeyStroke(0x1A, false)); put('x', KeyStroke(0x1B, false))
        put('y', KeyStroke(0x1C, false)); put('z', KeyStroke(0x1D, false))

        put('A', KeyStroke(0x04, true)); put('B', KeyStroke(0x05, true))
        put('C', KeyStroke(0x06, true)); put('D', KeyStroke(0x07, true))
        put('E', KeyStroke(0x08, true)); put('F', KeyStroke(0x09, true))
        put('G', KeyStroke(0x0A, true)); put('H', KeyStroke(0x0B, true))
        put('I', KeyStroke(0x0C, true)); put('J', KeyStroke(0x0D, true))
        put('K', KeyStroke(0x0E, true)); put('L', KeyStroke(0x0F, true))
        put('M', KeyStroke(0x10, true)); put('N', KeyStroke(0x11, true))
        put('O', KeyStroke(0x12, true)); put('P', KeyStroke(0x13, true))
        put('Q', KeyStroke(0x14, true)); put('R', KeyStroke(0x15, true))
        put('S', KeyStroke(0x16, true)); put('T', KeyStroke(0x17, true))
        put('U', KeyStroke(0x18, true)); put('V', KeyStroke(0x19, true))
        put('W', KeyStroke(0x1A, true)); put('X', KeyStroke(0x1B, true))
        put('Y', KeyStroke(0x1C, true)); put('Z', KeyStroke(0x1D, true))

        // US digit row: '1'..'9' → usages 0x1E..0x26, '0' → 0x27.
        // (USAGE_1 is the '1' key — index0 of the row, not the '0' key.)
        for (d in '1'..'9') put(d, KeyStroke(USAGE_1 + (d - '1'), false))
        put('0', KeyStroke(USAGE_1 + 9, false))
        put('!', KeyStroke(USAGE_1 + 0, true)); put('@', KeyStroke(USAGE_1 + 1, true))
        put('#', KeyStroke(USAGE_1 + 2, true)); put('$', KeyStroke(USAGE_1 + 3, true))
        put('%', KeyStroke(USAGE_1 + 4, true)); put('^', KeyStroke(USAGE_1 + 5, true))
        put('&', KeyStroke(USAGE_1 + 6, true)); put('*', KeyStroke(USAGE_1 + 7, true))
        put('(', KeyStroke(USAGE_1 + 8, true)); put(')', KeyStroke(USAGE_1 + 9, true))

        put('\n', KeyStroke(USAGE_ENTER, false))
        put('\r', KeyStroke(USAGE_ENTER, false))
        put('\t', KeyStroke(USAGE_TAB, false))
        put(' ', KeyStroke(USAGE_SPACE, false))

        put('-', KeyStroke(USAGE_MINUS, false)); put('_', KeyStroke(USAGE_MINUS, true))
        put('=', KeyStroke(USAGE_EQUAL, false)); put('+', KeyStroke(USAGE_EQUAL, true))
        put('[', KeyStroke(USAGE_LBRACKET, false)); put('{', KeyStroke(USAGE_LBRACKET, true))
        put(']', KeyStroke(USAGE_RBRACKET, false)); put('}', KeyStroke(USAGE_RBRACKET, true))
        put('\\', KeyStroke(USAGE_BACKSLASH, false)); put('|', KeyStroke(USAGE_BACKSLASH, true))
        put(';', KeyStroke(USAGE_SEMICOLON, false)); put(':', KeyStroke(USAGE_SEMICOLON, true))
        put('\'', KeyStroke(USAGE_APOSTROPHE, false)); put('"', KeyStroke(USAGE_APOSTROPHE, true))
        put('`', KeyStroke(USAGE_GRAVE, false)); put('~', KeyStroke(USAGE_GRAVE, true))
        put(',', KeyStroke(USAGE_COMMA, false)); put('<', KeyStroke(USAGE_COMMA, true))
        put('.', KeyStroke(USAGE_PERIOD, false)); put('>', KeyStroke(USAGE_PERIOD, true))
        put('/', KeyStroke(USAGE_SLASH, false)); put('?', KeyStroke(USAGE_SLASH, true))
    }

    // ---------------------------------------------------------------------------------
    // Arabic 101 — char → (physical usage on a QWERTY board, needsShift)
    // Verified against the standard layout (Windows/macOS/Linux "Arabic 101"):
    //   Q→ض W→ص E→ث R→ق T→ف Y→غ U→ع I→ه O→خ P→ح [→ج ]→د
    //   A→ش S→س D→ي F→ب G→ل H→ا J→ت K→ن L→م ;→ك '→ط
    //   Z→ئ X→ء C→ؤ V→ر B→لا N→ى M→ة ,→و .→ز /→ظ `→ذ
    // ---------------------------------------------------------------------------------
    private val arabicMap: Map<Char, KeyStroke> = buildMap {
        // Letters — base layer
        put('ض', KeyStroke(0x14, false)) // Q
        put('ص', KeyStroke(0x1A, false)) // W
        put('ث', KeyStroke(0x08, false)) // E
        put('ق', KeyStroke(0x15, false)) // R
        put('ف', KeyStroke(0x17, false)) // T
        put('غ', KeyStroke(0x1C, false)) // Y
        put('ع', KeyStroke(0x18, false)) // U
        put('ه', KeyStroke(0x0C, false)) // I
        put('خ', KeyStroke(0x12, false)) // O
        put('ح', KeyStroke(0x13, false)) // P
        put('ج', KeyStroke(USAGE_LBRACKET, false)) // [
        put('د', KeyStroke(USAGE_RBRACKET, false)) // ]
        put('ش', KeyStroke(0x04, false)) // A
        put('س', KeyStroke(0x16, false)) // S
        put('ي', KeyStroke(0x07, false)) // D
        put('ب', KeyStroke(0x09, false)) // F
        put('ل', KeyStroke(0x0A, false)) // G
        put('ا', KeyStroke(0x0B, false)) // H
        put('ت', KeyStroke(0x0D, false)) // J
        put('ن', KeyStroke(0x0E, false)) // K
        put('م', KeyStroke(0x0F, false)) // L
        put('ك', KeyStroke(USAGE_SEMICOLON, false)) // ;
        put('ط', KeyStroke(USAGE_APOSTROPHE, false)) // '
        put('ئ', KeyStroke(0x1D, false)) // Z
        put('ء', KeyStroke(0x1B, false)) // X
        put('ؤ', KeyStroke(0x06, false)) // C
        put('ر', KeyStroke(0x19, false)) // V
        put('ى', KeyStroke(0x11, false)) // N
        put('ة', KeyStroke(0x10, false)) // M
        put('و', KeyStroke(USAGE_COMMA, false)) // ,
        put('ز', KeyStroke(USAGE_PERIOD, false)) // .
        put('ظ', KeyStroke(USAGE_SLASH, false)) // /
        put('ذ', KeyStroke(USAGE_GRAVE, false)) // `

        // NOTE: the two-character lam-alef ligatures (لا لأ لإ لآ) are handled
        // as strings inside translate() — they occupy single physical keys
        // (B, G+Shift, T+Shift, B+Shift).

        // Shift layer — hamza forms, tatweel, punctuation
        put('أ', KeyStroke(0x0B, true)) // H
        put('إ', KeyStroke(0x1C, true)) // Y
        put('آ', KeyStroke(0x11, true)) // N
        put('ـ', KeyStroke(0x0D, true)) // J (tatweel)
        put('،', KeyStroke(0x0E, true)) // K (Arabic comma)
        put('؛', KeyStroke(0x13, true)) // P (Arabic semicolon)
        put('؟', KeyStroke(USAGE_SLASH, true)) // / (Arabic question mark)

        // Tashkeel (diacritics)
        put('َ', KeyStroke(0x14, true)) // Q + Shift (fatha)
        put('ً', KeyStroke(0x1A, true)) // W + Shift (fathatan)
        put('ُ', KeyStroke(0x08, true)) // E + Shift (damma)
        put('ٌ', KeyStroke(0x15, true)) // R + Shift (dammatan)
        put('ِ', KeyStroke(0x04, true)) // A + Shift (kasra)
        put('ٍ', KeyStroke(0x16, true)) // S + Shift (kasratan)
        put('ْ', KeyStroke(0x1B, true)) // X + Shift (sukun)
        put('ّ', KeyStroke(USAGE_GRAVE, true)) // ` + Shift (shadda)

        // Arabic-Indic digits on the Western digit keys
        // ('١' is the '1' key = USAGE_1+0 … '٠' is the '0' key = USAGE_1+9)
        put('٠', KeyStroke(USAGE_1 + 9, false)); put('١', KeyStroke(USAGE_1 + 0, false))
        put('٢', KeyStroke(USAGE_1 + 1, false)); put('٣', KeyStroke(USAGE_1 + 2, false))
        put('٤', KeyStroke(USAGE_1 + 3, false)); put('٥', KeyStroke(USAGE_1 + 4, false))
        put('٦', KeyStroke(USAGE_1 + 5, false)); put('٧', KeyStroke(USAGE_1 + 6, false))
        put('٨', KeyStroke(USAGE_1 + 7, false)); put('٩', KeyStroke(USAGE_1 + 8, false))

        // Arabic text still needs ASCII punctuation — share the US layer
        englishMap.forEach { (ch, stroke) ->
            if (ch.code > 127) return@forEach
            // Keep only shared punctuation / digits / whitespace (not Latin letters,
            // those only make sense under the English layout).
            if (!ch.isLetter() || !ch.isUpperCase()) {
                if (ch in 'a'..'z' || ch in 'A'..'Z') return@forEach
                if (!containsKey(ch)) put(ch, stroke)
            }
        }
        // Explicit ASCII punctuation for Arabic mode
        put(' ', KeyStroke(USAGE_SPACE, false))
        put('\n', KeyStroke(USAGE_ENTER, false))
        put('\r', KeyStroke(USAGE_ENTER, false))
        put('\t', KeyStroke(USAGE_TAB, false))
        put('-', KeyStroke(USAGE_MINUS, false)); put('_', KeyStroke(USAGE_MINUS, true))
        put('=', KeyStroke(USAGE_EQUAL, false)); put('+', KeyStroke(USAGE_EQUAL, true))
        put('[', KeyStroke(USAGE_LBRACKET, false)); put('{', KeyStroke(USAGE_LBRACKET, true))
        put(']', KeyStroke(USAGE_RBRACKET, false)); put('}', KeyStroke(USAGE_RBRACKET, true))
        put('\\', KeyStroke(USAGE_BACKSLASH, false)); put('|', KeyStroke(USAGE_BACKSLASH, true))
        put(';', KeyStroke(USAGE_SEMICOLON, false)); put(':', KeyStroke(USAGE_SEMICOLON, true))
        put('\'', KeyStroke(USAGE_APOSTROPHE, false)); put('"', KeyStroke(USAGE_APOSTROPHE, true))
        put('`', KeyStroke(USAGE_GRAVE, false)); put('~', KeyStroke(USAGE_GRAVE, true))
        put(',', KeyStroke(USAGE_COMMA, false)); put('<', KeyStroke(USAGE_COMMA, true))
        put('.', KeyStroke(USAGE_PERIOD, false)); put('>', KeyStroke(USAGE_PERIOD, true))
        put('/', KeyStroke(USAGE_SLASH, false)); put('?', KeyStroke(USAGE_SLASH, true))
        for (d in '1'..'9') put(d, KeyStroke(USAGE_1 + (d - '1'), false))
        put('0', KeyStroke(USAGE_1 + 9, false))
        put('!', KeyStroke(USAGE_1 + 0, true)); put('@', KeyStroke(USAGE_1 + 1, true))
        put('#', KeyStroke(USAGE_1 + 2, true)); put('$', KeyStroke(USAGE_1 + 3, true))
        put('%', KeyStroke(USAGE_1 + 4, true)); put('^', KeyStroke(USAGE_1 + 5, true))
        put('&', KeyStroke(USAGE_1 + 6, true)); put('*', KeyStroke(USAGE_1 + 7, true))
        put('(', KeyStroke(USAGE_1 + 8, true)); put(')', KeyStroke(USAGE_1 + 9, true))
    }

    /** Which keyboard layout the TARGET device currently has active. */
    enum class TargetLayout { ENGLISH, ARABIC }

    /**
     * Translates [text] into physical keystrokes for the given target layout.
     * The two-character ligature `لا` is handled first so it maps to its own
     * single key (B) instead of lam + alef.
     */
    fun translate(text: String, layout: TargetLayout): Translation {
        val strokes = mutableListOf<KeyStroke>()
        val unmapped = mutableListOf<Char>()
        var i = 0
        while (i < text.length) {
            // Arabic lam-alef ligature (and its hamza variants) is one key
            if (i + 1 < text.length && text[i] == 'ل') {
                val next = text[i + 1]
                val ligature = when (next) {
                    'ا' -> "لا"
                    'أ' -> "لأ"
                    'إ' -> "لإ"
                    'آ' -> "لآ"
                    else -> null
                }
                if (ligature != null) {
                    // Lam-alef occupies a single physical key:
                    //   لا → B, لآ → B+Shift, لأ → G+Shift, لإ → T+Shift
                    val key = when (ligature) {
                        "لا" -> KeyStroke(0x05, false) // B
                        "لآ" -> KeyStroke(0x05, true)  // B + Shift
                        "لأ" -> KeyStroke(0x0A, true)  // G + Shift
                        else -> KeyStroke(0x17, true)  // T + Shift
                    }
                    if (layout == TargetLayout.ARABIC) {
                        strokes += key
                    } else {
                        // English target: emit lam + alef separately
                        strokes += englishMap['l'] ?: KeyStroke(0x0F, false)
                        strokes += englishMap[next] ?: KeyStroke(0x0B, next.isUpperCase())
                    }
                    i += 2
                    continue
                }
            }

            val ch = text[i]
            val stroke = when (layout) {
                TargetLayout.ENGLISH -> englishMap[ch]
                TargetLayout.ARABIC -> arabicMap[ch] ?: englishMap[ch]
            }
            if (stroke != null) strokes += stroke else unmapped += ch
            i++
        }
        return Translation(strokes, unmapped)
    }

    /** Convenience: translate and return only the strokes. */
    fun strokes(text: String, layout: TargetLayout): List<KeyStroke> =
        translate(text, layout).strokes

    // ---------------------------------------------------------------------------------
    // Special key helpers (navigation / modifiers) — used by the TV remote & keyboard
    // ---------------------------------------------------------------------------------
    object Special {
        val ENTER = KeyStroke(USAGE_ENTER, false)
        val ESC = KeyStroke(USAGE_ESC, false) // == Back on TVs
        val BACKSPACE = KeyStroke(USAGE_BACKSPACE, false)
        val TAB = KeyStroke(USAGE_TAB, false)
        val SPACE = KeyStroke(USAGE_SPACE, false)
        val CAPS_LOCK = KeyStroke(USAGE_CAPS, false)
        val UP = KeyStroke(USAGE_UP, false)
        val DOWN = KeyStroke(USAGE_DOWN, false)
        val LEFT = KeyStroke(USAGE_LEFT, false)
        val RIGHT = KeyStroke(USAGE_RIGHT, false)
        val HOME = KeyStroke(USAGE_HOME, false)
        val END = KeyStroke(USAGE_END, false)
        val PAGE_UP = KeyStroke(USAGE_PAGE_UP, false)
        val PAGE_DOWN = KeyStroke(USAGE_PAGE_DOWN, false)
        val DELETE = KeyStroke(USAGE_DELETE, false)
        val MENU = KeyStroke(0x65, false) // Keyboard Menu / Application key

        /** Alt + Shift — common Windows/Linux layout switch. */
        val ALT_SHIFT_MODIFIERS = HidDescriptor.MOD_LEFT_ALT or HidDescriptor.MOD_LEFT_SHIFT
        /** Win/Cmd + Space — the other common layout switch. */
        val GUI_SPACE_MODIFIERS = HidDescriptor.MOD_LEFT_GUI
    }
}
