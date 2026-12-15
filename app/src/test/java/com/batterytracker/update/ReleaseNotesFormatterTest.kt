package com.batterytracker.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReleaseNotesFormatterTest {

    @Test
    fun parseLines_extractsHeadingsBulletsAndLinks() {
        val markdown = """
            ### What's New
            - **Current** and **Voltage** cards redesigned
            * Added [GitHub](https://github.com/vinaykrofficial/Battery-Stats) link
            Verified in Docker (`testDebugUnitTest`: 17/17 passed) and tested on Android emulator.
        """.trimIndent()

        val lines = ReleaseNotesFormatter.parseLines(markdown)
        assertEquals(3, lines.size)
        assertEquals(ReleaseNotesFormatter.LineKind.HEADING, lines[0].kind)
        assertEquals("What's New", lines[0].text)
        assertEquals(ReleaseNotesFormatter.LineKind.BULLET, lines[1].kind)
        assertEquals("**Current** and **Voltage** cards redesigned", lines[1].text)
        assertEquals(ReleaseNotesFormatter.LineKind.BULLET, lines[2].kind)
        assertEquals("Added GitHub link", lines[2].text)
        assertFalse(lines.any { it.text.contains("Docker", ignoreCase = true) })
    }
}
