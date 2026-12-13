package com.xnotes.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.xnotes.platform.AiChatSession
import com.xnotes.platform.AiChatStore
import com.xnotes.platform.AiMessage
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** A fresh AI request (either selected PDF text or a cropped image from the screen). */
internal data class AiRequest(
    val id: Long = System.currentTimeMillis(),
    val text: String? = null,
    val image: Bitmap? = null,
)

private const val GOOGLE_AI_BASE = "https://www.google.com/search?udm=50"

private const val EXTRACT_ANSWER_JS = """
(function() {
  var url = window.location.href || '';
  var bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
  if (url.indexOf('/sorry/') !== -1 || bodyText.indexOf('unusual traffic') !== -1 || document.querySelector('iframe[src*="recaptcha"]')) {
    return JSON.stringify({captcha: true, text: ''});
  }
  var candidates = [
    document.querySelector('[data-attrid="ai_overview"]'),
    document.querySelector('[data-hveid] [data-md]'),
    document.querySelector('main'),
    document.querySelector('#search'),
    document.querySelector('#rso')
  ];
  var best = '';
  for (var i = 0; i < candidates.length; i++) {
    var el = candidates[i];
    if (el && el.innerText && el.innerText.trim().length > best.length) {
      best = el.innerText.trim();
    }
  }
  if (!best && bodyText.length > 80) best = bodyText.trim();
  return JSON.stringify({captcha: false, text: best.slice(0, 6000)});
})();
"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun AiAssistantSheet(
    request: AiRequest?,
    showHistoryInitially: Boolean,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    LaunchedEffect(Unit) { AiChatStore.load(context) }

    val pastSessions by AiChatStore.sessions.collectAsState()
    var viewingHistory by remember(showHistoryInitially, request?.id) {
        mutableStateOf(showHistoryInitially && request == null)
    }
    var selectedPastSession by remember { mutableStateOf<AiChatSession?>(null) }

    var sessionId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var messages by remember { mutableStateOf<List<AiMessage>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var captchaRequired by remember { mutableStateOf(false) }
    var showWebView by remember { mutableStateOf(false) }
    var followUpInput by remember { mutableStateOf("") }
    var pollTrigger by remember { mutableIntStateOf(0) }
    var lastExtracted by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var croppedFileUri by remember { mutableStateOf<Uri?>(null) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val onAccent = palette.onAccent.toComposeColor()

    fun archiveCurrentIfNeeded() {
        if (messages.isNotEmpty()) {
            val title = messages.firstOrNull { it.isUser }?.text?.take(64)?.ifBlank { "Image Question" } ?: "AI Chat"
            AiChatStore.saveSession(context, AiChatSession(id = sessionId, title = title, messages = messages))
        }
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("AI Answer", text))
    }

    // Start a fresh session whenever a new request arrives
    LaunchedEffect(request?.id) {
        if (request == null) return@LaunchedEffect
        archiveCurrentIfNeeded()
        sessionId = UUID.randomUUID().toString()
        viewingHistory = false
        selectedPastSession = null
        captchaRequired = false
        lastExtracted = ""

        val img = request.image
        val txt = request.text?.trim().orEmpty()
        if (img != null) {
            val file = File(context.cacheDir, "ai_crop_${request.id}.png")
            runCatching {
                file.outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 95, it) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                croppedFileUri = uri
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newUri(context.contentResolver, "Cropped Question", uri))
            }
            messages = listOf(AiMessage(isUser = true, text = txt.ifEmpty { "Solve this cropped question" }, hasImage = true))
            showWebView = true
            loading = true
            webViewRef?.loadUrl(GOOGLE_AI_BASE)
            pollTrigger++
        } else if (txt.isNotEmpty()) {
            messages = listOf(AiMessage(isUser = true, text = txt))
            showWebView = false
            loading = true
            val encoded = URLEncoder.encode(txt, "UTF-8")
            webViewRef?.loadUrl("$GOOGLE_AI_BASE&q=$encoded")
            pollTrigger++
        }
    }

    // Poll the background WebView for the AI response or CAPTCHA
    LaunchedEffect(pollTrigger) {
        if (pollTrigger == 0) return@LaunchedEffect
        repeat(20) {
            delay(1500L)
            val wv = webViewRef ?: return@LaunchedEffect
            wv.evaluateJavascript(EXTRACT_ANSWER_JS) { raw ->
                runCatching {
                    val unquoted = JSONObject("{\"v\":$raw}").getString("v")
                    val obj = JSONObject(unquoted)
                    val isCaptcha = obj.optBoolean("captcha", false)
                    val extracted = obj.optString("text", "").trim()
                    if (isCaptcha) {
                        captchaRequired = true
                        showWebView = true
                    } else {
                        if (captchaRequired) {
                            captchaRequired = false
                            showWebView = false
                        }
                        if (extracted.length > 40 && extracted != lastExtracted) {
                            lastExtracted = extracted
                            loading = false
                            val updated = if (messages.lastOrNull()?.isUser == false) {
                                messages.dropLast(1) + AiMessage(isUser = false, text = extracted)
                            } else {
                                messages + AiMessage(isUser = false, text = extracted)
                            }
                            messages = updated
                            val title = updated.firstOrNull { it.isUser }?.text?.take(64)?.ifBlank { "Image Question" } ?: "AI Chat"
                            AiChatStore.saveSession(context, AiChatSession(id = sessionId, title = title, messages = updated))
                        }
                    }
                }
            }
        }
        loading = false
    }

    // Scrim + right/bottom floating sheet
    Box(
        Modifier
            .fillMaxSize()
            .background(palette.materialColors.scrim.withAlpha(110).toComposeColor())
            .clickable(onClick = {
                archiveCurrentIfNeeded()
                onDismiss()
            }),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(palette.menuBg.toComposeColor())
                .clickable(enabled = false) {}
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Header
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(XnotesIcons.aiSparkle, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (viewingHistory) "Past AI Chats (Read-only)" else "Notepad AI",
                    color = textColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    modifier = Modifier.weight(1f),
                )
                if (!viewingHistory) {
                    TextButton(onClick = { showWebView = !showWebView }) {
                        Text(if (showWebView) "Chat View" else "Web / Captcha", color = accent, fontSize = 12.sp)
                    }
                }
                IconButton(onClick = {
                    viewingHistory = !viewingHistory
                    selectedPastSession = null
                }) {
                    Icon(
                        if (viewingHistory) XnotesIcons.aiSparkle else XnotesIcons.clock,
                        contentDescription = "Past Chats",
                        tint = textColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = {
                    archiveCurrentIfNeeded()
                    onDismiss()
                }) {
                    Icon(XnotesIcons.close, contentDescription = "Close", tint = dimColor, modifier = Modifier.size(20.dp))
                }
            }

            if (captchaRequired) {
                Text(
                    "CAPTCHA detected — solve it below and AI will continue automatically.",
                    color = palette.danger.toComposeColor(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            } else if (showWebView && croppedFileUri != null && !viewingHistory) {
                Text(
                    "Cropped image copied to clipboard! Paste or tap the image icon in Google AI below.",
                    color = accent,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }

            if (loading && !viewingHistory) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), color = accent)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Hidden or visible Google AI WebView (always mounted so session stays alive for follow-ups!)
                AndroidView(
                    modifier = if (showWebView && !viewingHistory) {
                        Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                    } else {
                        Modifier.size(1.dp).alpha(0f)
                    },
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = true
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (url != null && url.contains("/sorry/")) {
                                        captchaRequired = true
                                        showWebView = true
                                    }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?,
                                ): Boolean {
                                    val uri = croppedFileUri
                                    if (uri != null) {
                                        filePathCallback?.onReceiveValue(arrayOf(uri))
                                        return true
                                    }
                                    filePathCallback?.onReceiveValue(null)
                                    return true
                                }
                            }
                            webViewRef = this
                            val initReq = request
                            if (initReq?.text != null && initReq.image == null) {
                                loadUrl("$GOOGLE_AI_BASE&q=${URLEncoder.encode(initReq.text, "UTF-8")}")
                            } else {
                                loadUrl(GOOGLE_AI_BASE)
                            }
                        }
                    },
                )

                if (viewingHistory) {
                    val detail = selectedPastSession
                    if (detail != null) {
                        Column(Modifier.fillMaxSize()) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                                IconButton(onClick = { selectedPastSession = null }, modifier = Modifier.size(32.dp)) {
                                    Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(18.dp))
                                }
                                Text(detail.title, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(detail.messages) { msg ->
                                    AiMessageBubble(msg, textColor, dimColor, accent, onAccent, palette.surface.toComposeColor(), palette.border.toComposeColor()) {
                                        copyToClipboard(msg.text)
                                    }
                                }
                            }
                            Text(
                                "Past guest sessions are read-only.",
                                color = dimColor,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    } else if (pastSessions.isEmpty()) {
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
                                        .clickable { selectedPastSession = s }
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
                } else if (!showWebView) {
                    if (messages.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Select PDF text or use the toolbar AI icon to ask a question.", color = dimColor, fontSize = 14.sp)
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(messages) { msg ->
                                AiMessageBubble(msg, textColor, dimColor, accent, onAccent, palette.surface.toComposeColor(), palette.border.toComposeColor()) {
                                    copyToClipboard(msg.text)
                                }
                            }
                        }
                    }
                }
            }

            // Follow-up input bar (only on active live chat)
            if (!viewingHistory) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = followUpInput,
                        onValueChange = { followUpInput = it },
                        placeholder = { Text("Ask a follow-up…", color = dimColor, fontSize = 13.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = textColor,
                            unfocusedTextColor = textColor,
                            focusedBorderColor = accent,
                            unfocusedBorderColor = palette.border.toComposeColor(),
                            cursorColor = accent,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val q = followUpInput.trim()
                            if (q.isEmpty()) return@Button
                            followUpInput = ""
                            messages = messages + AiMessage(isUser = true, text = q)
                            loading = true
                            val escaped = JSONObject.quote(q)
                            // Try injecting into active Google AI follow-up box; fallback to fresh query URL
                            val js = """
                                (function(){
                                  var box = document.querySelector('textarea, [contenteditable="true"]');
                                  if (box) {
                                    box.focus();
                                    if (box.tagName === 'TEXTAREA') { box.value = $escaped; box.dispatchEvent(new Event('input', {bubbles:true})); }
                                    else { box.innerText = $escaped; box.dispatchEvent(new Event('input', {bubbles:true})); }
                                    var btn = document.querySelector('button[type="submit"], button[aria-label*="Send"], button[aria-label*="Search"]');
                                    if (btn) { btn.click(); return 'submitted'; }
                                  }
                                  return 'fallback';
                                })();
                            """.trimIndent()
                            webViewRef?.evaluateJavascript(js) { res ->
                                if (res == null || !res.contains("submitted")) {
                                    webViewRef?.loadUrl("$GOOGLE_AI_BASE&q=${URLEncoder.encode(q, "UTF-8")}")
                                }
                                pollTrigger++
                            }
                        },
                        enabled = followUpInput.isNotBlank(),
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
    onAccent: androidx.compose.ui.graphics.Color,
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
                text = if (msg.isUser) (if (msg.hasImage) "You · Cropped Image" else "You") else "Google AI",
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
