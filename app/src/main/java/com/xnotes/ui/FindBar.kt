package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/**
 * The find bar that floats over the open note — search inside a document the way readers do it:
 * a word or phrase, every match tinted on the pages, previous and next between them, and where the
 * current one stands. It reads and drives the same search the side panel uses, so what is found
 * here and there is one and the same.
 */
@Composable
internal fun FindBar(editor: Editor, modifier: Modifier = Modifier) {
    if (!editor.findBarOpen) return
    LaunchedEffect(editor) { editor.openSearchSession() }
    val palette = LocalPalette.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val text = palette.text.toComposeColor()
    val dim = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    var field by remember { mutableStateOf(TextFieldValue(editor.searchQuery, TextRange(0, editor.searchQuery.length))) }
    LaunchedEffect(editor.searchFocusTick) {
        runCatching { focus.requestFocus() }
        field = field.copy(selection = TextRange(0, field.text.length))
    }
    val results = editor.searchResults
    val at = editor.searchCurrent?.let { hit -> results?.indexOf(hit) ?: -1 } ?: -1
    val count = results?.count ?: 0
    val standing = when {
        editor.searchQuery.isBlank() -> null
        results == null -> "…"
        count == 0 -> if (results.done) "No matches" else "…"
        at >= 0 -> "${at + 1} of $count"
        else -> "$count found"
    }
    Row(
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .height(42.dp)
            .clip(CircleShape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), CircleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(XnotesIcons.search, contentDescription = null, tint = dim, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.widthIn(min = 90.dp, max = 220.dp)) {
            if (field.text.isEmpty()) Text("Find in document", color = dim, fontSize = 13.5.sp)
            BasicTextField(
                value = field,
                onValueChange = { next ->
                    field = next
                    editor.searchFor(next.text)
                },
                singleLine = true,
                textStyle = TextStyle(color = text, fontSize = 13.5.sp),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    editor.searchStep(true)
                    focusManager.clearFocus()
                }),
                modifier = Modifier.focusRequester(focus),
            )
        }
        Spacer(Modifier.width(8.dp))
        FindToggle("Aa", editor.searchMatchCase, accent, dim) { editor.toggleSearchMatchCase() }
        Spacer(Modifier.width(4.dp))
        FindToggle("W", editor.searchWholeWords, accent, dim) { editor.toggleSearchWholeWords() }
        if (standing != null) {
            Spacer(Modifier.width(8.dp))
            Text(standing, color = if (count == 0 && results?.done == true) dim else text, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            XnotesIcons.prev,
            contentDescription = "Previous match",
            tint = if (count > 0) text else dim.copy(alpha = 0.4f),
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .clickable(enabled = count > 0) { editor.searchStep(false) }
                .padding(6.dp),
        )
        Icon(
            XnotesIcons.next,
            contentDescription = "Next match",
            tint = if (count > 0) text else dim.copy(alpha = 0.4f),
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .clickable(enabled = count > 0) { editor.searchStep(true) }
                .padding(6.dp),
        )
        Text(
            "✕",
            color = dim,
            fontSize = 13.sp,
            modifier = Modifier
                .clip(CircleShape)
                .clickable {
                    focusManager.clearFocus()
                    editor.closeFindBar()
                }
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}

/** A small on/off switch of the find bar: match case, whole words. */
@Composable
private fun FindToggle(label: String, on: Boolean, accent: androidx.compose.ui.graphics.Color, dim: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        label,
        color = if (on) accent else dim,
        fontSize = 12.sp,
        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (on) accent.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
}
