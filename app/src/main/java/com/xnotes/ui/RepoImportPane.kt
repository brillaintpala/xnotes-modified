package com.xnotes.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.platform.BackgroundDownloadManager
import com.xnotes.platform.DownloadItem
import com.xnotes.platform.DownloadStatus
import com.xnotes.platform.GitHubPdfImporter
import com.xnotes.platform.RepoPdfListing
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.launch

internal enum class RepoImportTab { GITHUB, WEB, DOWNLOADS }

private const val ANNAS_ARCHIVE_URL = "https://annas-archive.gl/"
private const val ZLIB_URL = "https://z-lib.gd/"
private val ALLOWED_BROWSE_HOSTS = listOf("annas-archive.gl", "z-lib.gd")

private fun isAllowedBrowseHost(host: String?): Boolean {
    val h = host?.lowercase() ?: return false
    return ALLOWED_BROWSE_HOSTS.any { allowed -> h == allowed || h.endsWith(".$allowed") }
}

private fun looksLikeDownloadUrl(url: String): Boolean {
    val lower = url.lowercase().substringBefore('?')
    return lower.endsWith(".pdf") ||
        lower.endsWith(".epub") ||
        lower.endsWith(".djvu") ||
        lower.endsWith(".zip") ||
        lower.contains("/download/") ||
        lower.contains("/d3/") ||
        lower.contains("dl.php") ||
        lower.contains("fast_download") ||
        lower.contains("slow_download")
}

/** Hidden section (opened by tapping "Notepad" 3 times) for GitHub PDF import, Pull from Web, and Downloads. */
@Composable
internal fun RepoImportPane(
    editor: Editor,
    onBack: () -> Unit,
    initialTab: RepoImportTab = RepoImportTab.GITHUB,
) {
    val palette = LocalPalette.current
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    val downloads by BackgroundDownloadManager.items.collectAsState()

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    Column(Modifier.fillMaxSize()) {
        // Top bar with Back, Title, and top-right DownloadStatusPill
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(4.dp))
            Text("PDF Importer", color = textColor, fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Spacer(Modifier.weight(1f))
            DownloadStatusPill(
                onClick = { activeTab = RepoImportTab.DOWNLOADS },
                modifier = Modifier.padding(end = 8.dp),
            )
        }

        // Tab switcher: GitHub | Pull from Web | Downloads
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val doneCount = downloads.count { it.status == DownloadStatus.DONE }
            val activeCount = downloads.count { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
            val dlLabel = when {
                activeCount > 0 -> "Downloads ($activeCount)"
                doneCount > 0 -> "Downloads ($doneCount)"
                else -> "Downloads"
            }
            TabChip("GitHub", activeTab == RepoImportTab.GITHUB, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                activeTab = RepoImportTab.GITHUB
            }
            TabChip("Pull from Web", activeTab == RepoImportTab.WEB, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                activeTab = RepoImportTab.WEB
            }
            TabChip(dlLabel, activeTab == RepoImportTab.DOWNLOADS, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                activeTab = RepoImportTab.DOWNLOADS
            }
        }

        Spacer(Modifier.height(6.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                RepoImportTab.GITHUB -> GitHubTab(
                    onDownloadsStarted = { activeTab = RepoImportTab.DOWNLOADS },
                )
                RepoImportTab.WEB -> PullFromWebTab(
                    onDownloadStarted = { /* stays in web view; top-right pill shows live progress */ },
                )
                RepoImportTab.DOWNLOADS -> DownloadsTab(
                    editor = editor,
                    downloads = downloads,
                    onImported = onBack,
                )
            }
        }
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onAccent: androidx.compose.ui.graphics.Color,
    text: androidx.compose.ui.graphics.Color,
    surface: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) accent else surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) onAccent else text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun GitHubTab(
    onDownloadsStarted: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var repoInput by remember { mutableStateOf("") }
    var panToken by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf<RepoPdfListing?>(null) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        focusedBorderColor = accentColor,
        unfocusedBorderColor = palette.border.toComposeColor(),
        focusedLabelColor = accentColor,
        unfocusedLabelColor = dimColor,
        cursorColor = accentColor,
    )

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Enter a GitHub repository and PAN (Personal Access Token) to scan PDFs, select specific files, and download them in parallel in the background.",
                color = dimColor,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )

            OutlinedTextField(
                value = repoInput,
                onValueChange = { repoInput = it; errorText = null },
                label = { Text("Repository (owner/repo or URL)") },
                placeholder = { Text("e.g. username/my-pdfs", color = dimColor) },
                singleLine = true,
                enabled = !scanning,
                colors = fieldColors,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = panToken,
                onValueChange = { panToken = it; errorText = null },
                label = { Text("PAN / Personal Access Token (optional for public repos)") },
                placeholder = { Text("ghp_… or github_pat_…", color = dimColor) },
                singleLine = true,
                enabled = !scanning,
                colors = fieldColors,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(XnotesIcons.eye, contentDescription = "Toggle token", tint = dimColor, modifier = Modifier.size(20.dp))
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        errorText = null
                        statusText = null
                        scanning = true
                        scope.launch {
                            try {
                                val res = GitHubPdfImporter.listPdfs(repoInput, panToken)
                                listing = res
                                selectedPaths = res.paths.toSet()
                                statusText = "Found ${res.paths.size} PDF(s) in ${res.owner}/${res.repo} (${res.branch})."
                            } catch (e: Exception) {
                                errorText = e.message ?: "Failed to scan repository."
                            } finally {
                                scanning = false
                            }
                        }
                    },
                    enabled = !scanning && repoInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.weight(1f).height(44.dp),
                ) {
                    Text(if (scanning) "Scanning…" else "Scan PDFs", fontWeight = FontWeight.SemiBold)
                }
            }

            if (scanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accentColor)
            }
            statusText?.let { Text(it, color = accentColor, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
            errorText?.let { Text(it, color = palette.danger.toComposeColor(), fontSize = 13.sp) }

            listing?.let { res ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Select PDFs (${selectedPaths.size}/${res.paths.size})",
                        color = textColor,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selectedPaths = res.paths.toSet() }) {
                            Text("All", color = accentColor)
                        }
                        TextButton(onClick = { selectedPaths = emptySet() }) {
                            Text("None", color = dimColor)
                        }
                    }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surface.toComposeColor())
                        .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(12.dp))
                        .padding(vertical = 4.dp),
                ) {
                    res.paths.forEach { path ->
                        val checked = path in selectedPaths
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedPaths = if (checked) selectedPaths - path else selectedPaths + path
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { c ->
                                    selectedPaths = if (c) selectedPaths + path else selectedPaths - path
                                },
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = path,
                                color = textColor,
                                fontSize = 13.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        val chosen = res.paths.filter { it in selectedPaths }
                        if (chosen.isNotEmpty()) {
                            GitHubPdfImporter.enqueueSelected(context, res, chosen, panToken)
                            onDownloadsStarted()
                        }
                    },
                    enabled = selectedPaths.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    Icon(XnotesIcons.importDoc, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Download Selected (${selectedPaths.size})", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PullFromWebTab(
    onDownloadStarted: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(ANNAS_ARCHIVE_URL) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    Column(Modifier.fillMaxSize()) {
        // Site switcher bar: Anna's Archive | Z-Lib | Back | Reload
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val onAnnas = currentUrl.contains("annas-archive.gl", ignoreCase = true)
            val onZlib = currentUrl.contains("z-lib.gd", ignoreCase = true)

            TabChip("Anna's Archive", onAnnas, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                bannerMsg = null
                currentUrl = ANNAS_ARCHIVE_URL
                webViewRef?.loadUrl(ANNAS_ARCHIVE_URL)
            }
            TabChip("Z-Lib", onZlib, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                bannerMsg = null
                currentUrl = ZLIB_URL
                webViewRef?.loadUrl(ZLIB_URL)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef?.goBack() }) {
                Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(20.dp))
            }
        }

        bannerMsg?.let { msg ->
            Text(
                text = msg,
                color = accentColor,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface.toComposeColor())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val uri = request?.url ?: return false
                            val urlStr = uri.toString()
                            if (isAllowedBrowseHost(uri.host)) {
                                currentUrl = urlStr
                                bannerMsg = null
                                return false
                            }
                            // Never block download links/domains: hand them to BackgroundDownloadManager!
                            if (looksLikeDownloadUrl(urlStr)) {
                                val cookies = CookieManager.getInstance().getCookie(urlStr)
                                val ua = view?.settings?.userAgentString
                                BackgroundDownloadManager.enqueueUrl(
                                    context = context,
                                    url = urlStr,
                                    cookies = cookies,
                                    userAgent = ua,
                                )
                                bannerMsg = "Background download started."
                                onDownloadStarted()
                                return true
                            }
                            bannerMsg = "Blocked: only annas-archive.gl and z-lib.gd are allowed."
                            return true
                        }
                    }

                    setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                        val cookies = CookieManager.getInstance().getCookie(url)
                        val guessed = URLUtil.guessFileName(url, contentDisposition, mimetype)
                        BackgroundDownloadManager.enqueueUrl(
                            context = context,
                            url = url,
                            suggestedFileName = guessed,
                            cookies = cookies,
                            userAgent = userAgent,
                            mimeType = mimetype,
                        )
                        bannerMsg = "Downloading $guessed in background…"
                        onDownloadStarted()
                    }

                    loadUrl(ANNAS_ARCHIVE_URL)
                    webViewRef = this
                }
            },
        )
    }
}

@Composable
private fun DownloadsTab(
    editor: Editor,
    downloads: List<DownloadItem>,
    onImported: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    var renamingItem by remember { mutableStateOf<DownloadItem?>(null) }
    var renameText by remember { mutableStateOf("") }

    val doneItems = downloads.filter { it.status == DownloadStatus.DONE && it.file?.exists() == true }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (doneItems.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (editor.browseRoot == null) editor.useInternalStorage()
                        val imports = doneItems.mapNotNull { item ->
                            val f = item.file ?: return@mapNotNull null
                            BackgroundDownloadManager.markImported(item.id)
                            PendingImport(f.nameWithoutExtension, Uri.fromFile(f).toString())
                        }
                        if (imports.isNotEmpty()) {
                            editor.requestImports(imports)
                            onImported()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Import All Done (${doneItems.size})", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { BackgroundDownloadManager.clearCompleted(context) },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Clear", color = textColor)
                }
            }
        }

        if (downloads.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No downloads yet. Pull PDFs from GitHub or Web.", color = dimColor, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(downloads, key = { it.id }) { item ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surface.toComposeColor())
                            .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.fileName,
                                    color = textColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = when (item.status) {
                                    DownloadStatus.QUEUED -> "Queued…"
                                    DownloadStatus.DOWNLOADING -> {
                                        val pct = item.progress?.let { "${(it * 100).toInt()}%" } ?: ""
                                        "Downloading $pct (${formatBytes(item.bytesDownloaded)})"
                                    }
                                    DownloadStatus.DONE -> if (item.imported) "Done · Imported (${formatBytes(item.bytesDownloaded)})" else "Done (${formatBytes(item.bytesDownloaded)})"
                                    DownloadStatus.FAILED -> "Failed: ${item.error ?: "error"}"
                                }
                                Text(
                                    subtitle,
                                    color = when (item.status) {
                                        DownloadStatus.DONE -> accentColor
                                        DownloadStatus.FAILED -> palette.danger.toComposeColor()
                                        else -> dimColor
                                    },
                                    fontSize = 12.sp,
                                )
                            }
                            IconButton(onClick = { BackgroundDownloadManager.deleteItem(context, item.id) }) {
                                Icon(XnotesIcons.trash, contentDescription = "Delete", tint = dimColor, modifier = Modifier.size(18.dp))
                            }
                        }

                        if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED) {
                            val p = item.progress
                            if (p != null) {
                                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = accentColor)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accentColor)
                            }
                        }

                        if (item.status == DownloadStatus.DONE && item.file?.exists() == true) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        renamingItem = item
                                        renameText = item.fileName
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Icon(XnotesIcons.edit, contentDescription = null, tint = textColor, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Rename", color = textColor, fontSize = 12.sp)
                                }
                                Button(
                                    onClick = {
                                        val f = item.file
                                        if (f != null && f.exists()) {
                                            if (editor.browseRoot == null) editor.useInternalStorage()
                                            BackgroundDownloadManager.markImported(item.id)
                                            editor.requestImports(
                                                listOf(PendingImport(f.nameWithoutExtension, Uri.fromFile(f).toString()))
                                            )
                                            onImported()
                                        }
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                                ) {
                                    Icon(XnotesIcons.importDoc, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import to Notepad", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renamingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { renamingItem = null },
            title = { Text("Rename file") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("File name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        BackgroundDownloadManager.renameFile(item.id, renameText)
                        renamingItem = null
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingItem = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
