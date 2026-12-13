package com.hidbridge.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

    // ------------------------------------------------------------------
    // isValidApk — guards the installer against truncated/corrupt downloads
    // ------------------------------------------------------------------

    private fun validZip(): File {
        val f = File.createTempFile("apkcheck", ".apk")
        f.deleteOnExit()
        // Random (incompressible) payload: a zero-filled entry deflates to
        // almost nothing and the zip would fall under isValidApk's size floor.
        val rnd = java.util.Random(42)
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("AndroidManifest.xml"))
            z.write(byteArrayOf(1, 2, 3, 4))
            z.closeEntry()
            z.putNextEntry(ZipEntry("classes.dex"))
            z.write(ByteArray(4096) { rnd.nextInt(256).toByte() })
            z.closeEntry()
        }
        return f
    }

    @Test
    fun validZipPassesApkCheck() {
        val f = validZip()
        try {
            assertTrue(AppUpdater.isValidApk(f))
        } finally {
            f.delete()
        }
    }

    @Test
    fun truncatedZipFailsApkCheck() {
        val f = validZip()
        try {
            // Cut off the end-of-central-directory record (File has no
            // setLength — rewrite a shortened copy instead).
            val data = f.readBytes()
            f.writeBytes(data.copyOf(data.size - 40))
            assertFalse(AppUpdater.isValidApk(f))
        } finally {
            f.delete()
        }
    }

    @Test
    fun garbageFileFailsApkCheck() {
        val f = File.createTempFile("garbage", ".apk")
        f.deleteOnExit()
        f.writeBytes(ByteArray(4096) { 'A'.code.toByte() })
        try {
            assertFalse(AppUpdater.isValidApk(f))
        } finally {
            f.delete()
        }
    }

    @Test
    fun emptyOrMissingFileFailsApkCheck() {
        val missing = File("/nonexistent/path/update.apk")
        assertFalse(AppUpdater.isValidApk(missing))
        val empty = File.createTempFile("empty", ".apk")
        empty.deleteOnExit()
        try {
            assertFalse(AppUpdater.isValidApk(empty))
        } finally {
            empty.delete()
        }
    }
}
