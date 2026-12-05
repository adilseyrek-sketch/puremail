package app.puremail.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.puremail.R

private val avatarColors = listOf(
    Color(0xFF1F80CC), Color(0xFF2E9D8F), Color(0xFF7C5CC4), Color(0xFFD9822B),
    Color(0xFFC2185B), Color(0xFF558B2F), Color(0xFF00838F), Color(0xFF5D6D7E)
)

private fun initials(name: String, address: String): String {
    val src = name.ifBlank { address.substringBefore('@') }
    val parts = src.split(' ', '.', '_', '-').filter { it.isNotBlank() && it.first().isLetterOrDigit() }
    return when {
        parts.size >= 2 -> "" + parts[0].first().uppercaseChar() + parts[1].first().uppercaseChar()
        parts.size == 1 -> parts[0].first().uppercaseChar().toString()
        else -> "?"
    }
}

/** Runder Kreis mit Initialen; die Farbe ist pro Absenderadresse fest. */
@Composable
fun SenderAvatar(name: String, address: String, size: Dp = 40.dp) {
    val key = address.lowercase().ifBlank { name.lowercase() }
    val color = avatarColors[(key.hashCode() and 0x7fffffff) % avatarColors.size]
    Box(
        Modifier.size(size).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initials(name, address),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = (size.value * 0.38f).sp
        )
    }
}

/** Kopfbereich mit Logo, z. B. im Seitenmenü. */
@Composable
fun BrandHeader(subtitle: String?) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.surface)
                )
            )
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LogoBadge(52.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                "PUREMAIL",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Logo auf weißem, abgerundetem Grund (bleibt auch im dunklen Design lesbar). */
@Composable
fun LogoBadge(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Color.White),
        contentAlignment = Alignment.Center
    ) {
        Image(painterResource(R.drawable.logo), contentDescription = "PUREMAIL", modifier = Modifier.size(size * 0.82f))
    }
}

/** Leerer Zustand mit Logo und Hinweistext. */
@Composable
fun EmptyState(text: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 72.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(120.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(76.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
