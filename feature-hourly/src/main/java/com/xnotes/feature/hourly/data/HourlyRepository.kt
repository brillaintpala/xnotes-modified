package com.xnotes.feature.hourly.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.util.Locale

private val subtagPalette = listOf("#f59e0b", "#ef4444", "#ec4899", "#a855f7", "#6366f1", "#3b82f6", "#0ea5e9", "#22d3ee", "#14b8a6", "#10b981", "#84cc16", "#eab308")

val defaultHourlyTags = listOf(
    TagEntity("eat", "Eat", "#f59e0b", locked = true, sortOrder = 0),
    TagEntity("study", "Study", "#34d399", locked = true, sortOrder = 1),
    TagEntity("study_physics", "Physics", "#059669", parentId = "study", sortOrder = 2),
    TagEntity("study_chemistry", "Chemistry", "#6ee7b7", parentId = "study", sortOrder = 3),
    TagEntity("study_maths", "Maths", "#14b8a6", parentId = "study", sortOrder = 4),
    TagEntity("sleep", "Sleep", "#6366f1", locked = true, sortOrder = 5),
)

data class TagNode(val tag: TagEntity, val subs: List<TagEntity>)
data class HourRow(val hour: Int, val note: String = "", val tagIds: List<String> = emptyList())
data class DayUiModel(val date: LocalDate, val rows: List<HourRow>)
data class DayCalendarSnapshot(
    val tree: List<TagNode>,
    val tags: List<TagEntity>,
    val day: DayUiModel,
    val stripCounts: Map<LocalDate, Int>,
)

object HourlyTagPolicy {
    fun toggle(tags: List<TagEntity>, selected: Set<String>, tagId: String): Set<String> {
        val tag = requireNotNull(tags.firstOrNull { it.id == tagId }) { "Unknown tag: $tagId" }
        val next = selected.toMutableSet()
        if (tagId in next) {
            next.remove(tagId)
            if (tag.parentId == null) tags.filter { it.parentId == tagId }.forEach { next.remove(it.id) }
        } else {
            next.add(tagId)
            tag.parentId?.let(next::add)
        }
        return next
    }
}

class HourlyRepository(private val tagDao: TagDao, private val dayDao: DayDao) {
    private val mutations = Mutex()

    suspend fun seedDefaults() = tagDao.insertTags(defaultHourlyTags)

    fun observeDaySnapshot(date: LocalDate): Flow<DayCalendarSnapshot> {
        val dateKey = date.toString()
        val from = date.minusDays(3).toString()
        val to = date.plusDays(3).toString()
        return combine(
            tagDao.observeAll(),
            dayDao.observeEntries(dateKey),
            dayDao.observeLoggedHourCounts(from, to),
        ) { tags, records, counts ->
            val children = tags.filter { it.parentId != null }.groupBy { it.parentId }
            val tree = tags.filter { it.parentId == null }
                .map { TagNode(it, children[it.id].orEmpty().sortedBy(TagEntity::sortOrder)) }
            val byHour = records.groupBy { it.hour }
            val tagById = tags.associateBy(TagEntity::id)
            val tagOrder = tags.mapIndexed { index, tag -> tag.id to index }.toMap()
            val rows = (0..23).map { hour ->
                val items = byHour[hour].orEmpty()
                val tagIds = items.mapNotNull { it.tagId }.toMutableSet()
                items.mapNotNull { record -> record.tagId?.let { tagById[it]?.parentId } }
                    .forEach(tagIds::add)
                HourRow(hour, items.firstOrNull()?.note.orEmpty(), tagIds.sortedBy { tagOrder[it] ?: Int.MAX_VALUE })
            }
            DayCalendarSnapshot(tree, tags, DayUiModel(date, rows), counts.associate { LocalDate.parse(it.date) to it.count })
        }
    }

    fun observeTrendEntries(from: LocalDate, to: LocalDate): Flow<List<HourTagCrossRef>> =
        dayDao.observeTrendTagsBetween(from.toString(), to.toString())

    fun observeStripCounts(from: LocalDate, to: LocalDate): Flow<Map<LocalDate, Int>> =
        dayDao.observeLoggedHourCounts(from.toString(), to.toString()).map { rows -> rows.associate { LocalDate.parse(it.date) to it.count } }

    suspend fun saveNote(date: LocalDate, hour: Int, note: String) = mutations.withLock {
        require(hour in 0..23)
        dayDao.ensureDay(DayEntity(date.toString()))
        dayDao.upsertHour(HourEntity(date.toString(), hour, note))
    }

    suspend fun toggleTag(date: LocalDate, hour: Int, tagId: String) = mutations.withLock {
        require(hour in 0..23)
        requireNotNull(tagDao.getById(tagId)) { "Unknown tag: $tagId" }
        val key = date.toString()
        dayDao.ensureDay(DayEntity(key))
        dayDao.ensureHour(HourEntity(key, hour))
        val selected = dayDao.tagIds(key, hour).toSet()
        val next = HourlyTagPolicy.toggle(tagDao.getAll(), selected, tagId)
        (selected - next).forEach { dayDao.removeTag(key, hour, it) }
        (next - selected).forEach { dayDao.addTag(HourTagCrossRef(key, hour, it)) }
    }

    suspend fun clearHour(date: LocalDate, hour: Int) = mutations.withLock {
        require(hour in 0..23)
        dayDao.clearHourTags(date.toString(), hour)
    }

    suspend fun addTag(name: String, colorHex: String): Result<String> = runCatching {
        val clean = name.trim().take(20)
        require(clean.isNotBlank()) { "Tag name cannot be blank" }
        val slug = clean.lowercase(Locale.ROOT).replace(Regex("\\s+"), "_").replace(Regex("[^a-z0-9_]"), "")
        require(slug.isNotBlank()) { "Tag name needs letters or numbers" }
        require(tagDao.getAll().none { it.id.equals(slug, ignoreCase = true) }) { "A tag with that name already exists" }
        require(colorHex.matches(Regex("#[0-9a-fA-F]{6}"))) { "Invalid color" }
        val sortOrder = (tagDao.getAll().maxOfOrNull(TagEntity::sortOrder) ?: 0) + 1
        tagDao.insertTag(TagEntity(slug, clean, colorHex.lowercase(Locale.ROOT), sortOrder = sortOrder))
        slug
    }

    suspend fun addSubtag(parentId: String, name: String): Result<String> = runCatching {
        val parent = requireNotNull(tagDao.getById(parentId)) { "Parent tag not found" }
        require(parent.parentId == null) { "Subtags can only be added to a main tag" }
        val clean = name.trim().take(20)
        require(clean.isNotBlank()) { "Subtag name cannot be blank" }
        val slug = clean.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "_").trim('_')
        require(slug.isNotBlank()) { "Subtag name needs letters or numbers" }
        val id = "${parentId}_$slug"
        val all = tagDao.getAll()
        require(all.none { it.id == id }) { "Subtag already exists" }
        val used = (all.filter { it.parentId == parentId }.map { it.colorHex } + parent.colorHex).toSet()
        val color = subtagPalette.firstOrNull { it !in used } ?: subtagPalette[all.count { it.parentId == parentId } % subtagPalette.size]
        val order = (all.maxOfOrNull(TagEntity::sortOrder) ?: 0) + 1
        tagDao.insertTag(TagEntity(id, clean, color, parentId = parentId, sortOrder = order))
        id
    }

    suspend fun deleteTag(id: String): Result<Unit> = runCatching {
        val tag = requireNotNull(tagDao.getById(id)) { "Tag not found" }
        check(!tag.locked) { "Base tags cannot be deleted" }
        check(tagDao.deleteTag(id) == 1) { "Could not delete tag" }
    }

    suspend fun deleteSubtag(parentId: String, subId: String): Result<Unit> = runCatching {
        requireNotNull(tagDao.getById(parentId)) { "Parent tag not found" }
        check(tagDao.deleteSubtag(parentId, subId) == 1) { "Subtag not found" }
    }
}
