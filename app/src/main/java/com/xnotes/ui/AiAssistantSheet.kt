package com.xnotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.platform.AiChatSession
import com.xnotes.platform.AiChatStore
import com.xnotes.platform.AiMessage
import com.xnotes.platform.NvidiaAiClient
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Incoming request to ask NVIDIA AI from PDF text selection or cropped canvas frame. */
data class AiRequest(
    val id: String = UUID.randomUUID().toString(),
    val text: String? = null,
    val image: Bitmap? = null,
)

private enum class AiSheetView { CHAT, HISTORY, SETTINGS }

/**
 * Floating NVIDIA AI assistant sheet:
 * - Uses free NVIDIA NIM API (build.nvidia.com) with live auto-updating model dropdown
 * - Supports text questions, cropped question images (vision), multi-turn follow-ups,
 *   1-tap copy, saved chat history, and in-sheet API key / model settings.
 */
@Composable
fun AiAssistantSheet(
    request: AiRequest?,
    showHistoryInitially: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    val bg = palette.surface.toComposeColor()
    val cardBg = palette.canvas.toComposeColor()
    val textColor = palette.ink.toComposeColor()
    val mutedColor = palette.inkMuted.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val borderColor = palette.rule.toComposeColor()

    var view by remember(showHistoryInitially, request?.id) {
        mutableStateOf(
            when {
                request != null -> AiSheetView.CHAT
                showHistoryInitially -> AiSheetView.HISTORY
                NvidiaAiClient.getApiKey(context).isEmpty() -> AiSheetView.SETTINGS
                else -> AiSheetView.CHAT
            }
        )
    }

    var sessions by remember { mutableStateOf(AiChatStore.loadSessions(context)) }
    var activeSessionId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var activeTitle by remember { mutableStateOf("NVIDIA AI") }
    var messages by remember { mutableStateOf<List<AiMessage>>(emptyList()) }
    var inputText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // Live auto-updating model lists
    var textModels by remember { mutableStateOf(NvidiaAiClient.getCachedTextModels(context)) }
    var visionModels by remember { mutableStateOf(NvidiaAiClient.getCachedVisionModels(context)) }
    var selectedTextModel by remember { mutableStateOf(NvidiaAiClient.getModel(context)) }
    var selectedVisionModel by remember { mutableStateOf(NvidiaAiClient.getVisionModel(context)) }
    var refreshingModels by remember { mutableStateOf(false) }
    var modelRefreshNote by remember { mutableStateOf<String?>(null) }

    // Settings state
    var apiKeyDraft by remember { mutableStateOf(NvidiaAiClient.getApiKey(context)) }
    var showKey by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    fun doRefreshModels(silent: Boolean = false) {
        if (refreshingModels) return
        refreshingModels = true
        if (!silent) modelRefreshNote = "Updating models from NVIDIA..."
        scope.launch {
            try {
                val (tModels, vModels) = NvidiaAiClient.refreshModels(context)
                textModels = tModels
                visionModels = vModels
                selectedTextModel = NvidiaAiClient.getModel(context)
                selectedVisionModel = NvidiaAiClient.getVisionModel(context)
                modelRefreshNote = "Updated · ${tModels.size} active models"
            } catch (e: Exception) {
                if (!silent) {
                    modelRefreshNote = e.message ?: "Could not refresh models"
                }
            } finally {
                refreshingModels = false
            }
        }
    }

    // Auto-update model list in background if cache is empty or older than 12 hours
    LaunchedEffect(Unit) {
        if (NvidiaAiClient.isModelCacheStale(context)) {
            doRefreshModels(silent = true)
        }
    }

    fun persistCurrent(updated: List<AiMessage>, title: String = activeTitle) {
        if (updated.isEmpty()) return
        val session = AiChatSession(
            id = activeSessionId,
            title = title.take(80),
            updatedAt = System.currentTimeMillis(),
            messages = updated,
        )
        AiChatStore.upsertSession(context, session)
        sessions = AiChatStore.loadSessions(context)
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Answer", text))
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    fun sendToNvidia(updatedHistory: List<AiMessage>, image: Bitmap? = null) {
        loading = true
        errorText = null
        scope.launch {
            try {
                val reply = NvidiaAiClient.chat(context, updatedHistory, image)
                val finalMsgs = updatedHistory + AiMessage(isUser = false, text = reply)
                messages = finalMsgs
                persistCurrent(finalMsgs)
            } catch (e: Exception) {
                errorText = e.message ?: "Request failed."
                if (NvidiaAiClient.getApiKey(context).isEmpty()) {
                    view = AiSheetView.SETTINGS
                }
            } finally {
                loading = false
            }
        }
    }

    // Start a fresh session whenever a new request arrives
    LaunchedEffect(request?.id) {
        if (request == null) return@LaunchedEffect
        activeSessionId = UUID.randomUUID().toString()
        val promptText = when {
            !request.text.isNullOrBlank() -> request.text.trim()
            request.image != null -> "Solve or explain this cropped question step-by-step."
            else -> return@LaunchedEffect
        }
        activeTitle = if (request.image != null) "Cropped Question" else promptText.take(60)
        val initial = listOf(AiMessage(isUser = true, text = promptText))
        messages = initial
        persistCurrent(initial, activeTitle)
        view = AiSheetView.CHAT
        sendToNvidia(initial, request.image)
    }

    LaunchedEffect(messages.size, loading) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.materialColors.scrim.withAlpha(110).toComposeColor())
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.56f)
                .padding(14.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .border(1.dp, borderColor, RoundedCornerShape(16.dp))
                .clickable(enabled = false) {}
                .padding(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        XnotesIcons.aiSparkle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when (view) {
                            AiSheetView.HISTORY -> "AI Chat History"
                            AiSheetView.SETTINGS -> "NVIDIA AI Settings"
                            AiSheetView.CHAT -> "NVIDIA AI"
                        },
                        color = textColor,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconButton(onClick = { view = if (view == AiSheetView.SETTINGS) AiSheetView.CHAT else AiSheetView.SETTINGS }) {
                    Icon(
                        XnotesIcons.sliders,
                        contentDescription = "AI Settings",
                        tint = if (view == AiSheetView.SETTINGS) accent else textColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = { view = if (view == AiSheetView.HISTORY) AiSheetView.CHAT else AiSheetView.HISTORY }) {
                    Icon(
                        XnotesIcons.clock,
                        contentDescription = "AI History",
                        tint = if (view == AiSheetView.HISTORY) accent else textColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(XnotesIcons.close, contentDescription = "Close", tint = textColor, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(8.dp))

            when (view) {
                AiSheetView.SETTINGS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Paste your free NVIDIA API key from build.nvidia.com (starts with nvapi-). Stored locally on this device only.",
                            color = mutedColor,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = { apiKeyDraft = it },
                            label = { Text("NVIDIA API Key (nvapi-...)") },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(XnotesIcons.eye, contentDescription = "Toggle visibility", tint = mutedColor, modifier = Modifier.size(18.dp))
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textColor,
                                unfocusedTextColor = textColor,
                                focusedBorderColor = accent,
                                unfocusedBorderColor = borderColor,
                                focusedLabelColor = accent,
                                unfocusedLabelColor = mutedColor,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        // Auto-updating Text Model Dropdown
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Text Model", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            OutlinedButton(
                                onClick = { doRefreshModels(silent = false) },
                                enabled = !refreshingModels,
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text(
                                    if (refreshingModels) "Updating..." else "Refresh Models",
                                    fontSize = 11.sp,
                                    color = accent,
                                )
                            }
                        }

                        ModelDropdownBox(
                            selectedModel = selectedTextModel,
                            models = textModels,
                            cardBg = cardBg,
                            textColor = textColor,
                            mutedColor = mutedColor,
                            accent = accent,
                            borderColor = borderColor,
                            onSelect = { m ->
                                selectedTextModel = m
                                NvidiaAiClient.setModel(context, m)
                            },
                        )

                        // Auto-updating Vision Model Dropdown
                        Text("Vision Model (for Cropped Questions)", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        ModelDropdownBox(
                            selectedModel = selectedVisionModel,
                            models = visionModels,
                            cardBg = cardBg,
                            textColor = textColor,
                            mutedColor = mutedColor,
                            accent = accent,
                            borderColor = borderColor,
                            onSelect = { m ->
                                selectedVisionModel = m
                                NvidiaAiClient.setVisionModel(context, m)
                            },
                        )

                        modelRefreshNote?.let { note ->
                            Text(note, color = mutedColor, fontSize = 11.sp)
                        }

                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = {
                                NvidiaAiClient.setApiKey(context, apiKeyDraft)
                                NvidiaAiClient.setModel(context, selectedTextModel)
                                NvidiaAiClient.setVisionModel(context, selectedVisionModel)
                                Toast.makeText(context, "NVIDIA AI settings saved", Toast.LENGTH_SHORT).show()
                                doRefreshModels(silent = true)
                                view = AiSheetView.CHAT
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                AiSheetView.HISTORY -> {
                    if (sessions.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "No saved AI chats yet.\nSelect text or tap Ask AI to start.",
                                color = mutedColor,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(sessions, key = { it.id }) { s ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(cardBg)
                                        .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                                        .clickable {
                                            activeSessionId = s.id
                                            activeTitle = s.title
                                            messages = s.messages
                                            errorText = null
                                            view = AiSheetView.CHAT
                                        }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            s.title,
                                            color = textColor,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${s.messages.size} messages · ${fmt.format(Date(s.updatedAt))}",
                                            color = mutedColor,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    IconButton(onClick = {
                                        AiChatStore.deleteSession(context, s.id)
                                        sessions = AiChatStore.loadSessions(context)
                                    }) {
                                        Icon(XnotesIcons.trash, contentDescription = "Delete", tint = mutedColor, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                AiSheetView.CHAT -> {
                    // Quick Model Dropdown right inside Chat view
                    ModelDropdownBox(
                        selectedModel = selectedTextModel,
                        models = textModels,
                        cardBg = cardBg,
                        textColor = textColor,
                        mutedColor = mutedColor,
                        accent = accent,
                        borderColor = borderColor,
                        compact = true,
                        onSelect = { m ->
                            selectedTextModel = m
                            NvidiaAiClient.setModel(context, m)
                        },
                    )
                    Spacer(Modifier.height(8.dp))

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (messages.isEmpty() && !loading) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "Ask any question below, select text in a note/PDF, or crop a question with the AI button.",
                                        color = mutedColor,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                        }

                        items(messages) { msg ->
                            val isUser = msg.isUser
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isUser) accent.copy(alpha = 0.14f) else cardBg)
                                    .border(1.dp, if (isUser) accent.copy(alpha = 0.35f) else borderColor, RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (isUser) "You" else "NVIDIA AI",
                                        color = if (isUser) accent else mutedColor,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp,
                                    )
                                    if (!isUser) {
                                        Icon(
                                            XnotesIcons.copy,
                                            contentDescription = "Copy answer",
                                            tint = mutedColor,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { copyToClipboard(msg.text) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = msg.text,
                                    color = textColor,
                                    fontSize = 13.5.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                        }

                        if (loading) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        color = accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text("Thinking...", color = mutedColor, fontSize = 13.sp)
                                }
                            }
                        }

                        errorText?.let { err ->
                            item {
                                Text(
                                    text = err,
                                    color = palette.danger.toComposeColor(),
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.danger.toComposeColor().copy(alpha = 0.1f))
                                        .padding(10.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Follow-up input row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            placeholder = { Text("Ask a follow-up...", fontSize = 13.sp) },
                            singleLine = false,
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textColor,
                                unfocusedTextColor = textColor,
                                focusedBorderColor = accent,
                                unfocusedBorderColor = borderColor,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val q = inputText.trim()
                                if (q.isEmpty() || loading) return@Button
                                inputText = ""
                                if (messages.isEmpty()) {
                                    activeSessionId = UUID.randomUUID().toString()
                                    activeTitle = q.take(60)
                                }
                                val next = messages + AiMessage(isUser = true, text = q)
                                messages = next
                                persistCurrent(next)
                                sendToNvidia(next, image = null)
                            },
                            enabled = !loading && inputText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = accent),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Send", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelDropdownBox(
    selectedModel: String,
    models: List<String>,
    cardBg: Color,
    textColor: Color,
    mutedColor: Color,
    accent: Color,
    borderColor: Color,
    compact: Boolean = false,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(cardBg)
                .border(1.dp, if (expanded) accent else borderColor, RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = selectedModel,
                color = textColor,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                XnotesIcons.chevronDown,
                contentDescription = "Select model",
                tint = mutedColor,
                modifier = Modifier.size(16.dp),
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .heightIn(max = 320.dp)
                .background(cardBg),
        ) {
            models.forEach { modelId ->
                val isSelected = modelId == selectedModel
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = modelId,
                                color = if (isSelected) accent else textColor,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isSelected) {
                                Icon(
                                    XnotesIcons.check,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(modelId)
                    },
                )
            }
        }
    }
}
