package app.timeeconomy.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/** The points coin: a filled disc with a thin inner ring. Sized by [modifier]. */
@Composable
fun Coin(color: Color, modifier: Modifier = Modifier, ring: Color = Color.Unspecified) {
    Box(modifier.clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize(0.57f)
                .border(1.5.dp, ring.takeOrElse { MaterialTheme.colorScheme.surface.copy(alpha = 0.8f) }, CircleShape),
        )
    }
}

private const val COIN = "coin"

/**
 * Text where every " pts" (as written by formatPoints) is drawn as the coin instead.
 * Text without points shows as usual.
 */
@Composable
fun CoinText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    /** Colour of the coin's inner ring; set it to the background when that isn't the surface (e.g. on a button). */
    ring: Color = Color.Unspecified,
) {
    if (!text.contains(" pts")) {
        Text(text, modifier, color = color, style = style, textAlign = textAlign)
        return
    }
    val parts = text.split(" pts")
    val annotated = buildAnnotatedString {
        parts.forEachIndexed { i, part ->
            append(part)
            if (i < parts.lastIndex) {
                append(" ")
                appendInlineContent(COIN, "points")
            }
        }
    }
    val coinColor = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    val inline = mapOf(
        COIN to InlineTextContent(Placeholder(0.85.em, 0.85.em, PlaceholderVerticalAlign.TextCenter)) {
            Coin(coinColor, Modifier.fillMaxSize(), ring)
        },
    )
    Text(annotated, modifier, color = color, style = style, textAlign = textAlign, inlineContent = inline)
}
