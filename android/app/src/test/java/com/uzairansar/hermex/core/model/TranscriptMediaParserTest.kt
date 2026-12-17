package com.uzairansar.hermex.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptMediaParserTest {
    @Test
    fun liftsMediaReferencesOutsideFencedCode() {
        val segments = TranscriptMediaParser.segments(
            """
            Before MEDIA:/tmp/chart.png.
            ```text
            MEDIA:/tmp/inside-code.png
            ```
            After MEDIA:https://example.com/plot.webp!
            """.trimIndent(),
        )

        val media = segments.filterIsInstance<TranscriptMediaSegment.Media>()
        assertEquals("/tmp/chart.png", media[0].reference.rawReference)
        assertEquals("https://example.com/plot.webp", media[1].reference.rawReference)
        assertEquals(2, media.size)
        assertTrue(segments.filterIsInstance<TranscriptMediaSegment.Text>().any { it.text.contains("MEDIA:/tmp/inside-code.png") })
    }

    @Test
    fun deliversBacktickedMediaTags() {
        val segments = TranscriptMediaParser.segments(
            "Here is the chart: `MEDIA:/tmp/chart.png` and `MEDIA:https://example.com/plot.webp`",
        )

        val media = segments.filterIsInstance<TranscriptMediaSegment.Media>()
        assertEquals(listOf("/tmp/chart.png", "https://example.com/plot.webp"), media.map { it.reference.rawReference })
    }

    @Test
    fun keepsMediaTokensInsideCodeThatIsMoreThanTheTag() {
        val segments = TranscriptMediaParser.segments(
            "Use `run MEDIA:/tmp/chart.png` in a prompt, then MEDIA:/tmp/real.png",
        )

        val media = segments.filterIsInstance<TranscriptMediaSegment.Media>()
        assertEquals(listOf("/tmp/real.png"), media.map { it.reference.rawReference })
        assertTrue(
            segments.filterIsInstance<TranscriptMediaSegment.Text>()
                .any { it.text.contains("`run MEDIA:/tmp/chart.png`") },
        )
    }

    @Test
    fun doesNotTreatCodeWrappedNonPathsAsMedia() {
        val segments = TranscriptMediaParser.segments("Syntax: `MEDIA:` and `MEDIA:relative.png`")

        assertTrue(segments.filterIsInstance<TranscriptMediaSegment.Media>().isEmpty())
    }

    @Test
    fun classifiesRasterCandidatesLikeIos() {
        assertTrue(TranscriptMediaReference("/tmp/image.jpeg").isRasterImageCandidate)
        assertTrue(TranscriptMediaReference("https://example.com/render").isRasterImageCandidate)
        assertFalse(TranscriptMediaReference("/tmp/archive.zip").isRasterImageCandidate)
        assertEquals("image.jpeg", TranscriptMediaReference("/tmp/image.jpeg").displayName)
    }

    @Test
    fun classifiesAudioVideoAndDownloadCandidatesLikeIos() {
        assertEquals(TranscriptMediaKind.Audio, TranscriptMediaReference("/tmp/voice.m4a").mediaKind)
        assertEquals(TranscriptMediaKind.Video, TranscriptMediaReference("/tmp/demo.mp4").mediaKind)
        assertEquals(TranscriptMediaKind.Unsupported, TranscriptMediaReference("/tmp/archive.zip").mediaKind)
        assertTrue(TranscriptMediaReference("https://example.com/render").isExtensionlessRemoteMediaCandidate)
    }

    @Test
    fun sniffsExtensionlessRemoteMediaAndExportExtensions() {
        val reference = TranscriptMediaReference("https://example.com/render")
        val wave = "RIFF0000WAVEfmt ".encodeToByteArray()
        val mp4 = byteArrayOf(0, 0, 0, 20) + "ftypisom".encodeToByteArray()
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)

        assertEquals(TranscriptMediaKind.Audio, TranscriptMediaDataClassifier.resolvedKind(reference, wave))
        assertEquals("wav", TranscriptMediaDataClassifier.suggestedExtension(reference, wave))
        assertEquals(TranscriptMediaKind.Video, TranscriptMediaDataClassifier.resolvedKind(reference, mp4))
        assertEquals("mp4", TranscriptMediaDataClassifier.suggestedExtension(reference, mp4))
        assertEquals(TranscriptMediaKind.Image, TranscriptMediaDataClassifier.resolvedKind(reference, png))
        assertEquals("png", TranscriptMediaDataClassifier.suggestedExtension(reference, png))
    }

    @Test
    fun shorterOrInfoBearingFenceDoesNotCloseACommonMarkCodeBlock() {
        val segments = TranscriptMediaParser.segments(
            """
            ````text
            ```
            MEDIA:/tmp/still-code.png
            ```` not-a-close
            MEDIA:/tmp/also-code.png
            ````
            MEDIA:/tmp/outside.png
            """.trimIndent(),
        )

        val media = segments.filterIsInstance<TranscriptMediaSegment.Media>()
        assertEquals(listOf("/tmp/outside.png"), media.map { it.reference.rawReference })
    }

    @Test
    fun stripsClosingMarkdownEmphasisFromMediaReferences() {
        val segments = TranscriptMediaParser.segments(
            "**MEDIA:/tmp/bold.png** and _MEDIA:/tmp/italic.mp4_",
        )

        assertEquals(
            listOf("/tmp/bold.png", "/tmp/italic.mp4"),
            segments.filterIsInstance<TranscriptMediaSegment.Media>().map { it.reference.rawReference },
        )
    }

    @Test
    fun keepsSpacesInsideLocalPathUpToItsExtension() {
        val segments = TranscriptMediaParser.segments(
            "See MEDIA:/tmp/Delivery Notes.pdf for later, MEDIA:/tmp/a.png then " +
                "MEDIA:/tmp/build see `example.txt`\nMEDIA:/tmp/build.log See [notes.txt](https://example.com/notes.txt)\n" +
                "MEDIA:/tmp/Quarterly [final].pdf\nMEDIA:/tmp/q report.txtMEDIA:/tmp/c.txt",
        )

        assertEquals(
            listOf(
                TranscriptMediaSegment.Text("See "),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/Delivery Notes.pdf")),
                TranscriptMediaSegment.Text(" for later, "),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/a.png")),
                TranscriptMediaSegment.Text(" then "),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/build")),
                TranscriptMediaSegment.Text(" see `example.txt`\n"),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/build.log")),
                TranscriptMediaSegment.Text(" See [notes.txt](https://example.com/notes.txt)\n"),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/Quarterly [final].pdf")),
                TranscriptMediaSegment.Text("\n"),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/q report.txt")),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/c.txt")),
            ),
            segments,
        )
    }

    @Test
    fun quotedMediaPathKeepsItsSpacesAndDropsTheQuotes() {
        val segments = TranscriptMediaParser.segments("MEDIA:\"reports/quarterly report.txt\" is ready")

        assertEquals(
            listOf(
                TranscriptMediaSegment.Media(TranscriptMediaReference("reports/quarterly report.txt")),
                TranscriptMediaSegment.Text(" is ready"),
            ),
            segments,
        )
    }

    @Test
    fun previewDirectiveBecomesMediaLikeAMediaToken() {
        val segments = TranscriptMediaParser.segments(
            "Here it is:\n::preview{file=\"/work/widget.html\" height=\"480\"}\nand ::preview{FILE='charts/a b.htm'}",
            workspaceRoot = "/work",
        )

        assertEquals(
            listOf(
                TranscriptMediaSegment.Text("Here it is:\n"),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/work/widget.html")),
                TranscriptMediaSegment.Text("\nand "),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/work/charts/a b.htm")),
            ),
            segments,
        )

        val refs = TranscriptMediaParser.segments(
            "MEDIA:/work/build ::preview{file=\"/work/widget.html\"}",
        ).filterIsInstance<TranscriptMediaSegment.Media>().map { it.reference.rawReference }
        assertEquals(listOf("/work/build", "/work/widget.html"), refs)
    }

    @Test
    fun previewDirectiveStaysTextWhenUnquotedOrInCode() {
        val markdown = "::preview{file=/work/a.html}\n`example ::preview{file=\"/work/a.html\"}`\n" +
            "std::preview{file=\"/work/a.html\"}"

        assertEquals(
            listOf(TranscriptMediaSegment.Text(markdown)),
            TranscriptMediaParser.segments(markdown, workspaceRoot = "/work"),
        )
        assertEquals(
            listOf(TranscriptMediaSegment.Text("::preview{file=\"a.html\"}")),
            TranscriptMediaParser.segments("::preview{file=\"a.html\"}"),
        )
    }

    @Test
    fun parsesBareFileUrlsAtLineStartOrAfterWhitespace() {
        val segments = TranscriptMediaParser.segments(
            "file:///tmp/report.csv ready\nImage file:///tmp/chart.png.",
        )

        assertEquals(
            listOf(
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/report.csv")),
                TranscriptMediaSegment.Text(" ready\nImage "),
                TranscriptMediaSegment.Media(TranscriptMediaReference("/tmp/chart.png")),
                TranscriptMediaSegment.Text("."),
            ),
            segments,
        )
    }

    @Test
    fun bareFileUrlDecodesPercentEscapesAndKeepsExportName() {
        val references = TranscriptMediaParser.segments(
            "Created file:///Users/hermes/workspace/Q3%20report%20%28final%29.csv",
        ).filterIsInstance<TranscriptMediaSegment.Media>().map { it.reference }

        assertEquals(listOf("/Users/hermes/workspace/Q3 report (final).csv"), references.map { it.rawReference })
        assertEquals("Q3 report (final).csv", references.single().displayName)
    }

    @Test
    fun bareFileUrlKeepsProsePunctuationAndExistingKindClassification() {
        val segments = TranscriptMediaParser.segments(
            "Created file:///tmp/report.csv, then file:///tmp/image.png file:///tmp/audio.m4a file:///tmp/video.mp4 file:///tmp/data.zip!",
        )
        val references = segments.filterIsInstance<TranscriptMediaSegment.Media>().map { it.reference }

        assertEquals(
            listOf(
                TranscriptMediaKind.Unsupported,
                TranscriptMediaKind.Image,
                TranscriptMediaKind.Audio,
                TranscriptMediaKind.Video,
                TranscriptMediaKind.Unsupported,
            ),
            references.map { it.mediaKind },
        )
        assertTrue(segments.filterIsInstance<TranscriptMediaSegment.Text>().joinToString("") { it.text }.endsWith("!"))
    }

    @Test
    fun bareFileUrlRequiresWhitespaceAndStaysLiteralInsideCode() {
        val markdown = """
            prefixfile:///tmp/hidden.txt and [report](file:///tmp/report.csv)
            Before `open file:///tmp/inline.csv` after file:///tmp/outside.csv
            ```text
            file:///tmp/fenced.png
            ```
        """.trimIndent()
        val segments = TranscriptMediaParser.segments(markdown)

        assertEquals(
            listOf("/tmp/outside.csv"),
            segments.filterIsInstance<TranscriptMediaSegment.Media>().map { it.reference.rawReference },
        )
        val text = segments.filterIsInstance<TranscriptMediaSegment.Text>().joinToString("") { it.text }
        assertTrue(text.contains("prefixfile:///tmp/hidden.txt"))
        assertTrue(text.contains("[report](file:///tmp/report.csv)"))
        assertTrue(text.contains("file:///tmp/inline.csv"))
        assertTrue(text.contains("file:///tmp/fenced.png"))
    }
}
