package com.hidbridge.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Version-comparison logic behind the in-app auto-updater: a GitHub tag
 * must be strictly newer than the running version to prompt an update.
 */
class AppUpdaterTest {

    @Test
    fun patchBumpIsNewer() {
        assertTrue(AppUpdater.isNewer("1.0.1", "1.0.0"))
        assertTrue(AppUpdater.isNewer("v1.0.1", "1.0.0"))
    }

    @Test
    fun minorAndMajorBumpsAreNewer() {
        assertTrue(AppUpdater.isNewer("1.1.0", "1.0.9"))
        assertTrue(AppUpdater.isNewer("2.0.0", "1.9.9"))
    }

    @Test
    fun sameVersionIsNotNewer() {
        assertFalse(AppUpdater.isNewer("1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewer("v1.0.0", "1.0.0"))
    }

    @Test
    fun olderVersionIsNotNewer() {
        assertFalse(AppUpdater.isNewer("1.0.0", "1.0.1"))
        // Numeric (not lexicographic) comparison: 1.10.0 > 1.9.9.
        assertFalse(AppUpdater.isNewer("1.9.9", "1.10.0"))
        assertTrue(AppUpdater.isNewer("1.10.0", "1.9.9"))
    }

    @Test
    fun missingPartsAreTreatedAsZero() {
        assertTrue(AppUpdater.isNewer("1.1", "1.0.0"))
        assertFalse(AppUpdater.isNewer("1.0", "1.0.0"))
        assertTrue(AppUpdater.isNewer("1.0.0.1", "1.0.0"))
    }

    @Test
    fun garbageSegmentsFallBackToZero() {
        // "1.0.0-beta" splits on '-' → [1,0,0,0] — not newer than 1.0.0.
        assertFalse(AppUpdater.isNewer("1.0.0-beta", "1.0.0"))
        assertTrue(AppUpdater.isNewer("1.0.1-beta", "1.0.0"))
    }
}
