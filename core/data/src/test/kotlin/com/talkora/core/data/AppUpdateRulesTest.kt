package com.talkora.core.data

import com.talkora.core.contracts.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateRulesTest {
    @Test
    fun `a higher number is newer, compared part by part`() {
        assertTrue(AppUpdateRules.isNewer("0.16.0", "0.15.1"))
        assertTrue(AppUpdateRules.isNewer("v0.15.10", "0.15.9"))
        assertTrue(AppUpdateRules.isNewer("1.0", "0.99.99"))
        assertTrue(AppUpdateRules.isNewer("0.15.1.1", "0.15.1"))
    }

    @Test
    fun `the same, older or unreadable versions are not`() {
        assertFalse(AppUpdateRules.isNewer("0.15.1", "0.15.1"))
        assertFalse(AppUpdateRules.isNewer("0.15.0", "0.15.1"))
        assertFalse(AppUpdateRules.isNewer("0.15", "0.15.0"))
        assertFalse(AppUpdateRules.isNewer("latest", "0.15.1"))
        assertFalse(AppUpdateRules.isNewer("0.16.0", ""))
    }

    @Test
    fun `a debug or preview build compares by its number`() {
        assertTrue(AppUpdateRules.isNewer("0.16.0", "0.15.1-preview"))
        assertFalse(AppUpdateRules.isNewer("0.15.1", "0.15.1-preview"))
    }

    private val release = """
        {"tag_name":"v0.16.0","html_url":"https://github.com/nischalsir/relay-chat/releases/tag/v0.16.0",
         "draft":false,"prerelease":false,"body":"Faster photos.\r\nUpdate alerts.",
         "assets":[
           {"name":"Relay-0.16.0-arm32.apk","browser_download_url":"https://github.com/nischalsir/relay-chat/releases/download/v0.16.0/Relay-0.16.0-arm32.apk"},
           {"name":"Relay-0.16.0-arm64.apk","browser_download_url":"https://github.com/nischalsir/relay-chat/releases/download/v0.16.0/Relay-0.16.0-arm64.apk"}
         ]}
    """.trimIndent()

    @Test
    fun `a 64-bit phone gets the 64-bit download`() {
        val update = AppUpdateRules.parse(release, listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("0.16.0", update.version)
        assertEquals("Faster photos.\nUpdate alerts.", update.notes)
        assertTrue(update.downloadUrl.endsWith("Relay-0.16.0-arm64.apk"))
    }

    @Test
    fun `a 32-bit phone gets the 32-bit download`() {
        val update = AppUpdateRules.parse(release, listOf("armeabi-v7a"))!!
        assertTrue(update.downloadUrl.endsWith("Relay-0.16.0-arm32.apk"))
    }

    private val gradleNames = release
        .replace("Relay-0.16.0-arm32.apk", "app-armeabi-v7a-release.apk")
        .replace("Relay-0.16.0-arm64.apk", "app-arm64-v8a-release.apk")

    @Test
    fun `Gradle's own APK names download inside the app too`() {
        assertTrue(AppUpdateRules.parse(gradleNames, listOf("arm64-v8a", "armeabi-v7a"))!!.downloadUrl.endsWith("app-arm64-v8a-release.apk"))
        assertTrue(AppUpdateRules.parse(gradleNames, listOf("armeabi-v7a"))!!.downloadUrl.endsWith("app-armeabi-v7a-release.apk"))
    }

    @Test
    fun `without a matching download it opens the release page`() {
        val update = AppUpdateRules.parse(release, listOf("x86_64"))!!
        assertEquals("https://github.com/nischalsir/relay-chat/releases/tag/v0.16.0", update.downloadUrl)
    }

    @Test
    fun `drafts, test releases, links off GitHub and broken answers are ignored`() {
        assertNull(AppUpdateRules.parse(release.replace("\"draft\":false", "\"draft\":true"), listOf("arm64-v8a")))
        assertNull(AppUpdateRules.parse(release.replace("\"prerelease\":false", "\"prerelease\":true"), listOf("arm64-v8a")))
        assertNull(AppUpdateRules.parse("""{"tag_name":"v1.0.0","html_url":"https://evil.example/x"}""", listOf("arm64-v8a")))
        assertNull(AppUpdateRules.parse("not json", listOf("arm64-v8a")))
        assertNull(AppUpdateRules.parse("""{"message":"API rate limit exceeded"}""", listOf("arm64-v8a")))
        val offSite = AppUpdateRules.parse(release.replace("https://github.com/nischalsir/relay-chat/releases/download", "http://evil.example"), listOf("arm64-v8a"))!!
        assertEquals("https://github.com/nischalsir/relay-chat/releases/tag/v0.16.0", offSite.downloadUrl)
    }

    private val update = AppUpdate("0.16.0", "", "https://github.com/x")
    private val day = 24 * 60 * 60 * 1000L

    @Test
    fun `it shows until the person says later, then again after a day`() {
        assertEquals(update, AppUpdateRules.shown(update, "0.15.1", laterVersion = null, laterUntil = 0, now = 1000))
        assertNull(AppUpdateRules.shown(update, "0.15.1", laterVersion = "0.16.0", laterUntil = 1000 + day, now = 1000))
        assertEquals(update, AppUpdateRules.shown(update, "0.15.1", laterVersion = "0.16.0", laterUntil = 1000 + day, now = 1000 + day))
    }

    @Test
    fun `a newer version shows at once even after later`() {
        val next = update.copy(version = "0.17.0")
        assertEquals(next, AppUpdateRules.shown(next, "0.15.1", laterVersion = "0.16.0", laterUntil = 1000 + day, now = 1000))
    }

    @Test
    fun `nothing shows once the phone has that version`() {
        assertNull(AppUpdateRules.shown(update, "0.16.0", null, 0, 1000))
        assertNull(AppUpdateRules.shown(null, "0.15.1", null, 0, 1000))
    }
}
