package com.davnozdu.openvision.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Parts of the screens for a talk with a child. As many keys in a row as there is room for, the rest below. */
@Composable
fun Keys(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

@Composable
fun Key(title: String, active: Boolean = false, onClick: () -> Unit) = Box(Modifier.clip(CircleShape).background(Palette.Card).border(1.dp, if (active) Palette.Accent else Palette.Line, CircleShape)
    .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp), Alignment.Center) {
    Text(title, color = if (active) Palette.Accent else Color.White, style = MaterialTheme.typography.labelLarge)
}

@Composable
fun Entry(label: String, initial: String, lines: Int = 1, onChange: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    OutlinedTextField(value, { value = it; onChange(it) }, Modifier.fillMaxWidth(), label = { Text(label) }, shape = RoundedCornerShape(16.dp), singleLine = lines == 1, minLines = lines, maxLines = 8)
}

/** The one thing to press on a screen. */
@Composable
fun Go(title: String, onClick: () -> Unit) = Box(Modifier.fillMaxWidth().clip(CircleShape).background(Palette.Accent).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp), Alignment.Center) {
    Text(title, color = Palette.Back, style = MaterialTheme.typography.titleMedium)
}

/** Large enough for a small hand. */
@Composable
fun Dial(title: String, lit: Boolean, enabled: Boolean, onClick: () -> Unit) = Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), Alignment.Center) {
    Box(Modifier.size(240.dp).clip(CircleShape).background(if (lit) Palette.Deep else Palette.Card).border(3.dp, Palette.Accent, CircleShape).clickable(enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Text(title, Modifier.padding(20.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
    }
}
