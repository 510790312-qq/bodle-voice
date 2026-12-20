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
