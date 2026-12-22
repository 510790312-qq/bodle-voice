package com.bodle.voice

/**
 * Language-run segmentation for mixed Chinese/Japanese scripts.
 *
 * ZipVoice speaks zh/en, GPT-SoVITS speaks Japanese. Before this,
 * a whole emotion segment containing any kana went to the Japanese
 * engine and the Chinese part was dropped by JaG2p, so mixed
 * scripts ("你好こんにちは") could not generate properly with
 * either a Chinese or a Japanese voice.
 *
 * Split order: clauses first (sentence/clause punctuation stays
 * attached to the clause before it), then script runs inside a
 * clause. Kana is always Japanese; Han runs are the ambiguous
 * part — Japanese sentences contain kanji (今日はいい天気ですね)
 * and Chinese text contains han next to kana in mixed scripts
 * (你好こんにちは) — decided by context:
 *  - han flanked by kana on both sides -> Japanese kanji
 *  - han that is a known Japanese word, or the kanji stem of one
 *    whose okurigana follows (美味+しい, 頑張+ります) -> Japanese
 *  - han + okurigana kana (疲れました, 食べたい, 行きましょう)
 *    or a verb suffix (来ます, 見たい, 知らない) -> Japanese
 *  - clause-initial han directly followed by a kana particle
 *    (漢字を…) -> Japanese
 *  - anything else -> Chinese
 * Digits and Latin words follow their context: inside a Japanese
 * clause (値段は100円です, 3時に, 12月21日, これはiPhoneです)
 * they stay in the Japanese run — JaG2p expands numbers to kana
 * readings and Latin to letter/common-word kana — instead of
 * fragmenting the sentence across engines. A clause with no kana
 * at all is one zh/en run, so pure Chinese/English (digits
 * included) is unchanged.
 * Adjacent runs of the same language merge back together, so a
 * pure Japanese or pure Chinese segment comes out as one run and
 * behaviour for unmixed scripts is unchanged.
 */
object LangRuns {

    data class Run(val text: String, val isJapanese: Boolean)

    private enum class Script { KANA, HAN, LATIN, DIGIT, NEUTRAL }

    private fun scriptOf(c: Char): Script = when {
        c in '\u3040'..'\u30ff' || c in '\uff66'..'\uff9d' -> Script.KANA
        c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' -> Script.HAN
        c in '0'..'9' || c in '\uff10'..'\uff19' -> Script.DIGIT
        c.isLetter() -> Script.LATIN
        else -> Script.NEUTRAL
    }

    // Common Japanese kanji words (mirrors the japaneseToRomaji
    // table in MainActivity; keep the frequent ones here so an
    // edge han run like 今日は… / …学生です stays Japanese).
    // Verb/adjective entries keep their okurigana: the han token
    // is only the stem (美味, 頑張), matched as a prefix below.
    private val jaWords = setOf(
        "日本語", "お願い", "今日", "明日", "昨日", "今年", "来年",
        "去年", "日本", "東京", "大阪", "京都", "先生", "学生",
        "学校", "電車", "天気", "友達", "家族", "仕事", "会社",
        "時間", "午前", "午後", "彼女", "子供", "大人", "映画",
        "音楽", "写真", "言葉", "大好き", "元気", "大丈夫", "本当",
        "一番", "一緒", "全部", "少し", "沢山", "早い", "遅い",
        "大きい", "小さい", "新しい", "古い", "暑い", "寒い",
        "忙しい", "楽しい", "嬉しい", "悲しい", "美味しい",
        "可愛い", "綺麗", "有名", "頑張る", "頑張って", "寿司",
        "漢字", "勉強", "質問", "問題", "大変", "簡単", "便利",
        "料理", "旅行", "買い物", "誕生日", "結婚", "値段",
        "今月", "先月", "来月", "毎月", "毎日", "毎年", "半分",
        "週間", "静か", "好き", "疲れる", "食べる", "飲む",
        "行く", "来る", "帰る", "見る", "聞く", "話す", "言う",
        "思う", "知る", "会う", "買う", "寝る", "起きる",
        "働く", "遊ぶ", "笑う", "泣く", "歌う", "踊る", "走る",
        "歩く", "止まる", "始まる", "終わる",
    )

    // Single kanji that read as Japanese when they stand alone at
    // a clause edge next to kana (私は / これは本). Deliberately
    // excludes characters common in Chinese words (你/好/我/谢…).
    private val jaSingleKanji = setOf(
        '私', '僕', '俺', '君', '彼', '誰', '何', '今', '朝', '夜',
        '晩', '昼', '家', '店', '駅', '道', '山', '川', '海', '空',
        '雨', '雪', '花', '桜', '猫', '犬', '鳥', '魚', '水', '酒',
        '本', '歌', '声', '心', '夢', '愛', '恋', '人', '男', '女',
        '東', '京', '阪', '都', '谷', '夏', '光', '闇', '神', '王',
        '姫', '様', '殿', '氏', '手', '目', '耳', '口', '足', '頭',
        '顔', '体', '力', '気', '事', '物', '所', '時', '日', '月',
        '年', '分', '秒', '円', '万', '千', '百',
    )

    // Counter kanji after a digit in a Japanese clause (100個です,
    // 3本ください): Japanese when the digit or the following kana
    // puts them in Japanese context.
    private val jaCounters = setOf(
        '円', '時', '分', '秒', '年', '月', '日', '人', '個', '本',
        '枚', '台', '歳', '才', '回', '階', '匹', '杯', '頭', '羽',
        '冊', '着', '足', '泊', '度', '番', '号', '割',
    )

    // Common Chinese words that must stay Chinese even when
    // flanked by kana (こんにちは你好ありがとう): the flanked-by-
    // kana rule below would otherwise swallow them as kanji.
    private val zhWords = setOf(
        "你好", "谢谢", "中文", "中国", "朋友", "我们", "你们",
        "他们", "她们", "这是", "那是", "什么", "怎么", "为什么",
        "喜欢", "知道", "现在", "今天", "明天", "昨天", "早上",
        "晚上", "再见", "请问", "不好意思", "没关系", "真的",
        "好的", "可以", "没有", "不是", "就是", "还有", "因为",
        "所以", "但是", "如果", "已经", "非常", "特别", "一起",
        "大家", "自己", "觉得", "希望", "开始",
    )

    private val jaParticles = setOf(
        'は', 'が', 'を', 'に', 'の', 'へ', 'と', 'も', 'で', 'や',
    )

    // Okurigana: kana that start the inflectional tail of a kanji
    // stem (美味しい, 疲れる, 食べる, 行く, 頑張る…). A 1–2 kanji
    // stem directly followed by one of these is a Japanese word,
    // even clause-initially where the old particle rule missed it
    // and the stem was read as Chinese. Particles are excluded:
    // they have their own rule and follow Chinese nouns too.
    private val okurigana = setOf(
        'い', 'き', 'く', 'ぐ', 'け', 'げ', 'し', 'じ', 'す', 'ず',
        'せ', 'ぜ', 'た', 'ち', 'つ', 'て', 'ぬ', 'ね', 'び', 'ぶ',
        'べ', 'ぼ', 'み', 'む', 'め', 'り', 'る', 'れ', 'ん',
    )

    // Verb suffixes that attach straight to a kanji stem
    // (来ます, 見たい, 知らない): unmistakably Japanese.
    private val jaVerbSuffix = Regex(
        "^(ます|ました|ません|ましょう|たい|たく|たかった|ない|" +
            "なかった|なければ|られる|させる|" +
            // Godan negative stem (知らない, 読まない, 書かない).
            "[らかさたなばまわ]な(い|かった|ければ)|" +
            // Godan polite stem (死にます; the rest start with an
            // okurigana kana and are caught above).
            "[いきしちにびみり]ま(す|した|せん|しょう)|にた(い|かった))")

    // Kana row (consonant) of a kana, for stem matching across
    // conjugations: 頑張る's tail る vs 頑張ります's り, same row.
    private fun kanaRow(c: Char): Char? {
        val h = if (c in '\u30a1'..'\u30f6') (c.code - 0x60).toChar() else c
        return when (h) {
            in "あいうえおぁぃぅぇぉ" -> 'a'
            in "かきくけこ" -> 'k'
            in "がぎぐげご" -> 'g'
            in "さしすせそ" -> 's'
            in "ざじずぜぞ" -> 'z'
            in "たちつてと" -> 't'
            in "だぢづでど" -> 'd'
            in "なにぬねの" -> 'n'
            in "はひふへほ" -> 'h'
            in "ばびぶべぼ" -> 'b'
            in "ぱぴぷぺぽ" -> 'p'
            in "まみむめも" -> 'm'
            in "やゆよゃゅょ" -> 'y'
            in "らりるれろ" -> 'r'
            in "わをゎ" -> 'w'
            'ん' -> 'N'
            else -> null
        }
    }

    fun split(segment: String): List<Run> {
        if (segment.isBlank()) return emptyList()
        // Clause split: punctuation stays with the clause before
        // it, so "你好。こんにちは" and "こんにちは。你好" both
        // keep 。 on the correct side. A comma between digits is
        // a thousands separator (1,000円), not a clause break.
        val clauses = ArrayList<String>()
        val cur = StringBuilder()
        for (i in segment.indices) {
            val c = segment[i]
            cur.append(c)
            if (c in "。！？!?；;…\n，,、") {
                val digitComma = (c == ',' || c == '，') &&
                    i > 0 && scriptOf(segment[i - 1]) == Script.DIGIT &&
                    i + 1 < segment.length &&
                    scriptOf(segment[i + 1]) == Script.DIGIT
                if (!digitComma) {
                    clauses.add(cur.toString())
                    cur.clear()
                }
            }
        }
        if (cur.isNotEmpty()) clauses.add(cur.toString())
        val runs = ArrayList<Run>()
        for (clause in clauses.filter { it.isNotBlank() }
            .ifEmpty { listOf(segment) }) {
            for (run in splitClause(clause)) {
                val last = runs.lastOrNull()
                if (last != null && last.isJapanese == run.isJapanese) {
                    runs[runs.lastIndex] =
                        Run(last.text + run.text, last.isJapanese)
                } else {
                    runs.add(run)
                }
            }
        }
        return runs
            .map { Run(it.text.trim(), it.isJapanese) }
            .filter { run -> run.text.any { scriptOf(it) != Script.NEUTRAL } }
    }

    private fun splitClause(clause: String): List<Run> {
        // Tokenize by script; neutral chars (punctuation, spaces)
        // attach to the token before them, leading neutrals to the
        // token after.
        data class Tok(val script: Script, var text: String)
        val toks = ArrayList<Tok>()
        var leadingNeutral = ""
        for (c in clause) {
            val s = scriptOf(c)
            if (s == Script.NEUTRAL) {
                if (toks.isEmpty()) leadingNeutral += c
                else toks.last().text += c
            } else if (toks.lastOrNull()?.script == s) {
                toks.last().text += c
            } else {
                toks.add(Tok(s, leadingNeutral + c))
                leadingNeutral = ""
            }
        }
        if (toks.isEmpty()) return emptyList()
        if (toks.none { it.script == Script.KANA }) {
            return listOf(Run(clause, false))
        }
        if (toks.all { it.script == Script.KANA }) {
            return listOf(Run(clause, true))
        }

        // Japanese flags, propagated to a fixpoint: a digit or
        // counter kanji only becomes Japanese once a neighbour is
        // (12月21日: 日 is Japanese by the following kana, then
        // 21, then 月, then 12).
        val ja = BooleanArray(toks.size)
        toks.forEachIndexed { i, tok ->
            if (tok.script == Script.KANA) ja[i] = true
        }
        fun firstKana(tok: Tok?): Char? =
            tok?.text?.firstOrNull { scriptOf(it) == Script.KANA }
        fun kanaText(tok: Tok?): String =
            tok?.text?.filter { scriptOf(it) == Script.KANA } ?: ""

        var changed = true
        while (changed) {
            changed = false
            toks.forEachIndexed { i, tok ->
                if (ja[i]) return@forEachIndexed
                val prevJa = i > 0 && ja[i - 1]
                val nextJa = i + 1 < toks.size && ja[i + 1]
                val prevTok = toks.getOrNull(i - 1)
                val nextTok = toks.getOrNull(i + 1)
                val isJa = when (tok.script) {
                    Script.KANA -> true
                    Script.NEUTRAL -> false
                    // Digits in Japanese context stay Japanese
                    // (JaG2p reads them in Japanese); digits next
                    // to zh/en text stay with ZipVoice.
                    Script.DIGIT -> prevJa || nextJa
                    // Latin inside a Japanese clause stays with
                    // the Japanese engine (letter / common-word
                    // kana in JaG2p) instead of fragmenting the
                    // sentence; a plain English word at a clause
                    // edge (Helloこんにちは) stays English, while
                    // acronyms / brand spellings (AI, iPhoneを…)
                    // join the Japanese side.
                    Script.LATIN -> {
                        val word = tok.text.filter { it.isLetter() }
                        val nameLike = word.length >= 2 &&
                            word.any { it.isUpperCase() } &&
                            !(word[0].isUpperCase() &&
                                word.drop(1).all { it.isLowerCase() })
                        (prevJa && nextJa) ||
                            (nameLike && (prevJa || nextJa))
                    }
                    Script.HAN -> {
                        val core = tok.text.filter {
                            scriptOf(it) == Script.HAN
                        }
                        val nextKana = nextTok?.script == Script.KANA
                        val nextKanaText = kanaText(nextTok)
                        val nextKanaFirst = firstKana(nextTok)
                        // A Chinese word glued to a kanji stem
                        // (你好行+きましょう) must not be swallowed
                        // by the okurigana rule below.
                        val zhPrefixed = zhWords.any {
                            it.length < core.length &&
                                core.startsWith(it)
                        }
                        when {
                            core in zhWords -> false
                            prevJa && nextJa && !zhPrefixed -> true
                            core in jaWords -> true
                            // Kanji stem of a known word + its
                            // okurigana (美味+しいです, 大好+きです,
                            // 頑張+ります): the word's kana tail and
                            // the following kana share a row, which
                            // also covers conjugations (る->り).
                            nextKana && !zhPrefixed &&
                                nextKanaFirst != null &&
                                jaWords.any { w ->
                                    w.length > core.length &&
                                        w.startsWith(core) &&
                                        scriptOf(w[core.length]) ==
                                            Script.KANA &&
                                        kanaRow(w[core.length]) ==
                                            kanaRow(nextKanaFirst)
                                } -> true
                            // Generic okurigana: short stem + kana
                            // inflection (疲れました, 食べたいです).
                            nextKana && !zhPrefixed &&
                                core.length <= 2 &&
                                nextKanaFirst in okurigana -> true
                            // Verb suffix on the stem (来ます).
                            nextKana && !zhPrefixed &&
                                core.length <= 3 &&
                                jaVerbSuffix.containsMatchIn(
                                    nextKanaText) -> true
                            core.length == 1 &&
                                core[0] in jaSingleKanji &&
                                (prevJa || nextJa) -> true
                            // Counter after a digit (100個です):
                            // Japanese if either side already is,
                            // or kana follows the counter.
                            core.length == 1 &&
                                core[0] in jaCounters &&
                                prevTok?.script == Script.DIGIT &&
                                (prevJa || nextJa || nextKana) -> true
                            // Clause-initial han + kana particle:
                            // 漢字を勉強する. 你好こんにちは starts
                            // with こ, not a particle, stays Chinese.
                            i == 0 && nextKana && core.length <= 4 &&
                                nextKanaFirst in jaParticles -> true
                            else -> false
                        }
                    }
                }
                if (isJa) {
                    ja[i] = true
                    changed = true
                }
            }
        }

        val out = ArrayList<Run>()
        toks.forEachIndexed { i, tok ->
            val last = out.lastOrNull()
            if (last != null && last.isJapanese == ja[i]) {
                out[out.lastIndex] = Run(last.text + tok.text, ja[i])
            } else {
                out.add(Run(tok.text, ja[i]))
            }
        }
        return out
    }
}
