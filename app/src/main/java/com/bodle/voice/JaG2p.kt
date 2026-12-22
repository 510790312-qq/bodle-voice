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

    // ------------------------------------------------ numbers / latin
    // Digits inside a Japanese run stay Japanese (LangRuns), so
    // they must be read in Japanese here: 100円 -> ひゃくえん,
    // 3時 -> さんじ, 12月21日 -> じゅうにがつにじゅういちにち.
    // expandNumbers is also called by MainActivity.japaneseToRomaji
    // before its single-kanji map, so counter kanji are consumed
    // with their counter reading instead of a standalone reading
    // (21日 must not become 21ひ). Latin words that stayed in the
    // Japanese run are read as common-word kana or letter names.

    private val ONES = listOf(
        "", "いち", "に", "さん", "よん", "ご", "ろく", "なな",
        "はち", "きゅう")

    private fun under10000(n: Int): String {
        val sb = StringBuilder()
        val sen = n / 1000
        if (sen > 0) sb.append(when (sen) {
            1 -> "せん"; 3 -> "さんぜん"; 8 -> "はっせん"
            else -> ONES[sen] + "せん"
        })
        val hyaku = (n / 100) % 10
        if (hyaku > 0) sb.append(when (hyaku) {
            1 -> "ひゃく"; 3 -> "さんびゃく"
            6 -> "ろっぴゃく"; 8 -> "はっぴゃく"
            else -> ONES[hyaku] + "ひゃく"
        })
        val juu = (n / 10) % 10
        if (juu > 0) sb.append(
            if (juu == 1) "じゅう" else ONES[juu] + "じゅう")
        val one = n % 10
        if (one > 0) sb.append(ONES[one])
        return sb.toString()
    }

    /** Japanese reading of an integer (0 -> れい), up to 億. */
    fun numberKana(n: Long): String {
        if (n == 0L) return "れい"
        if (n < 0) return "まいなす" + numberKana(-n)
        val sb = StringBuilder()
        val oku = n / 100_000_000
        if (oku > 0) sb.append(numberKana(oku)).append("おく")
        val man = (n / 10_000) % 10_000
        if (man > 0) sb.append(under10000(man.toInt())).append("まん")
        val rest = (n % 10_000).toInt()
        if (rest > 0) sb.append(under10000(rest))
        return sb.toString()
    }

    // 促音化 for counters: いち->いっ, ろく->ろっ, はち->はっ,
    // じゅう->じゅっ, ひゃく->ひゃっ (100個 ひゃっこ).
    private fun sokuon(base: String): String {
        for (tail in listOf("いち", "ろく", "はち", "じゅう",
                "びゃく", "ぴゃく", "ひゃく")) {
            if (base.endsWith(tail)) {
                return base.dropLast(1) + "っ"
            }
        }
        return base
    }

    private fun counterReading(n: Long, counter: String): String {
        val num = numberKana(n)
        val last = (n % 10).toInt()
        fun sokuonCounter(kana: String, digits: Set<Int>): String =
            if (last in digits || (last == 0 && n >= 10)) {
                sokuon(num) + kana
            } else num + kana
        return when (counter) {
            "日" -> when (n) {
                1L -> "ついたち"; 2L -> "ふつか"; 3L -> "みっか"
                4L -> "よっか"; 5L -> "いつか"; 6L -> "むいか"
                7L -> "なのか"; 8L -> "ようか"; 9L -> "ここのか"
                10L -> "とおか"; 14L -> "じゅうよっか"
                20L -> "はつか"; 24L -> "にじゅうよっか"
                else -> num + "にち"
            }
            "日間" -> when (n) {
                1L -> "いちにちかん"; 2L -> "ふつかかん"
                3L -> "みっかかん"; 4L -> "よっかかん"
                5L -> "いつかかん"; 6L -> "むいかかん"
                7L -> "なのかかん"; 8L -> "ようかかん"
                9L -> "ここのかかん"; 10L -> "とおかかん"
                else -> num + "にちかん"
            }
            "つ" -> when (n) {
                1L -> "ひとつ"; 2L -> "ふたつ"; 3L -> "みっつ"
                4L -> "よっつ"; 5L -> "いつつ"; 6L -> "むっつ"
                7L -> "ななつ"; 8L -> "やっつ"; 9L -> "ここのつ"
                10L -> "とお"
                else -> num + "つ"
            }
            "人" -> when (n) {
                1L -> "ひとり"; 2L -> "ふたり"; 4L -> "よにん"
                else -> num + "にん"
            }
            "時" -> when (n) {
                4L -> "よじ"; 7L -> "しちじ"; 9L -> "くじ"
                else -> num + "じ"
            }
            "月" -> when (n) {
                4L -> "しがつ"; 7L -> "しちがつ"; 9L -> "くがつ"
                else -> num + "がつ"
            }
            "年" -> if (n == 4L) "よねん" else num + "ねん"
            "分" -> if (last in setOf(1, 3, 4, 6, 8) ||
                    (last == 0 && n > 0)) {
                sokuon(num) + "ぷん"
            } else num + "ふん"
            "個" -> sokuonCounter("こ", setOf(1, 6, 8))
            "本" -> if (last == 3) num + "ぼん"
                else sokuonCounter("ぽん", setOf(1, 6, 8))
                    .let { if (it == num + "ぽん") num + "ほん" else it }
            "匹" -> if (last == 3) num + "びき"
                else sokuonCounter("ぴき", setOf(1, 6, 8))
                    .let { if (it == num + "ぴき") num + "ひき" else it }
            "杯" -> if (last == 3) num + "ばい"
                else sokuonCounter("ぱい", setOf(1, 6, 8))
                    .let { if (it == num + "ぱい") num + "はい" else it }
            "泊" -> if (last == 3) num + "ぱく"
                else sokuonCounter("ぱく", setOf(1, 6, 8))
                    .let { if (it == num + "ぱく") num + "はく" else it }
            "羽" -> when {
                last == 3 -> num + "ば"
                last in setOf(6, 8) || (last == 0 && n >= 10) ->
                    sokuon(num) + "ぱ"
                else -> num + "わ"
            }
            "回", "階" -> sokuonCounter("かい", setOf(1, 6, 8))
            "歳", "才" -> if (n == 20L) "はたち"
                else sokuonCounter("さい", setOf(1, 8))
            "冊" -> sokuonCounter("さつ", setOf(1, 8))
            "足" -> if (last == 3) num + "ぞく"
                else sokuonCounter("そく", setOf(1, 8))
            "着" -> sokuonCounter("ちゃく", setOf(1))
            "頭" -> sokuonCounter("とう", setOf(1))
            "円" -> num + "えん"
            "秒" -> num + "びょう"
            "枚" -> num + "まい"
            "台" -> num + "だい"
            "度" -> num + "ど"
            "番" -> num + "ばん"
            "号" -> num + "ごう"
            "割" -> num + "わり"
            "週間" -> num + "しゅうかん"
            "時間" -> num + "じかん"
            "年間" -> num + "ねんかん"
            "ヶ月", "か月", "カ月" -> num + "かげつ"
            // Kana counters keep their own spelling (katakana is
            // normalised by the caller / phonemeIds).
            else -> num + counter
        }
    }

    // Counter suffixes matched after a number, longest first.
    private val COUNTERS = listOf(
        "キログラム", "キロメートル", "きろぐらむ", "きろめーとる",
        "パーセント", "ぱーせんと", "リットル", "りっとる",
        "グラム", "ぐらむ", "メートル", "めーとる", "センチ",
        "せんち", "ミリ", "みり", "キロ", "きろ", "ドル", "どる",
        "ユーロ", "ゆーろ", "ウォン", "うぉん",
        "週間", "時間", "年間", "日間", "ヶ月", "か月", "カ月",
        "円", "時", "分", "秒", "年", "月", "日", "人", "個", "本",
        "枚", "台", "歳", "才", "回", "階", "匹", "杯", "頭", "羽",
        "冊", "着", "足", "泊", "度", "番", "号", "割", "つ",
    ).sortedByDescending { it.length }

    /**
     * Expand Arabic numerals (half/full width, thousands commas,
     * decimals, %) to kana readings, consuming a following
     * counter kanji/kana with its counter reading. Text without
     * digits is returned unchanged.
     */
    fun expandNumbers(text: String): String {
        if (text.none { it in '0'..'9' || it in '\uff10'..'\uff19' }) {
            return text
        }
        var t = text.map { c ->
            if (c in '\uff10'..'\uff19') ('0' + (c - '\uff10')) else c
        }.joinToString("")
        t = t.replace(Regex("(?<=\\d)[,，](?=\\d)"), "")
        val counterAlt = COUNTERS.joinToString("|") {
            Regex.escape(it)
        }
        val re = Regex("(\\d+)(?:\\.(\\d+))?(%|％|$counterAlt)?")
        return re.replace(t) { m ->
            val intPart = m.groupValues[1]
            val frac = m.groupValues[2]
            val suffix = m.groupValues[3]
            when {
                // Long digit strings (phone numbers) and leading
                // zeros read digit by digit.
                frac.isEmpty() && suffix.isEmpty() &&
                    (intPart.length > 12 ||
                        (intPart.length > 1 && intPart[0] == '0')) ->
                    intPart.map {
                        if (it == '0') "れい" else ONES[it - '0']
                    }.joinToString("")
                frac.isNotEmpty() -> {
                    val head = numberKana(
                        intPart.toLongOrNull() ?: 0L)
                    val tail = frac.map {
                        if (it == '0') "れい" else ONES[it - '0']
                    }.joinToString("")
                    val base = head + "てん" + tail
                    when {
                        suffix.isEmpty() -> base
                        suffix == "%" || suffix == "％" ->
                            base + "ぱーせんと"
                        else -> base + counterReading(0, suffix)
                            .removePrefix("れい")
                    }
                }
                suffix == "%" || suffix == "％" -> {
                    val num = numberKana(intPart.toLong())
                    (if (num.endsWith("じゅう")) {
                        num.dropLast(1) + "っ"
                    } else num) + "ぱーせんと"
                }
                suffix.isNotEmpty() ->
                    counterReading(intPart.toLong(), suffix)
                else -> numberKana(intPart.toLong())
            }
        }
    }

    private val LATIN_WORDS = mapOf(
        "hello" to "はろー", "hi" to "はい", "thanks" to "さんくす",
        "thank" to "さんく", "you" to "ゆー", "ok" to "おーけー",
        "yes" to "いえす", "no" to "のー", "good" to "ぐっど",
        "morning" to "もーにんぐ", "iphone" to "あいふぉん",
        "ipad" to "あいぱっど", "line" to "らいん",
        "youtube" to "ゆーちゅーぶ", "google" to "ぐーぐる",
        "twitter" to "ついったー", "instagram" to "いんすたぐらむ",
        "tiktok" to "てぃっくとっく", "wifi" to "わいふぁい",
        "kg" to "きろぐらむ", "km" to "きろめーとる",
    )

    private val LETTER_KANA = mapOf(
        'a' to "えー", 'b' to "びー", 'c' to "しー", 'd' to "でぃー",
        'e' to "いー", 'f' to "えふ", 'g' to "じー", 'h' to "えいち",
        'i' to "あい", 'j' to "じぇー", 'k' to "けー", 'l' to "える",
        'm' to "えむ", 'n' to "えぬ", 'o' to "おー", 'p' to "ぴー",
        'q' to "きゅー", 'r' to "あーる", 's' to "えす",
        't' to "てぃー", 'u' to "ゆー", 'v' to "ぶい",
        'w' to "だぶりゅー", 'x' to "えっくす", 'y' to "わい",
        'z' to "ぜっと",
    )

    /** Latin words -> common-word kana, else letter-name kana. */
    fun expandLatin(text: String): String =
        Regex("[A-Za-z]+").replace(text) { m ->
            LATIN_WORDS[m.value.lowercase()]
                ?: m.value.lowercase().map {
                    LETTER_KANA[it] ?: ""
                }.joinToString("")
        }

    /**
     * [spacedKana] is MainActivity.japaneseToRomaji output:
     * space-separated kana morae, ASCII punctuation. Also accepts
     * raw kana text (digraphs are matched greedily either way).
     */
    fun phonemeIds(spacedKana: String): LongArray {
        // Numbers/Latin that stayed in the Japanese run are read
        // in Japanese (100円, AI, iPhone); japaneseToRomaji has
        // usually expanded them already, this covers raw input.
        val t = expandLatin(expandNumbers(spacedKana.replace(" ", "")))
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
                else -> i++ // unmapped kanji: dropped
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
