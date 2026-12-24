package com.xnotes.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.tube.StudyGate
import com.xnotes.tube.TubeCatalogue
import com.xnotes.tube.TubeException
import com.xnotes.tube.TubeItem
import com.xnotes.tube.TubeKind
import com.xnotes.tube.TubeList
import com.xnotes.tube.TubePage
import com.xnotes.tube.TubePlace
import com.xnotes.tube.TubePlayer
import com.xnotes.tube.TubeText
import com.xnotes.tube.TubeThumbnails
import com.xnotes.tube.TubeVideo
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal val NEWPIPE_RED = Color(0xFFCD201F)

/** A list Study Tube shows: what a search found, or, under its [title], a channel or playlist opened from one. [about] sums it up. */
internal class TubeListing(val title: String?, val about: String, first: TubePage) {
    val items = mutableStateListOf<TubeItem>()
    val scroll = LazyListState()
    private var more = first.more
    private var loading = false

    init {
        add(first)
    }

    // YouTube may name a video again on a later page, and a row's key has to be its own.
    private fun add(page: TubePage) {
        val known = items.mapTo(HashSet()) { it.url }
        items += page.items.filter { known.add(it.url) }
    }

    /** Fetches the part that follows, if there is one and it is not on its way already. */
    suspend fun extend() {
        val next = more ?: return
        if (loading) return
        loading = true
        try {
            val page = next()
            more = page.more
            add(page)
        } finally {
            loading = false
        }
    }
}

/**
 * What Study Tube is showing and doing. It is kept while the app runs rather than by the tab, so the
 * results, and a video about to open, are still there after a look at another tab or a note.
 */
internal object StudyTube {
    private val scope = MainScope()
    private var lookup: Job? = null

    var query by mutableStateOf("")
    var kind by mutableStateOf(TubeKind.VIDEOS)
        private set
    var status by mutableStateOf(READY)
        private set
    var searching by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set

    /** The lists opened one from another; the last is on screen. */
    val listings = mutableStateListOf<TubeListing>()

    fun pick(kind: TubeKind) {
        if (this.kind == kind) return
        this.kind = kind
        if (query.isNotBlank()) search()
    }

    fun search() {
        val words = query.trim()
        if (words.isEmpty()) return
        val kind = kind
        look("Searching YouTube for \"$words\"...") {
            val page = TubeCatalogue.search(words, kind)
            listings.clear()
            if (page.items.isEmpty()) status = "No results found. Try another study topic."
            else show(TubeListing(null, "Found ${page.items.size} ${kind.label.lowercase()} · Study Gate checks every tap", page))
        }
    }

    fun open(list: TubeList) = look("Opening ${list.title.take(48)}...") {
        val page = TubeCatalogue.open(list)
        if (page.items.isEmpty()) status = "Nothing to watch in ${list.title.take(50)}"
        else show(TubeListing(list.title, "${list.title.take(50)} · Study Gate checks every tap", page))
    }

    private fun show(listing: TubeListing) {
        listings += listing
        status = listing.about
    }

    /** One lookup at a time: a new one takes the place of the last. */
    private fun look(what: String, block: suspend () -> Unit) {
        lookup?.cancel()
        searching = true
        status = what
        lookup = scope.launch {
            try {
                block()
            } catch (e: TubeException) {
                status = e.message.orEmpty()
            } finally {
                if (isActive) searching = false
            }
        }
    }

    /** To the list before, giving up on the one that is on its way. */
    fun back() {
        lookup?.cancel()
        searching = false
        listings.removeLastOrNull()
        status = listings.lastOrNull()?.about ?: READY
    }

    fun extend(listing: TubeListing) {
        scope.launch {
            try {
                listing.extend()
            } catch (e: TubeException) {
                status = e.message.orEmpty()
            }
        }
    }

    /** Opens [video] if the Study Gate lets it through. No NVIDIA key, no gate — no video. */
    fun watch(context: Context, video: TubeVideo) {
        if (checking) return
        if (com.xnotes.platform.NvidiaAiClient.getApiKey(context).isBlank()) {
            status = "Study Tube is off · add your NVIDIA API key to watch lessons"
            return
        }
        if (TubePlayer.video?.id == video.id) {
            TubePlayer.minimized = false
            return
        }
        val app = context.applicationContext
        checking = true
        status = "Study Gate checking: ${video.title.take(48)}..."
        // Fetched while the gate decides, so an approved lesson starts that much sooner.
        val streams = scope.async { runCatching { TubeCatalogue.streams(video) } }
        scope.launch {
            try {
                if (!keyVerified(app)) {
                    status = when {
                        keyRefused -> "Study Tube is off · NVIDIA refused this API key — check it in the AI settings"
                        else -> "Study Tube is off · ${keyTrouble ?: "the key could not be checked"} — it plays only once NVIDIA confirms the key"
                    }
                    return@launch
                }
                val verdict = StudyGate.judge(app, video)
                if (verdict == StudyGate.Verdict.Distraction) {
                    status = "Blocked distraction · ${video.title.take(50)}"
                    return@launch
                }
                val unchecked = verdict as? StudyGate.Verdict.Unchecked
                // A key the gate could not check with is a refused key, not a skipped check: no video.
                if (unchecked != null &&
                    (unchecked.why.contains("did not accept") || unchecked.why.contains("no NVIDIA API key"))
                ) {
                    status = "Study Tube is off · NVIDIA did not accept this API key"
                    return@launch
                }
                val skipped = unchecked?.let { "Gate check skipped: ${it.why}" }
                status = "${skipped ?: "Approved"} · Loading video..."
                TubePlayer.open(app, video, streams.await().getOrThrow())
                status = "${skipped?.plus(" · ").orEmpty()}Playing · ${video.title.take(50)}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = if (e is TubeException) e.message.orEmpty() else "The video could not be opened: ${e.message}"
            } finally {
                checking = false
            }
        }
    }

    /** The key the last verification passed with; the check is redone whenever the key changes. */
    private var verifiedKey: String? = null

    /** Why the last key check did not pass, and whether NVIDIA refused the key itself. */
    private var keyTrouble: String? = null
    private var keyRefused = false

    /** The last key trouble in words, for the screen that says Study Tube is off. */
    val keyTroubleForPane: String? get() = keyTrouble

    /**
     * Whether the saved key is one NVIDIA accepts — checked once per key, as the gate demands.
     * A model this account may not use is no verdict on the key: the probe asks another before
     * anything is concluded, so a good key is never turned away over the wrong model.
     */
    suspend fun keyVerified(context: Context): Boolean {
        val key = com.xnotes.platform.NvidiaAiClient.getApiKey(context)
        if (key.isBlank()) {
            keyTrouble = "no NVIDIA API key is set"
            keyRefused = false
            return false
        }
        if (key == verifiedKey) return true
        return when (val check = com.xnotes.platform.NvidiaAiClient.checkKey(context)) {
            com.xnotes.platform.NvidiaAiClient.KeyCheck.Accepted -> {
                verifiedKey = key
                keyTrouble = null
                keyRefused = false
                true
            }
            com.xnotes.platform.NvidiaAiClient.KeyCheck.Refused -> {
                verifiedKey = null
                keyTrouble = "NVIDIA refused this API key"
                keyRefused = true
                false
            }
            is com.xnotes.platform.NvidiaAiClient.KeyCheck.Unchecked -> {
                verifiedKey = null
                keyTrouble = check.why
                keyRefused = false
                false
            }
        }
    }

    private const val READY = "Study Gate always active · Search lectures to begin"
}

/**
 * Study Tube, inside the secret menu: YouTube without its adverts, read and played natively, behind
 * the AI Study Gate. The video opened takes the pane's place until it is made small.
 */
@Composable
internal fun StudyTubeTab(covered: Boolean) {
    DisposableEffect(Unit) {
        TubePlayer.paneOpen = true
        onDispose { TubePlayer.paneOpen = false }
    }
    if (TubePlayer.video != null && TubePlayer.place == TubePlace.PANE) {
        StudyTubePlayer(fullscreen = false)
        return
    }

    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val palette = LocalPalette.current
    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val cardBg = palette.surface.toComposeColor()
    val borderColor = palette.border.toComposeColor()

    // With no key — or a key NVIDIA will not accept — there is no gate to run, so Study Tube is
    // off: nothing plays and the search waits until the AI settings hold a key that verifies.
    var keyOk by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { keyOk = StudyTube.keyVerified(context) }
    if (keyOk != true) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                if (keyOk == null) "Checking your NVIDIA key…" else "Study Tube is off",
                color = textColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (keyOk != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "It plays lessons through your NVIDIA API key — and no key NVIDIA accepts is set.",
                    color = dimColor,
                    fontSize = 12.5.sp,
                )
                com.xnotes.tube.StudyTube.keyTroubleForPane?.let { why ->
                    Spacer(Modifier.height(4.dp))
                    Text(why, color = dimColor.copy(alpha = 0.8f), fontSize = 12.sp)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Add or fix the key in the AI chat's model settings to turn Study Tube on.",
                    color = dimColor.copy(alpha = 0.7f),
                    fontSize = 12.5.sp,
                )
            }
        }
        return
    }

    val listing = StudyTube.listings.lastOrNull()
    BackHandler(enabled = StudyTube.listings.size > 1 && !covered) { StudyTube.back() }

    fun search() {
        keyboard?.hide()
        StudyTube.search()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp)) {
        // NewPipe-style Search Bar + Always-Active Gate Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = StudyTube.query,
                onValueChange = { StudyTube.query = it },
                placeholder = { Text("Search lectures (Physics, JEE, Calculus...)", fontSize = 12.5.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = textColor,
                    unfocusedTextColor = textColor,
                    focusedBorderColor = NEWPIPE_RED,
                    unfocusedBorderColor = borderColor,
                ),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { search() },
                enabled = !StudyTube.searching,
                colors = ButtonDefaults.buttonColors(containerColor = NEWPIPE_RED),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(if (StudyTube.searching) "..." else "Search", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(6.dp))

        // Always-active Study Gate status bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(cardBg)
                .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Gate: Active",
                color = NEWPIPE_RED,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(NEWPIPE_RED.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
            Text(
                text = StudyTube.status,
                color = dimColor,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (StudyTube.searching || StudyTube.checking) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = NEWPIPE_RED)
            }
        }

        Spacer(Modifier.height(8.dp))

        LaunchedEffect(Unit) { com.xnotes.tube.TubeHistory.init(context) }

        if (listing?.title != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { StudyTube.back() }.padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(XnotesIcons.prev, contentDescription = "Back to the results", tint = NEWPIPE_RED, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(listing.title, color = textColor, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TubeKind.entries.forEach { kind -> TopicChip(kind.label, filled = kind == StudyTube.kind) { StudyTube.pick(kind) } }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Quick topic chips when empty
        if (listing == null && !StudyTube.searching) {
            Column(Modifier.fillMaxSize()) {
                // The videos already begun, newest first: one tap carries each on from where it stopped.
                val continueWatching = com.xnotes.tube.TubeHistory.entries
                if (continueWatching.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Continue watching", color = textColor, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(
                            "Clear",
                            color = dimColor,
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { com.xnotes.tube.TubeHistory.clear() }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(continueWatching, key = { it.video.id }) { entry ->
                            ContinueCard(entry, onOpen = { StudyTube.watch(context, entry.video) })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(cardBg)
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Study Tube · Native Player", color = textColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "NewPipe-style ad-free native YouTube client with an always-active AI Study Gate. " +
                        "A lecture goes on in a small window while you write, and with the screen off.",
                    color = dimColor,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("JEE Physics", "Organic Chemistry", "Calculus").forEach { topic ->
                        TopicChip(topic) {
                            StudyTube.query = topic
                            search()
                        }
                    }
                }
            }
            }
        } else if (listing != null) {
            val nearEnd by remember(listing) {
                derivedStateOf { (listing.scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= listing.items.size - 5 }
            }
            LaunchedEffect(listing, nearEnd, listing.items.size) { if (nearEnd) StudyTube.extend(listing) }
            LazyColumn(
                state = listing.scroll,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(listing.items, key = { it.url }) { item ->
                    TubeRow(item) {
                        when (item) {
                            is TubeVideo -> StudyTube.watch(context, item)
                            is TubeList -> StudyTube.open(item)
                        }
                    }
                }
            }
        }
    }
}

/** One video of the Continue watching row: its picture, how far it got, and a way to drop it. */
@Composable
private fun ContinueCard(entry: com.xnotes.tube.TubeHistory.Entry, onOpen: () -> Unit) {
    val palette = LocalPalette.current
    val video = entry.video
    Column(
        modifier = Modifier
            .width(150.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(10.dp))
            .clickable(onClick = onOpen)
            .padding(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(8.dp)),
        ) {
            StudyThumbnail(video.thumbnail, Modifier.fillMaxSize())
            // Watched this far: a thin line along the bottom of the picture.
            val fraction = if (video.seconds > 0) (entry.positionMs / 1000f / video.seconds).coerceIn(0f, 1f) else 0f
            if (fraction > 0f) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(fraction)
                        .height(3.dp)
                        .background(NEWPIPE_RED),
                )
            }
            Text(
                "✕",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable { com.xnotes.tube.TubeHistory.forget(video.id) }
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(video.title, color = palette.text.toComposeColor(), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
        val left = if (video.seconds > 0) com.xnotes.tube.TubeText.clock(((video.seconds * 1000 - entry.positionMs) / 1000).coerceAtLeast(0)) else null
        Text(
            com.xnotes.tube.TubeText.line(video.channel, left?.let { "$it left" }),
            color = palette.textDim.toComposeColor(),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TopicChip(label: String, filled: Boolean = false, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (filled) Color.White else NEWPIPE_RED,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (filled) NEWPIPE_RED else NEWPIPE_RED.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun TubeRow(item: TubeItem, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val channel = (item as? TubeList)?.channel == true
        Box(
            modifier = Modifier
                .width(124.dp)
                .height(72.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (channel) Color.Transparent else Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            StudyThumbnail(item.thumbnail, if (channel) Modifier.size(64.dp).clip(CircleShape) else Modifier.fillMaxSize())
            val badge = (item as? TubeVideo)?.let { if (it.live) "LIVE" else if (it.seconds > 0) TubeText.clock(it.seconds) else null }
            if (badge != null) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if ((item as TubeVideo).live) NEWPIPE_RED else Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = palette.text.toComposeColor(),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = item.detail,
                color = palette.textDim.toComposeColor(),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StudyThumbnail(url: String?, modifier: Modifier) {
    if (url == null) return
    var picture by remember(url) { mutableStateOf(TubeThumbnails.kept(url)) }
    LaunchedEffect(url) { if (picture == null) picture = TubeThumbnails.load(url) }
    val bitmap = picture ?: return
    Image(
        bitmap = remember(bitmap) { bitmap.asImageBitmap() },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}
