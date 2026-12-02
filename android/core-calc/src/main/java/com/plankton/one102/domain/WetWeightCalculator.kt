package com.plankton.one102.domain

import kotlin.math.PI
import kotlin.math.pow

enum class WetWeightModel(val label: String, val hint: String) {
    Ellipsoid("椭球体（常见轮虫/原生）", "输入体长 L 与体宽 W（单位 μm），V = π/6 × L × W²"),
    Cylinder("圆柱体（管状/柱状体）", "输入体长 L 与直径 W（单位 μm），V = π/4 × L × W²"),
    Sphere("球体（球形原生动物）", "输入直径 L（单位 μm），V = π/6 × L³"),
    Cone("圆锥体（锥形轮虫等）", "输入高度 L 与底径 W（单位 μm），V = π/12 × L × W²"),
    CladoceraPower("枝角类体长经验公式", "输入体长 L（单位 mm），经典幂函数 W = 0.052 × L^3.012"),
    CopepodaPower("桡足类体长经验公式", "输入体长 L（单位 mm），经典幂函数 W = 0.055 × L^2.73"),
}

/**
 * 体长/体积 → 平均湿重（mg/个）换算器。
 * 几何模型按浮游动物平均密度 ρ ≈ 1.0 g/cm³（1 μm³ = 10⁻⁹ mg）换算。
 */
fun calculateWetWeightMg(
    model: WetWeightModel,
    length: Double,
    width: Double? = null,
    densityGPerCm3: Double = 1.0,
): Double? {
    if (!length.isFinite() || length <= 0.0) return null
    val rho = densityGPerCm3.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    return when (model) {
        WetWeightModel.Ellipsoid -> {
            val w = width?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val volUm3 = (PI / 6.0) * length * w * w
            volUm3 * 1e-9 * rho
        }
        WetWeightModel.Cylinder -> {
            val w = width?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val volUm3 = (PI / 4.0) * length * w * w
            volUm3 * 1e-9 * rho
        }
        WetWeightModel.Sphere -> {
            val volUm3 = (PI / 6.0) * length * length * length
            volUm3 * 1e-9 * rho
        }
        WetWeightModel.Cone -> {
            val w = width?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val volUm3 = (PI / 12.0) * length * w * w
            volUm3 * 1e-9 * rho
        }
        WetWeightModel.CladoceraPower -> {
            // 输入体长 L（mm），输出湿重（mg/个）
            0.052 * length.pow(3.012)
        }
        WetWeightModel.CopepodaPower -> {
            // 输入体长 L（mm），输出湿重（mg/个）
            0.055 * length.pow(2.73)
        }
    }.takeIf { it.isFinite() && it > 0.0 }
}
