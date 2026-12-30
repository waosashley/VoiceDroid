package io.github.waosashley.voicedroid.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val Violet = Color(0xFF8B5CF6)
val Cyan = Color(0xFF22D3EE)
val Green = Color(0xFF34D399)
val Amber = Color(0xFFFBBF24)
val Glow = Brush.linearGradient(listOf(Violet, Color(0xFF0891B2)))

@Composable
fun VoiceDroidTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Color(0xFFA78BFA), onPrimary = Color(0xFF1B1035), primaryContainer = Color(0xFF3B2A6B), onPrimaryContainer = Color(0xFFEDE9FE),
        secondary = Cyan, onSecondary = Color(0xFF00272E), secondaryContainer = Color(0xFF3B2A6B), onSecondaryContainer = Color(0xFFEDE9FE),
        background = Color(0xFF0E0B1A), onBackground = Color(0xFFECE9F6), surface = Color(0xFF0E0B1A), onSurface = Color(0xFFECE9F6),
        surfaceVariant = Color(0xFF211B35), onSurfaceVariant = Color(0xFFB9B2CF), outline = Color(0xFF4B4368), outlineVariant = Color(0xFF2E2747),
        surfaceContainer = Color(0xFF171228), surfaceContainerHigh = Color(0xFF1E1833), surfaceContainerHighest = Color(0xFF272040), surfaceContainerLow = Color(0xFF141022),
        error = Color(0xFFFB7185),
    ),
    content = content,
)

@Composable
fun Panel(modifier: Modifier = Modifier, border: Color? = null, content: @Composable ColumnScope.() -> Unit) = Card(
    modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    border = border?.let { BorderStroke(1.dp, it) },
) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

@Composable
fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(text, style = MaterialTheme.typography.bodyMedium, color = color)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Buttons(content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically, content = content)
