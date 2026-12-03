package io.github.ibudaoa.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapKeyReplacementTest {
    private val saved = "a".repeat(32)
    private val replacement = "b".repeat(32)

    @Test fun `unchanged empty and invalid inputs do not replace the saved key`() {
        assertNull(MapKeys.replacement(saved, saved))
        assertNull(MapKeys.replacement("  $saved ", saved))
        assertNull(MapKeys.replacement("", saved))
        assertNull(MapKeys.replacement("not a key", saved))
    }

    @Test fun `a different valid key is normalized for either first save or replacement`() {
        assertEquals(replacement, MapKeys.replacement("  $replacement ", null))
        assertEquals(replacement, MapKeys.replacement("  $replacement ", saved))
    }
}
