package com.xnotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRichMessageTest {

    @Test
    fun blockMath_dollarAndBracketDelimiters_parsedAsCompleteMathBlocks() {
        val raw = """
            Here is a fraction:
            $$
            \frac{a+b}{c}
            $$
            And an integral:
            \[
            \int_0^\infty e^{-x^2} dx = \frac{\sqrt{\pi}}{2}
            \]
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        val mathBlocks = blocks.filterIsInstance<RichBlock.MathBlock>()
        assertEquals(2, mathBlocks.size)
        assertTrue(mathBlocks[0].isComplete)
        assertEquals("""\frac{a+b}{c}""", mathBlocks[0].latex)
        assertTrue(mathBlocks[1].isComplete)
        assertTrue(mathBlocks[1].latex.contains("""\int_0^\infty"""))
    }

    @Test
    fun incompleteMathDuringStreaming_markedIncompleteWithoutCrashing() {
        val partial = "Step 1:\n$$\n\\begin{pmatrix} 1 & 2 \\\\ 3 & 4"
        val blocks = parseRichBlocks(partial)
        val math = blocks.filterIsInstance<RichBlock.MathBlock>().single()
        assertFalse(math.isComplete)
    }

    @Test
    fun codeBlockWithDollarSigns_notParsedAsMath() {
        val raw = """
            ```bash
            echo ${'$'}HOME
            echo ${'$'}${'$'}
            ```
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        assertEquals(0, blocks.filterIsInstance<RichBlock.MathBlock>().size)
        val code = blocks.filterIsInstance<RichBlock.CodeBlock>().single()
        assertEquals("bash", code.lang)
        assertTrue(code.code.contains("${'$'}HOME"))
    }

    @Test
    fun markdownTableWithEquations_parsedAsTableBlock() {
        val raw = """
            | Formula | Meaning |
            | --- | --- |
            | ${'$'}E = mc^2${'$'} | Mass-energy |
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        val table = blocks.filterIsInstance<RichBlock.TableBlock>().single()
        assertEquals(listOf("Formula", "Meaning"), table.headers)
        assertEquals(1, table.rows.size)
    }

    @Test
    fun markdownTableWithPipesInsideMath_doesNotSplitColumns() {
        val raw = """
            | Case | Result |
            | --- | --- |
            | ${'$'}n = -1${'$'} | ${'$'}\ln|x| + C${'$'} |
        """.trimIndent()
        val blocks = parseRichBlocks(raw)
        val table = blocks.filterIsInstance<RichBlock.TableBlock>().single()
        assertEquals(2, table.headers.size)
        assertEquals(2, table.rows[0].size)
        assertEquals("""${'$'}\ln|x| + C${'$'}""", table.rows[0][1])
    }

    @Test
    fun ordinaryTextWithoutEquations_parsedAsParagraph() {
        val blocks = parseRichBlocks("Hello, this is a normal note without math.")
        val para = blocks.filterIsInstance<RichBlock.Paragraph>().single()
        assertEquals("Hello, this is a normal note without math.", para.text)
    }

    @Test
    fun textAfterAFormula_isKept() {
        val blocks = parseRichBlocks("${'$'}${'$'} x = 2 ${'$'}${'$'} so the answer is 2.\n\n\\[ a\nb \\] done")
        assertEquals(
            listOf(
                RichBlock.MathBlock("x = 2"),
                RichBlock.Paragraph("so the answer is 2."),
                RichBlock.MathBlock("a\nb"),
                RichBlock.Paragraph("done"),
            ),
            blocks,
        )
    }

    @Test
    fun codeBlock_keepsItsBlankLines() {
        val code = parseRichBlocks("```py\n\nx = 1\n\ny = 2\n```").single() as RichBlock.CodeBlock
        assertEquals("\nx = 1\n\ny = 2", code.code)
    }

    @Test
    fun deepHeadings_areHeadings() {
        assertEquals(RichBlock.Heading(4, "Step 1"), parseRichBlocks("#### Step 1").single())
        assertEquals(RichBlock.Paragraph("#hashtag"), parseRichBlocks("#hashtag").single())
    }

    @Test
    fun latexCommands_areReadWhole() {
        // Each of these starts with a shorter command: \right, \subset, \cdot, \in, \le.
        assertEquals("A → B", latexToUnicode("""A \rightarrow B"""))
        assertEquals("A ⊆ B", latexToUnicode("""A \subseteq B"""))
        assertEquals("1 + ⋯ + n", latexToUnicode("""1 + \cdots + n"""))
        assertEquals("∫ x ∞", latexToUnicode("""\int x \infty"""))
        assertEquals("a ← b", latexToUnicode("""a \leftarrow b"""))
        assertEquals("α, β, η, θ", latexToUnicode("""\alpha, \beta, \eta, \theta"""))
        assertEquals("sinh x", latexToUnicode("""\sinh x"""))
    }

    @Test
    fun latexFractionsRootsAndPowers_nest() {
        assertEquals("(1) / (√(2))", latexToUnicode("""\frac{1}{\sqrt{2}}"""))
        assertEquals("((a) / (b)) / (c)", latexToUnicode("""\dfrac{\frac{a}{b}}{c}"""))
        assertEquals("x² + y₁ = 10⁻³", latexToUnicode("""x^2 + y_1 = 10^{-3}"""))
        assertEquals("(x²) / (2)", latexToUnicode("""\frac{x^{2}}{2}"""))
        assertEquals("90°", latexToUnicode("""90^\circ"""))
        assertEquals("90°", latexToUnicode("""90^{\circ}"""))
        assertEquals("42", latexToUnicode("""\boxed{42}"""))
        assertEquals("(x + 1)", latexToUnicode("""\left( x + 1 \right)""").replace("( ", "(").replace(" )", ")"))
        assertEquals("³√(8) = 2", latexToUnicode("""\sqrt[3]{8} = 2"""))
    }

    @Test
    fun unknownLatex_isLeftAsWritten() {
        assertEquals("""\foo x""", latexToUnicode("""\foo x"""))
    }

    private fun inline(text: String) = formatInline(text, androidx.compose.ui.graphics.Color.Red).text

    @Test
    fun inlineMarks_becomeStylesAndNotStrayStars() {
        assertEquals("a bold and slanted word", inline("a **bold** and *slanted* word"))
        assertEquals("3 * 4 * 5 = 60", inline("3 * 4 * 5 = 60"))
        assertEquals("2*3 and 4*5", inline("2*3 and 4*5"))
        assertEquals("• first\n• second", inline("- first\n* second"))
        assertEquals("a - b", inline("a - b"))
    }

    @Test
    fun prices_areNotMaths() {
        assertEquals("It costs ${'$'}5 and ${'$'}10 today", inline("It costs ${'$'}5 and ${'$'}10 today"))
        assertEquals("so x² here", inline("so ${'$'}x^2${'$'} here"))
    }
}
