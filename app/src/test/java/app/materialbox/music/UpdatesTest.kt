package app.materialbox.music

import app.materialbox.music.update.Updates
import app.materialbox.music.update.Updates.Asset
import app.materialbox.music.update.Updates.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesTest {
    private val files = listOf(Asset("SHA256SUMS.txt", 90, "https://x/sums"), Asset("MaterialBox-Music-0.2.0.apk", 5, "https://x/apk"))

    @Test fun offersTheNewestFinishedRelease() {
        val found = Updates.pick(listOf(Release("v0.3.0", draft = true, assets = files), Release("v0.1.9", assets = files), Release("v0.2.0", "- New\n\n**Full Changelog**: x", assets = files), Release("v0.4.0", prerelease = true, assets = files)), 100)!!
        assertEquals("0.2.0", found.version); assertEquals("- New", found.notes); assertEquals("https://x/apk", found.apkUrl)
    }

    @Test fun nothingWithoutAChecksumOrWhenUpToDate() {
        assertNull(Updates.pick(listOf(Release("v0.2.0", assets = files.drop(1))), 100))
        assertNull(Updates.pick(listOf(Release("v0.2.0", assets = files)), 200))
        assertNull(Updates.pick(listOf(Release("nightly", assets = files)), 1))
    }

    @Test fun readsChecksums() {
        assertEquals("abc", Updates.checksum("def  other.apk\nabc *MaterialBox-Music-0.2.0.apk\n", "MaterialBox-Music-0.2.0.apk"))
        assertNull(Updates.checksum("def  other.apk", "MaterialBox-Music-0.2.0.apk"))
        assertEquals(10203, Updates.versionCode("v1.2.3"))
    }
}
