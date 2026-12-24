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
 * Chinese G2P for GPT-SoVITS (1.1.15: target text, not only the
 * cross-language prompt it served before).
 *
 * Base readings come from the shipped ZipVoice lexicon
 * (assets/model/lexicon.txt): single-char entries are
 * "initial0 finalTone" (or " finalTone" for zero-initial), mapped
 * onto GPT-SoVITS v2 pinyin symbols with opencpop rules
 * (zh/ch/sh/r+i -> ir, z/c/s+i -> i0, ue -> ve, y+u/un/uan/an/e ->
 * v/vn/van/En/E, j/q/x+u/un/uan -> v/vn/van, zero-initial ->
 * AA/EE/OO). The y+an/y+e and j/q/x+u rules were missing in the
 * prompt-only version （言/夜/去 landed on wrong-but-valid ids);
 * verified against Genie-TTS opencpop-strict.txt.
 *
 * Target-grade additions over the prompt version:
 *  - common polyphone / neutral-tone word table (longest match),
 *    since the lexicon keeps one reading per character
 *    （银行 hang2 vs 行走 xing2, 谢谢 xie4xie5);
 *  - Chinese number reading （一百二十三, 二零二六年, 百分之五十,
 *    三点五, 两个, 电话逐位) instead of digit-by-digit;
 *  - tone sandhi for 一/不 and third-tone sequences, matching
 *    the Genie ToneSandhi the base model was trained with;
 *  - Latin words read as common-word / letter-name syllables
 *    （欧凯/诶艾/爱疯）, traditional-char fallback for chars the
 *    lexicon lacks;
 *  - coverage accounting: unmapped Han chars are reported in
 *    [Result.dropped] instead of silently vanishing, so the
 *    caller can log them and fall back to ZipVoice when too
 *    much of the sentence would be lost.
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

    private fun parseLexicon(lines: Sequence<String>):
            Map<Char, Pair<String, String>> {
        val map = HashMap<Char, Pair<String, String>>(22000)
        for (line in lines) {
            if (line.length < 3) continue
            val c = line[0]
            if (c !in '\u4e00'..'\u9fff' || line[1] != ' ') continue
            if (map.containsKey(c)) continue
            val parts = line.substring(2).split(' ')
            when (parts.size) {
                1 -> map[c] = "" to parts[0]
                2 -> map[c] = parts[0] to parts[1]
            }
        }
        return map
    }

    /** Desktop tests / preload: feed lexicon.txt lines directly. */
    fun primeLexicon(lines: Iterable<String>) {
        lexicon = parseLexicon(lines.asSequence())
    }

    private fun lexicon(context: android.content.Context?):
            Map<Char, Pair<String, String>> {
        lexicon?.let { return it }
        if (context == null) return emptyMap()
        val map = try {
            context.assets.open("model/lexicon.txt")
                .bufferedReader(Charsets.UTF_8).useLines { lines ->
                    parseLexicon(lines)
                }
        } catch (e: Exception) {
            // No lexicon: caller gets empty phonemes and falls back.
            emptyMap()
        }
        lexicon = map
        return map
    }

    // ------------------------------------------------------------ numbers

    private val DIGIT_HAN = "零一二三四五六七八九"

    private fun under10000(n: Int, liangWan: Boolean): String {
        // liangWan: this group sits before 万/亿, so a leading 2 in
        // the ones place of a bare group reads 两 (两万/两亿).
        val sb = StringBuilder()
        val qian = n / 1000
        val bai = (n / 100) % 10
        val shi = (n / 10) % 10
        val ge = n % 10
        if (qian > 0) sb.append(DIGIT_HAN[qian]).append('千')
        if (bai > 0) {
            if (qian == 0 && n >= 100 && sb.isEmpty()) { /* 一百 */ }
            sb.append(DIGIT_HAN[bai]).append('百')
        } else if (qian > 0 && (shi > 0 || ge > 0)) sb.append('零')
        if (shi > 0) {
            if (shi > 1 || sb.isNotEmpty()) sb.append(DIGIT_HAN[shi])
            sb.append('十')
        } else if ((qian > 0 || bai > 0) && ge > 0 &&
            !sb.endsWith("零")) sb.append('零')
        if (ge > 0) {
            sb.append(
                if (liangWan && ge == 2 && n == 2) '两'
                else DIGIT_HAN[ge])
        }
        return sb.toString()
    }

    /** Chinese reading of an integer, up to 亿 groups. */
    fun numberHan(n: Long): String {
        if (n == 0L) return "零"
        if (n < 0) return "负" + numberHan(-n)
        val sb = StringBuilder()
        val yi = n / 100_000_000
        val wan = (n / 10_000) % 10_000
        val rest = (n % 10_000).toInt()
        if (yi > 0) {
            sb.append(under10000(yi.toInt(), liangWan = true))
                .append('亿')
        }
        if (wan > 0) {
            if (yi > 0 && wan < 1000) sb.append('零')
            sb.append(under10000(wan.toInt(), liangWan = true))
                .append('万')
        }
        if (rest > 0) {
            if ((yi > 0 || wan > 0) && rest < 1000 &&
                !sb.endsWith("零")) sb.append('零')
            val restHan = under10000(rest, liangWan = false)
            sb.append(
                if ((yi > 0 || wan > 0) && rest in 10..19) {
                    "一" + restHan
                } else restHan)
        }
        return sb.toString()
    }

    private val MEASURE_WORDS = setOf(
        '个', '人', '天', '次', '本', '只', '件', '岁', '位', '名',
        '种', '块', '毛', '年', '月', '周', '回', '遍', '趟', '双',
        '对', '瓶', '杯', '碗', '张', '条', '根', '把', '台', '辆',
        '家', '间', '层', '段', '句', '首', '幅', '套', '箱', '包')

    /**
     * Expand Arabic numerals to Chinese readings: integers
     * （一百二十三）, decimals （三点五）, percent （百分之五十）,
     * fractions （二分之一）, years digit-by-digit before 年
     * （二零二六年）, long/leading-zero strings digit-by-digit
     * (phone numbers), 两 before measure words, clock times
     * (3:30 -> 三点半）. Text without digits is unchanged.
     */
    fun expandNumbers(text: String): String {
        if (text.none { it in '0'..'9' || it in '\uff10'..'\uff19' }) {
            return text
        }
        var t = text.map { c ->
            if (c in '\uff10'..'\uff19') ('0' + (c - '\uff10')) else c
        }.joinToString("")
        t = t.replace(Regex("(?<=\\d)[,，](?=\\d)"), "")
        // Clock time first: 3:30 / 12:05 / 8:00.
        t = Regex("(\\d{1,2}):(\\d{2})").replace(t) { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            when {
                min == 0 -> numberHan(h.toLong()) + "点整"
                min == 30 -> numberHan(h.toLong()) + "点半"
                else -> numberHan(h.toLong()) + "点" +
                    numberHan(min.toLong()) + "分"
            }
        }
        // Fraction 1/2 -> 二分之一.
        t = Regex("(\\d+)/(\\d+)").replace(t) { m ->
            val a = m.groupValues[1].toLongOrNull()
            val b = m.groupValues[2].toLongOrNull()
            if (a != null && b != null && b in 1..9999 && a in 1..9999) {
                numberHan(b) + "分之" + numberHan(a)
            } else m.value
        }
        // Range 3-5 -> 三到五 (before the signed-number pass).
        t = t.replace(Regex("(?<=\\d)-(?=\\d)"), "到")
        val re = Regex("(-?)(\\d+)(?:\\.(\\d+))?(%|％)?")
        return re.replace(t) { m ->
            val prevChar = t.getOrNull(m.range.first - 1)
            val sign = if (m.groupValues[1] == "-" &&
                prevChar != null &&
                (prevChar.isDigit() ||
                    prevChar in '\u4e00'..'\u9fff')) "" else m.groupValues[1]
            val intPart = m.groupValues[2]
            val frac = m.groupValues[3]
            val pct = m.groupValues[4].isNotEmpty()
            val after = t.getOrNull(m.range.last + 1)
            // Phone/ID/code strings read digit by digit; plain
            // quantities (incl. 一千万/一亿） read as numbers.
            val digitByDigit = frac.isEmpty() && !pct &&
                (intPart.length == 7 ||
                    intPart.length > 12 ||
                    (intPart.length == 11 && intPart[0] == '1') ||
                    (intPart.length > 1 && intPart[0] == '0') ||
                    (intPart.length == 4 && after == '年'))
            when {
                digitByDigit -> (if (sign == "-") "负" else "") +
                    intPart.map { DIGIT_HAN[it - '0'] }
                        .joinToString("")
                frac.isNotEmpty() -> {
                    val head = numberHan(intPart.toLongOrNull() ?: 0L)
                    val tail = frac.map { DIGIT_HAN[it - '0'] }
                        .joinToString("")
                    val base = head + "点" + tail
                    (if (sign == "-") "负" else "") +
                        if (pct) "百分之$base" else base
                }
                pct -> "百分之" +
                    numberHan(intPart.toLongOrNull() ?: 0L)
                intPart == "2" && after != null &&
                    after in MEASURE_WORDS -> "两"
                else -> (if (sign == "-") "负" else "") +
                    numberHan(intPart.toLongOrNull() ?: 0L)
            }
        }
    }

    // ------------------------------------------------------------ word table

    // Common polyphone / neutral-tone words -> citation pinyin
    // syllables (tone digit, v = ü). Longest match wins; sandhi
    // is applied afterwards, so 一/不 words keep citation tones.
    private val WORDS: Map<String, List<String>> = mapOf(
        // 多音字
        "银行" to listOf("yin2", "hang2"),
        "行业" to listOf("hang2", "ye4"),
        "行长" to listOf("hang2", "zhang3"),
        "行情" to listOf("hang2", "qing2"),
        "旅行" to listOf("lv3", "xing2"),
        "重新" to listOf("chong2", "xin1"),
        "重复" to listOf("chong2", "fu4"),
        "重庆" to listOf("chong2", "qing4"),
        "重叠" to listOf("chong2", "die2"),
        "音乐" to listOf("yin1", "yue4"),
        "乐器" to listOf("yue4", "qi4"),
        "快乐" to listOf("kuai4", "le4"),
        "乐观" to listOf("le4", "guan1"),
        "长城" to listOf("chang2", "cheng2"),
        "长江" to listOf("chang2", "jiang1"),
        "长短" to listOf("chang2", "duan3"),
        "长期" to listOf("chang2", "qi1"),
        "长久" to listOf("chang2", "jiu3"),
        "长大" to listOf("zhang3", "da4"),
        "长相" to listOf("zhang3", "xiang4"),
        "生长" to listOf("sheng1", "zhang3"),
        "校长" to listOf("xiao4", "zhang3"),
        "还是" to listOf("hai2", "shi5"),
        "还有" to listOf("hai2", "you3"),
        "还好" to listOf("hai2", "hao3"),
        "还要" to listOf("hai2", "yao4"),
        "还钱" to listOf("huan2", "qian2"),
        "还给" to listOf("huan2", "gei3"),
        "归还" to listOf("gui1", "huan2"),
        "还原" to listOf("huan2", "yuan2"),
        "都市" to listOf("du1", "shi4"),
        "首都" to listOf("shou3", "du1"),
        "成都" to listOf("cheng2", "du1"),
        "睡觉" to listOf("shui4", "jiao4"),
        "午觉" to listOf("wu3", "jiao4"),
        "觉得" to listOf("jue2", "de5"),
        "感觉" to listOf("gan3", "jue2"),
        "着急" to listOf("zhao2", "ji2"),
        "着火" to listOf("zhao2", "huo3"),
        "着凉" to listOf("zhao2", "liang2"),
        "看着" to listOf("kan4", "zhe5"),
        "听着" to listOf("ting1", "zhe5"),
        "接着" to listOf("jie1", "zhe5"),
        "随着" to listOf("sui2", "zhe5"),
        "差不多" to listOf("cha4", "bu5", "duo1"),
        "差错" to listOf("cha1", "cuo4"),
        "出差" to listOf("chu1", "chai1"),
        "差别" to listOf("cha1", "bie2"),
        "差距" to listOf("cha1", "ju4"),
        "差劲" to listOf("cha4", "jin4"),
        "参加" to listOf("can1", "jia1"),
        "参观" to listOf("can1", "guan1"),
        "参与" to listOf("can1", "yu4"),
        "人参" to listOf("ren2", "shen1"),
        "调查" to listOf("diao4", "cha2"),
        "调皮" to listOf("tiao2", "pi2"),
        "空调" to listOf("kong1", "tiao2"),
        "调整" to listOf("tiao2", "zheng3"),
        "声调" to listOf("sheng1", "diao4"),
        "调动" to listOf("diao4", "dong4"),
        "方便" to listOf("fang1", "bian5"),
        "便宜" to listOf("pian2", "yi5"),
        "随便" to listOf("sui2", "bian4"),
        "便利" to listOf("bian4", "li4"),
        "爱好" to listOf("ai4", "hao4"),
        "好奇" to listOf("hao4", "qi2"),
        "多少" to listOf("duo1", "shao5"),
        "少年" to listOf("shao4", "nian2"),
        "少女" to listOf("shao4", "nv3"),
        "很少" to listOf("hen3", "shao3"),
        "至少" to listOf("zhi4", "shao3"),
        "头发" to listOf("tou2", "fa5"),
        "发现" to listOf("fa1", "xian4"),
        "出发" to listOf("chu1", "fa1"),
        "理发" to listOf("li3", "fa4"),
        "沙发" to listOf("sha1", "fa1"),
        "干活" to listOf("gan4", "huo2"),
        "干净" to listOf("gan1", "jing4"),
        "干部" to listOf("gan4", "bu4"),
        "干杯" to listOf("gan1", "bei1"),
        "饼干" to listOf("bing3", "gan1"),
        "看守" to listOf("kan1", "shou3"),
        "看护" to listOf("kan1", "hu4"),
        "因为" to listOf("yin1", "wei4"),
        "为了" to listOf("wei4", "le5"),
        "认为" to listOf("ren4", "wei2"),
        "以为" to listOf("yi3", "wei2"),
        "行为" to listOf("xing2", "wei2"),
        "得到" to listOf("de2", "dao4"),
        "记得" to listOf("ji4", "de5"),
        "值得" to listOf("zhi2", "de5"),
        "得意" to listOf("de2", "yi4"),
        "地方" to listOf("di4", "fang5"),
        "地上" to listOf("di4", "shang5"),
        "了解" to listOf("liao3", "jie3"),
        "明了" to listOf("ming2", "liao3"),
        "受不了" to listOf("shou4", "bu4", "liao3"),
        "忘了" to listOf("wang4", "le5"),
        "空闲" to listOf("kong4", "xian2"),
        "空地" to listOf("kong4", "di4"),
        "有空" to listOf("you3", "kong4"),
        "教室" to listOf("jiao4", "shi4"),
        "教书" to listOf("jiao1", "shu1"),
        "教育" to listOf("jiao4", "yu4"),
        "教训" to listOf("jiao4", "xun5"),
        "数字" to listOf("shu4", "zi4"),
        "数学" to listOf("shu4", "xue2"),
        "数量" to listOf("shu4", "liang4"),
        "少数" to listOf("shao3", "shu4"),
        "商量" to listOf("shang1", "liang5"),
        "力量" to listOf("li4", "liang4"),
        "测量" to listOf("ce4", "liang2"),
        "重量" to listOf("zhong4", "liang4"),
        "西藏" to listOf("xi1", "zang4"),
        "宝藏" to listOf("bao3", "zang4"),
        "收藏" to listOf("shou1", "cang2"),
        "薄荷" to listOf("bo4", "he5"),
        "单薄" to listOf("dan1", "bo2"),
        "湖泊" to listOf("hu2", "po1"),
        "停泊" to listOf("ting2", "bo2"),
        "削皮" to listOf("xiao1", "pi2"),
        "剥削" to listOf("bo1", "xue1"),
        "血液" to listOf("xue4", "ye4"),
        "流血" to listOf("liu2", "xie3"),
        "血管" to listOf("xue4", "guan3"),
        "贝壳" to listOf("bei4", "ke2"),
        "外壳" to listOf("wai4", "ke2"),
        "地壳" to listOf("di4", "qiao4"),
        "供给" to listOf("gong1", "ji3"),
        "给予" to listOf("ji3", "yu3"),
        "关系" to listOf("guan1", "xi5"),
        "没关系" to listOf("mei2", "guan1", "xi5"),
        "系统" to listOf("xi4", "tong3"),
        "联系" to listOf("lian2", "xi5"),
        "结束" to listOf("jie2", "shu4"),
        "结实" to listOf("jie1", "shi5"),
        "结果" to listOf("jie2", "guo3"),
        "落下" to listOf("luo4", "xia4"),
        "丢三落四" to listOf("diu1", "san1", "la4", "si4"),
        "落枕" to listOf("lao4", "zhen3"),
        "露出" to listOf("lou4", "chu1"),
        "露水" to listOf("lu4", "shui5"),
        "暴露" to listOf("bao4", "lu4"),
        "吓人" to listOf("xia4", "ren2"),
        "恐吓" to listOf("kong3", "he4"),
        "和平" to listOf("he2", "ping2"),
        "和面" to listOf("huo2", "mian4"),
        "暖和" to listOf("nuan3", "huo5"),
        "应该" to listOf("ying1", "gai1"),
        "答应" to listOf("da1", "ying5"),
        "反应" to listOf("fan3", "ying4"),
        "适应" to listOf("shi4", "ying4"),
        "当然" to listOf("dang1", "ran2"),
        "上当" to listOf("shang4", "dang4"),
        "当心" to listOf("dang1", "xin1"),
        "恰当" to listOf("qia4", "dang4"),
        "到处" to listOf("dao4", "chu4"),
        "处理" to listOf("chu3", "li3"),
        "好处" to listOf("hao3", "chu5"),
        "处罚" to listOf("chu3", "fa2"),
        "称呼" to listOf("cheng1", "hu5"),
        "称心" to listOf("chen4", "xin1"),
        "名称" to listOf("ming2", "cheng1"),
        "盛大" to listOf("sheng4", "da4"),
        "盛饭" to listOf("cheng2", "fan4"),
        "省钱" to listOf("sheng3", "qian2"),
        "反省" to listOf("fan3", "xing3"),
        "省份" to listOf("sheng3", "fen4"),
        "记载" to listOf("ji4", "zai3"),
        "载重" to listOf("zai4", "zhong4"),
        "下载" to listOf("xia4", "zai4"),
        "钻石" to listOf("zuan4", "shi2"),
        "钻研" to listOf("zuan1", "yan2"),
        "电钻" to listOf("dian4", "zuan4"),
        "缝补" to listOf("feng2", "bu3"),
        "缝隙" to listOf("feng4", "xi4"),
        "钉子" to listOf("ding1", "zi5"),
        "横线" to listOf("heng2", "xian4"),
        "蛮横" to listOf("man2", "heng4"),
        "使劲" to listOf("shi3", "jin4"),
        "劲敌" to listOf("jing4", "di2"),
        "粘贴" to listOf("zhan1", "tie1"),
        "粘性" to listOf("nian2", "xing4"),
        "咽喉" to listOf("yan1", "hou2"),
        "哽咽" to listOf("geng3", "ye4"),
        "咽下" to listOf("yan4", "xia4"),
        "谁" to listOf("shui2"),
        "啥" to listOf("sha2"),
        "嗯" to listOf("en2"),
        // 轻声 / 常用词
        "我们" to listOf("wo3", "men5"),
        "你们" to listOf("ni3", "men5"),
        "他们" to listOf("ta1", "men5"),
        "她们" to listOf("ta1", "men5"),
        "咱们" to listOf("za2", "men5"),
        "谢谢" to listOf("xie4", "xie5"),
        "妈妈" to listOf("ma1", "ma5"),
        "爸爸" to listOf("ba4", "ba5"),
        "哥哥" to listOf("ge1", "ge5"),
        "姐姐" to listOf("jie3", "jie5"),
        "弟弟" to listOf("di4", "di5"),
        "妹妹" to listOf("mei4", "mei5"),
        "奶奶" to listOf("nai3", "nai5"),
        "爷爷" to listOf("ye2", "ye5"),
        "朋友" to listOf("peng2", "you5"),
        "东西" to listOf("dong1", "xi5"),
        "时候" to listOf("shi2", "hou5"),
        "什么" to listOf("shen2", "me5"),
        "怎么" to listOf("zen3", "me5"),
        "这里" to listOf("zhe4", "li5"),
        "那里" to listOf("na4", "li5"),
        "哪里" to listOf("na3", "li5"),
        "知道" to listOf("zhi1", "dao5"),
        "喜欢" to listOf("xi3", "huan5"),
        "漂亮" to listOf("piao4", "liang5"),
        "明白" to listOf("ming2", "bai5"),
        "休息" to listOf("xiu1", "xi5"),
        "告诉" to listOf("gao4", "su5"),
        "认识" to listOf("ren4", "shi5"),
        "意思" to listOf("yi4", "si5"),
        "故事" to listOf("gu4", "shi5"),
        "事情" to listOf("shi4", "qing5"),
        "先生" to listOf("xian1", "sheng5"),
        "学生" to listOf("xue2", "sheng5"),
        "孩子" to listOf("hai2", "zi5"),
        "儿子" to listOf("er2", "zi5"),
        "女儿" to listOf("nv3", "er2"),
        "衣服" to listOf("yi1", "fu5"),
        "桌子" to listOf("zhuo1", "zi5"),
        "椅子" to listOf("yi3", "zi5"),
        "杯子" to listOf("bei1", "zi5"),
        "筷子" to listOf("kuai4", "zi5"),
        "房子" to listOf("fang2", "zi5"),
        "车子" to listOf("che1", "zi5"),
        "本子" to listOf("ben3", "zi5"),
        "名字" to listOf("ming2", "zi5"),
        "样子" to listOf("yang4", "zi5"),
        "日子" to listOf("ri4", "zi5"),
        "镜子" to listOf("jing4", "zi5"),
        "眼睛" to listOf("yan3", "jing5"),
        "鼻子" to listOf("bi2", "zi5"),
        "耳朵" to listOf("er3", "duo5"),
        "嘴巴" to listOf("zui3", "ba5"),
        "脑袋" to listOf("nao3", "dai5"),
        "肚子" to listOf("du4", "zi5"),
        "胳膊" to listOf("ge1", "bo5"),
        "麻烦" to listOf("ma2", "fan5"),
        "热闹" to listOf("re4", "nao5"),
        "清楚" to listOf("qing1", "chu5"),
        "糊涂" to listOf("hu2", "tu5"),
        "客气" to listOf("ke4", "qi5"),
        "不客气" to listOf("bu4", "ke4", "qi5"),
        "运气" to listOf("yun4", "qi5"),
        "力气" to listOf("li4", "qi5"),
        "脾气" to listOf("pi2", "qi5"),
        "早上" to listOf("zao3", "shang5"),
        "晚上" to listOf("wan3", "shang5"),
        "真的" to listOf("zhen1", "de5"),
        "好的" to listOf("hao3", "de5"),
        "是的" to listOf("shi4", "de5"),
        "对不起" to listOf("dui4", "bu5", "qi3"),
        "不好意思" to listOf("bu4", "hao3", "yi4", "si5"),
        "一会儿" to listOf("yi2", "hui4", "er2"),
        "一点" to listOf("yi4", "dian3"),
        "一下" to listOf("yi2", "xia4"),
        "一样" to listOf("yi2", "yang4"),
        "一起" to listOf("yi4", "qi3"),
        "一直" to listOf("yi4", "zhi2"),
        "一定" to listOf("yi2", "ding4"),
        "一些" to listOf("yi4", "xie1"),
        "一边" to listOf("yi4", "bian1"),
    )

    private val MAX_WORD_LEN = WORDS.keys.maxOf { it.length }

    // Traditional / variant chars the lexicon may lack -> simplified.
    private val TRAD_TO_SIMP = mapOf(
        '麼' to '么', '麽' to '么', '們' to '们', '這' to '这',
        '裡' to '里', '還' to '还', '沒' to '没', '說' to '说',
        '話' to '话', '語' to '语', '國' to '国', '來' to '来',
        '時' to '时', '間' to '间', '點' to '点', '開' to '开',
        '關' to '关', '門' to '门', '問' to '问', '聽' to '听',
        '見' to '见', '買' to '买', '賣' to '卖', '愛' to '爱',
        '歡' to '欢', '樂' to '乐', '長' to '长', '個' to '个',
        '為' to '为', '現' to '现', '實' to '实', '應' to '应',
        '該' to '该', '過' to '过', '進' to '进', '遠' to '远',
        '運' to '运', '達' to '达', '選' to '选', '邊' to '边',
    )

    // ------------------------------------------------------------ latin

    // Latin words read the way Chinese speakers say them; anything
    // else is spelled letter by letter. (Long English phrases are
    // routed to ZipVoice by the caller; this covers short tokens
    // inside Chinese text and reference transcripts.)
    private val LATIN_WORDS = mapOf(
        "ok" to listOf("ou1", "kai3"),
        "ai" to listOf("ei1", "ai4"),
        "iphone" to listOf("ai4", "feng1"),
        "ipad" to listOf("ai4", "pai4"),
        "wifi" to listOf("wai1", "fai1"),
        "app" to listOf("ai4", "pi4", "pi4"),
        "vip" to listOf("wei1", "ai4", "pi4"),
        "ktv" to listOf("kai1", "ti1", "wei1"),
        "qq" to listOf("qiu1", "qiu1"),
        "tv" to listOf("ti1", "wei1"),
        "usb" to listOf("you1", "ai4", "si1", "bi4"),
        "pc" to listOf("pi1", "xi1"),
    )

    private val LETTER_SYLLABLES = mapOf(
        'a' to listOf("ei1"), 'b' to listOf("bi4"),
        'c' to listOf("xi1"), 'd' to listOf("di4"),
        'e' to listOf("yi1"), 'f' to listOf("ai4", "fu2"),
        'g' to listOf("ji1"), 'h' to listOf("ai4", "chi3"),
        'i' to listOf("ai4"), 'j' to listOf("jie2"),
        'k' to listOf("kai3"), 'l' to listOf("ai4", "ou1"),
        'm' to listOf("ai4", "mu3"), 'n' to listOf("en1"),
        'o' to listOf("ou1"), 'p' to listOf("pi1"),
        'q' to listOf("qiu1"), 'r' to listOf("a1"),
        's' to listOf("ai4", "si1"), 't' to listOf("ti1"),
        'u' to listOf("you1"), 'v' to listOf("wei1"),
        'w' to listOf("da4", "bu5", "liu1"),
        'x' to listOf("ai4", "ke4", "si1"),
        'y' to listOf("wai1"), 'z' to listOf("zei2"),
    )

    /** True for a short Latin token ZhG2p can read naturally. */
    fun latinReadable(word: String): Boolean {
        val w = word.lowercase()
        return w in LATIN_WORDS || w.length <= 3 ||
            (w.length <= 4 && word.all { it.isUpperCase() })
    }

    // ------------------------------------------------------------ syllables

    private class Syllable(
        val char: Char,
        var initial: String,
        var finalBase: String,
        var tone: Int, // 1..5
    )

    private fun parsePinyin(char: Char, pinyin: String): Syllable? {
        if (pinyin.isEmpty() || !pinyin.last().isDigit()) return null
        val tone = pinyin.last() - '0'
        if (tone !in 1..5) return null
        val body = pinyin.dropLast(1)
        val initial = when {
            body.startsWith("zh") || body.startsWith("ch") ||
                body.startsWith("sh") -> body.substring(0, 2)
            body.isNotEmpty() && body[0] in "bpmfdtnlgkhjqxrzcsyw" ->
                body.substring(0, 1)
            else -> ""
        }
        val finalBase = body.substring(initial.length)
        if (finalBase.isEmpty()) return null
        return Syllable(char, initial, finalBase, tone)
    }

    private fun syllableIds(s: Syllable): Pair<Long, Long>? {
        var initial = s.initial.removeSuffix("0")
        var base = s.finalBase
        if (initial.isEmpty()) {
            initial = when (base.firstOrNull()) {
                'a' -> "AA"; 'e' -> "EE"; else -> "OO"
            }
        }
        base = when {
            base == "i" && initial in
                setOf("zh", "ch", "sh", "r") -> "ir"
            base == "i" && initial in setOf("z", "c", "s") -> "i0"
            base == "ue" -> "ve"
            initial == "y" && base == "u" -> "v"
            initial == "y" && base == "un" -> "vn"
            initial == "y" && base == "uan" -> "van"
            initial == "y" && (base == "an" || base == "ian") -> "En"
            initial == "y" && (base == "e" || base == "ie") -> "E"
            initial in setOf("j", "q", "x") && base == "u" -> "v"
            initial in setOf("j", "q", "x") && base == "un" -> "vn"
            initial in setOf("j", "q", "x") && base == "uan" -> "van"
            base == "n" || base == "m" -> "en"
            base == "ng" -> "eng"
            else -> base
        }
        val initId = INITIAL_ID[initial] ?: return null
        val finalId = FINAL_ID[base]?.get(s.tone - 1) ?: return null
        return initId.toLong() to finalId.toLong()
    }

    data class Result(
        val phonemeIds: LongArray,
        /** Han chars seen (after number expansion). */
        val hanTotal: Int,
        /** Han chars that got a reading. */
        val hanMapped: Int,
        /** Han chars with no reading, in order (for logging). */
        val dropped: String,
    )

    /**
     * Full-coverage analysis. Never throws on odd input: unknown
     * Han chars land in [Result.dropped] and are skipped, Latin
     * is spelled, punctuation maps to GPT-SoVITS punct ids.
     */
    fun analyze(
        context: android.content.Context?, text: String,
    ): Result {
        val lex = lexicon(context)
        val t = expandNumbers(text)
        // Token stream: Syllable, or Long punct id.
        val tokens = ArrayList<Any>()
        var hanTotal = 0
        var hanMapped = 0
        val dropped = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                c == '，' || c == '、' || c == ',' ||
                    c == '；' || c == ';' || c == '：' || c == ':' -> {
                    tokens.add(1L); i++
                }
                c == '。' || c == '.' -> { tokens.add(3L); i++ }
                c == '！' || c == '!' -> { tokens.add(0L); i++ }
                c == '？' || c == '?' -> { tokens.add(4L); i++ }
                c == '…' -> { tokens.add(321L); i++ }
                c.isWhitespace() -> i++
                c in 'a'..'z' || c in 'A'..'Z' -> {
                    var j = i
                    while (j < t.length &&
                        (t[j] in 'a'..'z' || t[j] in 'A'..'Z')) j++
                    val word = t.substring(i, j).lowercase()
                    val syllables = LATIN_WORDS[word]
                        ?: word.flatMap { LETTER_SYLLABLES[it] ?: emptyList() }
                    for (py in syllables) {
                        parsePinyin(' ', py)?.let { tokens.add(it) }
                    }
                    i = j
                }
                c in '\u3400'..'\u9fff' -> {
                    // Word table, longest match first.
                    var matched = false
                    val maxLen = minOf(MAX_WORD_LEN, t.length - i)
                    for (len in maxLen downTo 2) {
                        val word = t.substring(i, i + len)
                        val syllables = WORDS[word] ?: continue
                        if (syllables.size != len) continue
                        for (k in 0 until len) {
                            parsePinyin(word[k], syllables[k])
                                ?.let { tokens.add(it) }
                        }
                        hanTotal += len
                        hanMapped += len
                        i += len
                        matched = true
                        break
                    }
                    if (matched) continue
                    hanTotal++
                    val entry = lex[c] ?: TRAD_TO_SIMP[c]?.let { lex[it] }
                    val syllable = entry?.let { (init0, finalTone) ->
                        if (finalTone.length >= 2 &&
                            finalTone.last().isDigit()) {
                            Syllable(
                                c, init0.removeSuffix("0"),
                                finalTone.dropLast(1),
                                finalTone.last() - '0')
                        } else null
                    }
                    if (syllable != null && syllable.tone in 1..5 &&
                        syllableIds(syllable) != null) {
                        tokens.add(syllable)
                        hanMapped++
                    } else {
                        dropped.append(c)
                    }
                    i++
                }
                // Kana / symbols / quotes: not readable here, skip.
                else -> i++
            }
        }
        applySandhi(tokens)
        val out = ArrayList<Long>()
        for (tok in tokens) {
            when (tok) {
                is Long -> out.add(tok)
                is Syllable -> syllableIds(tok)?.let {
                    out.add(it.first); out.add(it.second)
                }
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
        if (cleaned.all {
                it == 0L || it == 1L || it == 3L || it == 4L }) {
            return Result(LongArray(0), hanTotal, hanMapped,
                dropped.toString())
        }
        return Result(cleaned.toLongArray(), hanTotal, hanMapped,
            dropped.toString())
    }

    /**
     * 一/不 sandhi and third-tone sandhi over adjacent syllables
     * (punctuation breaks adjacency), mirroring the Genie
     * ToneSandhi rules the base model expects.
     */
    private fun applySandhi(tokens: List<Any>) {
        // Adjacency in token space, not just syllable space.
        fun nextSyllable(idx: Int): Syllable? =
            tokens.getOrNull(idx + 1) as? Syllable
        fun prevSyllable(idx: Int): Syllable? =
            tokens.getOrNull(idx - 1) as? Syllable
        for (idx in tokens.indices) {
            val s = tokens[idx] as? Syllable ?: continue
            val next = nextSyllable(idx)
            when (s.char) {
                '一' -> {
                    // 第一 keeps yi1; sentence-final 一 keeps yi1.
                    if (next != null && prevSyllable(idx)?.char != '第') {
                        s.tone = if (next.tone == 4) 2 else 4
                    }
                }
                '不' -> {
                    if (next != null && next.tone == 4) s.tone = 2
                }
            }
        }
        // Third-tone: 3+3 -> 2+3, left to right.
        for (idx in tokens.indices) {
            val s = tokens[idx] as? Syllable ?: continue
            val next = nextSyllable(idx) ?: continue
            if (s.tone == 3 && next.tone == 3) s.tone = 2
        }
    }

    fun phonemeIds(
        context: android.content.Context?, text: String,
    ): LongArray = analyze(context, text).phonemeIds
}
