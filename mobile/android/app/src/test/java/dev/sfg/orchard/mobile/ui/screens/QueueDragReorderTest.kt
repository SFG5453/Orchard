/*
 * Copyright (C) 2026 SFG545
 *
 * This file is part of Orchard.
 *
 * Orchard is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * Orchard is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

package dev.sfg.orchard.mobile.ui.screens

import dev.sfg.orchard.mobile.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueDragReorderTest {
    private val slots = listOf(
        VisibleQueueSlot(0, 0f, 100f),
        VisibleQueueSlot(1, 100f, 100f),
        VisibleQueueSlot(2, 200f, 100f),
        VisibleQueueSlot(3, 300f, 100f),
    )

    @Test
    fun upcomingItemKeysKeepsDuplicatesDistinctAndStable() {
        val a = Track("a", "A", "Artist")
        val b = Track("b", "B", "Artist")
        val keys = upcomingItemKeys(listOf(a, b, a))

        assertEquals(listOf("upcoming:a:0", "upcoming:b:0", "upcoming:a:1"), keys)
        assertEquals(3, keys.toSet().size)
    }

    @Test
    fun computeTargetOffsetMovesDownAcrossSlotMidpoints() {
        assertEquals(0, computeTargetOffset(0, 80f, slots, 4, 0))
        assertEquals(1, computeTargetOffset(0, 150f, slots, 4, 0))
        assertEquals(2, computeTargetOffset(0, 260f, slots, 4, 1))
        assertEquals(3, computeTargetOffset(0, 380f, slots, 4, 2))
    }

    @Test
    fun computeTargetOffsetMovesUpAcrossSlotMidpoints() {
        assertEquals(2, computeTargetOffset(2, 220f, slots, 4, 2))
        assertEquals(1, computeTargetOffset(2, 150f, slots, 4, 2))
        assertEquals(0, computeTargetOffset(2, 40f, slots, 4, 1))
    }

    @Test
    fun computeTargetOffsetWorksWhenDraggedRowScrolledOffscreen() {
        val scrolledDown = listOf(
            VisibleQueueSlot(10, 0f, 100f),
            VisibleQueueSlot(11, 100f, 100f),
            VisibleQueueSlot(12, 200f, 100f),
            VisibleQueueSlot(13, 300f, 100f),
        )
        assertEquals(10, computeTargetOffset(0, 40f, scrolledDown, 20, 9))
        assertEquals(11, computeTargetOffset(0, 160f, scrolledDown, 20, 10))
        assertEquals(13, computeTargetOffset(0, 360f, scrolledDown, 20, 12))

        val scrolledUp = listOf(
            VisibleQueueSlot(2, 0f, 100f),
            VisibleQueueSlot(3, 100f, 100f),
            VisibleQueueSlot(4, 200f, 100f),
            VisibleQueueSlot(5, 300f, 100f),
        )
        assertEquals(3, computeTargetOffset(20, 140f, scrolledUp, 25, 5))
        assertEquals(5, computeTargetOffset(20, 260f, scrolledUp, 25, 5))
    }

    @Test
    fun computeTargetOffsetClampsToUpcomingBounds() {
        assertEquals(0, computeTargetOffset(0, -50f, slots, 4, 0))
        assertEquals(3, computeTargetOffset(0, 900f, slots, 4, 0))
        assertEquals(0, computeTargetOffset(0, 150f, emptyList(), 1, 2))
    }

    @Test
    fun rowDisplacementShiftsOnlyRowsBetweenFromAndTarget() {
        assertEquals(0f, rowDisplacementPx(0, 0, 2, 100f), 0.001f)
        assertEquals(-100f, rowDisplacementPx(1, 0, 2, 100f), 0.001f)
        assertEquals(-100f, rowDisplacementPx(2, 0, 2, 100f), 0.001f)
        assertEquals(0f, rowDisplacementPx(3, 0, 2, 100f), 0.001f)

        assertEquals(100f, rowDisplacementPx(0, 2, 0, 100f), 0.001f)
        assertEquals(100f, rowDisplacementPx(1, 2, 0, 100f), 0.001f)
        assertEquals(0f, rowDisplacementPx(2, 2, 0, 100f), 0.001f)
        assertEquals(0f, rowDisplacementPx(3, 2, 0, 100f), 0.001f)
    }

    @Test
    fun autoScrollDeltaScalesNearEdgesAndStopsInMiddle() {
        assertEquals(0f, autoScrollDeltaPx(300f, 600f, 64f, 18f), 0.001f)
        assertTrue(autoScrollDeltaPx(32f, 600f, 64f, 18f) < 0f)
        assertEquals(-9f, autoScrollDeltaPx(32f, 600f, 64f, 18f), 0.001f)
        assertEquals(-18f, autoScrollDeltaPx(0f, 600f, 64f, 18f), 0.001f)
        assertEquals(9f, autoScrollDeltaPx(568f, 600f, 64f, 18f), 0.001f)
        assertEquals(18f, autoScrollDeltaPx(600f, 600f, 64f, 18f), 0.001f)
    }
}
