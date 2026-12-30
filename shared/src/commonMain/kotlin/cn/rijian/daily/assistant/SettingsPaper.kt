package cn.rijian.daily.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.rijian.daily.Seal
import cn.rijian.daily.Waves

@Composable
internal fun SettingsTitle(title: String, subtitle: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = Ink)
            Text(subtitle, color = Muted, style = MaterialTheme.typography.bodyMedium)
            Waves(Modifier.width(38.dp).height(7.dp))
        }
        Seal("日\n笺")
    }
}

@Composable
internal fun SettingsSection(label: String) {
    Text(label, Modifier.padding(top = 12.dp), color = Muted, letterSpacing = 1.sp,
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun SettingsField(label: String, value: String, enabled: Boolean, hint: String,
                           masked: Boolean = false, change: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, color = Ink, style = MaterialTheme.typography.bodyLarge)
        BasicTextField(value, change, Modifier.fillMaxWidth().semantics { contentDescription = label }.padding(vertical = 9.dp),
            enabled = enabled, singleLine = true,
            visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = Ink),
            decorationBox = { editor ->
                Box {
                    if (value.isEmpty()) Text(hint, color = Muted, style = MaterialTheme.typography.bodyMedium)
                    editor()
                }
            })
        HorizontalDivider(color = Rule)
    }
}
