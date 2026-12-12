// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundSourcesTest {
    private val changes = mutableListOf<Boolean>()
    private val sources = SoundSources { changes.add(it) }

    @Test
    fun `guidance going quiet keeps the focus while music plays`() {
        sources.start("music", 0)
        sources.start("guidance", 1)
        assertTrue(sources.stop("guidance", 1))
        assertEquals(listOf(true), changes)
        sources.stop("music", 0)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun `old source of a channel ending does not close the new one`() {
        sources.start("capture", 0)
        sources.start("androidAuto", 0)
        assertFalse(sources.stop("capture", 0))
        assertEquals(listOf(true), changes)
    }

    @Test
    fun `stopping a source that never played changes nothing`() {
        assertTrue(sources.stop("capture", 0))
        assertEquals(emptyList<Boolean>(), changes)
    }
}
