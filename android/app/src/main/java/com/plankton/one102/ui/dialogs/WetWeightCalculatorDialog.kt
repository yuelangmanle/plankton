package com.plankton.one102.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.plankton.one102.domain.WetWeightModel
import com.plankton.one102.domain.calculateWetWeightMg
import java.util.Locale

@Composable
fun WetWeightCalculatorDialog(
    speciesName: String = "",
    onDismiss: () -> Unit,
    onApply: (Double) -> Unit,
) {
    var model by remember { mutableStateOf(WetWeightModel.Ellipsoid) }
    var lengthText by remember { mutableStateOf("") }
    var widthText by remember { mutableStateOf("") }

    val needsWidth = model in setOf(WetWeightModel.Ellipsoid, WetWeightModel.Cylinder, WetWeightModel.Cone)
    val isMmUnit = model in setOf(WetWeightModel.CladoceraPower, WetWeightModel.CopepodaPower)
    val unitLabel = if (isMmUnit) "mm" else "μm"

    val resultMg = remember(model, lengthText, widthText) {
        val l = lengthText.trim().toDoubleOrNull() ?: return@remember null
        val w = widthText.trim().toDoubleOrNull()
        calculateWetWeightMg(model, l, w)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (speciesName.isNotBlank()) "体长/体积湿重计算器 · $speciesName" else "体长/体积湿重计算器",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("选择几何模型或经典体长经验公式：", style = MaterialTheme.typography.labelLarge)
                WetWeightModel.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { m ->
                            val selected = model == m
                            if (selected) {
                                Button(onClick = {}, modifier = Modifier.weight(1f)) {
                                    Text(m.label.substringBefore('（'), maxLines = 1)
                                }
                            } else {
                                OutlinedButton(onClick = { model = m }, modifier = Modifier.weight(1f)) {
                                    Text(m.label.substringBefore('（'), maxLines = 1)
                                }
                            }
                        }
                    }
                }
                Text(
                    model.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = lengthText,
                    onValueChange = { lengthText = it },
                    singleLine = true,
                    label = { Text("体长 / 直径 L（$unitLabel）") },
                    placeholder = { Text(if (isMmUnit) "例如：0.65" else "例如：120") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (needsWidth) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { widthText = it },
                        singleLine = true,
                        label = { Text("体宽 / 直径 W（μm）") },
                        placeholder = { Text("例如：60") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val formatted = resultMg?.let { v ->
                    if (v in 0.0001..1000.0) String.format(Locale.US, "%.6f", v).trimEnd('0').trimEnd('.')
                    else String.format(Locale.US, "%.4g", v)
                }
                Text(
                    text = if (formatted != null) "换算平均湿重：$formatted mg/个" else "输入有效尺寸后自动计算（mg/个）",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (formatted != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = resultMg != null,
                onClick = { resultMg?.let(onApply) },
            ) { Text("填入湿重") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
