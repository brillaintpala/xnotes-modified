package com.zenith.study

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class HourlyTab { Day, Trends }

@Composable
internal fun HourlyCalendarScreen(hourlyDao: HourlyCalendarDao, ownerScope: CoroutineScope) {
    val scope = ownerScope
    val writeLock = remember(hourlyDao) { Mutex() }
    var data by remember(hourlyDao) { mutableStateOf<HourlyData?>(null) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var tab by remember { mutableStateOf(HourlyTab.Day) }
    var range by remember { mutableIntStateOf(7) }
    var filters by remember { mutableStateOf(emptySet<String>()) }
    var pickerHour by remember { mutableIntStateOf(-1) }
    var manageTags by remember { mutableStateOf(false) }
    var selectedColor by remember { mutableStateOf(HourlyCalendarRepository.palette[3]) }
    var newTagName by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(hourlyDao) {
        data = runCatching { hourlyDao.load()?.let { HourlyCalendarRepository.decode(it.json) } ?: HourlyCalendarRepository.emptyData() }
            .getOrDefault(HourlyCalendarRepository.emptyData())
        if (hourlyDao.load() == null) hourlyDao.save(HourlyCalendarEntity(json = HourlyCalendarRepository.encode(data ?: HourlyCalendarRepository.emptyData())))
    }
    fun persist(next: HourlyData) {
        data = next
        scope.launch {
            runCatching { writeLock.withLock { hourlyDao.save(HourlyCalendarEntity(json = HourlyCalendarRepository.encode(next))) } }
                .onFailure { status = "Could not save this calendar entry." }
        }
    }

    val current = data
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HOURLY CALENDAR", color = AppPalette.Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text("A day, hour by hour", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            if (tab == HourlyTab.Day) IconButton(onClick = { manageTags = true }) { Icon(Icons.Default.Settings, "Manage tags", tint = AppPalette.Accent) }
            Row(Modifier.clip(RoundedCornerShape(30.dp)).background(AppPalette.SurfaceVariant).padding(3.dp)) {
                listOf(HourlyTab.Day, HourlyTab.Trends).forEach { view ->
                    FilterChip(selected = tab == view, onClick = { tab = view }, label = { Text(view.name) },
                        modifier = Modifier.height(36.dp), border = null)
                }
            }
        }
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AppPalette.Accent) }
        } else if (tab == HourlyTab.Day) {
            HourlyDayView(
                data = current, date = date, onDate = { date = it }, onOpenPicker = { pickerHour = it },
                onNote = { hour, text -> persist(HourlyCalendarRepository.saveNote(current, date, hour, text)) },
            )
        } else {
            HourlyTrendsView(data = current, range = range, onRange = { range = it }, filters = filters,
                onToggleFilter = { id -> filters = if (id in filters) filters - id else filters + id },
                onClearFilters = { filters = emptySet() })
        }
        if (status.isNotBlank()) Text(status, color = AppPalette.Danger, style = MaterialTheme.typography.labelSmall)
    }

    if (current != null && pickerHour >= 0) {
        HourlyTagPicker(data = current, hour = pickerHour,
            selected = HourlyCalendarRepository.entriesFor(current, date)[pickerHour].tags.toSet(),
            onToggle = { id -> persist(HourlyCalendarRepository.toggle(current, date, pickerHour, id)) },
            onClear = { persist(HourlyCalendarRepository.clearHour(current, date, pickerHour)) },
            onDismiss = { pickerHour = -1 })
    }
    if (current != null && manageTags) {
        AlertDialog(
            onDismissRequest = { manageTags = false },
            title = { Text("Manage calendar tags") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("BASE TAGS", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, fontWeight = FontWeight.Bold)
                    current.tags.filter { it.locked }.forEach { tag -> HourlyManageTagRow(tag, current.tags, locked = true, onDelete = {}) }
                    Text("CUSTOM TAGS", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, fontWeight = FontWeight.Bold)
                    val customs = current.tags.filter { !it.locked && it.parentId == null }
                    if (customs.isEmpty()) Text("No custom tags yet.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
                    customs.forEach { tag ->
                        HourlyManageTagRow(tag, current.tags, locked = false, onDelete = { persist(HourlyCalendarRepository.deleteTag(current, tag.id)) })
                        current.tags.filter { it.parentId == tag.id }.forEach { sub -> HourlyManageTagRow(sub, current.tags, locked = false, onDelete = { persist(HourlyCalendarRepository.deleteSubtag(current, tag.id, sub.id)) }, indent = true) }
                    }
                    Text("ADD A TAG", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, fontWeight = FontWeight.Bold)
                    OutlinedTextField(newTagName, { newTagName = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("Tag name") }, singleLine = true)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        HourlyCalendarRepository.palette.forEach { hex ->
                            val color = hourlyColor(hex)
                            Box(Modifier.size(28.dp).clip(CircleShape).background(color).then(if (selectedColor == hex) Modifier.border(2.dp, AppPalette.TextPrimary, CircleShape) else Modifier).clickable { selectedColor = hex })
                        }
                    }
                    Button(onClick = {
                        val (updated, id) = HourlyCalendarRepository.addTag(current, newTagName, selectedColor)
                        if (id != null) { persist(updated); newTagName = "" } else status = "That name is blank or already used."
                    }, enabled = newTagName.isNotBlank()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(5.dp)); Text("Add tag") }
                    current.tags.filter { it.parentId == null }.forEach { tag ->
                        var subName by remember(tag.id) { mutableStateOf("") }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("+ Subtask · ${tag.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(subName, { subName = it.take(20) }, Modifier.width(130.dp), singleLine = true, placeholder = { Text("Subtag") })
                            TextButton(onClick = {
                                val (updated, id) = HourlyCalendarRepository.addSubtag(current, tag.id, subName)
                                if (id != null) { persist(updated); subName = "" } else status = "Subtag name already exists."
                            }, enabled = subName.isNotBlank()) { Text("Add") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { manageTags = false }) { Text("Done") } },
        )
    }
}

@Composable
private fun HourlyDayView(data: HourlyData, date: LocalDate, onDate: (LocalDate) -> Unit, onOpenPicker: (Int) -> Unit, onNote: (Int, String) -> Unit) {
    val today = LocalDate.now()
    val entries = HourlyCalendarRepository.entriesFor(data, date)
    val logged = entries.count { it.tags.isNotEmpty() }
    val counts = entries.flatMap { it.tags }.groupingBy { it }.eachCount()
    val study = counts["study"] ?: 0
    val sleep = counts["sleep"] ?: 0
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(onClick = { onDate(date.minusDays(1)) }) { Icon(Icons.Default.ArrowBack, "Previous day") }
            Text(date.format(hourlyDateFormat), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { if (date < today) onDate(date.plusDays(1)) }, enabled = date < today) { Icon(Icons.Default.ArrowForward, "Next day") }
            TextButton(onClick = { onDate(today) }) { Text("Today") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            (-3..3).map { date.plusDays(it.toLong()) }.forEach { day ->
                val disabled = day > today
                val dayLogged = HourlyCalendarRepository.entriesFor(data, day).count { it.tags.isNotEmpty() }
                Surface(onClick = { if (!disabled) onDate(day) }, enabled = !disabled, color = if (day == date) AppPalette.AccentContainer else AppPalette.Surface,
                    shape = RoundedCornerShape(13.dp), border = androidx.compose.foundation.BorderStroke(1.dp, if (day == date) AppPalette.Accent else AppPalette.Border), modifier = Modifier.width(54.dp)) {
                    Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(day.dayOfWeek.name.take(3), style = MaterialTheme.typography.labelSmall, color = if (disabled) AppPalette.TextFaint else AppPalette.TextMuted)
                        Text(day.dayOfMonth.toString(), fontWeight = FontWeight.Bold, color = if (day == today) AppPalette.Accent else AppPalette.TextPrimary)
                        Text("${dayLogged}/24", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextFaint)
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            items((0..23).toList(), key = { "hour-$it" }) { hour ->
                val entry = entries[hour]
                val selectedTags = data.tags.filter { it.id in entry.tags }
                Row(Modifier.fillMaxWidth().background(if (hour == LocalTime.now().hour && date == today) AppPalette.AccentContainer.copy(alpha = .48f) else AppPalette.Surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("%02d:00".format(hour), Modifier.width(46.dp), color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (selectedTags.isEmpty()) TextButton(onClick = { onOpenPicker(hour) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("+ tag", color = AppPalette.TextMuted) }
                            else selectedTags.forEach { tag -> HourlyTagPill(tag) { onOpenPicker(hour) } }
                            if (selectedTags.isNotEmpty()) TextButton(onClick = { onOpenPicker(hour) }, contentPadding = PaddingValues(horizontal = 3.dp, vertical = 0.dp)) { Text("+", color = AppPalette.TextMuted) }
                        }
                        OutlinedTextField(value = entry.note, onValueChange = { onNote(hour, it) }, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("What did you do this hour?", color = AppPalette.TextFaint) }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall, shape = RoundedCornerShape(10.dp))
                    }
                }
            }
        }
        Surface(Modifier.fillMaxWidth().padding(top = 8.dp), color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, AppPalette.Border)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DAY SUMMARY", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Logged  $logged / 24", fontWeight = FontWeight.SemiBold)
                    Text("Study  ${study}h", color = hourlyColor(data.tags.firstOrNull { it.id == "study" }?.color ?: "#34D399"))
                    Text("Sleep  ${sleep}h", color = hourlyColor(data.tags.firstOrNull { it.id == "sleep" }?.color ?: "#6366F1"))
                }
                if (counts.isNotEmpty()) Text(counts.entries.sortedByDescending { it.value }.take(5).joinToString("  ·  ") { (id, count) -> "${data.tags.firstOrNull { it.id == id }?.name ?: id} ${count}h" }, color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall, maxLines = 2)
            }
        }
    }
}

@Composable
private fun HourlyTagPill(tag: HourlyTag, onClick: () -> Unit) {
    val color = hourlyColor(tag.color)
    Surface(onClick = onClick, color = color.copy(alpha = .14f), shape = RoundedCornerShape(9.dp), border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = .42f))) {
        Text(tag.name, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HourlyTagPicker(data: HourlyData, hour: Int, selected: Set<String>, onToggle: (String) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    val parentTags = data.tags.filter { it.parentId == null }
    var expanded by remember(selected, data.tags) { mutableStateOf(selected.filter { id -> data.tags.any { it.id == id && it.parentId != null } }.mapNotNull { id -> data.tags.firstOrNull { it.id == id }?.parentId }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags for %02d:00".format(hour)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                parentTags.forEach { parent ->
                    val subs = data.tags.filter { it.parentId == parent.id }
                    Row(Modifier.fillMaxWidth().clickable { onToggle(parent.id); if (parent.id !in selected) expanded = expanded + parent.id else expanded = expanded - parent.id }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = parent.id in selected, onCheckedChange = { onToggle(parent.id); if (it) expanded = expanded + parent.id else expanded = expanded - parent.id }, colors = CheckboxDefaults.colors(checkedColor = hourlyColor(parent.color)))
                        Box(Modifier.size(10.dp).clip(CircleShape).background(hourlyColor(parent.color)))
                        Text(parent.name, Modifier.weight(1f).padding(start = 9.dp), fontWeight = FontWeight.Medium)
                        if (subs.isNotEmpty()) Text(if (parent.id in expanded) "⌄" else "›", Modifier.clickable { expanded = if (parent.id in expanded) expanded - parent.id else expanded + parent.id }.padding(horizontal = 14.dp), color = AppPalette.TextMuted)
                    }
                    if (parent.id in expanded) subs.forEach { sub ->
                        Row(Modifier.fillMaxWidth().padding(start = 26.dp).clickable { onToggle(sub.id) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = sub.id in selected, onCheckedChange = { onToggle(sub.id) }, colors = CheckboxDefaults.colors(checkedColor = hourlyColor(sub.color)))
                            Box(Modifier.size(8.dp).clip(CircleShape).background(hourlyColor(sub.color)))
                            Text(sub.name, Modifier.padding(start = 9.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                TextButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Clear all tags", color = AppPalette.Danger) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun HourlyManageTagRow(tag: HourlyTag, all: List<HourlyTag>, locked: Boolean, onDelete: () -> Unit, indent: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = if (indent) 18.dp else 0.dp).background(AppPalette.SurfaceVariant, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(if (indent) 8.dp else 11.dp).clip(CircleShape).background(hourlyColor(tag.color)))
        Text(tag.name, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
        if (locked) Text("🔒", modifier = Modifier.padding(horizontal = 8.dp))
        else TextButton(onClick = onDelete) { Text("Remove", color = AppPalette.Danger) }
    }
}

@Composable
private fun HourlyTrendsView(data: HourlyData, range: Int, onRange: (Int) -> Unit, filters: Set<String>, onToggleFilter: (String) -> Unit, onClearFilters: () -> Unit) {
    val trends = remember(data, range, filters) { HourlyCalendarRepository.compute(data, range, filters) }
    val totalHours = trends.tagTotals.values.sum()
    val topTag = data.tags.firstOrNull { it.id == trends.topTagId }?.name ?: "—"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(7, 14, 30).forEach { days -> FilterChip(selected = range == days, onClick = { onRange(days) }, label = { Text("$days days") }) } }
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                data.tags.forEach { tag -> FilterChip(selected = tag.id in filters, onClick = { onToggleFilter(tag.id) }, label = { Text(tag.name) }, leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(hourlyColor(tag.color))) }) }
                if (filters.isNotEmpty()) TextButton(onClick = onClearFilters) { Text("Clear") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            HourlyKpi("TAGGED / DAY", "%.1f h".format(Locale.US, trends.avgTagged), Modifier.weight(1f))
            HourlyKpi("STUDY / DAY", "%.1f h".format(Locale.US, trends.avgStudy), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            HourlyKpi("SLEEP / DAY", "%.1f h".format(Locale.US, trends.avgSleep), Modifier.weight(1f))
            HourlyKpi("TOP TAG", topTag, Modifier.weight(1f))
        }
        HourlyChartCard(title = "${if (filters.isEmpty()) "Tagged" else "Matching"} hours per day") {
            Row(Modifier.fillMaxWidth().height(112.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                val max = maxOf(1, trends.days.maxOfOrNull { it.matchingHours } ?: 0)
                trends.days.forEach { day ->
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                        Text(day.matchingHours.toString(), style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted)
                        Box(Modifier.fillMaxWidth(.72f).height((78f * day.matchingHours / max).coerceAtLeast(if (day.matchingHours > 0) 3f else 0f).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(AppPalette.Accent))
                        Text(day.date.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall, color = AppPalette.TextFaint)
                    }
                }
            }
        }
        HourlyChartCard("Tag trend · hours by day") {
            val visible = data.tags.filter { tag -> trends.days.any { (it.counts[tag.id] ?: 0) > 0 } }.take(12)
            visible.forEach { tag ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tag.name, Modifier.width(82.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        val peak = maxOf(1, trends.days.maxOfOrNull { it.counts[tag.id] ?: 0 } ?: 1)
                        trends.days.forEach { day ->
                            val count = day.counts[tag.id] ?: 0
                            Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(3.dp)).background(if (count == 0) AppPalette.SurfaceVariant else hourlyColor(tag.color).copy(alpha = .2f + .8f * count / peak)))
                        }
                    }
                }
            }
            if (visible.isEmpty()) Text("No tagged hours in this range.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        HourlyChartCard("Hour × day · stripes = multiple tags") {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    (0..23).forEach { hour ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("%02d".format(hour), Modifier.width(25.dp), style = MaterialTheme.typography.labelSmall, color = AppPalette.TextFaint)
                            trends.days.forEach { day ->
                                val entry = HourlyCalendarRepository.entriesFor(data, day.date)[hour]
                                val colors = entry.tags.mapNotNull { id -> data.tags.firstOrNull { it.id == id }?.let { hourlyColor(it.color) } }
                                val dim = filters.isNotEmpty() && entry.tags.none(filters::contains)
                                Canvas(Modifier.size(14.dp, 12.dp).clip(RoundedCornerShape(3.dp))) {
                                    if (colors.isEmpty()) drawRect(AppPalette.SurfaceVariant)
                                    else colors.forEachIndexed { index, color ->
                                        val w = size.width / colors.size
                                        drawRect(color.copy(alpha = if (dim) .16f else 1f), topLeft = androidx.compose.ui.geometry.Offset(index * w, 0f), size = androidx.compose.ui.geometry.Size(w + .5f, size.height))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        HourlyChartCard("Tag totals · overlapping tags count separately") {
            val max = maxOf(1, trends.tagTotals.values.maxOrNull() ?: 0)
            data.tags.filter { (trends.tagTotals[it.id] ?: 0) > 0 }.sortedByDescending { trends.tagTotals[it.id] }.forEach { tag ->
                val value = trends.tagTotals[tag.id] ?: 0
                val dim = filters.isNotEmpty() && tag.id !in filters && tag.parentId !in filters
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(tag.name, color = AppPalette.TextPrimary.copy(alpha = if (dim) .4f else 1f), style = MaterialTheme.typography.bodySmall)
                        Text("${value}h · ${if (totalHours == 0) 0 else (100 * value / totalHours)}%", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
                    }
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(AppPalette.SurfaceVariant)) {
                        Box(Modifier.fillMaxWidth(value.toFloat() / max).fillMaxHeight().background(hourlyColor(tag.color).copy(alpha = if (dim) .3f else 1f)))
                    }
                }
            }
            if (trends.tagTotals.isEmpty()) Text("No tagged hours in this range.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HourlyKpi(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier, color = AppPalette.Surface, shape = RoundedCornerShape(14.dp), border = androidx.compose.foundation.BorderStroke(1.dp, AppPalette.Border)) {
        Column(Modifier.padding(12.dp)) {
            Text(label, color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HourlyChartCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = androidx.compose.foundation.BorderStroke(1.dp, AppPalette.Border)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title.uppercase(), color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

private fun hourlyColor(hex: String): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(AppPalette.Accent)
