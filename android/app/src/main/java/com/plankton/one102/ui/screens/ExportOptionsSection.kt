package com.plankton.one102.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.plankton.one102.domain.ExcelMetadataConfig
import com.plankton.one102.domain.ExportTableSelection
import com.plankton.one102.domain.Settings
import com.plankton.one102.ui.components.GlassCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun currentMetadataTimestamp(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date())

@Composable
internal fun ExportFormatAndTableSelectionCard(
    settings: Settings,
    busy: Boolean,
    onUpdateSettings: (Settings) -> Unit,
    onBatchExportSelected: () -> Unit,
) {
    val sel = settings.exportTableSelection
    val enabledCount = sel.enabledCount()

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("一键导出方案预设", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        onUpdateSettings(
                            settings.copy(
                                exportWithFormatting = true,
                                exportTableSelection = ExportTableSelection(
                                    table1 = true,
                                    table2 = true,
                                    simpleTable1 = false,
                                    simpleTable2 = false,
                                    wetWeight = true,
                                ),
                                excelMetadata = settings.excelMetadata.copy(cleanMetadata = true),
                            ),
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("汇报套装", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    onClick = {
                        onUpdateSettings(
                            settings.copy(
                                exportWithFormatting = false,
                                exportTableSelection = ExportTableSelection(
                                    table1 = true,
                                    table2 = true,
                                    simpleTable1 = false,
                                    simpleTable2 = false,
                                    wetWeight = true,
                                ),
                            ),
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("科研纯数据", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    onClick = {
                        onUpdateSettings(
                            settings.copy(
                                exportTableSelection = ExportTableSelection(
                                    table1 = true,
                                    table2 = true,
                                    simpleTable1 = true,
                                    simpleTable2 = true,
                                    wetWeight = true,
                                ),
                            ),
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("全表开启", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium) }
            }

            Text("导出格式与表格开关", style = MaterialTheme.typography.titleSmall)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("导出带格式表格", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (settings.exportWithFormatting) {
                            "当前：带格式（保留模板字体、边框、颜色与合并单元格）"
                        } else {
                            "当前：纯数据无格式（无样式/无合并单元格，适合导入 R/Python/SPSS）"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    )
                }
                Switch(
                    checked = settings.exportWithFormatting,
                    onCheckedChange = { onUpdateSettings(settings.copy(exportWithFormatting = it)) },
                )
            }

            Text(
                "选择需要导出的表格（下方对应卡片会同步显示，也可一键批量导出到同一目录）：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            )

            fun updateSel(next: ExportTableSelection) {
                onUpdateSettings(settings.copy(exportTableSelection = next))
            }

            TableSwitchRow("表1.xlsx（计数 / 密度 / 生物量 / 多样性）", sel.table1) { updateSel(sel.copy(table1 = it)) }
            TableSwitchRow("表2.xlsx（分布 / 密度 / 生物量 / 优势度 / 多样性）", sel.table2) { updateSel(sel.copy(table2 = it)) }
            TableSwitchRow("表1简表.xlsx（四大类 + 物种）", sel.simpleTable1) { updateSel(sel.copy(simpleTable1 = it)) }
            TableSwitchRow("表2简表.xlsx（四大类 + 物种）", sel.simpleTable2) { updateSel(sel.copy(simpleTable2 = it)) }
            TableSwitchRow("平均湿重表.xlsx（数据集湿重 + 湿重库参考）", sel.wetWeight) { updateSel(sel.copy(wetWeight = it)) }

            Button(
                enabled = !busy && enabledCount > 0,
                onClick = onBatchExportSelected,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (enabledCount > 0) "一键导出已开启的 $enabledCount 份表格（选择目录）" else "请至少开启一个表格")
            }
        }
    }
}

@Composable
private fun TableSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun ExcelMetadataSettingsCard(
    settings: Settings,
    onUpdateSettings: (Settings) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val meta = settings.excelMetadata

    fun updateMeta(transform: (ExcelMetadataConfig) -> ExcelMetadataConfig) {
        onUpdateSettings(settings.copy(excelMetadata = transform(meta)))
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("元数据清理与自定义属性", style = MaterialTheme.typography.titleSmall)
                    val summary = buildString {
                        append(if (meta.cleanMetadata) "已开启元数据清理" else "默认保留系统属性")
                        if (meta.author.isNotBlank()) append(" · 作者=${meta.author}")
                        if (meta.createdAt.isNotBlank()) append(" · 创建=${meta.createdAt}")
                        if (meta.modifiedAt.isNotBlank()) append(" · 修改=${meta.modifiedAt}")
                    }
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                )
            }

            if (expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("导出前清理原文件元数据", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "清除模板自带作者、软件名（Apache POI）、默认时间与自定义属性。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                        )
                    }
                    Switch(
                        checked = meta.cleanMetadata,
                        onCheckedChange = { checked -> updateMeta { it.copy(cleanMetadata = checked) } },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("不写入内部库版本自定义属性", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "关闭后会在 Excel 自定义属性中记录分类/湿重/别名库版本。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                        )
                    }
                    Switch(
                        checked = meta.stripLibraryCustomProps || meta.cleanMetadata,
                        enabled = !meta.cleanMetadata,
                        onCheckedChange = { checked -> updateMeta { it.copy(stripLibraryCustomProps = checked) } },
                    )
                }

                Text(
                    "可选自定义写入（留空则不写入该项；日期格式如 2026-12-01 或 2026-12-01 18:30）：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = meta.author,
                        onValueChange = { v -> updateMeta { it.copy(author = v) } },
                        singleLine = true,
                        label = { Text("作者") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = meta.lastModifiedBy,
                        onValueChange = { v -> updateMeta { it.copy(lastModifiedBy = v) } },
                        singleLine = true,
                        label = { Text("最后修改人") },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = meta.createdAt,
                        onValueChange = { v -> updateMeta { it.copy(createdAt = v) } },
                        singleLine = true,
                        label = { Text("创建日期") },
                        placeholder = { Text("2026-12-01 09:00") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = meta.modifiedAt,
                        onValueChange = { v -> updateMeta { it.copy(modifiedAt = v) } },
                        singleLine = true,
                        label = { Text("编辑/修改日期") },
                        placeholder = { Text("2026-12-01 18:30") },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = meta.title,
                        onValueChange = { v -> updateMeta { it.copy(title = v) } },
                        singleLine = true,
                        label = { Text("文档标题") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = meta.subject,
                        onValueChange = { v -> updateMeta { it.copy(subject = v) } },
                        singleLine = true,
                        label = { Text("主题") },
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = meta.company,
                        onValueChange = { v -> updateMeta { it.copy(company = v) } },
                        singleLine = true,
                        label = { Text("单位/公司") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = meta.keywords,
                        onValueChange = { v -> updateMeta { it.copy(keywords = v) } },
                        singleLine = true,
                        label = { Text("关键词") },
                        modifier = Modifier.weight(1f),
                    )
                }

                OutlinedTextField(
                    value = meta.description,
                    onValueChange = { v -> updateMeta { it.copy(description = v) } },
                    minLines = 2,
                    label = { Text("备注/说明") },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val now = currentMetadataTimestamp()
                            updateMeta { it.copy(createdAt = it.createdAt.ifBlank { now }, modifiedAt = now) }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("填入当前时间") }
                    OutlinedButton(
                        onClick = {
                            updateMeta {
                                ExcelMetadataConfig(
                                    cleanMetadata = it.cleanMetadata,
                                    stripLibraryCustomProps = it.stripLibraryCustomProps,
                                )
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("清空自定义项") }
                }
            }
        }
    }
}
