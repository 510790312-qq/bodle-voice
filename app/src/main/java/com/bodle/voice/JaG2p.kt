package com.bodle.voice

/**
 * Kana-direct Japanese G2P for GPT-SoVITS (v2 symbol set).
 *
 * No OpenJTalk dictionary (103MB): the caller first runs the text
 * through MainActivity.japaneseToRomaji, which maps common kanji
 * words / single kanji to kana, katakana to hiragana, long vowels to
 * repeated kana and spaces every mora. This object turns those kana
 * morae into GPT-SoVITS phoneme ids.
 *
 * Limitations vs OpenJTalk: no pitch-accent markers ([ ] #), no
 * devoiced I/U, particle は/へ read as written except in mapped
 * greetings, unmapped kanji are dropped (caller conversion already
 * mapped the common ones). Measured against pyopenjtalk on the
 * 啥猫 sample sentences: phoneme sequence matches apart from the
 * prosody markers.
 */
object JaG2p {
    // Symbol ids from Genie-TTS SymbolsV2 (sorted master list, 732).
    private val ID = mapOf(
        "!" to 0, "," to 1, "." to 3, "?" to 4, "_" to 95,
        "I" to 52, "N" to 64, "U" to 82,
        "a" to 96, "b" to 122, "by" to 123, "ch" to 125, "cl" to 126,
        "d" to 127, "dy" to 128, "e" to 129, "f" to 155, "g" to 156,
        "gy" to 157, "h" to 158, "hy" to 159, "i" to 160, "j" to 221,
        "k" to 222, "ky" to 223, "m" to 225, "my" to 226, "n" to 227,
        "ny" to 228, "o" to 229, "p" to 245, "py" to 246, "r" to 248,
        "ry" to 249, "s" to 250, "sh" to 251, "t" to 252, "ts" to 253,
        "u" to 254, "v" to 295, "w" to 316, "y" to 318, "z" to 319,
        "…" to 321,
    )

    // Mora (hiragana) -> phonemes. Digraphs first.
    private val MORA = mapOf(
        "きゃ" to listOf("ky", "a"), "きゅ" to listOf("ky", "u"),
        "きょ" to listOf("ky", "o"), "しゃ" to listOf("sh", "a"),
        "しゅ" to listOf("sh", "u"), "しょ" to listOf("sh", "o"),
        "ちゃ" to listOf("ch", "a"), "ちゅ" to listOf("ch", "u"),
        "ちょ" to listOf("ch", "o"), "にゃ" to listOf("ny", "a"),
        "にゅ" to listOf("ny", "u"), "にょ" to listOf("ny", "o"),
        "ひゃ" to listOf("hy", "a"), "ひゅ" to listOf("hy", "u"),
        "ひょ" to listOf("hy", "o"), "みゃ" to listOf("my", "a"),
        "みゅ" to listOf("my", "u"), "みょ" to listOf("my", "o"),
        "りゃ" to listOf("ry", "a"), "りゅ" to listOf("ry", "u"),
        "りょ" to listOf("ry", "o"), "ぎゃ" to listOf("gy", "a"),
        "ぎゅ" to listOf("gy", "u"), "ぎょ" to listOf("gy", "o"),
        "じゃ" to listOf("j", "a"), "じゅ" to listOf("j", "u"),
        "じょ" to listOf("j", "o"), "びゃ" to listOf("by", "a"),
        "びゅ" to listOf("by", "u"), "びょ" to listOf("by", "o"),
        "ぴゃ" to listOf("py", "a"), "ぴゅ" to listOf("py", "u"),
        "ぴょ" to listOf("py", "o"),
        "ふぁ" to listOf("f", "a"), "ふぃ" to listOf("f", "i"),
        "ふぇ" to listOf("f", "e"), "ふぉ" to listOf("f", "o"),
        "うぃ" to listOf("w", "i"), "うぇ" to listOf("w", "e"),
        "うぉ" to listOf("w", "o"), "ゔぁ" to listOf("v", "a"),
        "ゔぃ" to listOf("v", "i"), "ゔぇ" to listOf("v", "e"),
        "ゔぉ" to listOf("v", "o"), "てぃ" to listOf("t", "i"),
        "でぃ" to listOf("d", "i"), "とぅ" to listOf("t", "u"),
        "どぅ" to listOf("d", "u"), "しぇ" to listOf("sh", "e"),
        "ちぇ" to listOf("ch", "e"), "じぇ" to listOf("j", "e"),
        "あ" to listOf("a"), "い" to listOf("i"), "う" to listOf("u"),
        "え" to listOf("e"), "お" to listOf("o"),
        "か" to listOf("k", "a"), "き" to listOf("k", "i"),
        "く" to listOf("k", "u"), "け" to listOf("k", "e"),
        "こ" to listOf("k", "o"), "が" to listOf("g", "a"),
        "ぎ" to listOf("g", "i"), "ぐ" to listOf("g", "u"),
        "げ" to listOf("g", "e"), "ご" to listOf("g", "o"),
        "さ" to listOf("s", "a"), "し" to listOf("sh", "i"),
        "す" to listOf("s", "u"), "せ" to listOf("s", "e"),
        "そ" to listOf("s", "o"), "ざ" to listOf("z", "a"),
        "じ" to listOf("j", "i"), "ず" to listOf("z", "u"),
        "ぜ" to listOf("z", "e"), "ぞ" to listOf("z", "o"),
        "た" to listOf("t", "a"), "ち" to listOf("ch", "i"),
        "つ" to listOf("ts", "u"), "て" to listOf("t", "e"),
        "と" to listOf("t", "o"), "だ" to listOf("d", "a"),
        "ぢ" to listOf("j", "i"), "づ" to listOf("z", "u"),
        "で" to listOf("d", "e"), "ど" to listOf("d", "o"),
        "な" to listOf("n", "a"), "に" to listOf("n", "i"),
        "ぬ" to listOf("n", "u"), "ね" to listOf("n", "e"),
        "の" to listOf("n", "o"), "は" to listOf("h", "a"),
        "ひ" to listOf("h", "i"), "ふ" to listOf("f", "u"),
        "へ" to listOf("h", "e"), "ほ" to listOf("h", "o"),
        "ば" to listOf("b", "a"), "び" to listOf("b", "i"),
        "ぶ" to listOf("b", "u"), "べ" to listOf("b", "e"),
        "ぼ" to listOf("b", "o"), "ぱ" to listOf("p", "a"),
        "ぴ" to listOf("p", "i"), "ぷ" to listOf("p", "u"),
        "ぺ" to listOf("p", "e"), "ぽ" to listOf("p", "o"),
        "ま" to listOf("m", "a"), "み" to listOf("m", "i"),
        "む" to listOf("m", "u"), "め" to listOf("m", "e"),
        "も" to listOf("m", "o"), "や" to listOf("y", "a"),
        "ゆ" to listOf("y", "u"), "よ" to listOf("y", "o"),
        "ら" to listOf("r", "a"), "り" to listOf("r", "i"),
        "る" to listOf("r", "u"), "れ" to listOf("r", "e"),
        "ろ" to listOf("r", "o"), "わ" to listOf("w", "a"),
        "ゐ" to listOf("i"), "ゑ" to listOf("e"),
        "を" to listOf("o"), "ん" to listOf("N"),
        "っ" to listOf("cl"), "ゔ" to listOf("v", "u"),
        "ぁ" to listOf("a"), "ぃ" to listOf("i"), "ぅ" to listOf("u"),
        "ぇ" to listOf("e"), "ぉ" to listOf("o"),
        "ゃ" to listOf("y", "a"), "ゅ" to listOf("y", "u"),
        "ょ" to listOf("y", "o"), "ゎ" to listOf("w", "a"),
    )

    /**
     * [spacedKana] is MainActivity.japaneseToRomaji output:
     * space-separated kana morae, ASCII punctuation. Also accepts
     * raw kana text (digraphs are matched greedily either way).
     */
    fun phonemeIds(spacedKana: String): LongArray {
        val t = spacedKana.replace(" ", "")
            .map { c ->
                if (c in 'ァ'..'ヶ') (c.code - 0x60).toChar() else c
            }.joinToString("")
        val out = ArrayList<Long>()
        var i = 0
        var lastVowel: String? = null
        while (i < t.length) {
            val two = if (i + 1 < t.length) t.substring(i, i + 2) else ""
            val one = t.substring(i, i + 1)
            when {
                two in MORA -> {
                    for (p in MORA.getValue(two)) ID[p]?.let { out.add(it.toLong()) }
                    lastVowel = MORA.getValue(two).last()
                    i += 2
                }
                one in MORA -> {
                    for (p in MORA.getValue(one)) ID[p]?.let { out.add(it.toLong()) }
                    lastVowel = MORA.getValue(one).last()
                    i++
                }
                one == "ー" -> {
                    // Long vowel: repeat previous vowel phoneme.
                    lastVowel?.let { v -> ID[v]?.let { out.add(it.toLong()) } }
                    i++
                }
                one == "、" || one == "," -> { out.add(1L); i++ }
                one == "。" || one == "." -> { out.add(3L); i++ }
                one == "！" || one == "!" -> { out.add(0L); i++ }
                one == "？" || one == "?" -> { out.add(4L); i++ }
                one == "…" -> { out.add(321L); i++ }
                one == "・" || one == "〜" || one == "~" -> i++
                else -> i++ // unmapped kanji / latin / digits: dropped
            }
        }
        // Collapse repeated punctuation, drop leading punctuation.
        val cleaned = ArrayList<Long>()
        for (id in out) {
            val isPunct = id == 0L || id == 1L || id == 3L || id == 4L
            if (isPunct && (cleaned.isEmpty() ||
                    cleaned.last() in longArrayOf(0, 1, 3, 4))) continue
            cleaned.add(id)
        }
        return cleaned.toLongArray()
    }
}

/**
 * Chinese pinyin G2P for GPT-SoVITS cross-language prompts:
 * Chinese reference transcript (no kana) + Japanese target text.
 *
 * Reuses the shipped ZipVoice lexicon (assets/model/lexicon.txt):
 * single-char entries are "initial0 finalTone" (or " finalTone"
 * for zero-initial), which map onto GPT-SoVITS v2 pinyin symbols
 * with opencpop rules (zh/ch/sh/r+i -> ir, z/c/s+i -> i0,
 * ue -> ve, y+u/un/uan/ian/ie -> v/vn/van/En/E, zero-initial ->
 * AA/EE/OO). Validated offline against all 20924 single-char
 * lexicon entries: every mapping lands on a real symbol id.
 * No tone sandhi / neutral-tone correction (prompt only; the
 * desktop cross-language sample generated recognisable Japanese
 * with a small leakage prefix when transcript >> trimmed audio,
 * hence the caller's 48-phoneme cap).
 */
object ZhG2p {
    // Pinyin initial -> symbol id (Genie SymbolsV2).
    private val INITIAL_ID = mapOf(
        "AA" to 5, "EE" to 33, "OO" to 66,
        "b" to 122, "c" to 124, "ch" to 125, "d" to 127,
        "f" to 155, "g" to 156, "h" to 158, "j" to 221,
        "k" to 222, "l" to 224, "m" to 225, "n" to 227,
        "p" to 245, "q" to 247, "r" to 248, "s" to 250,
        "sh" to 251, "t" to 252, "w" to 316, "x" to 317,
        "y" to 318, "z" to 319, "zh" to 320,
    )

    // Final base -> ids for tones 1..5.
    private val FINAL_ID = mapOf(
        "E" to intArrayOf(28, 29, 30, 31, 32),
        "En" to intArrayOf(44, 45, 46, 47, 48),
        "a" to intArrayOf(97, 98, 99, 100, 101),
        "ai" to intArrayOf(102, 103, 104, 105, 106),
        "an" to intArrayOf(107, 108, 109, 110, 111),
        "ang" to intArrayOf(112, 113, 114, 115, 116),
        "ao" to intArrayOf(117, 118, 119, 120, 121),
        "e" to intArrayOf(130, 131, 132, 133, 134),
        "ei" to intArrayOf(135, 136, 137, 138, 139),
        "en" to intArrayOf(140, 141, 142, 143, 144),
        "eng" to intArrayOf(145, 146, 147, 148, 149),
        "er" to intArrayOf(150, 151, 152, 153, 154),
        "i" to intArrayOf(166, 167, 168, 169, 170),
        "i0" to intArrayOf(161, 162, 163, 164, 165),
        "ia" to intArrayOf(171, 172, 173, 174, 175),
        "ian" to intArrayOf(176, 177, 178, 179, 180),
        "iang" to intArrayOf(181, 182, 183, 184, 185),
        "iao" to intArrayOf(186, 187, 188, 189, 190),
        "ie" to intArrayOf(191, 192, 193, 194, 195),
        "in" to intArrayOf(196, 197, 198, 199, 200),
        "ing" to intArrayOf(201, 202, 203, 204, 205),
        "iong" to intArrayOf(206, 207, 208, 209, 210),
        "ir" to intArrayOf(211, 212, 213, 214, 215),
        "iu" to intArrayOf(216, 217, 218, 219, 220),
        "o" to intArrayOf(230, 231, 232, 233, 234),
        "ong" to intArrayOf(235, 236, 237, 238, 239),
        "ou" to intArrayOf(240, 241, 242, 243, 244),
        "u" to intArrayOf(255, 256, 257, 258, 259),
        "ua" to intArrayOf(260, 261, 262, 263, 264),
        "uai" to intArrayOf(265, 266, 267, 268, 269),
        "uan" to intArrayOf(270, 271, 272, 273, 274),
        "uang" to intArrayOf(275, 276, 277, 278, 279),
        "ui" to intArrayOf(280, 281, 282, 283, 284),
        "un" to intArrayOf(285, 286, 287, 288, 289),
        "uo" to intArrayOf(290, 291, 292, 293, 294),
        "v" to intArrayOf(296, 297, 298, 299, 300),
        "van" to intArrayOf(301, 302, 303, 304, 305),
        "ve" to intArrayOf(306, 307, 308, 309, 310),
        "vn" to intArrayOf(311, 312, 313, 314, 315),
    )

    @Volatile private var lexicon: Map<Char, Pair<String, String>>? = null

    private fun lexicon(context: android.content.Context):
            Map<Char, Pair<String, String>> {
        lexicon?.let { return it }
        val map = HashMap<Char, Pair<String, String>>(22000)
        try {
            context.assets.open("model/lexicon.txt")
                .bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (line.length < 3) continue
                        val c = line[0]
                        if (c !in '\u4e00'..'\u9fff' || line[1] != ' ') {
                            continue
                        }
                        if (map.containsKey(c)) continue
                        val parts = line.substring(2).split(' ')
                        when (parts.size) {
                            1 -> map[c] = "" to parts[0]
                            2 -> map[c] = parts[0] to parts[1]
                        }
                    }
                }
        } catch (e: Exception) {
            // No lexicon: caller gets empty phonemes and prompts
            // the user to fix the reference text.
        }
        lexicon = map
        return map
    }

    fun phonemeIds(
        context: android.content.Context, text: String,
    ): LongArray {
        val lex = lexicon(context)
        if (lex.isEmpty()) return LongArray(0)
        val digits = mapOf(
            '0' to '零', '1' to '一', '2' to '二', '3' to '三',
            '4' to '四', '5' to '五', '6' to '六', '7' to '七',
            '8' to '八', '9' to '九')
        val out = ArrayList<Long>()
        for (raw in text) {
            val c = digits[raw] ?: raw
            when (c) {
                '，', '、', ',' -> { out.add(1L); continue }
                '。', '.' -> { out.add(3L); continue }
                '！', '!' -> { out.add(0L); continue }
                '？', '?' -> { out.add(4L); continue }
            }
            val (init0, finalTone) = lex[c] ?: continue
            if (finalTone.isEmpty() ||
                !finalTone.last().isDigit()) continue
            val tone = finalTone.last() - '1'
            if (tone !in 0..4) continue
            var base = finalTone.dropLast(1)
            var initial = init0.removeSuffix("0")
            if (initial.isEmpty()) {
                initial = when (base.firstOrNull()) {
                    'a' -> "AA"; 'e' -> "EE"; else -> "OO"
                }
            }
            base = when {
                base == "i" && initial in
                    setOf("zh", "ch", "sh", "r") -> "ir"
                base == "i" && initial in
                    setOf("z", "c", "s") -> "i0"
                base == "ue" -> "ve"
                initial == "y" && base == "u" -> "v"
                initial == "y" && base == "un" -> "vn"
                initial == "y" && base == "uan" -> "van"
                initial == "y" && base == "ian" -> "En"
                initial == "y" && base == "ie" -> "E"
                base == "n" || base == "m" -> "en"
                base == "ng" -> "eng"
                else -> base
            }
            val initId = INITIAL_ID[initial] ?: continue
            val finalId = FINAL_ID[base]?.get(tone) ?: continue
            out.add(initId.toLong())
            out.add(finalId.toLong())
        }
        // Collapse repeated punctuation, drop leading punctuation.
        val cleaned = ArrayList<Long>()
        for (id in out) {
            val isPunct = id == 0L || id == 1L || id == 3L || id == 4L
            if (isPunct && (cleaned.isEmpty() ||
                    cleaned.last() in longArrayOf(0, 1, 3, 4))) continue
            cleaned.add(id)
        }
        // Punctuation-only is not a usable prompt.
        if (cleaned.all { it == 0L || it == 1L || it == 3L || it == 4L }) {
            return LongArray(0)
        }
        return cleaned.toLongArray()
    }
}
