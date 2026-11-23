package app.cornellink.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Scheme = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF0B1F3A),
    secondary = Color(0xFFB7C7E3),
    background = Color(0xFF1E1F22),
    surface = Color(0xFF26282C),
    surfaceVariant = Color(0xFF32353A),
    error = Color(0xFFF28B82),
)

/** Dark chrome around a white page. */
@Composable
fun CornellTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, content = content)

/** A toolbar row. With [scroll], items that don't fit scroll sideways (don't use weight() then). */
@Composable
fun Bar(scroll: Boolean = false, content: @Composable RowScope.() -> Unit) {
    Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
        val base = Modifier.fillMaxWidth()
        Row(
            modifier = (if (scroll) base.horizontalScroll(rememberScrollState()) else base)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

private val Tight = PaddingValues(horizontal = 12.dp, vertical = 4.dp)

/** A toggle-style button: filled when selected. */
@Composable
fun Seg(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, enabled = enabled, contentPadding = Tight) { Text(label) }
    else OutlinedButton(onClick = onClick, enabled = enabled, contentPadding = Tight) { Text(label) }
}

@Composable
fun Act(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, enabled = enabled, contentPadding = Tight) { Text(label) }

@Composable
fun Swatch(color: Int, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color(color))
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
            .clickable(onClick = onClick)
    )
}
