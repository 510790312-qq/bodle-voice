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
 * clause. Kana is always Japanese; Latin/digits are zh/en
 * (ZipVoice). Han runs are the ambiguous part — Japanese sentences
 * contain kanji (今日はいい天気ですね) and Chinese text contains
 * han next to kana in mixed scripts (你好こんにちは) — decided by
 * context:
 *  - han flanked by kana on both sides -> Japanese kanji
 *  - han that is a known Japanese word -> Japanese
 *  - clause-initial han directly followed by a kana particle
 *    (漢字を…) -> Japanese
 *  - anything else -> Chinese
 * Adjacent runs of the same language merge back together, so a
 * pure Japanese or pure Chinese segment comes out as one run and
 * behaviour for unmixed scripts is unchanged.
 */
object LangRuns {

    data class Run(val text: String, val isJapanese: Boolean)

    private enum class Script { KANA, HAN, LATIN, NEUTRAL }

    private fun scriptOf(c: Char): Script = when {
        c in '\u3040'..'\u30ff' || c in '\uff66'..'\uff9d' -> Script.KANA
        c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' -> Script.HAN
        c.isLetterOrDigit() -> Script.LATIN
        else -> Script.NEUTRAL
    }

    // Common Japanese kanji words (mirrors the japaneseToRomaji
    // table in MainActivity; keep the frequent ones here so an
    // edge han run like 今日は… / …学生です stays Japanese).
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
        "有名", "料理", "旅行", "買い物", "誕生日", "結婚",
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

    fun split(segment: String): List<Run> {
        if (segment.isBlank()) return emptyList()
        // Clause split: punctuation stays with the clause before
        // it, so "你好。こんにちは" and "こんにちは。你好" both
        // keep 。 on the correct side.
        val clauses = Regex("[^。！？!?；;…\n，,、]+[。！？!?；;…\n，,、]*")
            .findAll(segment).map { it.value }
            .filter { it.isNotBlank() }.toList()
            .ifEmpty { listOf(segment) }
        val runs = ArrayList<Run>()
        for (clause in clauses) {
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
        val out = ArrayList<Run>()
        toks.forEachIndexed { i, tok ->
            val isJa = when (tok.script) {
                Script.KANA -> true
                Script.LATIN, Script.NEUTRAL -> false
                Script.HAN -> {
                    val core = tok.text.filter {
                        scriptOf(it) == Script.HAN
                    }
                    val prevKana =
                        toks.getOrNull(i - 1)?.script == Script.KANA
                    val nextTok = toks.getOrNull(i + 1)
                    val nextKana = nextTok?.script == Script.KANA
                    when {
                        core in zhWords -> false
                        prevKana && nextKana -> true
                        core in jaWords -> true
                        core.length == 1 &&
                            core[0] in jaSingleKanji &&
                            (prevKana || nextKana) -> true
                        // Clause-initial han + kana particle:
                        // 漢字を勉強する. 你好こんにちは starts
                        // with こ, not a particle, stays Chinese.
                        i == 0 && nextKana && core.length <= 4 &&
                            nextTok!!.text.firstOrNull {
                                scriptOf(it) == Script.KANA
                            } in jaParticles -> true
                        else -> false
                    }
                }
            }
            val last = out.lastOrNull()
            if (last != null && last.isJapanese == isJa) {
                out[out.lastIndex] = Run(last.text + tok.text, isJa)
            } else {
                out.add(Run(tok.text, isJa))
            }
        }
        return out
    }
}
