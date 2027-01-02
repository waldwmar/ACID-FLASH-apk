package cz.acidflash.app

import cz.acidflash.app.core.Updates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesTest {

    private val assets = listOf(
        Triple("ACID-FLASH-0.6.0-armeabi-v7a.apk", "url-arm32", 10L),
        Triple("ACID-FLASH-0.6.0-x86_64.apk", "url-x86", 11L),
        Triple("ACID-FLASH-0.6.0-arm64-v8a.apk", "url-arm64", 12L),
        Triple("ACID-FLASH-0.6.0-universal.apk", "url-universal", 13L),
    )

    @Test
    fun picksVariantForPhoneAbi() {
        val chosen = Updates.pickApkAsset(assets, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("ACID-FLASH-0.6.0-arm64-v8a.apk", chosen?.first)
    }

    @Test
    fun picksArm32ForOldPhone() {
        val chosen = Updates.pickApkAsset(assets, listOf("armeabi-v7a"))
        assertEquals("ACID-FLASH-0.6.0-armeabi-v7a.apk", chosen?.first)
    }

    @Test
    fun fallsBackToUniversal() {
        val chosen = Updates.pickApkAsset(assets, listOf("riscv64"))
        assertEquals("ACID-FLASH-0.6.0-universal.apk", chosen?.first)
    }

    @Test
    fun picksExactAndroidRange() {
        val all = listOf(
            Triple("ACID-FLASH-0.6.0-android6-7-legacy-armeabi-v7a.apk", "legacy", 1L),
            Triple("ACID-FLASH-0.6.0-android8-15-standard-arm64-v8a.apk", "standard", 1L),
            Triple("ACID-FLASH-0.6.0-android16-17-modern-arm64-v8a.apk", "modern", 1L),
        )
        assertEquals("legacy", Updates.pickApkAsset(all, listOf("armeabi-v7a"), 23)?.second)
        assertEquals("standard", Updates.pickApkAsset(all, listOf("arm64-v8a"), 35)?.second)
        assertEquals("modern", Updates.pickApkAsset(all, listOf("arm64-v8a"), 37)?.second)
    }

    @Test
    fun oldSingleApkStillWorks() {
        val old = listOf(Triple("ACID-FLASH-0.5.1.apk", "url", 1L))
        assertEquals("ACID-FLASH-0.5.1.apk", Updates.pickApkAsset(old, listOf("arm64-v8a"))?.first)
        assertNull(Updates.pickApkAsset(emptyList(), listOf("arm64-v8a")))
    }
}
