package com.xnotes.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.xnotes.platform.AiChatController
import com.xnotes.platform.AiChatStore
import com.xnotes.platform.AiImages
import com.xnotes.platform.ImageClipboard
import com.xnotes.platform.NvidiaAiClient
import com.xnotes.platform.NvidiaModels
import com.xnotes.platform.WebSearchClient
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.CancellationException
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
 * ChatGPT-style floating NVIDIA AI assistant sheet backed by [AiChatController]:
 * - Continues streaming in the background even if the sheet is closed
 * - Supports message queueing while streaming
 * - Live auto-updating model dropdown, capability-aware Vision/Reasoning UI,
 *   In-App Camera + Crop, Gallery Image, Voice input, GenAI Image Generation, and Rich Math/Tables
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

    LaunchedEffect(Unit) { AiChatController.init(context) }
    val chatState by AiChatController.state.collectAsState()
    val apiUsage by NvidiaAiClient.usage.collectAsState()
    val sessions by AiChatStore.sessions.collectAsState()
    var showUsagePanel by remember { mutableStateOf(false) }
    var editingMsgIdx by remember { mutableStateOf<Int?>(null) }
    var editingDraft by remember { mutableStateOf("") }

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

    var inputText by remember { mutableStateOf("") }
    var pendingImage by remember { mutableStateOf<Bitmap?>(null) }
    var showCamera by remember { mutableStateOf(false) }
    var cropTarget by remember { mutableStateOf<Bitmap?>(null) }

    // Live auto-updating model lists
    var models by remember { mutableStateOf(NvidiaAiClient.catalogue(context)) }
    val visionModels = remember(models) { models.filter { it.vision } }
    val presets = remember(models) { NvidiaModels.presets(models) }
    var selectedTextModel by remember { mutableStateOf(NvidiaAiClient.getModel(context)) }
    var selectedVisionModel by remember { mutableStateOf(NvidiaAiClient.getVisionModel(context)) }
    var selectedImageGenModel by remember { mutableStateOf(NvidiaAiClient.getImageGenModel(context)) }
    var reasoningMode by remember { mutableStateOf(NvidiaAiClient.getReasoningMode(context)) }
    var reasoningRate by remember { mutableStateOf(NvidiaAiClient.getReasoningRate(context)) }
    var webSearchEnabled by remember { mutableStateOf(WebSearchClient.isEnabled(context)) }
    var tavilyKeyDraft by remember { mutableStateOf(WebSearchClient.getTavilyKey(context)) }
    var searxngTemplateDraft by remember { mutableStateOf(WebSearchClient.getSearxngTemplate(context)) }
    var refreshingModels by remember { mutableStateOf(false) }
    var modelRefreshNote by remember { mutableStateOf<String?>(null) }
    var modelNotice by remember { mutableStateOf<String?>(null) }

    val supportsVision = remember(selectedTextModel, models) { NvidiaAiClient.isVisionModel(selectedTextModel) }
    val supportsReasoning = remember(selectedTextModel, models) { NvidiaAiClient.supportsReasoning(selectedTextModel) }

    var apiKeyDraft by remember { mutableStateOf(NvidiaAiClient.getApiKey(context)) }
    var showKey by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val picture = AiImages.load(context, uri)
                if (picture != null) pendingImage = picture
                else Toast.makeText(context, "That image could not be read", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                inputText = if (inputText.isBlank()) spoken else "$inputText $spoken"
            }
        }
    }

    fun refreshModels() {
        if (refreshingModels) return
        refreshingModels = true
        modelRefreshNote = "Updating models live from NVIDIA..."
        scope.launch {
            try {
                val fresh = NvidiaAiClient.refreshModels(context)
                models = fresh.models
                selectedTextModel = NvidiaAiClient.getModel(context)
                selectedVisionModel = NvidiaAiClient.getVisionModel(context)
                modelNotice = fresh.notice ?: modelNotice
                modelRefreshNote = "Live · ${fresh.models.size} chat models (${fresh.models.count { it.vision }} vision)"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                modelRefreshNote = when (e) {
                    is java.net.UnknownHostException -> "No connection to NVIDIA. Showing the saved list."
                    else -> e.message ?: "Could not refresh models"
                }
            } finally {
                refreshingModels = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (NvidiaAiClient.isModelCacheStale(context)) refreshModels()
    }

    // Track last handled request ID in process-scoped AiChatController so closing & reopening
    // the sheet NEVER cancels an active response or blanks the chat.
    LaunchedEffect(request?.id) {
        if (request == null || !AiChatController.shouldHandleRequest(request.id)) return@LaunchedEffect
        val promptText = when {
            !request.text.isNullOrBlank() -> request.text.trim()
            request.image != null -> "Solve or explain this cropped question step-by-step."
            else -> return@LaunchedEffect
        }
        view = AiSheetView.CHAT
        AiChatController.startFreshWithPrompt(context, promptText, request.image)
    }

    // A question brings the list down to it. An answer that has just finished is left exactly
    // where it is being read — it must never jump back to its start under the reader.
    LaunchedEffect(chatState.sessionId, chatState.messages.size) {
        val last = chatState.messages.lastIndex
        if (last >= 0 && chatState.messages[last].isUser) listState.animateScrollToItem(last)
    }
    // While the answer grows, the view follows it down — unless the reader has gone up to read.
    LaunchedEffect(chatState.isResponding, chatState.answerContent.length / 400) {
        if (chatState.isResponding && !listState.isScrollInProgress) {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            if (info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 2) {
                listState.animateScrollToItem(info.totalItemsCount - 1, scrollOffset = Int.MAX_VALUE)
            }
        }
    }

    BackHandler {
        when {
            editingMsgIdx != null -> editingMsgIdx = null
            view != AiSheetView.CHAT && NvidiaAiClient.getApiKey(context).isNotEmpty() -> view = AiSheetView.CHAT
            else -> onDismiss()
        }
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Answer", text))
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Over half of a tablet, but never too narrow for its own buttons: a phone gives it the whole width.
        val sheetWidth = max(maxWidth * 0.58f, min(maxWidth, 420.dp))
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
                    .width(sheetWidth)
                    // Android 15 and later no longer shrink the window for the keyboard, which would cover the message box.
                    .imePadding()
                    .padding(14.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(bg)
                    .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                    // A tap on the sheet itself stops here, or it would land on the scrim and close it.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(14.dp),
            ) {
                // ChatGPT-style Top Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(XnotesIcons.aiSparkle, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when (view) {
                                AiSheetView.HISTORY -> "Chats"
                                AiSheetView.SETTINGS -> "Settings"
                                AiSheetView.CHAT -> "NVIDIA AI"
                            },
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // New Chat (+)
                    IconButton(onClick = {
                        AiChatController.newChat()
                        view = AiSheetView.CHAT
                    }) {
                        Icon(XnotesIcons.plus, contentDescription = "New chat", tint = textColor, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { view = if (view == AiSheetView.HISTORY) AiSheetView.CHAT else AiSheetView.HISTORY }) {
                        Icon(
                            XnotesIcons.clock,
                            contentDescription = "Chat history",
                            tint = if (view == AiSheetView.HISTORY) accent else textColor,
                            modifier = Modifier.size(20.dp),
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
                                    onClick = { refreshModels() },
                                    enabled = !refreshingModels,
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(if (refreshingModels) "Updating..." else "Refresh Live", fontSize = 11.sp, color = accent)
                                }
                            }

                            AiModelPicker(
                                selected = selectedTextModel,
                                models = models,
                                denied = NvidiaAiClient.deniedModels(context),
                                status = modelRefreshNote,
                                onOpen = { if (NvidiaAiClient.isModelCacheStale(context)) refreshModels() },
                                onSelect = { m ->
                                    selectedTextModel = m
                                    NvidiaAiClient.setModel(context, m)
                                },
                            )

                            Text("Default Vision Model (for Screen Crop)", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            AiModelPicker(
                                selected = selectedVisionModel,
                                models = visionModels,
                                denied = NvidiaAiClient.deniedModels(context),
                                status = modelRefreshNote,
                                onOpen = { if (NvidiaAiClient.isModelCacheStale(context)) refreshModels() },
                                onSelect = { m ->
                                    selectedVisionModel = m
                                    NvidiaAiClient.setVisionModel(context, m)
                                },
                            )

                            Text("Image Generation Model (GenAI)", color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            AiModelPicker(
                                selected = selectedImageGenModel,
                                models = NvidiaAiClient.IMAGE_GEN_MODELS,
                                denied = NvidiaAiClient.deniedModels(context),
                                onSelect = { m ->
                                    selectedImageGenModel = m
                                    NvidiaAiClient.setImageGenModel(context, m)
                                },
                            )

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
                                            // The rate is what the model is sent, so each choice moves the slider to its end.
                                            val rate = when {
                                                mode == "low" && reasoningRate >= 0.34f -> 0.2f
                                                mode == "high" && reasoningRate < 0.67f -> 0.85f
                                                else -> reasoningRate
                                            }
                                            reasoningRate = rate
                                            NvidiaAiClient.setReasoningRate(context, rate)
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

                            // Reasoning Rate / Effort Slider
                            Spacer(Modifier.height(4.dp))
                            val effortLabel = when {
                                reasoningMode == "off" -> "Off"
                                reasoningRate < 0.34f -> "Low (${(reasoningRate * 100).toInt()}%)"
                                reasoningRate < 0.67f -> "Medium (${(reasoningRate * 100).toInt()}%)"
                                else -> "High (${(reasoningRate * 100).toInt()}%)"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Reasoning Rate", color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(effortLabel, color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Slider(
                                value = reasoningRate,
                                onValueChange = { v ->
                                    reasoningRate = v
                                    if (reasoningMode != "off" || v > 0f) reasoningMode = if (v < 0.5f) "low" else "high"
                                },
                                onValueChangeFinished = {
                                    NvidiaAiClient.setReasoningRate(context, reasoningRate)
                                    NvidiaAiClient.setReasoningMode(context, reasoningMode)
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                            )

                            // Web Search Settings (Tavily first -> SearXNG fallback)
                            Text("Web Search (Tavily → SearXNG fallback)", color = textColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Both are optional. With neither set, searches use Tavily's free access without a key, which allows only a few at a time.",
                                color = mutedColor,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                            )
                            OutlinedTextField(
                                value = tavilyKeyDraft,
                                onValueChange = { tavilyKeyDraft = it },
                                label = { Text("Tavily API Key (tried first)", fontSize = 11.5.sp) },
                                placeholder = { Text("tvly-...", fontSize = 11.5.sp) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textColor,
                                    unfocusedTextColor = textColor,
                                    focusedBorderColor = accent,
                                    unfocusedBorderColor = borderColor,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = searxngTemplateDraft,
                                onValueChange = { searxngTemplateDraft = it },
                                label = { Text("SearXNG URL (fallback if Tavily used up)", fontSize = 11.5.sp) },
                                placeholder = { Text("https://<site>.com/search?q=YOUR_QUERY&format=json", fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textColor,
                                    unfocusedTextColor = textColor,
                                    focusedBorderColor = accent,
                                    unfocusedBorderColor = borderColor,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            modelRefreshNote?.let { Text(it, color = mutedColor, fontSize = 11.sp) }

                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    NvidiaAiClient.setApiKey(context, apiKeyDraft)
                                    NvidiaAiClient.setModel(context, selectedTextModel)
                                    NvidiaAiClient.setVisionModel(context, selectedVisionModel)
                                    NvidiaAiClient.setImageGenModel(context, selectedImageGenModel)
                                    NvidiaAiClient.setReasoningRate(context, reasoningRate)
                                    WebSearchClient.setTavilyKey(context, tavilyKeyDraft)
                                    WebSearchClient.setSearxngTemplate(context, searxngTemplateDraft)
                                    Toast.makeText(context, "NVIDIA AI & Search settings saved", Toast.LENGTH_SHORT).show()
                                    refreshModels()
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
                                Text("No saved chats yet.", color = mutedColor, fontSize = 13.sp)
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
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(cardBg)
                                            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                            .clickable {
                                                AiChatController.loadSession(s)
                                                view = AiSheetView.CHAT
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(s.title, color = textColor, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${s.messages.size} messages · ${fmt.format(Date(s.timestampMs))}", color = mutedColor, fontSize = 11.sp)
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
                        // Model selector pill + compact API Usage & Rate-Limit Monitor toggle
                        AiModelPicker(
                            selected = selectedTextModel,
                            models = models,
                            denied = NvidiaAiClient.deniedModels(context),
                            compact = true,
                            status = modelRefreshNote,
                            onOpen = { if (NvidiaAiClient.isModelCacheStale(context)) refreshModels() },
                            onSelect = { m ->
                                selectedTextModel = m
                                NvidiaAiClient.setModel(context, m)
                            },
                        )
                        Spacer(Modifier.height(6.dp))
                        modelNotice?.let { notice ->
                            Text(
                                text = notice,
                                color = mutedColor,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(accent.copy(alpha = 0.10f))
                                    .clickable { modelNotice = null }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                        }

                        // Compact Context, Usage & Controls Viewer (inspired by brilliantpala.base44.app)
                        val estContextTokens = remember(chatState.messages) {
                            (chatState.messages.sumOf { it.text.length + it.thinking.length } / 4).coerceAtLeast(0)
                        }
                        val contextMax = 128_000
                        val contextPct = ((estContextTokens.toFloat() / contextMax) * 100f).coerceIn(0f, 100f)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardBg)
                                .border(1.dp, if (apiUsage.isRateLimited) palette.danger.toComposeColor() else borderColor, RoundedCornerShape(10.dp))
                                .clickable { showUsagePanel = !showUsagePanel }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Ctx ${estContextTokens}t (${"%.1f".format(contextPct)}%) · ${chatState.statusText.ifBlank { chatState.phase.label }}",
                                    color = if (apiUsage.isRateLimited) palette.danger.toComposeColor() else mutedColor,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (webSearchEnabled) "Search: ON" else "Search: OFF",
                                        color = if (webSearchEnabled) accent else mutedColor,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (webSearchEnabled) accent.copy(alpha = 0.14f) else Color.Transparent)
                                            .clickable {
                                                webSearchEnabled = !webSearchEnabled
                                                WebSearchClient.setEnabled(context, webSearchEnabled)
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                    Icon(
                                        if (showUsagePanel) XnotesIcons.chevronUp else XnotesIcons.chevronDown,
                                        contentDescription = "Context & API status",
                                        tint = mutedColor,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            if (showUsagePanel) {
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(borderColor.copy(alpha = 0.4f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth((contextPct / 100f).coerceIn(0.02f, 1f))
                                            .background(accent),
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Messages: ${chatState.messages.size} · Search: ${chatState.lastSearchProvider ?: WebSearchClient.providerLabel(context)} · Reasoning: ${if (reasoningMode == "off") "OFF" else "${(reasoningRate * 100).toInt()}%"}",
                                    color = mutedColor,
                                    fontSize = 10.5.sp,
                                )
                            }
                            AnimatedVisibility(visible = showUsagePanel) {
                                Column(
                                    modifier = Modifier.padding(top = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    val reqQuota = if (apiUsage.requestsRemaining != null || apiUsage.requestLimit != null) {
                                        "${apiUsage.requestsRemaining ?: "?"} / ${apiUsage.requestLimit ?: "?"}"
                                    } else {
                                        "Not provided by provider"
                                    }
                                    val tokQuota = if (apiUsage.tokensRemaining != null || apiUsage.tokenLimit != null) {
                                        "${apiUsage.tokensRemaining ?: "?"} / ${apiUsage.tokenLimit ?: "?"}"
                                    } else if (apiUsage.lastTotalTokens != null) {
                                        "Last turn: ${apiUsage.lastTotalTokens} tokens (limit: Unavailable)"
                                    } else {
                                        "Unavailable"
                                    }
                                    Text("Model: ${apiUsage.model.ifBlank { selectedTextModel }}", color = mutedColor, fontSize = 10.5.sp)
                                    Text("Last request: ${apiUsage.lastRequestStatus}", color = mutedColor, fontSize = 10.5.sp)
                                    Text("Request quota: $reqQuota", color = mutedColor, fontSize = 10.5.sp)
                                    Text("Token usage: $tokQuota", color = mutedColor, fontSize = 10.5.sp)
                                    apiUsage.resetTime?.let { Text("Rate-limit reset: $it", color = mutedColor, fontSize = 10.5.sp) }
                                    apiUsage.retryAfterSeconds?.let {
                                        Text("Retry after: ${it}s", color = palette.danger.toComposeColor(), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))

                        // ChatGPT-style conversation feed
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (chatState.messages.isEmpty() && !chatState.isResponding) {
                                item {
                                    // Prism-inspired editorial welcome hero (brilliantpala.base44.app)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 18.dp, horizontal = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = "NVIDIA NIM · Free models",
                                            color = accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(accent.copy(alpha = 0.12f))
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                        Text(
                                            text = "Many minds, one thread.",
                                            color = textColor,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 20.sp,
                                        )
                                        Text(
                                            text = "Pick a model, hand it a photo or cropped note, and read maths set properly in LaTeX. Streams in the background even if you close this panel.",
                                            color = mutedColor,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        presets.forEach { (name, modelId, desc) ->
                                            val isSelected = selectedTextModel == modelId
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (isSelected) accent.copy(alpha = 0.10f) else cardBg)
                                                    .border(
                                                        1.dp,
                                                        if (isSelected) accent else borderColor,
                                                        RoundedCornerShape(12.dp),
                                                    )
                                                    .clickable {
                                                        selectedTextModel = modelId
                                                        NvidiaAiClient.setModel(context, modelId)
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        text = name,
                                                        color = if (isSelected) accent else textColor,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 13.sp,
                                                    )
                                                    Text(
                                                        text = desc,
                                                        color = mutedColor,
                                                        fontSize = 11.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                if (isSelected) {
                                                    Text("Active", color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            itemsIndexed(chatState.messages) { idx, msg ->
                                if (msg.isUser) {
                                    // ChatGPT-style right-aligned user pill with Edit & Resubmit
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterEnd,
                                    ) {
                                        if (editingMsgIdx == idx) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth(0.9f)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(cardBg)
                                                    .border(1.dp, accent, RoundedCornerShape(14.dp))
                                                    .padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                OutlinedTextField(
                                                    value = editingDraft,
                                                    onValueChange = { editingDraft = it },
                                                    maxLines = 4,
                                                    colors = OutlinedTextFieldDefaults.colors(
                                                        focusedTextColor = textColor,
                                                        unfocusedTextColor = textColor,
                                                        focusedBorderColor = accent,
                                                        unfocusedBorderColor = borderColor,
                                                    ),
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Button(
                                                        onClick = {
                                                            val txt = editingDraft.trim()
                                                            editingMsgIdx = null
                                                            if (txt.isNotEmpty()) AiChatController.editAndResubmit(context, idx, txt)
                                                        },
                                                        colors = ButtonDefaults.buttonColors(containerColor = accent),
                                                        shape = RoundedCornerShape(8.dp),
                                                    ) {
                                                        Text("Resubmit", color = Color.White, fontSize = 11.5.sp)
                                                    }
                                                    OutlinedButton(
                                                        onClick = { editingMsgIdx = null },
                                                        shape = RoundedCornerShape(8.dp),
                                                    ) {
                                                        Text("Cancel", color = textColor, fontSize = 11.5.sp)
                                                    }
                                                }
                                            }
                                        } else {
                                            Column(horizontalAlignment = Alignment.End) {
                                                Column(
                                                    modifier = Modifier
                                                        .widthIn(max = 360.dp)
                                                        .clip(RoundedCornerShape(18.dp))
                                                        .background(accent.copy(alpha = 0.16f))
                                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                                ) {
                                                    if (msg.hasImage) {
                                                        Text("Image attached", color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                                        Spacer(Modifier.height(2.dp))
                                                    }
                                                    Text(msg.text, color = textColor, fontSize = 13.5.sp, lineHeight = 20.sp)
                                                }
                                                if (!chatState.isResponding) {
                                                    Text(
                                                        text = "Edit",
                                                        color = mutedColor,
                                                        fontSize = 10.5.sp,
                                                        modifier = Modifier
                                                            .padding(top = 2.dp, end = 6.dp)
                                                            .clickable {
                                                                editingMsgIdx = idx
                                                                editingDraft = msg.text
                                                            },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    // ChatGPT-style full-width clean AI response + DeepSeek-style collapsible Thinking section
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 2.dp),
                                    ) {
                                        if (msg.thinking.isNotEmpty() || msg.thinkingSeconds > 0) {
                                            DeepSeekThinkingBox(
                                                thinkingText = msg.thinking,
                                                elapsedSeconds = msg.thinkingSeconds,
                                                isLive = false,
                                                mutedColor = mutedColor,
                                                borderColor = borderColor,
                                                cardBg = cardBg,
                                            )
                                            Spacer(Modifier.height(6.dp))
                                        }
                                        AiRichMessage(
                                            raw = msg.text,
                                            textColor = textColor,
                                            mutedColor = mutedColor,
                                            accent = accent,
                                            borderColor = borderColor,
                                            onCopyCode = { copyToClipboard(it) },
                                        )
                                        val drawn = chatState.generatedImages[idx]
                                        Spacer(Modifier.height(6.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable {
                                                        if (drawn != null) ImageClipboard.copy(context, drawn.second, "Image copied")
                                                        else copyToClipboard(msg.text)
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(XnotesIcons.copy, contentDescription = "Copy", tint = mutedColor, modifier = Modifier.size(14.dp))
                                                Text("Copy", color = mutedColor, fontSize = 11.sp)
                                            }
                                            if (idx == chatState.messages.lastIndex && !chatState.isResponding) {
                                                Text(
                                                    text = "Regenerate",
                                                    color = mutedColor,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable { AiChatController.regenerateLast(context) }
                                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                        drawn?.let { (prompt, bmp) ->
                                            Spacer(Modifier.height(12.dp))
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(cardBg)
                                                    .border(1.dp, borderColor, RoundedCornerShape(14.dp))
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
                                                        .clip(RoundedCornerShape(10.dp)),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Live step-by-step process pipeline + DeepSeek-style Thinking + Separate Streaming Answer
                            if (chatState.isResponding) {
                                item {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (chatState.processSteps.isNotEmpty()) {
                                            // Prism-inspired vertical connected step-by-step process timeline
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(cardBg)
                                                    .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = "PROCESS",
                                                        color = mutedColor,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                    Text(
                                                        text = selectedTextModel.substringAfterLast('/'),
                                                        color = accent,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                chatState.processSteps.forEachIndexed { sIdx, stepText ->
                                                    val isCurrent = sIdx == chatState.processSteps.lastIndex
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(16.dp)
                                                                .clip(CircleShape)
                                                                .background(
                                                                    if (isCurrent) accent.copy(alpha = 0.18f)
                                                                    else mutedColor.copy(alpha = 0.14f),
                                                                ),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Text(
                                                                text = if (isCurrent) "●" else "✓",
                                                                color = if (isCurrent) accent else mutedColor,
                                                                fontSize = 9.sp,
                                                                fontWeight = FontWeight.Bold,
                                                            )
                                                        }
                                                        Text(
                                                            text = stepText,
                                                            color = if (isCurrent) textColor else mutedColor,
                                                            fontSize = 11.5.sp,
                                                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                        if (isCurrent) {
                                                            CircularProgressIndicator(
                                                                modifier = Modifier.size(11.dp),
                                                                strokeWidth = 1.6.dp,
                                                                color = accent,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        DeepSeekThinkingBox(
                                            thinkingText = chatState.thinkingContent,
                                            elapsedSeconds = 0,
                                            isLive = chatState.answerContent.isEmpty(),
                                            statusLabel = chatState.statusText.ifBlank { "Thinking..." },
                                            mutedColor = mutedColor,
                                            borderColor = borderColor,
                                            cardBg = cardBg,
                                        )
                                        if (chatState.answerContent.isNotEmpty()) {
                                            AiRichMessage(
                                                raw = chatState.answerContent,
                                                textColor = textColor,
                                                mutedColor = mutedColor,
                                                accent = accent,
                                                borderColor = borderColor,
                                                isStreaming = true,
                                                onCopyCode = { copyToClipboard(it) },
                                            )
                                        }
                                    }
                                }
                            }

                            chatState.searchNote?.takeIf { !chatState.isResponding }?.let { note ->
                                item {
                                    Text(note, color = mutedColor, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = 2.dp))
                                }
                            }

                            chatState.errorText?.let { err ->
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

                        // Queued messages strip (when user sends follow-ups while AI is streaming)
                        if (chatState.queue.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                chatState.queue.forEachIndexed { i, q ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(cardBg)
                                            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Queued #${i + 1} · ${q.text}",
                                            color = mutedColor,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            XnotesIcons.close,
                                            contentDescription = "Cancel queued",
                                            tint = mutedColor,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable { AiChatController.removeFromQueue(q.id) },
                                        )
                                    }
                                }
                            }
                        }

                        // Attached image preview
                        pendingImage?.let { bmp ->
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cardBg)
                                    .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Attached image",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(42.dp).clip(RoundedCornerShape(6.dp)),
                                )
                                Text(
                                    text = if (supportsVision) "Image ready" else "Select a [Vision] model for images",
                                    color = if (supportsVision) textColor else mutedColor,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { cropTarget = bmp }, modifier = Modifier.size(30.dp)) {
                                    Icon(XnotesIcons.crop, contentDescription = "Crop", tint = accent, modifier = Modifier.size(17.dp))
                                }
                                IconButton(onClick = { pendingImage = null }, modifier = Modifier.size(30.dp)) {
                                    Icon(XnotesIcons.close, contentDescription = "Remove", tint = mutedColor, modifier = Modifier.size(17.dp))
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        // ChatGPT-style Rounded Composer Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(cardBg)
                                .border(1.dp, borderColor, RoundedCornerShape(20.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                placeholder = {
                                    Text(
                                        if (chatState.isResponding) "Queue next message..." else "Message NVIDIA AI...",
                                        fontSize = 13.sp,
                                    )
                                },
                                singleLine = false,
                                maxLines = 4,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = textColor,
                                    unfocusedTextColor = textColor,
                                    focusedBorderColor = Color.Transparent,
                                    unfocusedBorderColor = Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                // Where they do not all fit these scroll, so that Stop and Send always have their place.
                                Row(
                                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    IconButton(
                                        onClick = { imagePicker.launch("image/*") },
                                        enabled = supportsVision,
                                        modifier = Modifier.size(34.dp).alpha(if (supportsVision) 1f else 0.32f),
                                    ) {
                                        Icon(XnotesIcons.image, contentDescription = "Attach image", tint = textColor, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = { showCamera = true },
                                        enabled = supportsVision,
                                        modifier = Modifier.size(34.dp).alpha(if (supportsVision) 1f else 0.32f),
                                    ) {
                                        Icon(XnotesIcons.camera, contentDescription = "Camera", tint = textColor, modifier = Modifier.size(18.dp))
                                    }
                                    Text(
                                        text = "Paste Img",
                                        color = if (supportsVision) accent else mutedColor,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(enabled = supportsVision) {
                                                scope.launch {
                                                    val bmp = ImageClipboard.paste(context)
                                                    if (bmp != null) {
                                                        pendingImage = bmp
                                                        Toast.makeText(context, "Image pasted to prompt", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, "No image in clipboard", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                    )
                                    IconButton(
                                        onClick = {
                                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your question")
                                            }
                                            runCatching { voiceLauncher.launch(intent) }.onFailure {
                                                Toast.makeText(context, "Voice input unavailable", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(XnotesIcons.mic, contentDescription = "Voice input", tint = textColor, modifier = Modifier.size(18.dp))
                                    }
                                    Text(
                                        text = "Gen Image",
                                        color = accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(enabled = !chatState.isResponding) {
                                                val p = inputText.trim()
                                                if (p.isEmpty()) {
                                                    Toast.makeText(context, "Type an image prompt first", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    inputText = ""
                                                    AiChatController.generateImage(context, p)
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }

                                if (chatState.isResponding) {
                                    // Stop button
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(palette.danger.toComposeColor())
                                            .clickable { AiChatController.stopGenerating() },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(Color.White),
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }

                                // Send / Queue button
                                val canSend = inputText.isNotBlank() || (supportsVision && pendingImage != null)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (canSend) accent else borderColor)
                                        .clickable(enabled = canSend) {
                                            val img = if (supportsVision) pendingImage else null
                                            val q = inputText.trim()
                                            inputText = ""
                                            pendingImage = null
                                            AiChatController.sendOrQueue(context, q, img)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (chatState.isResponding) "Queue" else "Send",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showCamera) {
            AiCameraOverlay(
                onCaptured = { bmp ->
                    showCamera = false
                    cropTarget = bmp
                },
                onCancel = { showCamera = false },
            )
        }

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
private fun DeepSeekThinkingBox(
    thinkingText: String,
    elapsedSeconds: Int,
    isLive: Boolean,
    statusLabel: String = "Thinking...",
    mutedColor: Color,
    borderColor: Color,
    cardBg: Color,
) {
    var expanded by remember(isLive) { mutableStateOf(isLive && thinkingText.isNotEmpty()) }
    val hasSummary = thinkingText.isNotBlank()
    val headerLabel = when {
        isLive -> statusLabel
        elapsedSeconds > 0 -> "Thought for $elapsedSeconds second${if (elapsedSeconds == 1) "" else "s"}"
        else -> "Thought"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cardBg.copy(alpha = 0.65f))
            .border(1.dp, borderColor.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .clickable(enabled = hasSummary) { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isLive) {
                    CircularProgressIndicator(
                        color = mutedColor,
                        strokeWidth = 1.6.dp,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = headerLabel,
                    color = mutedColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (hasSummary) {
                Icon(
                    if (expanded) XnotesIcons.chevronUp else XnotesIcons.chevronDown,
                    contentDescription = "Toggle thinking",
                    tint = mutedColor,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        AnimatedVisibility(visible = expanded && hasSummary) {
            Text(
                text = thinkingText,
                color = mutedColor,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
