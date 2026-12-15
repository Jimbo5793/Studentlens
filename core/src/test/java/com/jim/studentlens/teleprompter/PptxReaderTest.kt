package com.jim.studentlens.teleprompter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PptxReaderTest {

    private val ns = """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" """ +
        """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" """ +
        """xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main""""

    private fun shape(type: String?, vararg paragraphs: String) =
        "<p:sp><p:nvSpPr><p:nvPr>" + (if (type != null) "<p:ph type=\"$type\"/>" else "") + "</p:nvPr></p:nvSpPr>" +
            "<p:txBody>" + paragraphs.joinToString("") { "<a:p><a:r><a:t>$it</a:t></a:r></a:p>" } + "</p:txBody></p:sp>"

    private fun slide(vararg shapes: String) = "<p:sld $ns><p:cSld><p:spTree>${shapes.joinToString("")}</p:spTree></p:cSld></p:sld>"

    private fun rels(vararg r: Triple<String, String, String>) =
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            r.joinToString("") { (id, type, target) -> "<Relationship Id=\"$id\" Type=\"http://x/$type\" Target=\"$target\"/>" } +
            "</Relationships>"

    private fun pptx(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("ppt/media/image1.png")) // skipped
            zip.write(ByteArray(1000))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    /** Two slides, listed in the presentation in the opposite order of their file names. */
    private val file = pptx(
        mapOf(
            "ppt/presentation.xml" to "<p:presentation $ns><p:sldIdLst><p:sldId id=\"257\" r:id=\"rId3\"/><p:sldId id=\"256\" r:id=\"rId2\"/></p:sldIdLst></p:presentation>",
            "ppt/_rels/presentation.xml.rels" to rels(Triple("rId2", "slide", "slides/slide1.xml"), Triple("rId3", "slide", "slides/slide2.xml")),
            "ppt/slides/slide1.xml" to slide(shape("title", "Second"), shape(null, "Body only")),
            "ppt/slides/slide2.xml" to slide(shape("ctrTitle", "Welcome"), shape("body", "Point one", "Point  two ")),
            "ppt/slides/_rels/slide2.xml.rels" to rels(Triple("rId1", "notesSlide", "../notesSlides/notesSlide1.xml")),
            "ppt/notesSlides/notesSlide1.xml" to "<p:notes $ns><p:cSld><p:spTree>" +
                shape("sldImg") + shape("body", "Say hello", "Then explain") + shape("sldNum", "1") +
                "</p:spTree></p:cSld></p:notes>",
        )
    )

    @Test
    fun slidesComeInShowOrderWithTitleBodyAndNotes() {
        val slides = PptxReader.read(file.inputStream())
        assertEquals(2, slides.size)
        val first = slides[0]
        assertEquals(1, first.number)
        assertEquals("Welcome", first.title)
        assertEquals(listOf("Point one", "Point two"), first.body)
        assertEquals(listOf("Say hello", "Then explain"), first.notes) // not the slide number
        assertEquals(first.notes, first.prompt)
    }

    @Test
    fun withoutNotesTheSlideTextIsShown() {
        val second = PptxReader.read(file.inputStream())[1]
        assertEquals("Second", second.title)
        assertEquals(listOf("Body only"), second.prompt)
    }

    @Test(expected = PptxReader.NotAPresentation::class)
    fun otherFilesAreRefused() {
        PptxReader.read(pptx(mapOf("word/document.xml" to "<x/>")).inputStream())
    }

    @Test
    fun aSlideWithoutTitleHasNone() {
        val f = pptx(
            mapOf(
                "ppt/presentation.xml" to "<p:presentation $ns><p:sldIdLst><p:sldId id=\"256\" r:id=\"rId1\"/></p:sldIdLst></p:presentation>",
                "ppt/_rels/presentation.xml.rels" to rels(Triple("rId1", "slide", "slides/slide1.xml")),
                "ppt/slides/slide1.xml" to slide(shape(null, "Just text")),
            )
        )
        val s = PptxReader.read(f.inputStream()).single()
        assertNull(s.title)
        assertEquals(listOf("Just text"), s.body)
    }
}
