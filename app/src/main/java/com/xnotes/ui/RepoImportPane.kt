package com.xnotes.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.platform.BackgroundDownloadManager
import com.xnotes.platform.PullWebSites
import com.xnotes.platform.DeviceFiles
import com.xnotes.platform.DownloadItem
import com.xnotes.platform.DownloadStatus
import com.xnotes.platform.GitHubPdfImporter
import com.xnotes.platform.RepoPdfListing
import com.xnotes.tube.TubePlayer
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class RepoImportTab { GITHUB, WEB, STUDY_TUBE, DOWNLOADS }

private const val ANNAS_ARCHIVE_URL = "https://annas-archive.is/"

/** What the tabs were showing, kept while the app runs: looking at another tab, or a note, loses no place. */
private object ImporterState {
    var tab by mutableStateOf(RepoImportTab.GITHUB)
    var webPage = ANNAS_ARCHIVE_URL
    val github = GitHubState()
}

/** Has the secret menu open on its downloads, for the pill that counts them. */
internal fun showDownloadsNext() {
    ImporterState.tab = RepoImportTab.DOWNLOADS
}

/** Whether a note is open over Home and its menus, which stay in place under it; the Back button is the note's then. */
internal val Editor.homeCovered: Boolean get() = !tabs.home && (noteOpen || secondary?.noteOpen == true)

private class GitHubState {
    var repoInput by mutableStateOf("")
    var panToken by mutableStateOf("")
    var listing by mutableStateOf<RepoPdfListing?>(null)
    var currentFolder by mutableStateOf("")
    var searchQuery by mutableStateOf("")
    var selectedPaths by mutableStateOf<Set<String>>(emptySet())
    var statusText by mutableStateOf<String?>(null)
}

private fun isAllowedBrowseHost(host: String?): Boolean = PullWebSites.isBrowseHost(host)

private fun looksLikeDownloadUrl(url: String): Boolean = PullWebSites.looksLikeDownload(url)

/** Hidden section (opened by tapping "Notepad" 3 times) for GitHub PDF import, Pull from Web, and Downloads. */
@Composable
internal fun RepoImportPane(
    editor: Editor,
    onBack: () -> Unit,
) {
    val palette = LocalPalette.current
    var activeTab by ImporterState::tab
    val downloads by BackgroundDownloadManager.items.collectAsState()

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    // It ends at the keyboard's edge, so the last results and a text box low on a web page stay in reach.
    Column(Modifier.fillMaxSize().imePadding()) {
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

        // Tab switcher: GitHub | Pull from Web | Study Tube | Downloads. A phone is narrower than all four,
        // so the row moves along with the choice and the chosen one is in sight.
        val tabRow = rememberScrollState()
        LaunchedEffect(activeTab, tabRow.maxValue) {
            if (tabRow.maxValue in 1 until Int.MAX_VALUE) tabRow.animateScrollTo(tabRow.maxValue * activeTab.ordinal / RepoImportTab.entries.lastIndex)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(tabRow).padding(horizontal = 16.dp, vertical = 4.dp),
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
            // Dimmed while no NVIDIA key is set: with no key there is no gate, so it is off.
            val keyless = com.xnotes.platform.NvidiaAiClient.getApiKey(LocalContext.current).isBlank()
            TabChip("Study Tube", activeTab == RepoImportTab.STUDY_TUBE, accentColor, onAccentColor, if (keyless) palette.textDim.toComposeColor() else textColor, palette.surface.toComposeColor()) {
                activeTab = RepoImportTab.STUDY_TUBE
            }
            TabChip(dlLabel, activeTab == RepoImportTab.DOWNLOADS, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                activeTab = RepoImportTab.DOWNLOADS
            }
        }

        Spacer(Modifier.height(6.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                RepoImportTab.GITHUB -> GitHubTab(
                    covered = editor.homeCovered,
                    onDownloadsStarted = { activeTab = RepoImportTab.DOWNLOADS },
                )
                RepoImportTab.WEB -> PullFromWebTab(
                    covered = editor.homeCovered,
                    onDownloadStarted = { /* stays in web view; top-right pill shows live progress */ },
                )
                RepoImportTab.STUDY_TUBE -> StudyTubeTab(covered = editor.homeCovered)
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
internal fun TabChip(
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

private const val QUICK_REPO_JEE = "https://github.com/rishabnayakai28/IIT-JEE-Materials"

@Composable
private fun GitHubTab(
    covered: Boolean,
    onDownloadsStarted: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val state = ImporterState.github
    var repoInput by state::repoInput
    var panToken by state::panToken
    var showToken by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(false) }
    var queuing by remember { mutableStateOf(false) }
    var listing by state::listing
    var currentFolder by state::currentFolder
    var searchQuery by state::searchQuery
    var selectedPaths by state::selectedPaths
    var statusText by state::statusText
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

    fun startScan(targetRepo: String) {
        if (targetRepo.isBlank() || scanning) return
        errorText = null
        statusText = "Scanning repository…"
        scanning = true
        listing = null
        currentFolder = ""
        searchQuery = ""
        selectedPaths = emptySet()
        scope.launch {
            try {
                val res = GitHubPdfImporter.listPdfs(targetRepo, panToken)
                listing = res
                statusText = "Found ${res.paths.size} PDF(s) in ${res.owner}/${res.repo} (${res.branch})." +
                    if (res.truncated) " GitHub lists only part of a repository this large." else ""
            } catch (e: CancellationException) {
                statusText = null // the tab was left
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "Failed to scan repository."
                statusText = null
            } finally {
                scanning = false
            }
        }
    }

    // Compute immediate subfolders and files in currentFolder (or search results if searching)
    val folderEntries = remember(listing, currentFolder, searchQuery) {
        val paths = listing?.paths ?: return@remember Pair<List<Pair<String, List<String>>>, List<String>>(emptyList(), emptyList())
        val q = searchQuery.trim().lowercase()
        if (q.isNotEmpty()) {
            val matchedFiles = paths.filter { it.lowercase().contains(q) }
            return@remember Pair(emptyList<Pair<String, List<String>>>(), matchedFiles)
        }
        val prefix = if (currentFolder.isEmpty()) "" else "$currentFolder/"
        val subFolders = linkedMapOf<String, MutableList<String>>()
        val files = mutableListOf<String>()
        for (p in paths) {
            if (!p.startsWith(prefix)) continue
            val rest = p.removePrefix(prefix)
            val slash = rest.indexOf('/')
            if (slash > 0) {
                val dirName = rest.substring(0, slash)
                subFolders.getOrPut(dirName) { mutableListOf() }.add(p)
            } else {
                files.add(p)
            }
        }
        val sortedDirs = subFolders.entries.sortedBy { it.key.lowercase() }.map { it.key to it.value.toList() }
        val sortedFiles = files.sortedBy { it.lowercase() }
        Pair(sortedDirs, sortedFiles)
    }

    val subFolders = folderEntries.first
    val directFiles = folderEntries.second
    BackHandler(enabled = !covered && searchQuery.isBlank() && currentFolder.isNotEmpty()) { currentFolder = currentFolder.substringBeforeLast('/', "") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header_inputs") {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it; errorText = null },
                    label = { Text("Repository (owner/repo or URL)") },
                    placeholder = { Text("e.g. username/my-pdfs", color = dimColor) },
                    singleLine = true,
                    enabled = !scanning && !queuing,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                // Quick-pick repository chip
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Quick:", color = dimColor, fontSize = 12.sp)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surface.toComposeColor())
                            .border(1.dp, accentColor, RoundedCornerShape(8.dp))
                            .clickable(enabled = !scanning && !queuing) {
                                repoInput = QUICK_REPO_JEE
                                startScan(QUICK_REPO_JEE)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("IIT-JEE-Materials", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                OutlinedTextField(
                    value = panToken,
                    onValueChange = { panToken = it; errorText = null },
                    label = { Text("PAN / Personal Access Token (optional for public)") },
                    placeholder = { Text("ghp_… or github_pat_…", color = dimColor) },
                    singleLine = true,
                    enabled = !scanning && !queuing,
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

                Button(
                    onClick = { startScan(repoInput) },
                    enabled = !scanning && !queuing && repoInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    Text(if (scanning) "Scanning…" else "Scan Repository", fontWeight = FontWeight.SemiBold)
                }

                if (scanning || queuing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accentColor)
                }
                statusText?.let { Text(it, color = accentColor, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                errorText?.let { Text(it, color = palette.danger.toComposeColor(), fontSize = 13.sp) }
            }
        }

        if (listing != null) {
            item(key = "browser_controls") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Quick search inside repo
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Quick search PDFs in repo…", color = dimColor, fontSize = 13.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Folder breadcrumb + Back button (when not searching)
                    if (searchQuery.isBlank()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surface.toComposeColor())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (currentFolder.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        currentFolder = currentFolder.substringBeforeLast('/', "")
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(XnotesIcons.prev, contentDescription = "Up", tint = accentColor, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                text = if (currentFolder.isEmpty()) "Root" else "Root / $currentFolder",
                                color = textColor,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    // Selection summary + Download Selected button
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Selected: ${selectedPaths.size}",
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                val inView = directFiles + subFolders.flatMap { it.second }
                                selectedPaths = selectedPaths + inView
                            }) {
                                Text("Select folder", color = accentColor, fontSize = 12.sp)
                            }
                            if (selectedPaths.isNotEmpty()) {
                                TextButton(onClick = { selectedPaths = emptySet() }) {
                                    Text("Clear", color = dimColor, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (selectedPaths.isNotEmpty()) {
                        Button(
                            onClick = {
                                val res = listing ?: return@Button
                                val chosen = selectedPaths.toList()
                                queuing = true
                                statusText = "Starting background download for ${chosen.size} PDF(s)…"
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        GitHubPdfImporter.enqueueSelected(context, res, chosen, panToken)
                                    }
                                    queuing = false
                                    selectedPaths = emptySet()
                                    statusText = "Downloading ${chosen.size} PDF(s) from ${res.owner}/${res.repo}."
                                    onDownloadsStarted()
                                }
                            },
                            enabled = !queuing,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) {
                            Icon(XnotesIcons.importDoc, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Download Selected (${selectedPaths.size})", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Subfolders in current directory
            items(subFolders, key = { "dir:${currentFolder}/${it.first}" }) { (dirName, dirPdfs) ->
                val allChecked = dirPdfs.isNotEmpty() && dirPdfs.all { it in selectedPaths }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surface.toComposeColor())
                        .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(10.dp))
                        .clickable {
                            currentFolder = if (currentFolder.isEmpty()) dirName else "$currentFolder/$dirName"
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = allChecked,
                        onCheckedChange = { c ->
                            selectedPaths = if (c) selectedPaths + dirPdfs else selectedPaths - dirPdfs.toSet()
                        },
                    )
                    Icon(XnotesIcons.folder, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(dirName, color = textColor, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${dirPdfs.size} PDF(s)", color = dimColor, fontSize = 11.sp)
                    }
                }
            }

            // PDF files in current directory (or matching search)
            items(directFiles, key = { "file:$it" }) { path ->
                val checked = path in selectedPaths
                val fileName = path.substringAfterLast('/')
                val parentPath = path.substringBeforeLast('/', "")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surface.toComposeColor())
                        .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(10.dp))
                        .clickable {
                            selectedPaths = if (checked) selectedPaths - path else selectedPaths + path
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { c ->
                            selectedPaths = if (c) selectedPaths + path else selectedPaths - path
                        },
                    )
                    Icon(XnotesIcons.pdfFile, contentDescription = null, tint = dimColor, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(fileName, color = textColor, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (searchQuery.isNotBlank() && parentPath.isNotEmpty()) {
                            Text(parentPath, color = dimColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            item(key = "bottom_spacer") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PullFromWebTab(
    covered: Boolean,
    onDownloadStarted: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = canGoBack && !covered) { webViewRef?.goBack() }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    Column(Modifier.fillMaxSize()) {
        // Site bar: the site in use | Sites menu | Back
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            var sitesOpen by remember { mutableStateOf(false) }
            val homeHost = remember(ImporterState.webPage) {
                runCatching { Uri.parse(ImporterState.webPage).host }.getOrNull() ?: "Anna's Archive"
            }
            TabChip(homeHost, true, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                bannerMsg = null
                webViewRef?.loadUrl(ImporterState.webPage)
            }
            TabChip("Sites ▾", false, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                sitesOpen = true
            }
            DropdownMenu(expanded = sitesOpen, onDismissRequest = { sitesOpen = false }) {
                PullWebSites.GROUPS.forEach { group ->
                    Text(
                        text = group.name,
                        color = dimColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp),
                    )
                    group.domains.forEach { domain ->
                        DropdownMenuItem(
                            text = { Text(domain, fontSize = 12.5.sp) },
                            onClick = {
                                sitesOpen = false
                                bannerMsg = null
                                webViewRef?.loadUrl("https://$domain/")
                            },
                        )
                    }
                }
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
                            // A file is the downloader's wherever it lives, library host or download
                            // server; Sci-Hub serves a paper straight at its DOI path.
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
                            if (isAllowedBrowseHost(uri.host)) {
                                bannerMsg = null
                                return false
                            }
                            bannerMsg = PullWebSites.blockedMessage(urlStr)
                            return true
                        }

                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            canGoBack = view?.canGoBack() == true
                            if (url != null && isAllowedBrowseHost(Uri.parse(url).host)) ImporterState.webPage = url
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

                    loadUrl(ImporterState.webPage)
                    webViewRef = this
                }
            },
            // A web view goes on running, scripts and all, until it is destroyed.
            onRelease = {
                it.stopLoading()
                it.destroy()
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
    var renameTaken by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val doneItems = downloads.filter { it.status == DownloadStatus.DONE && it.file?.exists() == true }
    // What is a note already is left out, until that is all there is.
    val fresh = doneItems.filter { it.pdf && !it.imported }
    val batch = fresh.ifEmpty { doneItems.filter { it.pdf } }
    val ended = downloads.filter { it.status == DownloadStatus.DONE || it.status == DownloadStatus.FAILED }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (ended.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (editor.browseRoot == null) editor.useInternalStorage()
                        val imports = batch.mapNotNull { item ->
                            val f = item.file ?: return@mapNotNull null
                            PendingImport(f.nameWithoutExtension, Uri.fromFile(f).toString(), downloadId = item.id)
                        }
                        if (imports.isNotEmpty()) {
                            editor.requestImports(imports)
                            onImported()
                        }
                    },
                    enabled = batch.isNotEmpty(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (fresh.isEmpty() && batch.isNotEmpty()) "Import All Again (${batch.size})" else "Import All Done (${batch.size})", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { if (doneItems.any { !it.imported }) confirmClear = true else BackgroundDownloadManager.clearCompleted(context) },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Clear", color = textColor)
                }
            }
        }

        if (downloads.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No downloads yet. Whatever you download — PDFs, videos, soundtracks, anything — shows here while it runs and after.", color = dimColor, fontSize = 14.sp)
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
                                        val pct = item.progress?.let { " ${(it * 100).toInt()}%" } ?: ""
                                        val size = if (item.bytesDownloaded > 0) " (${formatBytes(item.bytesDownloaded)})" else ""
                                        // A download done elsewhere in the app says what it is busy with itself.
                                        item.stage?.let { "$it$pct$size" } ?: "Downloading$pct$size"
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
                                        renameTaken = false
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Icon(XnotesIcons.edit, contentDescription = null, tint = textColor, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Rename", color = textColor, fontSize = 12.sp)
                                }
                                // A video plays right here, in the built-in player.
                                if (DeviceFiles.videoFile(item.fileName)) {
                                    OutlinedButton(
                                        onClick = { item.file?.let { TubePlayer.openLocal(context, it) } },
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Icon(XnotesIcons.play, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Play", color = accentColor, fontSize = 12.sp)
                                    }
                                }
                                // Only a PDF becomes a note, so only a PDF is offered the import.
                                if (item.pdf) {
                                    Button(
                                        onClick = {
                                            val f = item.file
                                            if (f != null && f.exists()) {
                                                if (editor.browseRoot == null) editor.useInternalStorage()
                                                editor.requestImports(
                                                    listOf(PendingImport(f.nameWithoutExtension, Uri.fromFile(f).toString(), downloadId = item.id))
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
    }

    if (confirmClear) {
        ClearDownloadsDialog(
            waiting = doneItems.count { !it.imported },
            onClear = {
                confirmClear = false
                BackgroundDownloadManager.clearCompleted(context)
            },
            onDismiss = { confirmClear = false },
        )
    }

    renamingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { renamingItem = null },
            title = { Text("Rename file") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = {
                        renameText = it
                        renameTaken = false
                    },
                    singleLine = true,
                    label = { Text("File name") },
                    isError = renameTaken,
                    supportingText = if (renameTaken) ({ Text("Another download has this name") }) else null,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { if (BackgroundDownloadManager.renameFile(context, item.id, renameText)) renamingItem = null else renameTaken = true },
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

@Composable
private fun ClearDownloadsDialog(waiting: Int, onClear: () -> Unit, onDismiss: () -> Unit) {
    SheetDialog(
        title = "Delete these downloads?",
        onDismiss = onDismiss,
        width = 340.dp,
        text = (if (waiting == 1) "1 file is not a note yet." else "$waiting files are not notes yet.") + " Clearing the list deletes what was downloaded; notes already made keep their pages.",
        foot = { ConfirmButtons("Delete", onCancel = onDismiss, kind = ButtonKind.DESTROY, onConfirm = onClear) },
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
