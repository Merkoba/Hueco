package app.hueco

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

private val URL = Regex("https?://[^\\s<>\"]+")
private val TAG = Regex("\\[(anchor|whisper)\\s+(.*?)](.*?)\\[/\\1]")

// The same marks Hue understands. It shows all of them in bold.
private val BOLD = Regex("`([^`\\n]+)`|\\*\\*(?!\\s)([^\\n]+?)(?<!\\s)\\*\\*|(?<!\\*)\\*(?![\\s*])([^*\\n]+?)(?<!\\s)\\*(?!\\*)|(?<!\\S)__(?!\\s)([^\\n]+?)(?<!\\s)__(?!\\S)|(?<!\\S)_(?![\\s_])([^\\n]+?)(?<!\\s)_(?!\\S)")

fun urls(text: String) = URL.findAll(text).map { trimUrl(it.value) }.toList()

/** Leaves out punctuation that belongs to the sentence, and closing brackets the address never opened. */
private fun trimUrl(url: String): String {
    var text = url
    while (text.last() in ".,;:!?'" || text.last() == ')' && text.count { it == ')' } > text.count { it == '(' }) text = text.dropLast(1)
    return text
}

/** Hue sends a message that starts with a doubled slash when it isn't meant as a command. */
fun shown(message: String) = if (message.startsWith("//") && '\n' !in message) message.drop(1) else message

fun mentions(text: String, name: String) = name.isNotEmpty() && Regex("(?<!\\w)${Regex.escape(name)}(?!\\w)", RegexOption.IGNORE_CASE).containsMatchIn(text)

/** One line of text to answer with, short enough for the server. */
fun quoteOf(post: Post): String {
    val text = post.message.ifBlank { post.comment.ifBlank { post.title } }
    val plain = post.link_title.takeIf { it.isNotBlank() }?.let { "${URL.replace(text, "")} $it" } ?: text
    val line = plain.replace(Regex("\\s+"), " ").trim()
    return if (line.length > MAX_QUOTE) line.take(MAX_QUOTE).trim() + "..." else line
}

fun styled(message: String, open: (String) -> Unit) = buildAnnotatedString {
    shown(message).split('\n').forEachIndexed { i, line ->
        if (i > 0) append('\n')

        if (line.startsWith(">")) withStyle(SpanStyle(color = T.green)) { line(line, open) }
        else line(line, open)
    }
}

private fun AnnotatedString.Builder.line(text: String, open: (String) -> Unit) {
    var at = 0

    while (at < text.length) {
        val next = listOfNotNull(TAG.find(text, at), URL.find(text, at), BOLD.find(text, at)).minByOrNull { it.range.first }

        if (next == null) {
            append(text.substring(at))
            return
        }

        append(text.substring(at, next.range.first))
        at = next.range.last + 1

        when {
            next.value.startsWith("http") -> {
                val url = trimUrl(next.value)
                link(url, url, open)
                at = next.range.first + url.length
            }
            next.value.startsWith("[anchor") && next.groupValues[2].trim().startsWith("http") -> link(next.groupValues[3].trim(), next.groupValues[2].trim(), open)
            next.value.startsWith("[") -> append(next.groupValues[3].trim())
            else -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(next.groupValues.drop(1).first { it.isNotEmpty() }) }
        }
    }
}

private fun AnnotatedString.Builder.link(text: String, url: String, open: (String) -> Unit) = withLink(
    LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(color = T.blue, background = Color.Unspecified, textDecoration = TextDecoration.Underline))) { open(url) }
) { append(text) }
