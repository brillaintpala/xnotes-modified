package com.xnotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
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

/** A fresh NVIDIA AI request (either selected PDF text or a cropped image from the screen). */
internal data class AiRequest(
    val id: Long = System.currentTimeMillis(),
    val text: String? = null,
    val image: Bitmap? = null,
)

private enum class AiSheetView { CHAT, HISTORY, SETTINGS }

@Composable
internal fun AiAssistantSheet(
    request: AiRequest?,
    showHistoryInitially: Boolean,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { AiChatStore.load(context) }

    val pastSessions by AiChatStore.sessions.collectAsState()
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

    var sessionId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var messages by remember { mutableStateOf<List<AiMessage>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var followUpInput by remember { mutableStateOf("") }

    // Settings state
    var apiKeyInput by remember { mutableStateOf(NvidiaAiClient.getApiKey(context)) }
    var modelInput by remember { mutableStateOf(NvidiaAiClient.getTextModel(context)) }
    var showKey by remember { mutableStateOf(false) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val onAccent = palette.onAccent.toComposeColor()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        focusedBorderColor = accent,
        unfocusedBorderColor = palette.border.toComposeColor(),
        focusedLabelColor = accent,
        unfocusedLabelColor = dimColor,
        cursorColor = accent,
    )

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("NVIDIA AI Answer", text))
    }

    fun sendToNvidia(updatedHistory: List<AiMessage>, image: Bitmap? = null) {
        messages = updatedHistory
        errorText = null
        loading = true
        scope.launch {
            try {
                val reply = NvidiaAiClient.chat(context, updatedHistory, image)
                val next = updatedHistory + AiMessage(isUser = false, text = reply)
                messages = next
                val title = next.firstOrNull { it.isUser }?.text?.take(64)?.ifBlank { "Image Question" } ?: "AI Chat"
                AiChatStore.saveSession(context, AiChatSession(id = sessionId, title = title, messages = next))
            } catch (e: Exception) {
                errorText = e.message ?: "Failed to get answer from NVIDIA AI."
            } finally {
                loading = false
            }
        }
    }

    // Start a fresh session whenever a new request arrives
    LaunchedEffect(request?.id) {
        if (request == null) return@LaunchedEffect
        sessionId = UUID.randomUUID().toString()
        view = AiSheetView.CHAT
        val img = request.image
        val txt = request.text?.trim().orEmpty()
        val firstMsg = if (img != null) {
            AiMessage(isUser = true, text = txt.ifEmpty { "Solve this question step by step." }, hasImage = true)
        } else {
            AiMessage(isUser = true, text = txt)
        }
        sendToNvidia(listOf(firstMsg), image = img)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.materialColors.scrim.withAlpha(110).toComposeColor())
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(palette.menuBg.toComposeColor())
                .clickable(enabled = false) {}
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Header
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(XnotesIcons.aiSparkle, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when (view) {
                        AiSheetView.CHAT -> "NVIDIA AI"
                        AiSheetView.HISTORY -> "AI Chat History"
                        AiSheetView.SETTINGS -> "NVIDIA AI Setup"
                    },
                    color = textColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { view = if (view == AiSheetView.HISTORY) AiSheetView.CHAT else AiSheetView.HISTORY }) {
                    Icon(XnotesIcons.clock, contentDescription = "History", tint = if (view == AiSheetView.HISTORY) accent else textColor, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { view = if (view == AiSheetView.SETTINGS) AiSheetView.CHAT else AiSheetView.SETTINGS }) {
                    Icon(XnotesIcons.sliders, contentDescription = "AI Settings", tint = if (view == AiSheetView.SETTINGS) accent else textColor, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDismiss) {
                    Icon(XnotesIcons.close, contentDescription = "Close", tint = dimColor, modifier = Modifier.size(20.dp))
                }
            }

            if (loading && view == AiSheetView.CHAT) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), color = accent)
            }
            errorText?.let { err ->
                Text(err, color = palette.danger.toComposeColor(), fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (view) {
                    AiSheetView.SETTINGS -> {
                        Column(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "Get a free API key at build.nvidia.com (no credit card required) and paste it below. Supports both text and cropped image questions.",
                                color = dimColor,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            )
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it },
                                label = { Text("NVIDIA API Key (nvapi-…)") },
                                singleLine = true,
                                colors = fieldColors,
                                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showKey = !showKey }) {
                                        Icon(XnotesIcons.eye, contentDescription = "Toggle key", tint = dimColor, modifier = Modifier.size(18.dp))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = modelInput,
                                onValueChange = { modelInput = it },
                                label = { Text("Text Model") },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    NvidiaAiClient.setApiKey(context, apiKeyInput)
                                    NvidiaAiClient.setTextModel(context, modelInput)
                                    errorText = null
                                    view = AiSheetView.CHAT
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                            ) {
                                Text("Save & Continue", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    AiSheetView.HISTORY -> {
                        if (pastSessions.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("No past AI chats yet.", color = dimColor, fontSize = 14.sp)
                            }
                        } else {
                            val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(pastSessions, key = { it.id }) { s ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.surface.toComposeColor())
                                            .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(12.dp))
                                            .clickable {
                                                sessionId = s.id
                                                messages = s.messages
                                                errorText = null
                                                view = AiSheetView.CHAT
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(s.title, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${s.messages.size} messages · ${fmt.format(Date(s.timestampMs))}", color = dimColor, fontSize = 11.sp)
                                        }
                                        IconButton(onClick = { AiChatStore.deleteSession(context, s.id) }) {
                                            Icon(XnotesIcons.trash, contentDescription = "Delete", tint = dimColor, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AiSheetView.CHAT -> {
                        if (messages.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Ask anything below, select PDF text, or crop a question with the toolbar AI icon.", color = dimColor, fontSize = 13.sp)
                            }
                        } else {
                            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(messages) { msg ->
                                    AiMessageBubble(msg, textColor, dimColor, accent, palette.surface.toComposeColor(), palette.border.toComposeColor()) {
                                        copyToClipboard(msg.text)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (view == AiSheetView.CHAT) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = followUpInput,
                        onValueChange = { followUpInput = it },
                        placeholder = { Text("Ask a question or follow-up…", color = dimColor, fontSize = 13.sp) },
                        singleLine = true,
                        enabled = !loading,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val q = followUpInput.trim()
                            if (q.isEmpty()) return@Button
                            followUpInput = ""
                            sendToNvidia(messages + AiMessage(isUser = true, text = q))
                        },
                        enabled = !loading && followUpInput.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
                    ) {
                        Text("Send", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun AiMessageBubble(
    msg: AiMessage,
    textColor: androidx.compose.ui.graphics.Color,
    dimColor: androidx.compose.ui.graphics.Color,
    accent: androidx.compose.ui.graphics.Color,
    surface: androidx.compose.ui.graphics.Color,
    border: androidx.compose.ui.graphics.Color,
    onCopy: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (msg.isUser) accent.copy(alpha = 0.14f) else surface)
            .border(1.dp, if (msg.isUser) accent.copy(alpha = 0.4f) else border, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (msg.isUser) (if (msg.hasImage) "You · Cropped Image" else "You") else "NVIDIA AI",
                color = if (msg.isUser) accent else dimColor,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            if (!msg.isUser) {
                IconButton(onClick = onCopy, modifier = Modifier.size(24.dp)) {
                    Icon(XnotesIcons.copy, contentDescription = "Copy answer", tint = dimColor, modifier = Modifier.size(15.dp))
                }
            }
        }
        Text(msg.text, color = textColor, fontSize = 13.sp, lineHeight = 19.sp)
    }
}
