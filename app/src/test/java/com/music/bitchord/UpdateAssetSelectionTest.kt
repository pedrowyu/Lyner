package com.music.bitchord

import com.music.bitchord.data.AppUpdateChecker
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateAssetSelectionTest {

    private val release = Json.parseToJsonElement(
        """
        {"assets":[
          {"name":"BitChord-v1.9.1.apk","browser_download_url":"https://x/universal","state":"uploaded","digest":"sha256:${"a".repeat(64)}","size":100},
          {"name":"BitChord-v1.9.1_arm64-v8a.apk","browser_download_url":"https://x/arm64","state":"uploaded","digest":"sha256:${"b".repeat(64)}","size":70},
          {"name":"BitChord-v1.9.1_armeabi-v7a.apk","browser_download_url":"https://x/arm","state":"uploaded","digest":"sha256:${"c".repeat(64)}","size":60},
          {"name":"BitChordTV-v1.9.1.apk","browser_download_url":"https://x/tv","state":"uploaded","digest":"sha256:${"d".repeat(64)}","size":90}
        ]}
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `the device ABI split wins over the universal APK`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a", "armeabi-v7a"), "BitChord-")
        assertEquals("BitChord-v1.9.1_arm64-v8a.apk", asset?.name)
        assertEquals("https://x/arm64", asset?.url)
        assertEquals("b".repeat(64), asset?.sha256)
        assertEquals(70L, asset?.size)
    }

    @Test
    fun `the universal APK is the fallback when no ABI matches`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("x86_64"), "BitChord-")
        assertEquals("BitChord-v1.9.1.apk", asset?.name)
    }

    @Test
    fun `the TV APK is never selected by the phone prefix`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a"), "BitChord-")
        assertEquals("BitChord-v1.9.1_arm64-v8a.apk", asset?.name)
        assertNull(AppUpdateChecker.selectUpdateApk(release, emptyList(), "NoSuchPrefix-"))
    }

    @Test
    fun `a different or unreadable package is refused, never thrown`() {
        assertEquals(true, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.music.bitchord"))
        // A dev build offered the release APK.
        assertEquals(false, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.dev.bitchord"))
        assertEquals(false, AppUpdateChecker.isExpectedPackage(null, "com.music.bitchord"))
    }

    @Test
    fun `pre-releases order by their number and stay below the release`() {
        assertEquals(true, AppUpdateChecker.isNewer("1.0-beta3", "1.0-beta2"))
        assertEquals(false, AppUpdateChecker.isNewer("1.0-beta2", "1.0-beta2"))
        assertEquals(false, AppUpdateChecker.isNewer("1.0-beta1", "1.0-beta2"))
        assertEquals(true, AppUpdateChecker.isNewer("1.0", "1.0-beta2"))
        assertEquals(false, AppUpdateChecker.isNewer("1.0-beta9", "1.0"))
        assertEquals(true, AppUpdateChecker.isNewer("1.0-rc1", "1.0-beta2"))
        assertEquals(true, AppUpdateChecker.isNewer("1.1", "1.0"))
    }

    @Test
    fun `a Global prefix never selects a DEV asset and the reverse`() {
        val mixed = Json.parseToJsonElement(
            """
            {"assets":[
              {"name":"Lyner-v1.0.apk","browser_download_url":"https://x/global","state":"uploaded"},
              {"name":"LynerDev-v1.0-beta3.apk","browser_download_url":"https://x/dev","state":"uploaded"}
            ]}
            """.trimIndent(),
        ).jsonObject
        assertEquals("https://x/global", AppUpdateChecker.selectUpdateApk(mixed, listOf("arm64-v8a"), "Lyner-")?.url)
        assertEquals("https://x/dev", AppUpdateChecker.selectUpdateApk(mixed, listOf("arm64-v8a"), "LynerDev-")?.url)
    }
}
