package com.zenith.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HourlyCalendarRepositoryTest {
    private val today = LocalDate.of(2026, 12, 13)

    @Test fun selectingSubtagAddsParentAndUnselectingParentClearsSubtags() {
        var data = HourlyCalendarRepository.emptyData()
        data = HourlyCalendarRepository.toggle(data, today, 9, "study_physics")
        assertTrue(data.days.getValue(today.toString())[9].tags.containsAll(listOf("study", "study_physics")))
        data = HourlyCalendarRepository.toggle(data, today, 9, "study")
        assertFalse(data.days.getValue(today.toString())[9].tags.contains("study"))
        assertFalse(data.days.getValue(today.toString())[9].tags.contains("study_physics"))
    }

    @Test fun removingSubtagLeavesParentSelectedAndLockedTagsCannotBeDeleted() {
        var data = HourlyCalendarRepository.emptyData()
        data = HourlyCalendarRepository.toggle(data, today, 10, "study_physics")
        data = HourlyCalendarRepository.toggle(data, today, 10, "study_physics")
        assertEquals(listOf("study"), data.days.getValue(today.toString())[10].tags)
        assertEquals(HourlyCalendarRepository.defaults, HourlyCalendarRepository.deleteTag(data, "study").tags)
    }

    @Test fun trendsFiltersMatchAnyTagAndEmptyFilterMatchesAllTaggedHours() {
        var data = HourlyCalendarRepository.emptyData()
        data = HourlyCalendarRepository.toggle(data, today, 8, "study_physics")
        data = HourlyCalendarRepository.toggle(data, today, 9, "eat")
        data = HourlyCalendarRepository.saveNote(data, today, 10, "untagged note")
        val unfiltered = HourlyCalendarRepository.compute(data, 7, emptySet(), today)
        assertEquals(2, unfiltered.days.last().matchingHours)
        val physics = HourlyCalendarRepository.compute(data, 7, setOf("study_physics"), today)
        assertEquals(1, physics.days.last().matchingHours)
        assertEquals(1, physics.days.last().counts["study"])
        assertEquals(1, physics.days.last().counts["study_physics"])
    }

    @Test fun customSubtagIdsAndUnusedPaletteColorAreStable() {
        val (withTag, customId) = HourlyCalendarRepository.addTag(HourlyCalendarRepository.emptyData(), "Reading", "#EC4899")
        assertEquals("reading", customId)
        val (withSub, subId) = HourlyCalendarRepository.addSubtag(withTag, "reading", "Book Club")
        assertEquals("reading_book_club", subId)
        assertEquals(HourlyCalendarRepository.palette.first { it != "#EC4899" }, withSub.tags.last().color)
    }
}
