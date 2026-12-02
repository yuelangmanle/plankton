package com.plankton.one102.domain

import kotlinx.serialization.Serializable

/**
 * Excel 导出文档元数据清理与自定义设置。
 * - cleanMetadata = true 时，先清空模板/POI 自带的核心属性、扩展属性和自定义属性；
 * - 随后按下方非空字段写入用户指定的作者、编辑者、创建日期、修改日期、标题、主题等。
 */
@Serializable
data class ExcelMetadataConfig(
    val cleanMetadata: Boolean = false,
    val stripLibraryCustomProps: Boolean = false,
    val author: String = "",
    val lastModifiedBy: String = "",
    val createdAt: String = "",
    val modifiedAt: String = "",
    val title: String = "",
    val subject: String = "",
    val keywords: String = "",
    val description: String = "",
    val company: String = "",
)

/**
 * 导出页各表格开关与格式控制。
 */
@Serializable
data class ExportTableSelection(
    val table1: Boolean = true,
    val table2: Boolean = true,
    val simpleTable1: Boolean = true,
    val simpleTable2: Boolean = true,
    val wetWeight: Boolean = true,
) {
    fun enabledCount(): Int = listOf(table1, table2, simpleTable1, simpleTable2, wetWeight).count { it }
}
