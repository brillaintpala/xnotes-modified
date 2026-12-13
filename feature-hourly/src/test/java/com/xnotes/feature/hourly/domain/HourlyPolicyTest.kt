package com.xnotes.feature.hourly.domain

import com.xnotes.feature.hourly.data.HourlyTagPolicy
import com.xnotes.feature.hourly.data.TagEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import com.xnotes.feature.hourly.data.HourlyEntryRecord

class HourlyPolicyTest {
    private val tags = listOf(
        TagEntity("eat", "Eat", "#f59e0b", true),
        TagEntity("study", "Study", "#34d399", true),
        TagEntity("study_physics", "Physics", "#059669", parentId = "study"),
        TagEntity("study_chemistry", "Chemistry", "#6ee7b7", parentId = "study"),
        TagEntity("sleep", "Sleep", "#6366f1", true),
    )

    @Test fun selectingSubtagAddsParent() {
        assertEquals(setOf("study", "study_physics"), HourlyTagPolicy.toggle(tags, emptySet(), "study_physics"))
    }

    @Test fun deselectingParentClearsAllItsSubtags() {
        assertEquals(emptySet<String>(), HourlyTagPolicy.toggle(tags, setOf("study", "study_physics", "study_chemistry"), "study"))
    }

    @Test fun deselectingSubtagLeavesParentSelected() {
        assertEquals(setOf("study"), HourlyTagPolicy.toggle(tags, setOf("study", "study_physics"), "study_physics"))
    }

    @Test fun matchingRuleCountsAnHourOnceWhenAnyTagMatchesAndEmptyFiltersIncludeTaggedHoursOnly() {
        val today = LocalDate.of(2026, 12, 13)
        val date = today.toString()
        val entries = listOf(
            HourlyEntryRecord(date, 8, "physics", "study"),
            HourlyEntryRecord(date, 8, "physics", "study_physics"),
            HourlyEntryRecord(date, 9, "eat", "eat"),
            HourlyEntryRecord(date, 10, "note only", null),
        )
        val all = TrendsCalculator.compute(entries, tags, 7, emptySet(), today)
        assertEquals(2, all.perDayCounts.last().matchingHours)
        assertEquals(1, all.perDayCounts.last().counts["study"])
        val filtered = TrendsCalculator.compute(entries, tags, 7, setOf("study_physics"), today)
        assertEquals(1, filtered.perDayCounts.last().matchingHours)
        assertTrue(filtered.perDayCounts.last().counts.containsKey("study"))
    }
}
