package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.ui.icons.XnotesIcons

@Immutable
internal sealed class RichBlock {
    data class Heading(val level: Int, val text: String) : RichBlock()
    data class MathBlock(val latex: String, val isComplete: Boolean = true) : RichBlock()
    data class CodeBlock(val lang: String, val code: String) : RichBlock()
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : RichBlock()
    data object Divider : RichBlock()
    data class Paragraph(val text: String) : RichBlock()
}

/**
 * Renders AI responses with proper Math equations, Markdown Tables, Code blocks,
 * Headings, Lists, Bold/Italic, and Inline Math. Each block is drawn on its own, so an answer
 * streaming in redraws only the block it is adding to.
 */
@Composable
fun AiRichMessage(
    raw: String,
    textColor: Color,
    mutedColor: Color,
    accent: Color,
    borderColor: Color,
    isStreaming: Boolean = false,
    onCopyCode: (String) -> Unit,
) {
    val blocks = remember(raw) { parseRichBlocks(raw) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block -> RichBlockView(block, textColor, mutedColor, accent, borderColor, isStreaming, onCopyCode) }
    }
}

/** [formatInline], worked out again only when [text] changes. */
@Composable
private fun inline(text: String, accent: Color): AnnotatedString = remember(text, accent) { formatInline(text, accent) }

@Composable
private fun RichBlockView(
    block: RichBlock,
    textColor: Color,
    mutedColor: Color,
    accent: Color,
    borderColor: Color,
    isStreaming: Boolean,
    onCopyCode: (String) -> Unit,
) {
    when (block) {
        is RichBlock.Heading -> {
            Text(
                text = inline(block.text, accent),
                color = textColor,
                fontWeight = FontWeight.Bold,
                fontSize = when (block.level) {
                    1 -> 16.sp
                    2 -> 15.sp
                    else -> 14.sp
                },
                lineHeight = 21.sp,
            )
        }

        is RichBlock.MathBlock -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.06f))
                    .border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                if (block.isComplete && !isStreaming) {
                    KaTeXMathView(
                        latex = block.latex,
                        textColor = textColor,
                    )
                } else {
                    Text(
                        text = if (block.isComplete) latexToUnicode(block.latex) else "Formatting equation...",
                        color = if (block.isComplete) textColor else mutedColor,
                        fontFamily = if (block.isComplete) FontFamily.Serif else FontFamily.Default,
                        fontSize = if (block.isComplete) 14.sp else 12.sp,
                        fontStyle = if (block.isComplete) FontStyle.Normal else FontStyle.Italic,
                    )
                }
            }
        }

        is RichBlock.CodeBlock -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.12f))
                    .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = block.lang.ifBlank { "code" },
                        color = mutedColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Icon(
                        XnotesIcons.copy,
                        contentDescription = "Copy code",
                        tint = mutedColor,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { onCopyCode(block.code) },
                    )
                }
                Text(
                    text = block.code,
                    color = textColor,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }

        is RichBlock.TableBlock -> {
            val colCount = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
            val colWidths = remember(block) {
                List(colCount) { c ->
                    val headerLen = block.headers.getOrElse(c) { "" }.length
                    val maxRowLen = block.rows.maxOfOrNull { it.getOrElse(c) { "" }.length } ?: 0
                    val chars = maxOf(headerLen, maxRowLen)
                    (chars * 7 + 28).coerceIn(88, 210).dp
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
            ) {
                // Header row
                Row(
                    modifier = Modifier
                        .background(accent.copy(alpha = 0.14f))
                        .height(IntrinsicSize.Min),
                ) {
                    for (c in 0 until colCount) {
                        Text(
                            text = inline(block.headers.getOrElse(c) { "" }, accent),
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier
                                .width(colWidths[c])
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                        )
                    }
                }
                // Data rows
                block.rows.forEachIndexed { idx, row ->
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(borderColor.copy(alpha = 0.6f)),
                    )
                    Row(
                        modifier = Modifier
                            .background(if (idx % 2 == 1) borderColor.copy(alpha = 0.12f) else Color.Transparent)
                            .height(IntrinsicSize.Min),
                    ) {
                        for (c in 0 until colCount) {
                            Text(
                                text = inline(row.getOrElse(c) { "" }, accent),
                                color = textColor,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier
                                    .width(colWidths[c])
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        is RichBlock.Divider -> {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(borderColor),
            )
        }

        is RichBlock.Paragraph -> {
            Text(
                text = inline(block.text, accent),
                color = textColor,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

internal fun parseRichBlocks(raw: String): List<RichBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val out = ArrayList<RichBlock>()
    val para = StringBuilder()

    fun flushPara() {
        val s = para.toString().trim()
        if (s.isNotEmpty()) out.add(RichBlock.Paragraph(s))
        para.setLength(0)
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Fenced code block
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val from = i + 1
            i = from
            while (i < lines.size && !lines[i].trim().startsWith("```")) i++
            out.add(RichBlock.CodeBlock(lang, lines.subList(from, i).joinToString("\n")))
            i++
            continue
        }

        // Display math block $$ ... $$ or \[ ... \]
        if (trimmed.startsWith("$$") || trimmed.startsWith("\\[")) {
            flushPara()
            val closeTok = if (trimmed.startsWith("$$")) "$$" else "\\]"
            val openTok = if (trimmed.startsWith("$$")) "$$" else "\\["
            val rest = trimmed.removePrefix(openTok)
            val sameLine = rest.indexOf(closeTok)
            if (sameLine >= 0) {
                out.add(RichBlock.MathBlock(rest.substring(0, sameLine).trim()))
                para.append(rest.substring(sameLine + closeTok.length).trim())
                i++
                continue
            }
            val math = StringBuilder(rest)
            var closed = false
            i++
            while (i < lines.size) {
                val cur = lines[i]
                val idx = cur.indexOf(closeTok)
                if (math.isNotEmpty()) math.append('\n')
                i++
                if (idx >= 0) {
                    math.append(cur.substring(0, idx))
                    para.append(cur.substring(idx + closeTok.length).trim())
                    closed = true
                    break
                }
                math.append(cur)
            }
            out.add(RichBlock.MathBlock(math.toString().trim(), isComplete = closed))
            continue
        }

        // Markdown table
        if (trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            flushPara()
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = ArrayList<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            out.add(RichBlock.TableBlock(headers, rows))
            continue
        }

        // Horizontal rule --- or ***
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            flushPara()
            out.add(RichBlock.Divider)
            i++
            continue
        }

        // Heading
        val level = trimmed.takeWhile { it == '#' }.length
        if (level in 1..6 && trimmed.getOrNull(level) == ' ') {
            flushPara()
            out.add(RichBlock.Heading(level, trimmed.drop(level).trim()))
            i++
            continue
        }

        // Blank line splits paragraphs
        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }

        if (para.isNotEmpty()) para.append('\n')
        para.append(line)
        i++
    }
    flushPara()
    return out
}

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    if (!t.contains("|") || !t.contains("-")) return false
    val inner = t.trim('|').replace(" ", "")
    return inner.isNotEmpty() && inner.all { it == '-' || it == ':' || it == '|' }
}

/**
 * Splits a Markdown table row on unescaped `|` while ignoring `|` inside inline math (`$...$`, `\(...\)`)
 * or inline code (`` `...` ``), so expressions like `$\ln|x|$` never break table columns.
 */
private fun splitTableRow(line: String): List<String> {
    val s = line.trim().removePrefix("|").removeSuffix("|")
    val cells = ArrayList<String>()
    val cur = StringBuilder()
    var inDollar = false
    var inCode = false
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch == '\\' && i + 1 < s.length && s[i + 1] == '|') {
            cur.append('|')
            i += 2
            continue
        }
        if (ch == '`' && !inDollar) {
            inCode = !inCode
            cur.append(ch)
            i++
            continue
        }
        if (ch == '$' && !inCode) {
            inDollar = !inDollar
            cur.append(ch)
            i++
            continue
        }
        if (ch == '|' && !inDollar && !inCode) {
            cells.add(cur.toString().trim())
            cur.setLength(0)
            i++
            continue
        }
        cur.append(ch)
        i++
    }
    cells.add(cur.toString().trim())
    return cells
}

internal fun formatInline(text: String, accent: Color): AnnotatedString = buildAnnotatedString {
    // Convert inline \( ... \) to $ ... $ first
    val normalized = text
        .replace("\\(", "$")
        .replace("\\)", "$")

    var i = 0
    while (i < normalized.length) {
        // Bold **...** (recursively formats inline math inside bold!)
        if (normalized.startsWith("**", i)) {
            val end = normalized.indexOf("**", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(formatInline(normalized.substring(i + 2, end), accent))
                pop()
                i = end + 2
                continue
            }
        }
        // Italic *...*, which opens on a word and closes on one, so 3 * 4 * 5 stays as it is
        if (normalized[i] == '*' && normalized.getOrNull(i + 1)?.isWhitespace() == false && normalized.getOrNull(i - 1)?.isLetterOrDigit() != true) {
            val end = normalized.indexOf('*', i + 1)
            if (end > i + 1 && !normalized[end - 1].isWhitespace() && normalized.getOrNull(end + 1)?.isLetterOrDigit() != true && '\n' !in normalized.substring(i, end)) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(formatInline(normalized.substring(i + 1, end), accent))
                pop()
                i = end + 1
                continue
            }
        }
        // A list item's mark
        if ((normalized[i] == '-' || normalized[i] == '*') && normalized.getOrNull(i + 1) == ' ' &&
            normalized.substring(normalized.lastIndexOf('\n', i - 1).coerceAtLeast(-1) + 1, i).isBlank()
        ) {
            append("• ")
            i += 2
            continue
        }
        // Inline code `...`
        if (normalized[i] == '`') {
            val end = normalized.indexOf('`', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = accent))
                append(normalized.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }
        // Inline math $...$
        if (normalized[i] == '$') {
            val end = normalized.indexOf('$', i + 1)
            // Maths does not open or close on a space, and prices do: "$5 and $10".
            if (end > i + 1 && !(normalized[end - 1].isWhitespace() && normalized[i + 1].isDigit())) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, color = accent))
                append(latexToUnicode(normalized.substring(i + 1, end)))
                pop()
                i = end + 1
                continue
            }
        }
        append(normalized[i])
        i++
    }
}

/** A command that is a function's name stands for the name. */
private val LATEX_NAMES = setOf(
    "ln", "log", "sin", "cos", "tan", "cot", "sec", "csc", "sinh", "cosh", "tanh", "arcsin", "arccos", "arctan",
    "exp", "lim", "max", "min", "sup", "inf", "det", "dim", "gcd", "arg", "deg", "mod",
)

private val LATEX_SYMBOLS = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε",
    "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "θ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ",
    "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ",
    "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
    "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ",
    "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "ast" to "∗", "star" to "⋆", "circ" to "∘",
    "cdots" to "⋯", "ldots" to "…", "dots" to "…", "vdots" to "⋮", "ddots" to "⋱",
    "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "ll" to "≪", "gg" to "≫",
    "approx" to "≈", "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅", "propto" to "∝",
    "infty" to "∞", "partial" to "∂", "nabla" to "∇", "hbar" to "ℏ", "ell" to "ℓ", "angle" to "∠", "perp" to "⊥", "parallel" to "∥",
    "int" to "∫", "iint" to "∬", "oint" to "∮", "sum" to "∑", "prod" to "∏", "sqrt" to "√",
    "rightarrow" to "→", "to" to "→", "longrightarrow" to "→", "leftarrow" to "←", "leftrightarrow" to "↔", "mapsto" to "↦",
    "Rightarrow" to "⇒", "implies" to "⇒", "Leftarrow" to "⇐", "Leftrightarrow" to "⇔", "iff" to "⇔", "rightleftharpoons" to "⇌",
    "uparrow" to "↑", "downarrow" to "↓",
    "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇",
    "cup" to "∪", "cap" to "∩", "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬",
    "land" to "∧", "lor" to "∨", "therefore" to "∴", "because" to "∵", "degree" to "°", "prime" to "′",
    "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "mid" to "|", "vert" to "|",
    "quad" to "  ", "qquad" to "    ", "displaystyle" to "", "textstyle" to "", "scriptstyle" to "", "limits" to "", "nolimits" to "",
)

private val LATEX_COMMAND = Regex("""\\([a-zA-Z]+)""")
private val LATEX_FENCE = Regex("""\\(?:left|right|big|Big|bigg|Bigg)[lrm]?(?![a-zA-Z])\s*(\.)?""")
private val LATEX_ENVIRONMENT = Regex("""\\(?:begin|end)\{(?:aligned|align\*?|gathered|gather\*?|equation\*?|split)\}""")
private val LATEX_NEWLINE = Regex("""\\\\(?:\[[^\]]*\])?""")
private val LATEX_SPACE = Regex("""\\[,;: ]""")
private val LATEX_FRACTION = Regex("""\\[dt]?frac\s*\{([^{}]+)\}\s*\{([^{}]+)\}""")
private val LATEX_ROOT = Regex("""\\sqrt\s*\{([^{}]+)\}""")
private val LATEX_NTH_ROOT = Regex("""\\sqrt\s*\[([^\]]+)\]\s*\{([^{}]+)\}""")
private val LATEX_FONT = Regex("""\\(?:text|textbf|textit|mathrm|mathbf|mathit|mathsf|mathbb|mathcal|operatorname|vec|hat|bar|overline|boldsymbol)\s*\{([^{}]*)\}""")
private val LATEX_DEGREES = Regex("""\^\{?\s*\\circ\s*\}?""")
private val SUPERSCRIPT_GROUP = Regex("""\^\{\s*([0-9+\-ni\s]+)\s*\}""")
private val SUPERSCRIPT = Regex("""\^([0-9n])""")
private val SUBSCRIPT_GROUP = Regex("""_\{\s*([0-9+\-\s]+)\s*\}""")
private val SUBSCRIPT = Regex("""_([0-9])""")
private val WIDE_GAP = Regex(" {3,}")

private const val SUPERSCRIPT_FROM = "0123456789+-ni"
private const val SUPERSCRIPT_TO = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻ⁿⁱ"
private const val SUBSCRIPT_FROM = "0123456789+-"
private const val SUBSCRIPT_TO = "₀₁₂₃₄₅₆₇₈₉₊₋"

private fun raised(s: String): String = s.map { c -> SUPERSCRIPT_FROM.indexOf(c).let { if (it < 0) c else SUPERSCRIPT_TO[it] } }.joinToString("")

private fun lowered(s: String): String = s.map { c -> SUBSCRIPT_FROM.indexOf(c).let { if (it < 0) c else SUBSCRIPT_TO[it] } }.joinToString("")

/** The text inside the braces of [command], with the command itself gone. */
private fun unwrapped(src: String, command: String): String {
    val idx = src.indexOf("$command{")
    if (idx < 0) return src
    val open = idx + command.length
    var depth = 0
    for (k in open until src.length) {
        if (src[k] == '{') depth++
        else if (src[k] == '}' && --depth == 0) return src.substring(0, idx) + src.substring(open + 1, k) + src.substring(k + 1)
    }
    return src
}

/** Converts common LaTeX math expressions into clean readable Unicode math notation. */
fun latexToUnicode(src: String): String {
    var s = src.trim()
    repeat(3) { s = unwrapped(s, "\\boxed") }

    s = s.replace("\\begin{cases}", "\n{\n  ").replace("\\end{cases}", "\n}")
    s = LATEX_ENVIRONMENT.replace(s, "")
    s = LATEX_NEWLINE.replace(s, "\n  ")
    s = s.replace("&", "   ").replace("\\!", "")
    s = LATEX_SPACE.replace(s, " ")
    s = LATEX_FENCE.replace(s, "") // sizes a bracket; "\left." stands for a bracket left out

    // Innermost first, so a pass at a time works outwards through what is nested
    repeat(4) {
        s = LATEX_FONT.replace(s) { it.groupValues[1] }
        s = LATEX_ROOT.replace(s) { "√(${it.groupValues[1].trim()})" }
        s = LATEX_NTH_ROOT.replace(s) { "${raised(it.groupValues[1].trim())}√(${it.groupValues[2].trim()})" }
        s = LATEX_FRACTION.replace(s) { "(${it.groupValues[1].trim()}) / (${it.groupValues[2].trim()})" }
        s = SUPERSCRIPT_GROUP.replace(s) { raised(it.groupValues[1].trim()) }
        s = SUBSCRIPT_GROUP.replace(s) { lowered(it.groupValues[1].trim()) }
    }
    s = LATEX_DEGREES.replace(s, "°")
    s = LATEX_COMMAND.replace(s) { m ->
        val name = m.groupValues[1]
        LATEX_SYMBOLS[name] ?: if (name in LATEX_NAMES) name else m.value
    }
    s = SUPERSCRIPT.replace(s) { raised(it.groupValues[1]) }
    s = SUBSCRIPT.replace(s) { lowered(it.groupValues[1]) }
    s = s.replace("\\{", "{").replace("\\}", "}").replace("\\%", "%")
    return WIDE_GAP.replace(s, "  ").trim()
}
