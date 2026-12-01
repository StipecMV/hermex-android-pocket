package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathEscaperTest {
    @Test
    fun currencyAmountsDoNotPairIntoMath() {
        assertEquals(
            "We spent \\$5 million and will spend \\$6 million.",
            MarkdownMathEscaper.escapeCurrencyDollars("We spent \$5 million and will spend \$6 million."),
        )
    }

    @Test
    fun realInlineMathIsUntouched() {
        assertEquals("Energy is \$x^2 + y^2\$ exactly.", MarkdownMathEscaper.escapeCurrencyDollars("Energy is \$x^2 + y^2\$ exactly."))
    }

    @Test
    fun shellPathsAreNotMath() {
        assertEquals(
            "Run \\\$HOME/foo:\\\$PATH please.",
            MarkdownMathEscaper.escapeCurrencyDollars("Run \$HOME/foo:\$PATH please."),
        )
    }

    @Test
    fun codeSpansKeepTheirDollars() {
        assertEquals("Use `\$HOME` here.", MarkdownMathEscaper.escapeCurrencyDollars("Use `\$HOME` here."))
    }

    @Test
    fun fencedBlocksKeepTheirDollars() {
        val source = "```\necho \$HOME\n```"
        assertEquals(source, MarkdownMathEscaper.escapeCurrencyDollars(source))
    }

    @Test
    fun displayMathIsPreserved() {
        assertEquals("See \$\$\\frac{1}{2}\$\$ now.", MarkdownMathEscaper.escapeCurrencyDollars("See \$\$\\frac{1}{2}\$\$ now."))
    }

    @Test
    fun anUnclosedOpenerIsEscaped() {
        assertEquals("costs \\$5 today", MarkdownMathEscaper.escapeCurrencyDollars("costs \$5 today"))
    }

    @Test
    fun alreadyEscapedDollarsAreLeftAlone() {
        assertEquals("costs \\\$5", MarkdownMathEscaper.escapeCurrencyDollars("costs \\\$5"))
    }

    @Test
    fun theFastGuardSkipsPlainProse() {
        assertFalse(MarkdownMathEscaper.mayContainMath("nothing to see here"))
        assertTrue(MarkdownMathEscaper.mayContainMath("a \$ sign"))
    }
}
