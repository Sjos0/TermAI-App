package com.example

import com.example.data.AppUpdateManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AppUpdateManagerTest {

    @Test
    fun isNewerVersion_handlesSemverAndPrefix() {
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.6", "1.0.5"))
        assertTrue(AppUpdateManager.isNewerVersion("1.1.0", "1.0.9"))
        assertTrue(AppUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.5", "1.0.5"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.4", "1.0.5"))
        assertTrue(AppUpdateManager.isNewerVersion("1.0.5", "1.0.5-rc.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.5-rc.1", "1.0.5"))
    }

    @Test
    fun parseLatestRelease_selectsExpectedStableAsset() {
        val json = """
            {
              "tag_name": "v1.0.6",
              "draft": false,
              "prerelease": false,
              "body": "Melhorias de estabilidade",
              "assets": [
                {
                  "name": "termai-remoto.apk",
                  "size": 3631242,
                  "browser_download_url": "https://github.com/Sjos0/termai-remoto/releases/download/v1.0.6/termai-remoto.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseLatestRelease(json)
        assertNotNull(release)
        assertEquals("1.0.6", release!!.versionName)
        assertEquals("termai-remoto.apk", release.assetName)
        assertEquals(3631242L, release.sizeBytes)
    }

    @Test
    fun parseLatestRelease_skipsDraftPrereleaseAndHttpAssets() {
        val draftJson = """{"tag_name":"v1.0.6","draft":true,"prerelease":false,"assets":[]}"""
        assertNull(AppUpdateManager.parseLatestRelease(draftJson))

        val preJson = """{"tag_name":"v1.0.6-rc.1","draft":false,"prerelease":true,"assets":[]}"""
        assertNull(AppUpdateManager.parseLatestRelease(preJson))

        val httpJson = """
            {
              "tag_name": "v1.0.6",
              "draft": false,
              "prerelease": false,
              "assets": [
                {"name": "termai-remoto.apk", "size": 100, "browser_download_url": "http://example.com/a.apk"}
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseLatestRelease(httpJson))
    }

    @Test
    fun isValidDownloadedApk_checksExistenceAndSize() {
        val tmp = File.createTempFile("termai-update-test-", ".apk")
        try {
            assertFalse(AppUpdateManager.isValidDownloadedApk(tmp, expectedSize = 0L))
            tmp.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertTrue(AppUpdateManager.isValidDownloadedApk(tmp, expectedSize = 4L))
            assertFalse(AppUpdateManager.isValidDownloadedApk(tmp, expectedSize = 5L))
        } finally {
            tmp.delete()
        }
    }
}
