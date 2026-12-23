package app.norppa.data.lyrics

import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

/** A silence this long gets a line of its own. */
private const val PAUSE_MS = 6_000L

/** Lyrics timed for another edit would run away from the song. */
private const val OTHER_EDIT_MS = 3_000L

/**
 * Turns the TTML that Better Lyrics serves into LRC with a time in front of each word, which is what is
 * kept and read. Null when it is not timed, or timed for a recording of another length.
 *
 * What the background sings overlaps the line it belongs to, and is left out.
 */
internal fun lrcFromTtml(ttml: String, durationMs: Long): String? {
    val root = runCatching {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(ttml.reader())).documentElement
    }.getOrNull() ?: return null
    val body = root.getElementsByTagName("body").item(0) as? Element ?: return null
    val paragraphs = body.getElementsByTagName("p").let { all -> (0 until all.length).map { all.item(it) as Element } }
    val ends = paragraphs.mapNotNull { timeOf(it.getAttribute("end")) }
    val length = timeOf(body.getAttribute("dur"))
    if (length != null && abs(length - durationMs) > OTHER_EDIT_MS) return null
    if ((ends.maxOrNull() ?: 0L) > durationMs + OTHER_EDIT_MS) return null

    var sungUntil: Long? = null
    val lines = buildList {
        paragraphs.forEach { line ->
            val start = timeOf(line.getAttribute("begin")) ?: return@forEach
            val words = StringBuilder().also { line.writeWords(it) }.toString().trim()
            if (words.isEmpty()) return@forEach
            sungUntil?.let { if (start - it >= PAUSE_MS) add("[${stamp(it)}]") }
            add("[${stamp(start)}]$words")
            sungUntil = timeOf(line.getAttribute("end"))
        }
    }
    return lines.joinToString("\n").ifEmpty { null }
}

private fun Element.writeWords(into: StringBuilder) {
    for (index in 0 until childNodes.length) {
        val node = childNodes.item(index)
        when {
            node.nodeType == Node.TEXT_NODE -> into.append(node.nodeValue.clean())
            node !is Element || node.getAttribute("ttm:role").startsWith("x-") -> Unit
            else -> {
                val from = timeOf(node.getAttribute("begin"))
                val to = timeOf(node.getAttribute("end"))
                if (from == null || to == null) node.writeWords(into)
                else into.append("<${stamp(from)}>${node.textContent.clean()}<${stamp(to)}>")
            }
        }
    }
}

/** On one line, and without what would read as a time. */
private fun String.clean() = replace(Regex("\\s+"), " ").replace('<', '‹').replace('>', '›')

/** `1:02:03.456`, `2:03.456` or `3.456`. */
private fun timeOf(text: String): Long? {
    val parts = text.trim().removeSuffix("s").split(':').map { it.toDoubleOrNull() ?: return null }
    return (parts.fold(0.0) { sum, part -> sum * 60 + part } * 1_000).toLong()
}

private fun stamp(ms: Long) = String.format(Locale.ROOT, "%02d:%02d.%03d", ms / 60_000, ms / 1_000 % 60, ms % 1_000)
