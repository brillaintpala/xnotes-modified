package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.platform.DeviceFiles
import com.xnotes.platform.FtpShare
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Files chosen to send, kept where both sides of the sheet can reach them. */
private val pendingSend = mutableStateListOf<File>()

/**
 * Wi-Fi share: two devices on the same network passing files straight across, over plain FTP. The
 * sender starts a small server on this phone and shows where to reach it; the receiver types that
 * address into this sheet on the other phone (or into any FTP app) and takes the files. Nothing
 * goes through a hotspot, the internet, or any outside server.
 */
@Composable
internal fun FtpShareSheet(onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    val text = palette.text.toComposeColor()
    val dim = palette.textDim.toComposeColor()
    val accent = palette.accent.toComposeColor()
    val onAccent = palette.onAccent.toComposeColor()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(true) }
    // Whichever side asked, the built-in file explorer comes up over this sheet and hands the pick back.
    var pickAction by remember { mutableStateOf<((List<File>) -> Unit)?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(18.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(palette.surface.toComposeColor())
                .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(20.dp))
                .clickable(enabled = false) {}
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(XnotesIcons.link, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Wi-Fi share", color = text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(
                    "✕",
                    color = dim,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "Two phones on the same Wi-Fi, passing files straight across over FTP. No hotspot, no internet.",
                color = dim,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabChip("Send files", sending, accent, onAccent, text, palette.surface.toComposeColor()) { sending = true }
                TabChip("Receive files", !sending, accent, onAccent, text, palette.surface.toComposeColor()) { sending = false }
            }
            Spacer(Modifier.height(12.dp))
            if (sending) {
                SendSide(text, dim, accent, onAccent, onAddFiles = {
                    pickAction = { picked ->
                        pendingSend.addAll(picked.filter { f -> pendingSend.none { it.absolutePath == f.absolutePath } })
                    }
                })
            } else {
                ReceiveSide(
                    text, dim, accent, onAccent, scope,
                    onPickUpload = { hand ->
                        pickAction = { picked -> hand(picked) }
                    },
                )
            }
        }
    }
    if (pickAction != null) {
        val action = pickAction!!
        DeviceFilesSheet(
            pick = DevicePick.Import(onPicked = { files ->
                pickAction = null
                action(files)
            }),
            onDismiss = { pickAction = null },
        )
    }
}

/** The sending side: choose files, start the server, show the other device where to connect. */
@Composable
private fun SendSide(
    text: Color,
    dim: Color,
    accent: Color,
    onAccent: Color,
    onAddFiles: () -> Unit,
) {
    val palette = LocalPalette.current
    val files = pendingSend
    var note by remember { mutableStateOf<String?>(null) }
    // A plain local copy, so the null check below can smart-cast it.
    val running = FtpShare.running.collectAsState().value
    if (running == null) {
        Text(
            if (files.isEmpty()) "Add the files to hand out, then start the share." else "${files.size} file(s) ready to hand out.",
            color = dim,
            fontSize = 12.5.sp,
        )
        Spacer(Modifier.height(8.dp))
        if (files.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().height(if (files.size > 4) 190.dp else (files.size * 44).dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(files, key = { it.absolutePath }) { file ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surface.toComposeColor())
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(XnotesIcons.file, contentDescription = null, tint = dim, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(file.name, color = text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(DeviceFiles.sizeLabel(file.length()), color = dim, fontSize = 11.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "✕",
                                color = dim,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable { files.remove(file) }.padding(2.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onAddFiles,
                colors = ButtonDefaults.buttonColors(containerColor = palette.surface.toComposeColor(), contentColor = text),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Add files", fontSize = 13.sp) }
            Button(
                enabled = files.isNotEmpty(),
                onClick = {
                    note = if (FtpShare.start(files.toList()) == null) "The share could not be started — is another one running?" else null
                },
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Start share", fontSize = 13.sp) }
        }
    } else {
        Text(
            "The share is running. On the other device, open Xnotes → Wi-Fi share → Receive, or any FTP app, and connect to:",
            color = dim,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.10f))
                .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val address = running.address
            Text(
                if (address != null) "ftp://$address:${running.port}" else "This phone is not on Wi-Fi",
                color = if (address != null) text else palette.danger.toComposeColor(),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(4.dp))
            Text("user: ${FtpShare.USER}   ·   password: ${running.password}", color = text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(4.dp))
            Text("${running.files.size} file(s) on offer · keep Xnotes open while sharing", color = dim, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { FtpShare.stop() },
            colors = ButtonDefaults.buttonColors(containerColor = palette.danger.toComposeColor(), contentColor = Color.White),
            shape = RoundedCornerShape(12.dp),
        ) { Text("Stop sharing", fontSize = 13.sp) }
    }
    note?.let {
        Spacer(Modifier.height(6.dp))
        Text(it, color = dim, fontSize = 11.5.sp)
    }
}

/** The receiving side: dial the sender, see what is offered, take files and send files back. */
@Composable
private fun ReceiveSide(
    text: Color,
    dim: Color,
    accent: Color,
    onAccent: Color,
    scope: CoroutineScope,
    onPickUpload: (hand: (List<File>) -> Unit) -> Unit,
) {
    val palette = LocalPalette.current
    var address by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var client by remember { mutableStateOf<FtpShare.Client?>(null) }
    val remote = remember { mutableStateListOf<FtpShare.RemoteFile>() }
    val progress = remember { mutableStateMapOf<String, String>() }
    // If this phone is the one sharing, say so here too — the address and password must be
    // visible wherever the user happens to be looking.
    val runningHere by FtpShare.running.collectAsState()
    DisposableEffect(Unit) { onDispose { client?.let { c -> Thread { runCatching { c.quit() } }.start() } } }

    runningHere?.let { sharing ->
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.10f))
                .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .padding(12.dp),
        ) {
            Text("This phone is sharing. On the other phone, type:", color = dim, fontSize = 11.5.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                sharing.address?.let { "$it:${sharing.port}" } ?: "This phone is not on Wi-Fi",
                color = text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            Text("user: ${FtpShare.USER}   ·   password: ${sharing.password}", color = text, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(10.dp))
    }

    Text(
        "Where the address and password come from: on the SENDING phone open Xnotes → ＋ → Wi-Fi share → " +
            "Send files → pick the files → Start share. That screen shows an address like 192.168.1.5:2121 " +
            "and a 4-digit password. Type both here — or into any FTP app — while both phones are on the same Wi-Fi.",
        color = dim,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = address,
        onValueChange = { address = it.trim() },
        singleLine = true,
        label = { Text("Address, e.g. 192.168.1.5:2121") },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
        value = password,
        onValueChange = { password = it.trim() },
        singleLine = true,
        label = { Text("Password from the sender's screen") },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            enabled = !busy && address.isNotBlank(),
            onClick = {
                val hostPort = address.removePrefix("ftp://")
                val host = hostPort.substringBefore(':')
                val port = hostPort.substringAfter(':', FtpShare.PORT.toString()).toIntOrNull() ?: FtpShare.PORT
                busy = true
                status = "Connecting to $host:$port…"
                remote.clear()
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        var c: FtpShare.Client? = null
                        var problem: String? = null
                        var listed: List<FtpShare.RemoteFile> = emptyList()
                        val fresh = FtpShare.Client(host, port)
                        val wrong = fresh.connect(password)
                        if (wrong == null) {
                            c = fresh
                            listed = fresh.list()
                        } else {
                            problem = wrong
                        }
                        Triple(c, listed, problem)
                    }
                    val connected = outcome.first
                    if (connected == null) {
                        status = outcome.third ?: "Could not connect."
                    } else {
                        client = connected
                        remote.addAll(outcome.second)
                        status = if (remote.isEmpty()) "Connected, but the other device offers nothing yet." else "Connected · ${remote.size} file(s) on offer"
                    }
                    busy = false
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
            shape = RoundedCornerShape(12.dp),
        ) { Text("Connect", fontSize = 13.sp) }
        if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
    }
    status?.let {
        Spacer(Modifier.height(6.dp))
        Text(it, color = dim, fontSize = 11.5.sp, lineHeight = 15.sp)
    }
    if (remote.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().height(if (remote.size > 4) 190.dp else (remote.size * 46).dp)) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(remote, key = { it.name }) { file ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surface.toComposeColor())
                            .clickable(enabled = client != null && !busy) {
                                val c = client ?: return@clickable
                                busy = true
                                progress[file.name] = "Taking…"
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        c.download(file.name, FtpShare.receiveDir()) { done, total ->
                                            progress[file.name] = if (total > 0) "${done * 100 / total}%" else "${done / 1024} KB"
                                        }
                                    }
                                    progress[file.name] = if (saved != null) "Saved to Downloads/Xnotes" else "Failed — try again"
                                    busy = false
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(XnotesIcons.file, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(file.name, color = text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(progress[file.name] ?: DeviceFiles.sizeLabel(file.size), color = dim, fontSize = 10.5.sp)
                        }
                        Text("Get", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap a file to take it — it lands in Downloads/Xnotes.",
            color = dim,
            fontSize = 11.sp,
            lineHeight = 14.sp,
        )
    }
    // The other way too: files sent from here land on the sender's device.
    client?.let { c ->
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = !busy,
            onClick = {
                onPickUpload { picked ->
                    busy = true
                    status = "Sending ${picked.size} file(s)…"
                    scope.launch {
                        val sent = withContext(Dispatchers.IO) { picked.count { c.upload(it) } }
                        status = if (sent == picked.size) "Sent $sent file(s) — they are in the sender's Downloads/Xnotes." else "Sent $sent of ${picked.size} file(s)."
                        busy = false
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = palette.surface.toComposeColor(), contentColor = text),
            shape = RoundedCornerShape(12.dp),
        ) { Text("Send files back", fontSize = 13.sp) }
    }
}
