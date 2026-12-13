package com.zenith.study

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Entity(tableName = "hourly_calendar")
data class HourlyCalendarEntity(
    @PrimaryKey val id: Int = 1,
    val json: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface HourlyCalendarDao {
    @Query("SELECT * FROM hourly_calendar WHERE id=1") suspend fun load(): HourlyCalendarEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(value: HourlyCalendarEntity)
}

data class HourlyTag(
    val id: String,
    val name: String,
    val color: String,
    val locked: Boolean = false,
    val parentId: String? = null,
)

data class HourlyEntry(val note: String = "", val tags: List<String> = emptyList())
data class HourlyData(val tags: List<HourlyTag>, val days: Map<String, List<HourlyEntry>>)

data class HourlyTrendDay(val date: LocalDate, val matchingHours: Int, val counts: Map<String, Int>)
data class HourlyTrends(
    val days: List<HourlyTrendDay>,
    val tagTotals: Map<String, Int>,
    val topTagId: String?,
    val avgTagged: Double,
    val avgStudy: Double,
    val avgSleep: Double,
)

object HourlyCalendarRepository {
    val palette = listOf("#F59E0B", "#EF4444", "#EC4899", "#A855F7", "#6366F1", "#3B82F6", "#0EA5E9", "#22D3EE", "#14B8A6", "#10B981", "#84CC16", "#EAB308")
    val defaults = listOf(
        HourlyTag("eat", "Eat", "#F59E0B", true),
        HourlyTag("study", "Study", "#34D399", true),
        HourlyTag("study_physics", "Physics", "#059669", parentId = "study"),
        HourlyTag("study_chemistry", "Chemistry", "#6EE7B7", parentId = "study"),
        HourlyTag("study_maths", "Maths", "#14B8A6", parentId = "study"),
        HourlyTag("sleep", "Sleep", "#6366F1", true),
    )

    fun emptyData() = HourlyData(defaults, emptyMap())
    fun entriesFor(data: HourlyData, date: LocalDate): List<HourlyEntry> = data.days[date.toString()] ?: List(24) { HourlyEntry() }

    fun toggle(data: HourlyData, date: LocalDate, hour: Int, id: String): HourlyData {
        if (hour !in 0..23 || data.tags.none { it.id == id }) return data
        val entries = entriesFor(data, date).toMutableList()
        val current = entries[hour].tags.toMutableSet()
        val selected = data.tags.first { it.id == id }
        if (id in current) {
            current.remove(id)
            if (selected.parentId == null) data.tags.filter { it.parentId == id }.forEach { current.remove(it.id) }
        } else {
            current.add(id)
            selected.parentId?.let(current::add)
        }
        entries[hour] = entries[hour].copy(tags = current.toList().sortedBy { tagSort(data.tags, it) })
        return data.copy(days = data.days + (date.toString() to entries))
    }

    fun saveNote(data: HourlyData, date: LocalDate, hour: Int, note: String): HourlyData {
        if (hour !in 0..23) return data
        val entries = entriesFor(data, date).toMutableList()
        entries[hour] = entries[hour].copy(note = note)
        return data.copy(days = data.days + (date.toString() to entries))
    }

    fun clearHour(data: HourlyData, date: LocalDate, hour: Int): HourlyData {
        if (hour !in 0..23) return data
        val entries = entriesFor(data, date).toMutableList()
        entries[hour] = entries[hour].copy(tags = emptyList())
        return data.copy(days = data.days + (date.toString() to entries))
    }

    fun addTag(data: HourlyData, name: String, color: String): Pair<HourlyData, String?> {
        val clean = name.trim().take(20)
        val slug = clean.lowercase().replace(Regex("\\s+"), "_").replace(Regex("[^a-z0-9_]"), "")
        if (slug.isBlank() || data.tags.any { it.id == slug }) return data to null
        return data.copy(tags = data.tags + HourlyTag(slug, clean, color)) to slug
    }

    fun addSubtag(data: HourlyData, parentId: String, name: String): Pair<HourlyData, String?> {
        if (data.tags.none { it.id == parentId && it.parentId == null }) return data to null
        val clean = name.trim().take(20)
        val slug = clean.lowercase().replace(Regex("[^a-z0-9]"), "_").trim('_')
        val id = "${parentId}_$slug"
        if (slug.isBlank() || data.tags.any { it.id == id }) return data to null
        val used = data.tags.filter { it.parentId == parentId }.map { it.color }.toSet() + data.tags.first { it.id == parentId }.color
        val color = palette.firstOrNull { it !in used } ?: palette[data.tags.count { it.parentId == parentId } % palette.size]
        return data.copy(tags = data.tags + HourlyTag(id, clean, color, parentId = parentId)) to id
    }

    fun deleteTag(data: HourlyData, id: String): HourlyData {
        val target = data.tags.firstOrNull { it.id == id } ?: return data
        if (target.locked) return data
        val removed = setOf(id) + data.tags.filter { it.parentId == id }.map { it.id }
        return data.copy(tags = data.tags.filterNot { it.id in removed }, days = data.days.mapValues { (_, rows) -> rows.map { it.copy(tags = it.tags.filterNot(removed::contains)) } })
    }

    fun deleteSubtag(data: HourlyData, parentId: String, id: String): HourlyData {
        if (data.tags.none { it.id == id && it.parentId == parentId }) return data
        return data.copy(tags = data.tags.filterNot { it.id == id }, days = data.days.mapValues { (_, rows) -> rows.map { it.copy(tags = it.tags.filterNot { tag -> tag == id }) } })
    }

    fun compute(data: HourlyData, range: Int, filters: Set<String>, today: LocalDate = LocalDate.now()): HourlyTrends {
        val dates = (range.coerceIn(1, 30) - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val dayRows = dates.map { date ->
            val entries = entriesFor(data, date)
            val matching = entries.filter { entry -> entry.tags.isNotEmpty() && (filters.isEmpty() || entry.tags.any(filters::contains)) }
            val counts = matching.flatMap { it.tags }.groupingBy { it }.eachCount()
            HourlyTrendDay(date, matching.size, counts)
        }
        val totals = dayRows.flatMap { it.counts.entries }.groupingBy { it.key }.fold(0) { acc, entry -> acc + entry.value }
        return HourlyTrends(dayRows, totals, totals.maxByOrNull { it.value }?.key,
            dayRows.map { it.matchingHours }.average(), dayRows.map { it.counts["study"] ?: 0 }.average(), dayRows.map { it.counts["sleep"] ?: 0 }.average())
    }

    fun encode(data: HourlyData): String {
        val root = JSONObject()
        root.put("tags", JSONArray().also { array -> data.tags.forEach { tag ->
            array.put(JSONObject().put("id", tag.id).put("name", tag.name).put("color", tag.color).put("locked", tag.locked).put("parentId", tag.parentId ?: JSONObject.NULL))
        } })
        val dayJson = JSONObject()
        data.days.forEach { (date, rows) -> dayJson.put(date, JSONArray().also { array -> rows.forEach { entry -> array.put(JSONObject().put("note", entry.note).put("tags", JSONArray(entry.tags))) } }) }
        root.put("days", dayJson)
        return root.toString()
    }

    fun decode(json: String): HourlyData = runCatching {
        val root = JSONObject(json)
        val tagsArray = root.optJSONArray("tags") ?: JSONArray()
        val tags = (0 until tagsArray.length()).mapNotNull { i -> tagsArray.optJSONObject(i)?.let { o ->
            HourlyTag(o.getString("id"), o.getString("name"), o.optString("color", "#C9A862"), o.optBoolean("locked"), o.optString("parentId").takeUnless { it.isBlank() || it == "null" })
        } }
        val safeTags = if (tags.isEmpty()) defaults else tags
        val dayObj = root.optJSONObject("days") ?: JSONObject()
        val days = mutableMapOf<String, List<HourlyEntry>>()
        dayObj.keys().forEach { date ->
            val array = dayObj.optJSONArray(date) ?: return@forEach
            val rows = MutableList(24) { HourlyEntry() }
            for (i in 0 until minOf(24, array.length())) {
                val row = array.optJSONObject(i) ?: continue
                val selected = row.optJSONArray("tags") ?: JSONArray()
                rows[i] = HourlyEntry(row.optString("note"), (0 until selected.length()).map { selected.optString(it) }.filter { id -> safeTags.any { it.id == id } })
            }
            days[date] = rows
        }
        HourlyData(safeTags, days)
    }.getOrDefault(emptyData())

    private fun tagSort(tags: List<HourlyTag>, id: String) = tags.indexOfFirst { it.id == id }.let { if (it < 0) Int.MAX_VALUE else it }
}

internal val hourlyDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d yyyy")
