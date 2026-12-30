package dev.watchart.tv

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class GitHubAccessTest {
    @Test fun isolatePartialSnapshotsAndIgnoreDrafts() {
        fun release(cycle: Int, preview: Boolean, draft: Boolean = false) = JSONObject()
            .put("tag_name", "ratings-20261230-$cycle").put("prerelease", preview).put("draft", draft)
        val list = JSONArray().put(release(9, true)).put(release(11, true, true)).put(release(10, true))
        assertNull(newestRelease(list, false))
        list.put(release(1, false))
        assertEquals("ratings-20261230-1", newestRelease(list, false)?.getString("tag_name"))
        assertEquals("ratings-20261230-10", newestRelease(list, true)?.getString("tag_name"))
    }

    @Test fun pendingAndRateLimitRespectPollingDelay() {
        assertEquals(5L, pollInterval("authorization_pending", 5))
        assertEquals(10L, pollInterval("slow_down", 5))
        for (error in listOf("access_denied", "expired_token", "unknown")) {
            assertThrows(GitHubFailure::class.java) { pollInterval(error, 5) }
        }
    }

    @Test fun validateReleaseAndRejectChangedBytes() {
        val tag = "ratings-20270105-1"
        val manifest = JSONObject().put("version", tag).put("schema", 1).put("bytes", 3)
            .put("sha256", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        val data = "abc".toByteArray()
        verifiedArchive(manifest, tag, data)
        assertThrows(IllegalArgumentException::class.java) { verifiedArchive(manifest, tag, "bad".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { verifiedArchive(manifest, "../untrusted", data) }
        assertThrows(IllegalArgumentException::class.java) { verifiedArchive(manifest.put("schema", 2), tag, data) }
    }
}
