package com.plankton.one102.domain

/**
 * 常见浮游动物俗名、简称与同物异名规范化映射表：
 * 提升语音/口语批量录入和历史旧表导入的物种匹配命中率。
 */
object SpeciesSynonymNormalizer {
    private val BUILTIN_SYNONYMS: Map<String, String> = mapOf(
        "无节幼虫" to "无节幼体",
        "剑水蚤无节幼体" to "无节幼体",
        "桡足类无节幼体" to "无节幼体",
        "桡足幼体" to "无节幼体",
        "针簇多肢轮" to "针簇多肢轮虫",
        "长肢多肢轮" to "长肢多肢轮虫",
        "真翅多肢轮" to "真翅多肢轮虫",
        "螺形龟甲轮" to "螺形龟甲轮虫",
        "矩形龟甲轮" to "矩形龟甲轮虫",
        "曲腿龟甲轮" to "曲腿龟甲轮虫",
        "萼花臂尾轮" to "萼花臂尾轮虫",
        "角突臂尾轮" to "角突臂尾轮虫",
        "剪形臂尾轮" to "剪形臂尾轮虫",
        "前节晶囊轮" to "前节晶囊轮虫",
        "广布中剑" to "广布中剑水蚤",
        "温剑水蚤" to "温剑水蚤属",
        "汤匙华哲" to "汤匙华哲水蚤",
        "长额象鼻蚤" to "长额象鼻溞",
        "短尾秀体蚤" to "短尾秀体溞",
        "钩足平直蚤" to "钩足平直溞",
        "圆形盘肠蚤" to "圆形盘肠溞",
        "象鼻蚤" to "长额象鼻溞",
        "砂壳虫" to "湖沼砂壳虫",
        "麻铃虫" to "淡水麻铃虫",
    )

    fun normalize(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return t
        return BUILTIN_SYNONYMS[t] ?: t
    }
}
