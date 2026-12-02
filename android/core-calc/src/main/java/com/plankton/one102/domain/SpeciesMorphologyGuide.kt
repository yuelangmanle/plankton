package com.plankton.one102.domain

/**
 * 离线浮游动物形态与镜检鉴别速查库：
 * 覆盖四大类通则与常见淡水属种的关键鉴别要点、典型体长范围及易混种提示，镜检时无需联网即可核对。
 */
data class MorphologyHint(
    val title: String,
    val group: String,
    val bodyLengthUm: String,
    val keyFeatures: String,
    val confusableWith: String,
)

object SpeciesMorphologyGuide {
    private val ENTRIES: List<MorphologyHint> = listOf(
        MorphologyHint(
            title = "砂壳虫属（Difflugia / 湖沼砂壳虫、尖顶砂壳虫）",
            group = "原生动物",
            bodyLengthUm = "60–220 μm",
            keyFeatures = "表壳由细砂粒或硅藻碎片胶结而成，呈梨形、卵形或坛形；口孔位于前端，常呈圆形或梅花状。",
            confusableWith = "易与表壳虫（几丁质透明壳、无明显砂粒）混淆。",
        ),
        MorphologyHint(
            title = "表壳虫属（Arcella / 半圆表壳虫）",
            group = "原生动物",
            bodyLengthUm = "45–150 μm",
            keyFeatures = "壳体呈半球形或盘状，黄褐色半透明几丁质，表面常具蜂窝状纹饰，腹面中央具圆形内陷口孔。",
            confusableWith = "易与砂壳虫（壳表粘附砂粒）混淆。",
        ),
        MorphologyHint(
            title = "麻铃虫 / 似铃壳虫（Tintinnopsis）",
            group = "原生动物",
            bodyLengthUm = "50–180 μm",
            keyFeatures = "钟形或筒形壳体，表面黏附细砂粒，前端开口宽大，后端钝圆或略尖；镜检多见空壳或收缩纤毛体。",
            confusableWith = "易与小型砂壳虫混淆，但麻铃虫口缘较宽且呈筒状。",
        ),
        MorphologyHint(
            title = "龟甲轮虫属（Keratella / 螺形龟甲轮虫、矩形龟甲轮虫、曲腿龟甲轮虫）",
            group = "轮虫类",
            bodyLengthUm = "110–260 μm",
            keyFeatures = "背甲具明显多边形网纹，前端具 6 根棘刺，无足；螺形龟甲轮虫后端具 1 根中刺，矩形龟甲轮虫后端具 2 根侧刺。",
            confusableWith = "易与臂尾轮虫（具可伸缩的分节足）混淆。",
        ),
        MorphologyHint(
            title = "臂尾轮虫属（Brachionus / 萼花、角突、剪形臂尾轮虫）",
            group = "轮虫类",
            bodyLengthUm = "150–450 μm",
            keyFeatures = "被甲坚硬呈盾形或卵形，前缘具 2/4/6 根前棘，具长而能伸缩的分节足及 2 趾；常携卵囊。",
            confusableWith = "易与龟甲轮虫混淆，看是否有足及前棘形态即可区分。",
        ),
        MorphologyHint(
            title = "多肢轮虫属（Polyarthra / 针簇、长肢、真翅多肢轮虫）",
            group = "轮虫类",
            bodyLengthUm = "90–180 μm",
            keyFeatures = "体呈长方形或桶状、无被甲、无足；体侧具 4 束剑状或羽状附肢（桨状鳍），镜下常呈跳跃式游动。",
            confusableWith = "固定后附肢易贴体，需调细准焦螺旋确认侧翼附肢。",
        ),
        MorphologyHint(
            title = "晶囊轮虫属（Asplanchna / 前节晶囊轮虫）",
            group = "轮虫类",
            bodyLengthUm = "450–1200 μm",
            keyFeatures = "轮虫中体型最大类群之一，囊状高度透明、无被甲、无足无肛门，内脏清晰可见，咀嚼器钳状。",
            confusableWith = "易被误认为气泡或大型原生动物，注意内部钳状咀嚼器。",
        ),
        MorphologyHint(
            title = "象鼻溞属（Bosmina / 长额象鼻溞）",
            group = "枝角类",
            bodyLengthUm = "300–600 μm",
            keyFeatures = "第一触角细长弯向腹后方，酷似象鼻；壳瓣后腹角具明显壳刺，复眼较大位于头部前端。",
            confusableWith = "易与盘肠溞混淆，象鼻溞第一触角显著突出成“象鼻状”。",
        ),
        MorphologyHint(
            title = "秀体溞属（Diaphanosoma / 短尾秀体溞）",
            group = "枝角类",
            bodyLengthUm = "600–1200 μm",
            keyFeatures = "体长椭圆形、透明，头部无吻，第二触角粗壮有力（游泳用），无壳刺。",
            confusableWith = "易与溞属（具明显尾刺）混淆。",
        ),
        MorphologyHint(
            title = "平直溞 / 盘肠溞（Pleuroxus / Chydorus）",
            group = "枝角类",
            bodyLengthUm = "250–550 μm",
            keyFeatures = "体型圆润或卵圆形，头部具弯钩状或尖细的吻，常贴附底质或水草。",
            confusableWith = "与象鼻溞的区别在于吻部紧贴且第一触角短小不呈象鼻状。",
        ),
        MorphologyHint(
            title = "剑水蚤类（Mesocyclops / Thermocyclops / 广布中剑水蚤、温剑水蚤）",
            group = "桡足类",
            bodyLengthUm = "700–1500 μm",
            keyFeatures = "体分头胸部与腹部，呈倒梨形；第一触角长度一般不超过头胸部末端；雌体具 2 个对称卵囊。",
            confusableWith = "易与哲水蚤混淆（哲水蚤第一触角极长，常超过体长且雌体仅 1 个卵囊）。",
        ),
        MorphologyHint(
            title = "哲水蚤类（Sinocalanus / 汤匙华哲水蚤）",
            group = "桡足类",
            bodyLengthUm = "1000–1800 μm",
            keyFeatures = "体形细长流线型，第一触角极长（常达尾叉甚至超体长），雌体腹部仅携带 1 个中央卵囊。",
            confusableWith = "易与剑水蚤混淆，看第一触角长度和卵囊个数（1个 vs 2个）。",
        ),
        MorphologyHint(
            title = "无节幼体（Nauplii）",
            group = "桡足类",
            bodyLengthUm = "100–350 μm",
            keyFeatures = "桡足类早期幼体，体呈卵圆形不分节，仅具 3 对附肢（第一触角、第二触角、大颚）和 1 个红色单眼。",
            confusableWith = "易与大型轮虫混淆，关键区分点为 3 对分节羽状刚毛附肢。",
        ),
    )

    private val GROUP_FALLBACK: Map<String, MorphologyHint> = mapOf(
        "原生动物" to MorphologyHint(
            title = "原生动物通用镜检要点",
            group = "原生动物",
            bodyLengthUm = "20–250 μm",
            keyFeatures = "单细胞微型浮游动物，常见肉足虫（具砂壳/表壳）与纤毛虫（具口围带纤毛）；建议 100×–200× 镜检。",
            confusableWith = "注意与有机碎屑或小型藻类区分，确认对称结构或壳口形态。",
        ),
        "轮虫类" to MorphologyHint(
            title = "轮虫类通用镜检要点",
            group = "轮虫类",
            bodyLengthUm = "80–500 μm",
            keyFeatures = "前端具纤毛轮盘，内部具几丁质咀嚼器（轮虫独有鉴别器官），多数具透明被甲及棘刺。",
            confusableWith = "收缩成团时可寻找内部咀嚼器以确认属于轮虫。",
        ),
        "枝角类" to MorphologyHint(
            title = "枝角类通用镜检要点",
            group = "枝角类",
            bodyLengthUm = "250–2000 μm",
            keyFeatures = "双瓣透明几丁质壳包裹躯干，头部具 1 个黑色大型复眼，第二触角分两支发达用于划水。",
            confusableWith = "大型个体计数时注意先 40× 扫全片，避免漏计导致生物量低估。",
        ),
        "桡足类" to MorphologyHint(
            title = "桡足类通用镜检要点",
            group = "桡足类",
            bodyLengthUm = "120–2000 μm",
            keyFeatures = "身体明显分节，具单眼、长第一触角与尾叉；包含哲水蚤、剑水蚤、猛水蚤及无节幼体。",
            confusableWith = "无节幼体（不分节、3对附肢）与成体（分节、尾叉）均归入桡足类统计。",
        ),
    )

    fun lookup(nameCn: String, lvl1: String = ""): MorphologyHint? {
        val q = nameCn.trim()
        if (q.isNotEmpty()) {
            ENTRIES.firstOrNull { entry ->
                val keywords = entry.title.replace("（", "|").replace("）", "|")
                    .replace("、", "|").replace("/", "|").replace(" ", "")
                    .split("|").filter { it.length >= 2 }
                keywords.any { kw -> q.contains(kw, ignoreCase = true) || kw.contains(q, ignoreCase = true) }
            }?.let { return it }
        }
        val normGroup = normalizeLvl1Name(lvl1)
        return GROUP_FALLBACK[normGroup]
    }
}
