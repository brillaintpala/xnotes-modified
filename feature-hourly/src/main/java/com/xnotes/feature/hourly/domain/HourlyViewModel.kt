package com.xnotes.feature.hourly.domain

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.xnotes.feature.hourly.data.DayUiModel
import com.xnotes.feature.hourly.data.HourRow
import com.xnotes.feature.hourly.data.HourlyRepository
import com.xnotes.feature.hourly.data.TagEntity
import com.xnotes.feature.hourly.data.TagNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

private const val NOTE_SAVE_DEBOUNCE_MS = 350L

enum class HourlyTab { DAY, TRENDS }
data class DaySummary(val logged: Int, val studyHours: Int, val sleepHours: Int, val perTag: Map<String, Int>)
data class DayStripItem(val date: LocalDate, val isToday: Boolean, val isSelected: Boolean, val futureDisabled: Boolean, val logged: Int)
data class HourlyUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val isToday: Boolean = true,
    val rows: List<HourRow> = (0..23).map { HourRow(it) },
    val summary: DaySummary = DaySummary(0, 0, 0, emptyMap()),
    val strip: List<DayStripItem> = emptyList(),
    val pickerOpenForHour: Int? = null,
    val manageTagsOpen: Boolean = false,
    val expandedParents: Set<String> = emptySet(),
    val activeTab: HourlyTab = HourlyTab.DAY,
    val range: Int = 7,
    val filters: Set<String> = emptySet(),
    val visibleTags: List<TagNode> = emptyList(),
    val allTags: List<TagEntity> = emptyList(),
    val trends: TrendsUiModel? = null,
    val notice: String? = null,
)

class HourlyViewModel(private val repository: HourlyRepository) : ViewModel() {
    private data class NoteKey(val date: LocalDate, val hour: Int)

    private val selectedDate = MutableStateFlow(LocalDate.now())
    private val activeTab = MutableStateFlow(HourlyTab.DAY)
    private val range = MutableStateFlow(7)
    private val filters = MutableStateFlow(emptySet<String>())
    private val picker = MutableStateFlow<Int?>(null)
    private val manage = MutableStateFlow(false)
    private val expanded = MutableStateFlow(emptySet<String>())
    private val notice = MutableStateFlow<String?>(null)
    private val noteDrafts = MutableStateFlow<Map<NoteKey, String>>(emptyMap())
    private val noteSaveJobs = mutableMapOf<NoteKey, Job>()

    private data class DayAndTags(
        val tree: List<TagNode>,
        val tags: List<TagEntity>,
        val day: DayUiModel,
        val stripCounts: Map<LocalDate, Int>,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dayAndTags = selectedDate.flatMapLatest { date ->
        combine(
            repository.observeTagTree(), repository.observeTags(), repository.observeDay(date),
            repository.observeStripCounts(date.minusDays(3), date.plusDays(3)),
        ) { tree, tags, day, stripCounts -> DayAndTags(tree, tags, day, stripCounts) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val rangeEntries = range.flatMapLatest { days ->
        val end = LocalDate.now()
        repository.observeRange(end.minusDays((days - 1).toLong()), end)
    }

    val state: StateFlow<HourlyUiState> = combine(dayAndTags, activeTab, range, filters, rangeEntries) { base, tab, days, selectedFilters, entries ->
        val tree = base.tree
        val tags = base.tags
        val day = base.day
        val counts = day.rows.flatMap(HourRow::tagIds).groupingBy { it }.eachCount()
        val today = LocalDate.now()
        val strip = (-3..3).map { day.date.plusDays(it.toLong()) }.map { date ->
            DayStripItem(date, date == today, date == day.date, date > today, base.stripCounts[date] ?: 0)
        }
        // The day editor does not need the trend model; avoid rebuilding a 30-day aggregation while logging hours.
        val rangeModel = if (tab == HourlyTab.TRENDS) TrendsCalculator.compute(entries, tags, days, selectedFilters, today) else null
        HourlyUiState(
            selectedDate = day.date,
            isToday = day.date == today,
            rows = day.rows,
            summary = DaySummary(day.rows.count { it.tagIds.isNotEmpty() }, counts["study"] ?: 0, counts["sleep"] ?: 0, counts),
            strip = strip,
            activeTab = tab,
            range = days,
            filters = selectedFilters,
            visibleTags = tree,
            allTags = tags,
            trends = rangeModel,
        )
    }.combine(noteDrafts) { ui, drafts ->
        val rows = ui.rows.map { row -> row.copy(note = drafts[NoteKey(ui.selectedDate, row.hour)] ?: row.note) }
        ui.copy(rows = rows)
    }.combine(picker) { ui, pickerHour -> ui.copy(pickerOpenForHour = pickerHour) }
        .combine(manage) { ui, manageOpen -> ui.copy(manageTagsOpen = manageOpen) }
        .combine(expanded) { ui, expandedSet -> ui.copy(expandedParents = expandedSet) }
        .combine(notice) { ui, message -> ui.copy(notice = message) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HourlyUiState())

    init { viewModelScope.launch { repository.seedDefaults() } }

    fun selectDate(date: LocalDate) { if (date <= LocalDate.now()) { picker.value = null; selectedDate.value = date } }
    fun prevDay() = selectDate(selectedDate.value.minusDays(1))
    fun nextDay() = selectDate(selectedDate.value.plusDays(1))
    fun goToday() = selectDate(LocalDate.now())
    fun setTab(tab: HourlyTab) { activeTab.value = tab; picker.value = null }
    fun setRange(days: Int) { if (days in setOf(7, 14, 30)) range.value = days }
    fun toggleFilter(id: String) { filters.value = if (id in filters.value) filters.value - id else filters.value + id }
    fun clearFilters() { filters.value = emptySet() }
    fun openPicker(hour: Int) { if (hour in 0..23) picker.value = hour }
    fun closePicker() { picker.value = null }
    fun openManageTags() { picker.value = null; manage.value = true }
    fun closeManageTags() { manage.value = false }
    fun toggleExpanded(id: String) { expanded.value = if (id in expanded.value) expanded.value - id else expanded.value + id }

    /** Update the field immediately, but persist only after the user pauses typing. */
    fun saveNote(hour: Int, text: String) {
        if (hour !in 0..23) return
        val key = NoteKey(selectedDate.value, hour)
        noteDrafts.value = noteDrafts.value + (key to text)
        scheduleNoteSave(key, text, NOTE_SAVE_DEBOUNCE_MS)
    }

    /** Flush any pending editor drafts when the calendar leaves composition. */
    fun flushPendingNotes() {
        noteDrafts.value.toMap().forEach { (key, text) -> scheduleNoteSave(key, text, 0) }
    }

    private fun scheduleNoteSave(key: NoteKey, text: String, delayMillis: Long) {
        noteSaveJobs.remove(key)?.cancel()
        lateinit var job: Job
        job = viewModelScope.launch {
            try {
                if (delayMillis > 0) delay(delayMillis)
                repository.saveNote(key.date, key.hour, text)
                if (noteDrafts.value[key] == text) noteDrafts.value = noteDrafts.value - key
                notice.value = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice.value = failure.message ?: "Could not save this hour’s note"
            } finally {
                if (noteSaveJobs[key] === job) noteSaveJobs.remove(key)
            }
        }
        noteSaveJobs[key] = job
    }

    fun toggleTag(hour: Int, id: String) = launchMutation { repository.toggleTag(selectedDate.value, hour, id) }
    fun clearHour(hour: Int) = launchMutation { repository.clearHour(selectedDate.value, hour) }
    fun addTag(name: String, color: String) = launchResult { repository.addTag(name, color) }
    fun addSubtag(parentId: String, name: String) = launchResult { repository.addSubtag(parentId, name) }
    fun deleteTag(id: String) = launchResult { repository.deleteTag(id) }
    fun deleteSubtag(parentId: String, id: String) = launchResult { repository.deleteSubtag(parentId, id) }

    private fun launchMutation(block: suspend () -> Unit) = viewModelScope.launch {
        runCatching { block() }.onFailure { notice.value = it.message ?: "Could not update this hour" }.onSuccess { notice.value = null }
    }
    private fun launchResult(block: suspend () -> Result<*>) = viewModelScope.launch {
        block().onFailure { notice.value = it.message ?: "Could not update tags" }.onSuccess { notice.value = null }
    }

    class Factory(private val repository: HourlyRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(HourlyViewModel::class.java))
            return HourlyViewModel(repository) as T
        }
    }
}
