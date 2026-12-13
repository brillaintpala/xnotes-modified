package com.xnotes.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Incoming request to ask NVIDIA AI from text selection or cropped canvas frame. */
data class AiRequest(
    val id: String = UUID.randomUUID().toString(),
    val text: String? = null,
    val image: Bitmap? = null,
)

private enum class AiSheetView { CHAT, HISTORY, SETTINGS }

/**
 * Floating NVIDIA AI assistant sheet:
 * - Live auto-updating model dropdown (non-EOL flagship text & vision models)
 * - Capability-aware UI: Image & In-App Camera un-gray for Vision models and gray out for text-only models
 * - Voice input (Speech-to-Text), Gallery Image + In-App Camera + Crop, Rich Math/Tables/Code rendering
 * - Saved resumable chat history and in-sheet API key / model settings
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
    val bg = palette.menuBg.toComposeColor()
    val cardBg = palette.surface.toComposeColor()
    val textColor = palette.text.toComposeColor()
    val mutedColor = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val borderColor = palette.border.toComposeColor()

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

    LaunchedEffect(Unit) { AiChatStore.load(context) }
    val sessions by AiChatStore.sessions.collectAsState()
    var activeSessionId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var activeTitle by remember { mutableStateOf("NVIDIA AI") }
    var messages by remember { mutableStateOf<List<AiMessage>>(emptyList()) }
    var inputText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var streamingReply by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var generatedImages by remember { mutableStateOf<List<Pair<String, Bitmap>>>(emptyList()) }

    // Attached image + in-app camera / crop state
    var pendingImage by remember { mutableStateOf<Bitmap?>(null) }
    var showCamera by remember { mutableStateOf(false) }
    var cropTarget by remember { mutableStateOf<Bitmap?>(null) }

    // Live auto-updating model lists
    var textModels by remember { mutableStateOf(NvidiaAiClient.getCachedTextModels(context)) }
    var visionModels by remember { mutableStateOf(NvidiaAiClient.getCachedVisionModels(context)) }
    var selectedTextModel by remember { mutableStateOf(NvidiaAiClient.getModel(context)) }
    var selectedVisionModel by remember { mutableStateOf(NvidiaAiClient.getVisionModel(context)) }
    var selectedImageGenModel by remember { mutableStateOf(NvidiaAiClient.getImageGenModel(context)) }
    var reasoningMode by remember { mutableStateOf(NvidiaAiClient.getReasoningMode(context)) }
    var refreshingModels by remember { mutableStateOf(false) }
    var modelRefreshNote by remember { mutableStateOf<String?>(null) }

    // Capability checks for the currently selected model
    val supportsVision = remember(selectedTextModel) { NvidiaAiClient.isVisionModel(selectedTextModel) }
    val supportsReasoning = remember(selectedTextModel) { NvidiaAiClient.supportsReasoning(selectedTextModel) }

    // Settings state
    var apiKeyDraft by remember { mutableStateOf(NvidiaAiClient.getApiKey(context)) }
    var showKey by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    // Gallery image picker
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()?.let { bmp ->
                pendingImage = bmp
            }
        }
    }

    // Voice input (Android built-in SpeechRecognizer intent)
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                inputText = if (inputText.isBlank()) spoken else "$inputText $spoken"
            }
        }
    }

    fun doRefreshModels(silent: Boolean = false) {
        if (refreshingModels) return
        refreshingModels = true
        if (!silent) modelRefreshNote = "Updating models live from NVIDIA..."
        scope.launch {
            try {
                val (tModels, vModels) = NvidiaAiClient.refreshModels(context)
                textModels = tModels
                visionModels = vModels
                selectedTextModel = NvidiaAiClient.getModel(context)
                selectedVisionModel = NvidiaAiClient.getVisionModel(context)
                modelRefreshNote = "Live · ${tModels.size} active models (${vModels.size} vision)"
            } catch (e: Exception) {
                if (!silent) {
                    modelRefreshNote = e.message ?: "Could not refresh models"
                }
            } finally {
                refreshingModels = false
            }
        }
    }

    // Live auto-refresh whenever cache is stale (30 min TTL)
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
            timestampMs = System.currentTimeMillis(),
            messages = updated,
        )
        AiChatStore.saveSession(context, session)
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Answer", text))
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    fun sendToNvidia(updatedHistory: List<AiMessage>, image: Bitmap? = null) {
        activeJob?.cancel()
        loading = true
        errorText = null
        streamingReply = ""
        statusText = "Preparing request..."
        activeJob = scope.launch {
            try {
                val reply = NvidiaAiClient.streamChat(
                    context = context,
                    history = updatedHistory,
                    image = image,
                    onStatus = { st -> statusText = st },
                    onDelta = { partial -> streamingReply = partial },
                )
                streamingReply = ""
                val finalMsgs = updatedHistory + AiMessage(isUser = false, text = reply)
                messages = finalMsgs
                persistCurrent(finalMsgs)
            } catch (_: CancellationException) {
                val partial = streamingReply.trim()
                streamingReply = ""
                if (partial.isNotEmpty()) {
                    val finalMsgs = updatedHistory + AiMessage(isUser = false, text = "$partial\n\n*(Stopped)*")
                    messages = finalMsgs
                    persistCurrent(finalMsgs)
                }
            } catch (e: Exception) {
                streamingReply = ""
                errorText = e.message ?: "Request failed."
                if (NvidiaAiClient.getApiKey(context).isEmpty()) {
                    view = AiSheetView.SETTINGS
                }
            } finally {
                loading = false
                statusText = ""
                activeJob = null
            }
        }
    }

    fun runImageGen(prompt: String) {
        if (prompt.isBlank() || loading) return
        activeJob?.cancel()
        loading = true
        errorText = null
        statusText = "Generating image..."
        activeJob = scope.launch {
            try {
                val bmp = NvidiaAiClient.generateImage(context, prompt) { st -> statusText = st }
                generatedImages = generatedImages + (prompt to bmp)
                val next = messages + AiMessage(isUser = true, text = "Generate image: $prompt") +
                    AiMessage(isUser = false, text = "Generated image for: **$prompt**")
                messages = next
                persistCurrent(next)
            } catch (_: CancellationException) {
                // User cancelled
            } catch (e: Exception) {
                errorText = e.message ?: "Image generation failed."
            } finally {
                loading = false
                statusText = ""
                activeJob = null
            }
        }
    }

    // Start a fresh session whenever a new external request arrives
    LaunchedEffect(request?.id) {
        if (request == null) return@LaunchedEffect
        activeSessionId = UUID.randomUUID().toString()
        val promptText = when {
            !request.text.isNullOrBlank() -> request.text.trim()
            request.image != null -> "Solve or explain this cropped question step-by-step."
            else -> return@LaunchedEffect
        }
        activeTitle = if (request.image != null) "Cropped Question" else promptText.take(60)
        val initial = listOf(AiMessage(isUser = true, text = promptText, hasImage = request.image != null))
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

    Box(modifier = Modifier.fillMaxSize()) {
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
                    .fillMaxWidth(0.58f)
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

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Chat Model", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                OutlinedButton(
                                    onClick = { doRefreshModels(silent = false) },
                                    enabled = !refreshingModels,
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(
                                        if (refreshingModels) "Updating..." else "Refresh Live",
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
                                onOpen = {
                                    if (NvidiaAiClient.isModelCacheStale(context)) doRefreshModels(silent = true)
                                },
                                onSelect = { m ->
                                    selectedTextModel = m
                                    NvidiaAiClient.setModel(context, m)
                                },
                            )

                            Text("Default Vision Model (for Screen Crop)", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            ModelDropdownBox(
                                selectedModel = selectedVisionModel,
                                models = visionModels,
                                cardBg = cardBg,
                                textColor = textColor,
                                mutedColor = mutedColor,
                                accent = accent,
                                borderColor = borderColor,
                                onOpen = {
                                    if (NvidiaAiClient.isModelCacheStale(context)) doRefreshModels(silent = true)
                                },
                                onSelect = { m ->
                                    selectedVisionModel = m
                                    NvidiaAiClient.setVisionModel(context, m)
                                },
                            )

                            Text("Image Generation Model (GenAI)", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            ModelDropdownBox(
                                selectedModel = selectedImageGenModel,
                                models = NvidiaAiClient.IMAGE_GEN_MODELS,
                                cardBg = cardBg,
                                textColor = textColor,
                                mutedColor = mutedColor,
                                accent = accent,
                                borderColor = borderColor,
                                onSelect = { m ->
                                    selectedImageGenModel = m
                                    NvidiaAiClient.setImageGenModel(context, m)
                                },
                            )

                            // Capability-aware Reasoning Mode selector
                            Text(
                                text = if (supportsReasoning) "Reasoning Mode" else "Reasoning Mode (not supported by current model)",
                                color = if (supportsReasoning) textColor else mutedColor,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (supportsReasoning) 1f else 0.4f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf("off" to "Off", "low" to "Low", "high" to "High").forEach { (mode, label) ->
                                    val selected = reasoningMode == mode
                                    OutlinedButton(
                                        onClick = {
                                            reasoningMode = mode
                                            NvidiaAiClient.setReasoningMode(context, mode)
                                        },
                                        enabled = supportsReasoning,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) accent else textColor,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            }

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
                                                "${s.messages.size} messages · ${fmt.format(Date(s.timestampMs))}",
                                                color = mutedColor,
                                                fontSize = 11.sp,
                                            )
                                        }
                                        IconButton(onClick = { AiChatStore.deleteSession(context, s.id) }) {
                                            Icon(XnotesIcons.trash, contentDescription = "Delete", tint = mutedColor, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AiSheetView.CHAT -> {
                        // Quick live model dropdown
                        ModelDropdownBox(
                            selectedModel = selectedTextModel,
                            models = textModels,
                            cardBg = cardBg,
                            textColor = textColor,
                            mutedColor = mutedColor,
                            accent = accent,
                            borderColor = borderColor,
                            compact = true,
                            onOpen = {
                                if (NvidiaAiClient.isModelCacheStale(context)) doRefreshModels(silent = true)
                            },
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
                                            .padding(vertical = 28.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "Ask by typing, voice, image, camera, or text selection.",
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
                                            text = if (isUser) (if (msg.hasImage) "You · Image" else "You") else "NVIDIA AI",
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
                                    Spacer(Modifier.height(5.dp))
                                    if (isUser) {
                                        Text(
                                            text = msg.text,
                                            color = textColor,
                                            fontSize = 13.5.sp,
                                            lineHeight = 20.sp,
                                        )
                                    } else {
                                        AiRichMessage(
                                            raw = msg.text,
                                            textColor = textColor,
                                            mutedColor = mutedColor,
                                            accent = accent,
                                            borderColor = borderColor,
                                            onCopyCode = { copyToClipboard(it) },
                                        )
                                    }
                                }
                            }

                            // Generated images gallery inside chat
                            if (generatedImages.isNotEmpty()) {
                                items(generatedImages) { (prompt, bmp) ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(cardBg)
                                            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                            .padding(10.dp),
                                    ) {
                                        Text("Generated · $prompt", color = mutedColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.height(6.dp))
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = prompt,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 260.dp)
                                                .clip(RoundedCornerShape(8.dp)),
                                        )
                                    }
                                }
                            }

                            // Live streaming response bubble
                            if (loading && streamingReply.isNotEmpty()) {
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(cardBg)
                                            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                            .padding(12.dp),
                                    ) {
                                        Text("NVIDIA AI · Streaming", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                                        Spacer(Modifier.height(5.dp))
                                        AiRichMessage(
                                            raw = streamingReply,
                                            textColor = textColor,
                                            mutedColor = mutedColor,
                                            accent = accent,
                                            borderColor = borderColor,
                                            onCopyCode = { copyToClipboard(it) },
                                        )
                                    }
                                }
                            }

                            if (loading) {
                                item {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            CircularProgressIndicator(
                                                color = accent,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(statusText.ifBlank { "Thinking..." }, color = mutedColor, fontSize = 12.5.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { activeJob?.cancel() },
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("Stop", color = palette.danger.toComposeColor(), fontSize = 11.5.sp)
                                        }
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

                        // Attached image preview with Crop & Remove actions
                        pendingImage?.let { bmp ->
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(cardBg)
                                    .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Attached image",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(6.dp)),
                                )
                                Text(
                                    text = if (supportsVision) "Image attached" else "Switch to a [Vision] model to send image",
                                    color = if (supportsVision) textColor else mutedColor,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { cropTarget = bmp }, modifier = Modifier.size(32.dp)) {
                                    Icon(XnotesIcons.crop, contentDescription = "Crop image", tint = accent, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { pendingImage = null }, modifier = Modifier.size(32.dp)) {
                                    Icon(XnotesIcons.close, contentDescription = "Remove image", tint = mutedColor, modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        // Capability-aware action strip: Image, In-App Camera, Voice
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            // Gallery Image — grayed out when selected model is text-only
                            IconButton(
                                onClick = { imagePicker.launch("image/*") },
                                enabled = supportsVision && !loading,
                                modifier = Modifier
                                    .size(34.dp)
                                    .alpha(if (supportsVision) 1f else 0.32f),
                            ) {
                                Icon(XnotesIcons.image, contentDescription = "Attach image", tint = textColor, modifier = Modifier.size(19.dp))
                            }

                            // In-App Camera — grayed out when selected model is text-only
                            IconButton(
                                onClick = { showCamera = true },
                                enabled = supportsVision && !loading,
                                modifier = Modifier
                                    .size(34.dp)
                                    .alpha(if (supportsVision) 1f else 0.32f),
                            ) {
                                Icon(XnotesIcons.camera, contentDescription = "In-app camera", tint = textColor, modifier = Modifier.size(19.dp))
                            }

                            // Voice Input (Speech-to-Text) — always active
                            IconButton(
                                onClick = {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your question")
                                    }
                                    runCatching { voiceLauncher.launch(intent) }.onFailure {
                                        Toast.makeText(context, "Voice input unavailable on this device", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = !loading,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(XnotesIcons.mic, contentDescription = "Voice input", tint = textColor, modifier = Modifier.size(19.dp))
                            }

                            // Generate Image (NVIDIA GenAI) — uses inputText as prompt
                            OutlinedButton(
                                onClick = {
                                    val p = inputText.trim()
                                    if (p.isEmpty()) {
                                        Toast.makeText(context, "Type an image prompt first", Toast.LENGTH_SHORT).show()
                                    } else {
                                        inputText = ""
                                        runImageGen(p)
                                    }
                                },
                                enabled = !loading,
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("Gen Image", color = accent, fontSize = 11.sp)
                            }

                            Spacer(Modifier.weight(1f))
                            Text(
                                text = if (supportsVision) "Vision" else "Text-only",
                                color = if (supportsVision) accent else mutedColor,
                                fontSize = 11.sp,
                            )
                        }

                        Spacer(Modifier.height(4.dp))

                        // Follow-up input row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                placeholder = { Text("Ask a question...", fontSize = 13.sp) },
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
                                    val img = if (supportsVision) pendingImage else null
                                    val q = inputText.trim().ifBlank {
                                        if (img != null) "Solve or explain this image step-by-step." else ""
                                    }
                                    if (q.isEmpty() || loading) return@Button
                                    inputText = ""
                                    pendingImage = null
                                    if (messages.isEmpty()) {
                                        activeSessionId = UUID.randomUUID().toString()
                                        activeTitle = q.take(60)
                                    }
                                    val next = messages + AiMessage(isUser = true, text = q, hasImage = img != null)
                                    messages = next
                                    persistCurrent(next)
                                    sendToNvidia(next, image = img)
                                },
                                enabled = !loading && (inputText.isNotBlank() || (supportsVision && pendingImage != null)),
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

        // Full-screen In-App Camera overlay -> hands photo straight to Crop overlay
        if (showCamera) {
            AiCameraOverlay(
                onCaptured = { bmp ->
                    showCamera = false
                    cropTarget = bmp
                },
                onCancel = { showCamera = false },
            )
        }

        // Full-screen Crop overlay for camera or gallery image
        cropTarget?.let { target ->
            AiCropOverlay(
                frame = target,
                onConfirm = { cropped ->
                    cropTarget = null
                    pendingImage = cropped
                },
                onCancel = { cropTarget = null },
            )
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
    onOpen: () -> Unit = {},
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedIsVision = NvidiaAiClient.isVisionModel(selectedModel)

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(cardBg)
                .border(1.dp, if (expanded) accent else borderColor, RoundedCornerShape(10.dp))
                .clickable {
                    onOpen()
                    expanded = true
                }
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
            if (selectedIsVision) {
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
            Spacer(Modifier.width(6.dp))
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
                .heightIn(max = 340.dp)
                .background(cardBg),
        ) {
            models.forEach { modelId ->
                val isSelected = modelId == selectedModel
                val isVision = NvidiaAiClient.isVisionModel(modelId)
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                            if (isVision) {
                                Text(
                                    text = "Vision",
                                    color = accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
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
