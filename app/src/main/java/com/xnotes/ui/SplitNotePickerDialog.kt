package com.xnotes.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.core.util.DocumentKind
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private data class SplitCandidate(
    val title: String,
    val folderPath: String,
    val documentUri: String,
    val kind: DocumentKind?,
)

/** What the folder [root] held the last time the dialog read it, shown at once while it is read again. */
private class SplitListing(val root: String, val candidates: List<SplitCandidate>)

private var lastListing: SplitListing? = null

/** How often a long read shows what it has found so far. */
private const val SHOW_MS = 500L

/** Every note, PDF and canvas under [root], by name; [onSome] gets those found so far while a large folder is read. IO. */
private suspend fun splitCandidates(editor: Editor, root: String, onSome: suspend (List<SplitCandidate>) -> Unit): List<SplitCandidate> {
    fun List<SplitCandidate>.byName() = sortedBy { it.title.lowercase() }
    val found = ArrayList<SplitCandidate>()
    val seen = HashSet<String>()
    val queue = ArrayDeque<Pair<String, String>>()
    queue.add(editor.browseRootDocId(root) to "")
    var shownAt = SystemClock.elapsedRealtime()
    while (queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val (docId, path) = queue.removeFirst()
        if (!seen.add(docId)) continue // guard against any cyclic SAF links
        for (entry in editor.browseChildren(root, docId)) {
            if (entry.isDir) queue.add(editor.browseDocId(entry.documentUri) to if (path.isEmpty()) entry.name else "$path/${entry.name}")
            else found.add(SplitCandidate(DocumentKind.stripSuffix(entry.name), path, entry.documentUri, DocumentKind.ofName(entry.name)))
        }
        val now = SystemClock.elapsedRealtime()
        if (now - shownAt >= SHOW_MS) {
            shownAt = now
            onSome(found.byName())
        }
    }
    return found.byName()
}

/** Dialog triggered by the toolbar's `+` button to pick a second note/PDF/canvas to open in split screen. */
@Composable
internal fun SplitNotePickerDialog(
    editor: Editor,
    currentUri: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()

    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var listed by remember { mutableStateOf<List<SplitCandidate>>(emptyList()) }

    LaunchedEffect(editor.browseRoot) {
        loading = true
        val root = editor.browseRoot
        val known = lastListing?.takeIf { it.root == root }?.candidates
        listed = known.orEmpty()
        if (root != null) {
            listed = withContext(Dispatchers.IO) {
                splitCandidates(editor, root) { some -> if (known == null) withContext(Dispatchers.Main) { listed = some } }
            }
            lastListing = SplitListing(root, listed)
        }
        loading = false
    }

    val candidates = remember(listed, currentUri) { listed.filter { it.documentUri != currentUri } }
    val filtered = remember(candidates, query) {
        val q = query.trim()
        if (q.isEmpty()) candidates
        else candidates.filter { it.title.contains(q, ignoreCase = true) || it.folderPath.contains(q, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.menuBg.toComposeColor(),
        title = {
            Text(
                "Open in Split Screen",
                color = textColor,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search notes, canvases, PDFs…", color = dimColor, fontSize = 13.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = textColor,
                        unfocusedTextColor = textColor,
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = palette.border.toComposeColor(),
                        cursorColor = accentColor,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                when {
                    loading && filtered.isEmpty() -> {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = accentColor, modifier = Modifier.size(28.dp))
                        }
                    }
                    filtered.isEmpty() -> {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                if (candidates.isEmpty()) "No other notes found in your folder." else "No matching notes.",
                                color = dimColor,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(filtered, key = { it.documentUri }) { item ->
                                val icon = when (item.kind) {
                                    DocumentKind.PDF -> XnotesIcons.pdfFile
                                    DocumentKind.CANVAS -> XnotesIcons.canvas
                                    else -> XnotesIcons.file
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.surface.toComposeColor())
                                        .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(10.dp))
                                        .clickable { onPick(item.documentUri) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            item.title,
                                            color = textColor,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (item.folderPath.isNotEmpty()) {
                                            Text(
                                                item.folderPath,
                                                color = dimColor,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = dimColor)
            }
        },
    )
}
