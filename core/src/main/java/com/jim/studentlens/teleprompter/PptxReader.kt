package com.jim.studentlens.teleprompter

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** One slide's text: [notes] are the speaker notes (empty if none). */
data class Slide(
    val number: Int,
    val title: String?,
    /** The slide's own text, one entry per paragraph, without the title. */
    val body: List<String>,
    val notes: List<String>,
) {
    /** What the teleprompter shows: the speaker notes, or the slide's text if there are none. */
    val prompt: List<String> get() = notes.ifEmpty { body }
}

/**
 * Reads the text of a PowerPoint (.pptx) file: no library, as a .pptx is a zip
 * of XML files.
 *
 *  - ppt/presentation.xml lists the slides in show order (p:sldIdLst), by
 *    relationship id; ppt/_rels/presentation.xml.rels maps ids to files.
 *  - Each slide's text is in a:p (paragraph) / a:t (text run) elements; the
 *    title is the shape whose placeholder type is "title" or "ctrTitle".
 *  - Speaker notes: the slide's relationship of type ".../notesSlide"; in the
 *    notes file only the "body" placeholder is the notes (the others are the
 *    slide picture and the slide number).
 *
 * Pictures and other media are skipped without being read into memory.
 */
object PptxReader {

    private const val NS_P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_REL = "http://schemas.openxmlformats.org/package/2006/relationships"

    /** Thrown when the file isn't a readable presentation. */
    class NotAPresentation(message: String) : Exception(message)

    fun read(input: InputStream): List<Slide> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name.endsWith(".xml") || name.endsWith(".rels")) files[name] = zip.readBytes()
            }
        }
        val presentation = files["ppt/presentation.xml"]?.let(::parse) ?: throw NotAPresentation("Not a PowerPoint (.pptx) file")
        val rels = relationships(files, "ppt/presentation.xml")

        val slideIds = presentation.getElementsByTagNameNS(NS_P, "sldId")
        return (0 until slideIds.length).mapNotNull { i ->
            val id = (slideIds.item(i) as Element).getAttributeNS(NS_R, "id")
            val path = rels[id]?.second ?: return@mapNotNull null
            val slide = files[path]?.let(::parse) ?: return@mapNotNull null
            val (title, body) = slideText(slide)
            val notesPath = relationships(files, path).values.firstOrNull { it.first.endsWith("/notesSlide") }?.second
            val notes = notesPath?.let { files[it] }?.let(::parse)?.let(::notesText) ?: emptyList()
            Slide(i + 1, title, body, notes)
        }
    }

    /** Title and the other paragraphs of a slide. */
    private fun slideText(doc: Element): Pair<String?, List<String>> {
        var title: String? = null
        val body = mutableListOf<String>()
        for (shape in shapes(doc)) {
            val text = paragraphs(shape)
            if (text.isEmpty()) continue
            val type = placeholderType(shape)
            if (title == null && (type == "title" || type == "ctrTitle")) title = text.joinToString(" ")
            else body += text
        }
        return title to body
    }

    /** Only the notes placeholder ("body"); notes pages also hold the slide picture and the slide number. */
    private fun notesText(doc: Element): List<String> =
        shapes(doc).filter { placeholderType(it) == "body" }.flatMap(::paragraphs)

    private fun shapes(doc: Element): List<Element> {
        val list = doc.getElementsByTagNameNS(NS_P, "sp")
        return (0 until list.length).map { list.item(it) as Element }
    }

    /** The placeholder type of a shape ("title", "body", "sldNum", …), "body" for an untyped placeholder, null if none. */
    private fun placeholderType(shape: Element): String? {
        val ph = shape.getElementsByTagNameNS(NS_P, "ph")
        if (ph.length == 0) return null
        return (ph.item(0) as Element).getAttribute("type").ifEmpty { "body" }
    }

    /** Each non-empty a:p as one string: its a:t runs joined, line breaks (a:br) as spaces. */
    private fun paragraphs(shape: Element): List<String> {
        val list = shape.getElementsByTagNameNS(NS_A, "p")
        return (0 until list.length).mapNotNull { i ->
            val text = StringBuilder()
            collectText(list.item(i), text)
            text.toString().replace(Regex("\\s+"), " ").trim().ifEmpty { null }
        }
    }

    private fun collectText(node: Node, out: StringBuilder) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.namespaceURI == NS_A && child.localName == "t") out.append(child.textContent)
            else if (child.namespaceURI == NS_A && child.localName == "br") out.append(' ')
            else collectText(child, out)
        }
    }

    /** Relationship id -> (type, path in the zip) for [part]. */
    private fun relationships(files: Map<String, ByteArray>, part: String): Map<String, Pair<String, String>> {
        val dir = part.substringBeforeLast('/', "")
        val relsPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/" + part.substringAfterLast('/') + ".rels"
        val doc = files[relsPath]?.let(::parse) ?: return emptyMap()
        val list = doc.getElementsByTagNameNS(NS_REL, "Relationship")
        return (0 until list.length).associate { i ->
            val r = list.item(i) as Element
            r.getAttribute("Id") to (r.getAttribute("Type") to resolve(dir, r.getAttribute("Target")))
        }
    }

    /** "ppt/slides" + "../notesSlides/notesSlide1.xml" -> "ppt/notesSlides/notesSlide1.xml" */
    private fun resolve(dir: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val parts = if (dir.isEmpty()) mutableListOf() else dir.split('/').toMutableList()
        for (piece in target.split('/')) {
            when (piece) {
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                ".", "" -> Unit
                else -> parts += piece
            }
        }
        return parts.joinToString("/")
    }

    private fun parse(bytes: ByteArray): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // A presentation is untrusted input: no external entities or DTDs
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            } catch (_: Exception) {
            }
            isExpandEntityReferences = false
        }
        return factory.newDocumentBuilder().parse(bytes.inputStream()).documentElement
    }
}
