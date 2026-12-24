package com.xnotes.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.platform.DeviceEntry
import com.xnotes.platform.DeviceFiles
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What the built-in explorer is open for. */
internal sealed interface DevicePick {
    /** Save a file of this name; [onPicked] receives the destination as a uri string. */
    data class Save(val name: String, val onPicked: (String) -> Unit) : DevicePick

    /** Bring files in as notes; [onPicked] receives the chosen files. [videosFirst] opens in video mode. */
    data class Import(val videosFirst: Boolean = false, val onPicked: (List<File>) -> Unit) : DevicePick
}

/**
 * The app's own file explorer: browse app storage and — once allowed — the device's shared storage,
 * then pick the files to import or the folder to save into. Nothing hands off to another app's
 * picker; the rows are the same half-surface cards as the rest of the app's overlays.
 */
@Composable
internal fun DeviceFilesSheet(
    pick: DevicePick,
    onDismiss: () -> Unit,
    /** Plays a video file from this device; when set, the sheet offers its Videos mode. */
    onPlayVideo: ((File) -> Unit)? = null,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val text = palette.text.toComposeColor()
    val dim = palette.textDim.toComposeColor()
    val faint = palette.textDim.withAlpha(140).toComposeColor()
    val card = palette.menuBg.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val onAccent = palette.onAccent.toComposeColor()

    val appRoot = remember { DeviceFiles.appRoot(context) }
    // The device's shared storage as a root; readable once [canBrowse].
    val sharedRoot = remember { android.os.Environment.getExternalStorageDirectory() }
    var canBrowse by remember { mutableStateOf(DeviceFiles.canBrowse(context)) }
    var root by remember { mutableStateOf(appRoot) }
    var current by remember { mutableStateOf(appRoot) }
    var videosOnly by remember { mutableStateOf((pick as? DevicePick.Import)?.videosFirst == true && onPlayVideo != null) }
    var entries by remember { mutableStateOf(emptyList<DeviceEntry>()) }
    val selected = remember { mutableStateListOf<File>() }
    val grantedHere = remember { mutableStateOf(false) }

    val legacyAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canBrowse = DeviceFiles.canBrowse(context)
        grantedHere.value = true
    }

    LaunchedEffect(current, canBrowse) {
        entries = withContext(Dispatchers.IO) { DeviceFiles.list(current) }
    }

    val shownEntries = if (videosOnly) entries.filter { it.isDir || DeviceFiles.videoFile(it.name) } else entries

    fun openRoot(target: File) {
        root = target
        current = target
        selected.clear()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f)),
    ) {
            Surface(
                Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                shape = RoundedCornerShape(18.dp),
                color = card,
            ) {
                Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                    // Header
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (pick) {
                                is DevicePick.Save -> "Save “${pick.name}”"
                                is DevicePick.Import -> "Import files"
                            },
                            color = text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable { onDismiss() }) {
                            Icon(
                                XnotesIcons.close,
                                contentDescription = "Close",
                                tint = dim,
                                modifier = Modifier.size(18.dp).align(Alignment.Center),
                            )
                        }
                    }

                    // Roots
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TabChip(
                            "App storage", root == appRoot && !videosOnly, accent, onAccent, text, palette.surface.toComposeColor(),
                        ) { videosOnly = false; openRoot(appRoot) }
                        TabChip(
                            "Shared storage", root == sharedRoot && !videosOnly, accent, onAccent, text, palette.surface.toComposeColor(),
                        ) { videosOnly = false; openRoot(sharedRoot) }
                        if (onPlayVideo != null) {
                            TabChip(
                                "Videos", videosOnly, accent, onAccent, text, palette.surface.toComposeColor(),
                            ) {
                                videosOnly = true
                                openRoot(if (canBrowse) sharedRoot else appRoot)
                            }
                        }
                    }

                    // Path and up
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (current != root) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable {
                                selected.clear()
                                current = current.parentFile ?: root
                            }) {
                                Icon(
                                    XnotesIcons.prev,
                                    contentDescription = "Up",
                                    tint = dim,
                                    modifier = Modifier.size(16.dp).align(Alignment.Center),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = labelOf(root, current),
                            color = faint,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (root == sharedRoot && !canBrowse) {
                        // The one ask that makes shared storage browsable.
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "Allow access to this device's storage to browse its files.",
                                color = dim,
                                fontSize = 13.sp,
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = accent,
                                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                    val grant = DeviceFiles.grantIntent(context)
                                    if (grant != null) {
                                        runCatching { context.startActivity(grant) }
                                    } else {
                                        legacyAsk.launch(DeviceFiles.LEGACY_PERMISSION)
                                    }
                                },
                            ) {
                                Text(
                                    "Allow access",
                                    color = onAccent,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                                )
                            }
                            if (grantedHere.value && !DeviceFiles.canBrowse(context)) {
                                Text(
                                    "Still not allowed — tap the switch on the settings screen, then come back.",
                                    color = faint,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f)) {
                            items(shownEntries, key = { it.file.absolutePath }) { entry ->
                                EntryRow(
                                    entry = entry,
                                    pick = pick,
                                    videosOnly = videosOnly,
                                    onPlayVideo = onPlayVideo,
                                    selected = entry.file in selected,
                                    accent = accent,
                                    text = text,
                                    dim = dim,
                                    faint = faint,
                                    onToggle = {
                                        if (entry.file in selected) selected.remove(entry.file)
                                        else selected.add(entry.file)
                                    },
                                    onOpen = {
                                        selected.clear()
                                        current = entry.file
                                    },
                                )
                            }
                            if (shownEntries.isEmpty()) {
                                item {
                                    Text(
                                        if (videosOnly) "No videos here. Open Shared storage and find one." else "This folder is empty.",
                                        color = faint,
                                        fontSize = 12.sp,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 30.dp),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }

                    // Footer action
                    val label = when (pick) {
                        is DevicePick.Save -> "Save here"
                        is DevicePick.Import -> when (selected.size) {
                            0 -> "Import selected"
                            else -> "Import ${selected.size} selected"
                        }
                    }
                    val enabled = when (pick) {
                        is DevicePick.Save -> root != sharedRoot || canBrowse
                        is DevicePick.Import -> selected.isNotEmpty()
                    }
                    if (videosOnly) return@Column
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (enabled) accent else palette.disabled.toComposeColor(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = enabled) {
                                when (pick) {
                                    is DevicePick.Save -> {
                                        val dest = DeviceFiles.uniqueFile(current, pick.name)
                                        val created = runCatching { dest.createNewFile() }.getOrDefault(true)
                                        if (created || dest.exists()) {
                                            pick.onPicked(android.net.Uri.fromFile(dest).toString())
                                            onDismiss()
                                        }
                                    }
                                    is DevicePick.Import -> {
                                        val files = selected.toList()
                                        pick.onPicked(files)
                                        onDismiss()
                                    }
                                }
                            },
                    ) {
                        Box(Modifier.fillMaxWidth().height(46.dp), contentAlignment = Alignment.Center) {
                            Text(
                                label,
                                color = if (enabled) onAccent else faint,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
    }
}

@Composable
private fun EntryRow(
    entry: DeviceEntry,
    pick: DevicePick,
    videosOnly: Boolean,
    onPlayVideo: ((File) -> Unit)?,
    selected: Boolean,
    accent: Color,
    text: Color,
    dim: Color,
    faint: Color,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val playable = !entry.isDir && onPlayVideo != null && DeviceFiles.videoFile(entry.name)
    val canImport = entry.isDir || playable || (pick is DevicePick.Import && DeviceFiles.importable(entry.name))
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = canImport || entry.isDir) {
                when {
                    entry.isDir -> onOpen()
                    playable -> onPlayVideo!!.invoke(entry.file)
                    pick is DevicePick.Import -> onToggle()
                }
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when {
                entry.isDir -> XnotesIcons.folder
                playable -> XnotesIcons.play
                else -> XnotesIcons.file
            },
            contentDescription = null,
            tint = when {
                entry.isDir -> accent
                playable -> accent
                canImport -> dim
                else -> faint
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                color = if (canImport || entry.isDir) text else faint,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!entry.isDir) {
                Text(
                    DeviceFiles.sizeLabel(entry.size),
                    color = faint,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                )
            }
        }
        if (playable) {
            Text("Play", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        } else if (pick is DevicePick.Import && !entry.isDir && DeviceFiles.importable(entry.name) && selected) {
            Icon(
                XnotesIcons.checkboxItem,
                contentDescription = "Selected",
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** How the path row labels [current]: "App storage", "App storage › notes", "Shared › Download". */
private fun labelOf(root: File, current: File): String {
    val rootLabel = if (root.name == "0" || root.path == android.os.Environment.getExternalStorageDirectory().path) {
        "Shared storage"
    } else {
        "App storage"
    }
    val rest = runCatching { current.relativeTo(root).path }.getOrDefault(current.name)
    return if (rest.isEmpty() || rest == ".") rootLabel else "$rootLabel › ${rest.replace("/", " › ")}"
}
