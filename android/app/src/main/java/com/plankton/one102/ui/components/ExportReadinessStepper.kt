package com.plankton.one102.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 导出前轻量三步就绪进度条（① 点位体积 → ② 物种与湿重 → ③ 准备导出），
 * 让用户一眼看清数据缺口，避免漏填浓缩体积或平均湿重就导出。
 */
@Composable
fun ExportReadinessStepper(
    pointCount: Int,
    missingVc: Int,
    speciesCount: Int,
    missingWetWeight: Int,
    missingTaxonomy: Int,
    completenessScore: Int,
    modifier: Modifier = Modifier,
) {
    val step1Ok = pointCount > 0 && missingVc == 0
    val step2Ok = speciesCount > 0 && missingWetWeight == 0 && missingTaxonomy == 0
    val step3Ok = step1Ok && step2Ok && completenessScore >= 100

    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("导出就绪进度", style = MaterialTheme.typography.titleSmall)
                Text(
                    "完整度 $completenessScore%",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (step3Ok) Color(0xFF34C759) else Color(0xFFFF9500),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StepBadge(
                    number = "1",
                    title = "点位体积",
                    detail = if (pointCount == 0) "待添加" else if (missingVc == 0) "${pointCount}点完整" else "缺${missingVc}个Vc",
                    ok = step1Ok,
                    modifier = Modifier.weight(1f),
                )
                StepBadge(
                    number = "2",
                    title = "物种湿重",
                    detail = when {
                        speciesCount == 0 -> "待录入"
                        missingWetWeight > 0 -> "缺${missingWetWeight}湿重"
                        missingTaxonomy > 0 -> "缺${missingTaxonomy}分类"
                        else -> "${speciesCount}种完整"
                    },
                    ok = step2Ok,
                    modifier = Modifier.weight(1f),
                )
                StepBadge(
                    number = "3",
                    title = "表格导出",
                    detail = if (step3Ok) "已就绪" else "可导出(有缺项)",
                    ok = step3Ok,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StepBadge(
    number: String,
    title: String,
    detail: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
) {
    val dotColor = if (ok) Color(0xFF34C759) else Color(0xFFFF9500)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(dotColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (ok) "✓" else number,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = dotColor,
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            detail,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else dotColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
