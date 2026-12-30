package app.hueco

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Tomorrow Night. */
object T {
    val fg = Color(0xFFC5C8C6)
    val dim = Color(0xFF969896)
    val red = Color(0xFFCC6666)
    val orange = Color(0xFFDE935F)
    val yellow = Color(0xFFF0C674)
    val green = Color(0xFFB5BD68)
    val aqua = Color(0xFF8ABEB7)
    val blue = Color(0xFF81A2BE)
    val purple = Color(0xFFB294BB)

    /** The colour of Hue's logo. */
    val pink = Color(0xFFC06DCF)

    val dark = Color(0xFF1D1F21)
    private val wheel = listOf(blue, green, purple, orange, aqua, yellow, red)

    /** Everyone keeps the same colour in every room. */
    fun user(id: String) = wheel[(id.fold(7) { a, c -> a * 31 + c.code } and 0x7fffffff) % wheel.size]
}

val LocalApp = staticCompositionLocalOf<App> { error("no app") }

@Composable
fun HuecoTheme(p: Prefs, content: @Composable () -> Unit) {
    val bg = if (p.black) Color.Black else T.dark
    val card = if (p.black) Color(0xFF111213) else Color(0xFF282A2E)
    val high = if (p.black) Color(0xFF232527) else Color(0xFF373B41)
    val base = LocalDensity.current

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = T.blue, onPrimary = T.dark, primaryContainer = high, onPrimaryContainer = T.fg,
            secondary = T.orange, onSecondary = T.dark, secondaryContainer = high, onSecondaryContainer = T.fg,
            tertiary = T.purple, background = bg, onBackground = T.fg, surface = bg, onSurface = T.fg,
            surfaceVariant = card, onSurfaceVariant = T.dim, surfaceContainerLowest = bg, surfaceContainerLow = card,
            surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = high,
            outline = T.dim, outlineVariant = high, error = T.red,
            inverseSurface = high, inverseOnSurface = T.fg, inversePrimary = T.blue,
        ),
        typography = Typography(
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
        ),
    ) {
        CompositionLocalProvider(LocalDensity provides Density(base.density, base.fontScale * p.textScale)) {
            Surface(color = bg, contentColor = T.fg, modifier = Modifier.fillMaxSize(), content = content)
        }
    }
}

@Composable
fun Avatar(user: User, server: String, size: Dp = 36.dp) = Box(Modifier.size(size).clip(CircleShape).background(T.user(user.user_id).copy(alpha = .25f)), Alignment.Center) {
    Text(user.username.take(1).uppercase(), color = T.user(user.user_id), fontWeight = FontWeight.Bold, fontSize = (size.value * .42f).sp)
    if (user.profilepic_version > 0) AsyncImage("$server/static/user/${user.user_id}/profilepic.png?ver=${user.profilepic_version}", null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

@Composable
fun Empty(title: String, text: String, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    Text(text, color = T.dim, textAlign = TextAlign.Center)

    if (action != null) {
        Spacer(Modifier.height(20.dp))
        Button(onAction) { Text(action) }
    }
}

@Composable
fun Action(icon: ImageVector, text: String, tint: Color = T.fg, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(text) },
    leadingContent = { Icon(icon, null, tint = tint) },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
)

@Composable
fun Sheet(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    close,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    contentColor = T.fg,
    properties = ModalBottomSheetProperties(isAppearanceLightStatusBars = false, isAppearanceLightNavigationBars = false),
    content = content,
)

/** Just the time for today, with the date for anything older. */
fun clock(date: Long, now: Long = System.currentTimeMillis()): String {
    fun day(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.let { it[Calendar.YEAR] to it[Calendar.DAY_OF_YEAR] }
    val pattern = if (day(date) == day(now)) "HH:mm" else "MMM d, HH:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(date))
}

fun Context.openWeb(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
