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
    fun oldSingleApkStillWorks() {
        val old = listOf(Triple("ACID-FLASH-0.5.1.apk", "url", 1L))
        assertEquals("ACID-FLASH-0.5.1.apk", Updates.pickApkAsset(old, listOf("arm64-v8a"))?.first)
        assertNull(Updates.pickApkAsset(emptyList(), listOf("arm64-v8a")))
    }
}
