package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.platform.NvidiaModel
import com.xnotes.platform.NvidiaModels
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/** A list this short is read at a glance, so it gets no search field. */
private const val SEARCHABLE_FROM = 7

/**
 * A model selector: the model in use on a card, and under it a menu with a search field over the
 * list. What is typed is matched by [NvidiaModels.search], and a whole id typed in can be used even
 * when NVIDIA's list leaves it out. [status] says how fresh the list is, or why it could not be
 * updated.
 */
@Composable
internal fun AiModelPicker(
    selected: String,
    models: List<NvidiaModel>,
    denied: Set<String> = emptySet(),
    compact: Boolean = false,
    status: String? = null,
    onOpen: () -> Unit = {},
    onSelect: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val cardBg = palette.surface.toComposeColor()
    val textColor = palette.text.toComposeColor()
    val dim = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val edge = palette.border.toComposeColor()
    val density = LocalDensity.current

    var open by remember { mutableStateOf(false) }
    var anchorPx by remember { mutableIntStateOf(0) }
    val current = models.firstOrNull { it.id == selected } ?: remember(selected) { NvidiaModel(selected) }

    Box(Modifier.fillMaxWidth().onSizeChanged { anchorPx = it.width }) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(cardBg)
                .border(1.dp, if (open) accent else edge, RoundedCornerShape(12.dp))
                .clickable {
                    onOpen()
                    open = true
                }
                .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selected,
                color = textColor,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (current.vision) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Vision",
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
            if (selected in denied) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Unavailable",
                    color = dim,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(dim.copy(alpha = 0.12f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                if (models.size >= SEARCHABLE_FROM) XnotesIcons.search else XnotesIcons.chevronDown,
                contentDescription = "Select model",
                tint = dim,
                modifier = Modifier.size(16.dp),
            )
        }

        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // Kept inside the menu, so each opening starts with an empty search.
            var query by remember { mutableStateOf("") }
            val hits = remember(models, query) { NvidiaModels.search(models, query) }
            val typedId = query.trim().takeIf { q -> NvidiaModels.isTypedId(q) && models.none { it.id.equals(q, ignoreCase = true) } }
            val scroll = rememberScrollState()
            LaunchedEffect(query) { scroll.scrollTo(0) } // the closest match is on top

            fun choose(id: String) {
                open = false
                onSelect(id)
            }

            Column(Modifier.width(with(density) { anchorPx.toDp() }.coerceIn(272.dp, 460.dp))) {
                if (models.size >= SEARCHABLE_FROM) {
                    ModelSearchField(query, onChange = { query = it }, onDone = { (hits.firstOrNull()?.id ?: typedId)?.let(::choose) })
                    Spacer(Modifier.height(4.dp))
                }
                Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(scroll)) {
                    hits.forEach { model ->
                        val isSelected = model.id == selected
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = model.id,
                                        color = if (isSelected) accent else textColor,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (model.vision) {
                                        Text("Vision", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                    }
                                    if (model.id in denied) {
                                        Text("Unavailable", color = dim, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                    }
                                    if (isSelected) {
                                        Icon(XnotesIcons.check, contentDescription = "In use", tint = accent, modifier = Modifier.size(14.dp))
                                    }
                                }
                            },
                            onClick = { choose(model.id) },
                        )
                    }
                    if (typedId != null) {
                        DropdownMenuItem(
                            text = { Text("Use \"$typedId\"", color = accent, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = { choose(typedId) },
                        )
                    } else if (hits.isEmpty()) {
                        Text(
                            text = "No model matches \"${query.trim()}\". A full id, like nvidia/nemotron-3-ultra-550b-a55b, can be typed in too.",
                            color = dim,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                }
                if (status != null) {
                    Text(
                        text = status,
                        color = dim,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelSearchField(query: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val palette = LocalPalette.current
    val dim = palette.textDim.toComposeColor()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(38.dp)
            .clip(CircleShape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), CircleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(XnotesIcons.search, contentDescription = null, tint = dim, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text("Search models", color = dim, fontSize = 13.sp, maxLines = 1)
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = palette.text.toComposeColor(), fontSize = 13.sp),
                cursorBrush = SolidColor(palette.accent.toComposeColor()),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                XnotesIcons.close,
                contentDescription = "Clear search",
                tint = dim,
                modifier = Modifier.size(16.dp).clip(CircleShape).clickable { onChange("") },
            )
        }
    }
}
