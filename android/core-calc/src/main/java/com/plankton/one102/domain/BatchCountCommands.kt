package com.plankton.one102.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

sealed interface BatchCountCommand {
    val raw: String

    data class SetCount(
        override val raw: String,
        val pointToken: String?,
        val speciesToken: String,
        val value: Int,
    ) : BatchCountCommand

    data class DeltaCount(
        override val raw: String,
        val pointToken: String?,
        val speciesToken: String,
        val delta: Int,
    ) : BatchCountCommand

    /**
     * 删除物种：
     * - pointToken!=null：把该点位的计数置 0
     * - pointToken==null：从数据集移除该物种（危险操作，建议 UI 二次确认）
     */
    data class DeleteSpecies(
        override val raw: String,
        val pointToken: String?,
        val speciesToken: String,
    ) : BatchCountCommand

    /** 新增点位（可选浓缩体积/原水体积） */
    data class AddPoint(
        override val raw: String,
        val pointToken: String,
        val vc: Double? = null,
        val vo: Double? = null,
    ) : BatchCountCommand

    /** 修改点位浓缩体积/原水体积 */
    data class UpdatePointVolume(
        override val raw: String,
        val pointToken: String?,
        val vc: Double? = null,
        val vo: Double? = null,
    ) : BatchCountCommand
}

data class BatchParseResult(
    val commands: List<BatchCountCommand>,
    val errors: List<String> = emptyList(),
)

private val CN_NUM_CHARS = """[\d一二三四五六七八九十百千两俩零]+"""

private fun normalizeText(s: String): String {
    return s.trim()
        .replace('\u3000', ' ')
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(Regex("""[。；;]+"""), "\n")
}

private fun splitClauses(input: String): List<String> {
    val normalized = normalizeText(input)
    return normalized
        .split("\n")
        .flatMap { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank()) return@flatMap emptyList()
            // 保留 "S1: 物种A 5, 物种B 3" 的点位前缀，拆分逗号后的多项
            val colonMatch = Regex("""^([^\s,，:：]{1,18})\s*[:：]\s*(.+)$""").matchEntire(line)
            if (colonMatch != null) {
                val left = colonMatch.groupValues[1].trim()
                val right = colonMatch.groupValues[2].trim()
                val subParts = right.split(Regex("""[,，、]+""")).map { it.trim() }.filter { it.isNotBlank() }
                if (subParts.size >= 2) {
                    return@flatMap listOf("点位：$left") + subParts
                }
            }
            line.split(Regex("""[,，]+|(?=然后)|(?=并且)|(?=同时)|(?=另外)|(?=顺便)|(?=还有)"""))
        }
        .map { it.trim().trim(',', '，', '。', ';', '；', '、') }
        .filter { it.isNotBlank() }
}

private fun cleanSpeciesToken(s: String): String {
    val cleaned = s.trim()
        .removePrefix("把")
        .removePrefix("将")
        .removePrefix("物种")
        .removePrefix("一个")
        .removeSuffix("物种")
        .replace("的个数", "")
        .replace("的数量", "")
        .replace("的计数", "")
        .replace("个数", "")
        .replace("数量", "")
        .replace("计数", "")
        .trim()
        .trim('：', ':', '。', '，', ',', '；', ';', '的')
        .trim()
    return SpeciesSynonymNormalizer.normalize(cleaned)
}

private fun cleanPointToken(s: String?): String? {
    val t = s?.trim()
        ?.removePrefix("在")
        ?.removePrefix("把")
        ?.removePrefix("将")
        ?.removePrefix("点位")
        ?.removePrefix("采样点")
        ?.removeSuffix("点位")
        ?.removeSuffix("采样点")
        ?.trim('：', ':', '的', ' ')
        ?.takeIf { it.isNotBlank() }
    return t
}

private fun looksLikePointPrefix(token: String): Boolean {
    val t = token.trim()
    if (t.isBlank()) return false
    if (Regex("""^[A-Za-z]{1,4}\d{1,3}(?:[-_.#]\d+(?:\.\d+)?)?$""").matches(t)) return true
    if (Regex("""^\d{1,3}(?:-\d+(?:\.\d+)?)?[#号点位站]?$""").matches(t)) return true
    if (Regex("""^[一二三四五六七八九十两]{1,3}号(?:点位?|采样点)?$""").matches(t)) return true
    if (t.contains("点位") || t.contains("采样点") || t.contains("当前点") || t.contains("本点")) return true
    return false
}

fun parseBatchCountCommands(input: String): BatchParseResult {
    val clauses = splitClauses(input)
    val cmds = mutableListOf<BatchCountCommand>()
    val errors = mutableListOf<String>()
    var contextPoint: String? = null

    fun addError(raw: String, msg: String) {
        errors += "「$raw」：$msg"
    }

    for (rawClause in clauses) {
        val clause = rawClause.trim()
            .removePrefix("然后").removePrefix("并且").removePrefix("同时").removePrefix("另外").removePrefix("顺便").removePrefix("还有")
            .trim()
        if (clause.isBlank()) continue

        // 0. 纯点位上下文切换（例如 "点位：SS1" / "[SS1]" / "切换点位S2"）
        val switchPtMatch = Regex("""^(?:切换(?:到)?|进入)?(?:点位|采样点|站点)\s*[:：=]?\s*([^\s,，:：]+)$""").matchEntire(clause)
        if (switchPtMatch != null) {
            contextPoint = cleanPointToken(switchPtMatch.groupValues[1])
            continue
        }
        val bracketPtMatch = Regex("""^[\[【]([^\]】]+)[\]】]$""").matchEntire(clause)
        if (bracketPtMatch != null) {
            contextPoint = cleanPointToken(bracketPtMatch.groupValues[1])
            continue
        }

        // 1. 新增点位（可选浓缩体积/原水体积）
        val addPtMatch = Regex("""^(?:新增|添加|新建|创建)(?:采样点|点位|站点)\s*([^\s,，(（]+)(.*)$""").matchEntire(clause)
        if (addPtMatch != null) {
            val pt = cleanPointToken(addPtMatch.groupValues[1])
            val rest = addPtMatch.groupValues[2]
            val vc = Regex("""(?i)(?:浓缩体积|浓缩|vc)\s*[:：=为]?\s*(\d+(?:\.\d+)?)""").find(rest)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            val vo = Regex("""(?i)(?:原水体积|原水|采水|vo)\s*[:：=为]?\s*(\d+(?:\.\d+)?)""").find(rest)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (pt.isNullOrBlank()) {
                addError(rawClause, "未识别到点位名称")
            } else {
                contextPoint = pt
                cmds += BatchCountCommand.AddPoint(rawClause, pt, vc, vo)
            }
            continue
        }

        // 2. 设置浓缩体积 / 原水体积
        if (clause.contains("浓缩") || clause.contains("原水") || clause.contains("采水") ||
            Regex("""(?i)\b(?:vc|vo)\b""").containsMatchIn(clause)
        ) {
            val vc = Regex("""(?i)(?:浓缩体积|浓缩|vc)\s*(?:改为|改成|设为|设置为|调成|为|=|:|：)?\s*(\d+(?:\.\d+)?)\s*(?:ml|毫升)?""")
                .find(clause)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            val vo = Regex("""(?i)(?:原水体积|原水|采水|vo)\s*(?:改为|改成|设为|设置为|调成|为|=|:|：)?\s*(\d+(?:\.\d+)?)\s*(?:l|升)?""")
                .find(clause)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            if (vc != null || vo != null) {
                val ptPrefix = Regex("""^(?:把|将)?(.+?)(?:的)?(?:浓缩|原水|采水|vc|vo)""", RegexOption.IGNORE_CASE)
                    .find(clause)?.groupValues?.getOrNull(1)?.let { cleanPointToken(it) }
                val targetPt = ptPrefix ?: contextPoint
                if (ptPrefix != null) contextPoint = ptPrefix
                cmds += BatchCountCommand.UpdatePointVolume(rawClause, targetPt, vc, vo)
                continue
            }
        }

        // 3. 清零 / 归零
        val clearMatch = Regex("""^(?:把|将)?(?:(?<point>[^的]{1,20})的)?(?<species>.+?)(?:的)?(?:计数|个数|数量)?(?:清零|归零|置零|置为0|置0)$""").matchEntire(clause)
        if (clearMatch != null) {
            val pt = cleanPointToken(clearMatch.groups["point"]?.value) ?: contextPoint
            val sp = cleanSpeciesToken(clearMatch.groups["species"]?.value.orEmpty())
            if (sp.isBlank()) addError(rawClause, "未识别到物种名称")
            else cmds += BatchCountCommand.SetCount(rawClause, pt, sp, 0)
            continue
        }

        // 4. 显式设置计数（支持 改为/改成/设置为/设为/调成/变成/改为是/=/为）
        val setMatch = Regex(
            pattern = """^(?:把|将)?(?:(?<point>[^的]{1,20})的)?(?<species>.+?)(?:的)?(?:计数|个数|数量)?\s*(?:改为|改成|设置为|设为|调成|变成|记为|记作|=|为)\s*(?<num>[-+]?$CN_NUM_CHARS)\s*(?:个|只|条|ind)?$""",
        ).matchEntire(clause)
        if (setMatch != null) {
            val explicitPt = cleanPointToken(setMatch.groups["point"]?.value)
            val pt = explicitPt ?: contextPoint
            if (explicitPt != null) contextPoint = explicitPt
            val species = cleanSpeciesToken(setMatch.groups["species"]?.value.orEmpty())
            val n = parseIntSmart(setMatch.groups["num"]?.value.orEmpty())
            if (species.isBlank()) addError(rawClause, "未识别到物种名称")
            else cmds += BatchCountCommand.SetCount(rawClause, pt, species, n)
            continue
        }

        // 5. 增减计数（支持 增加/加上/加/多/+ 与 减少/减去/减/少/-）
        val deltaMatch = Regex(
            pattern = """^(?:把|将)?(?:(?<point>[^的]{1,20})的)?(?<species>.+?)(?:的)?(?:计数|个数|数量)?\s*(?<op>增加|加上|加|多|\+|减少|减去|减|少|-)\s*(?<num>$CN_NUM_CHARS)?\s*(?:个|只|条)?$""",
        ).matchEntire(clause)
        if (deltaMatch != null) {
            val explicitPt = cleanPointToken(deltaMatch.groups["point"]?.value)
            val pt = explicitPt ?: contextPoint
            if (explicitPt != null) contextPoint = explicitPt
            val species = cleanSpeciesToken(deltaMatch.groups["species"]?.value.orEmpty())
            val op = deltaMatch.groups["op"]?.value.orEmpty()
            val numRaw = deltaMatch.groups["num"]?.value
            val n = if (numRaw.isNullOrBlank()) 1 else parseIntSmart(numRaw)
            val delta = if (op.contains("减") || op.contains("少") || op == "-") -abs(n) else abs(n)
            if (species.isBlank()) addError(rawClause, "未识别到物种名称")
            else cmds += BatchCountCommand.DeltaCount(rawClause, pt, species, delta)
            continue
        }

        // 6. 在某点位新增/添加物种（可选数量）
        val addAtPointMatch = Regex(
            pattern = """^(?:在)?(?<point>[^，,。；;]{1,20}?)(?:点位|采样点|点)?(?:新增|添加|增加)(?:物种)?(?<species>[^，,。；;]+?)(?<num>$CN_NUM_CHARS)?(?:个|只|条)?$""",
        ).matchEntire(clause)
        if (addAtPointMatch != null) {
            val pt = cleanPointToken(addAtPointMatch.groups["point"]?.value) ?: contextPoint
            if (pt != null) contextPoint = pt
            val species = cleanSpeciesToken(addAtPointMatch.groups["species"]?.value.orEmpty())
            val n = addAtPointMatch.groups["num"]?.value?.let { parseIntSmart(it) } ?: 1
            if (species.isBlank()) addError(rawClause, "未识别到物种名称")
            else cmds += BatchCountCommand.DeltaCount(rawClause, pt, species, abs(n))
            continue
        }

        // 7. 删除物种
        val delMatch = Regex("""^(?:删除|移除|删掉|去掉)(?:(?<point>[^的]{1,20})的)?(?<species>.+)$""").matchEntire(clause)
        if (delMatch != null) {
            val pt = cleanPointToken(delMatch.groups["point"]?.value)
            val speciesList = delMatch.groups["species"]?.value.orEmpty()
                .split('、', '，', ',', '和', '及')
                .map { cleanSpeciesToken(it) }
                .filter { it.isNotBlank() }
            if (speciesList.isEmpty()) addError(rawClause, "未识别到物种名称")
            else speciesList.forEach { sp -> cmds += BatchCountCommand.DeleteSpecies(rawClause, pt, sp) }
            continue
        }

        // 8. 极简三段式："SS1 萼花臂尾轮虫 12" 或 "萼花臂尾轮虫 12 SS1"
        val spaceTokens = clause.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (spaceTokens.size == 3) {
            val t0 = spaceTokens[0]
            val t1 = spaceTokens[1]
            val t2 = spaceTokens[2]
            val n2 = Regex("""^($CN_NUM_CHARS)(?:个|只|条)?$""").matchEntire(t2)?.groupValues?.getOrNull(1)
            val n1 = Regex("""^($CN_NUM_CHARS)(?:个|只|条)?$""").matchEntire(t1)?.groupValues?.getOrNull(1)
            if (n2 != null && looksLikePointPrefix(t0)) {
                val pt = cleanPointToken(t0)
                if (pt != null) contextPoint = pt
                val sp = cleanSpeciesToken(t1)
                if (sp.isNotBlank()) {
                    cmds += BatchCountCommand.SetCount(rawClause, pt, sp, parseIntSmart(n2))
                    continue
                }
            } else if (n1 != null && looksLikePointPrefix(t2)) {
                val pt = cleanPointToken(t2)
                if (pt != null) contextPoint = pt
                val sp = cleanSpeciesToken(t0)
                if (sp.isNotBlank()) {
                    cmds += BatchCountCommand.SetCount(rawClause, pt, sp, parseIntSmart(n1))
                    continue
                }
            }
        }

        // 9. 极简两段式（最常见口语/手记）："萼花臂尾轮虫 12" / "萼花臂尾轮虫：5个" / "萼花臂尾轮虫=8"
        val twoPartMatch = Regex("""^(?<species>.+?)\s*(?:[:：=×xX\*]|\s+)\s*(?<num>$CN_NUM_CHARS)\s*(?:个|只|条|ind)?$""").matchEntire(clause)
        if (twoPartMatch != null) {
            val rawSp = twoPartMatch.groups["species"]?.value.orEmpty().trim()
            val n = parseIntSmart(twoPartMatch.groups["num"]?.value.orEmpty())
            val parts = rawSp.split(Regex("""\s+"""), limit = 2)
            val (pt, sp) = if (parts.size == 2 && looksLikePointPrefix(parts[0])) {
                val p = cleanPointToken(parts[0])
                if (p != null) contextPoint = p
                p to cleanSpeciesToken(parts[1])
            } else {
                contextPoint to cleanSpeciesToken(rawSp)
            }
            if (sp.isNotBlank()) {
                cmds += BatchCountCommand.SetCount(rawClause, pt, sp, n)
                continue
            }
        }

        addError(rawClause, "未识别到可执行指令（支持：物种 数量 / 点位 物种 数量 / 改为·改成 / 加·减 / 清零 / 浓缩体积）")
    }

    return BatchParseResult(commands = cmds, errors = errors)
}

/**
 * 尽量把“1/一/两/俩/十/二十三/两百”等解析为 Int。
 * 范围：0~99999。
 */
fun parseIntSmart(input: String): Int {
    val s = input.trim()
    if (s.isEmpty()) return 0
    s.toIntOrNull()?.let { return it.coerceIn(0, 99999) }

    val map = mapOf(
        '零' to 0,
        '一' to 1,
        '二' to 2,
        '两' to 2,
        '俩' to 2,
        '三' to 3,
        '四' to 4,
        '五' to 5,
        '六' to 6,
        '七' to 7,
        '八' to 8,
        '九' to 9,
    )
    fun digit(c: Char): Int? = map[c]

    var result = 0
    var current = 0
    var hasAny = false

    fun flush(unit: Int) {
        hasAny = true
        current = if (current == 0) 1 else current
        result += current * unit
        current = 0
    }

    for (c in s) {
        when (c) {
            '十' -> flush(10)
            '百' -> flush(100)
            '千' -> flush(1000)
            else -> {
                val d = digit(c)
                if (d != null) {
                    hasAny = true
                    current = current * 10 + d
                }
            }
        }
    }
    result += current
    if (!hasAny) return 0
    return result.coerceIn(0, 99999)
}

data class NameCorrection(
    val raw: String,
    val canonical: String,
    val score: Double,
)

private fun normalizeNameToken(name: String): String {
    return name.trim()
        .lowercase()
        .replace(Regex("""[\s·•\-\(\)（）【】\[\]{}，,。.;；:：'"]+"""), "")
}

private fun levenshtein(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    val n = a.length
    val m = b.length
    val dp = IntArray(m + 1) { it }
    for (i in 1..n) {
        var prev = dp[0]
        dp[0] = i
        for (j in 1..m) {
            val tmp = dp[j]
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            dp[j] = min(
                min(dp[j] + 1, dp[j - 1] + 1),
                prev + cost,
            )
            prev = tmp
        }
    }
    return dp[m]
}

fun bestCanonicalName(raw: String, candidates: Collection<String>): NameCorrection? {
    val q = raw.trim()
    if (q.isEmpty()) return null
    if (candidates.contains(q)) return NameCorrection(raw = raw, canonical = q, score = 1.0)

    val qn = normalizeNameToken(q)
    if (qn.isEmpty()) return null

    var best: String? = null
    var bestScore = 0.0
    for (c in candidates) {
        val cn = normalizeNameToken(c)
        if (cn.isEmpty()) continue
        if (cn == qn) {
            return NameCorrection(raw = raw, canonical = c, score = 0.98)
        }
        val maxLen = max(cn.length, qn.length).coerceAtLeast(1)
        val dist = levenshtein(qn, cn)
        val score = 1.0 - (dist.toDouble() / maxLen.toDouble())
        if (score > bestScore) {
            bestScore = score
            best = c
        }
    }
    if (best == null) return null
    return NameCorrection(raw = raw, canonical = best, score = bestScore.coerceIn(0.0, 1.0))
}
