package com.example

import com.example.data.local.BookmarkDao
import com.example.data.local.BookmarkEntity
import com.example.data.remote.AnubisChallengeSolver
import com.example.data.remote.IlayImageCache
import com.example.data.remote.IlayMediaCache
import com.example.data.remote.MirrorHealthStatus
import com.example.data.remote.NitterChallengeClassifier
import com.example.data.remote.NitterChallengeDetection
import com.example.data.remote.NitterCookieStore
import com.example.data.remote.NitterHtmlParser
import com.example.data.remote.NitterInstanceDirectoryParser
import com.example.data.remote.NitterMirrorCoordinator
import com.example.data.repository.BookmarkRepository
import com.example.domain.model.Tweet
import com.example.domain.model.XUser
import com.example.ui.viewmodel.computeBookmarkFolders
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private class InMemoryFakeBookmarkDao : BookmarkDao {
    private val store = MutableStateFlow<Map<String, BookmarkEntity>>(emptyMap())

    private fun sortedRows(items: Collection<BookmarkEntity>): List<BookmarkEntity> =
        items.sortedWith(
            compareByDescending<BookmarkEntity> { it.savedAtEpochMs }
                .thenByDescending { it.tweetId }
        )

    override fun observeAll(): Flow<List<BookmarkEntity>> =
        store.map { sortedRows(it.values) }

    override fun searchBookmarks(query: String): Flow<List<BookmarkEntity>> =
        store.map { map ->
            val q = query.lowercase()
            sortedRows(
                map.values.filter {
                    it.textSearchable.lowercase().contains(q) ||
                        it.authorHandle.lowercase().contains(q) ||
                        it.authorName.lowercase().contains(q) ||
                        it.folderTag.lowercase().contains(q)
                }
            )
        }

    override suspend fun getBookmarkedIdsOnce(): List<String> = store.value.keys.toList()

    override suspend fun getAllOnce(): List<BookmarkEntity> = sortedRows(store.value.values)

    override suspend fun getRecentSearchableTexts(): List<String> =
        getAllOnce().take(60).map { it.textSearchable }

    override suspend fun findById(tweetId: String): BookmarkEntity? = store.value[tweetId]

    override suspend fun getOldestSavedAtEpochMs(): Long? =
        store.value.values.minOfOrNull { it.savedAtEpochMs }

    override suspend fun getNewestSavedAtEpochMs(): Long? =
        store.value.values.maxOfOrNull { it.savedAtEpochMs }

    override suspend fun getSyncedCount(): Int =
        store.value.values.count { it.isSyncedWithX }

    override suspend fun isBookmarked(tweetId: String): Boolean = tweetId in store.value

    override suspend fun upsert(bookmark: BookmarkEntity) {
        store.value = store.value + (bookmark.tweetId to bookmark)
    }

    override suspend fun upsertAll(bookmarks: List<BookmarkEntity>) {
        val next = store.value.toMutableMap()
        bookmarks.forEach { next[it.tweetId] = it }
        store.value = next
    }

    override suspend fun clearSyncedBookmarks() {
        store.value = store.value.filterValues { !it.isSyncedWithX }
    }

    override suspend fun replaceSyncedBookmarks(bookmarks: List<BookmarkEntity>) {
        clearSyncedBookmarks()
        upsertAll(bookmarks)
    }

    override suspend fun deleteById(tweetId: String) {
        store.value = store.value - tweetId
    }
}

class CoreRegressionUnitTest {

    private fun sampleTweet(id: String, text: String) = Tweet(
        id = id,
        author = XUser(id = "u_$id", handle = "user$id", displayName = "User $id"),
        text = text,
        createdAtEpochMs = 1_700_000_000_000L,
    )

    @Test
    fun `BookmarkRepository keeps 40 plus older bookmarks on Page 1 resync and maintains newest-first order`() = runBlocking {
        val dao = InMemoryFakeBookmarkDao()
        val moshi = Moshi.Builder().build()
        val repo = BookmarkRepository(dao, moshi.adapter(Tweet::class.java))

        val page1 = (1..40).map { idx -> sampleTweet("t_%03d".format(idx), "Page 1 post $idx") }
        val page2 = (41..60).map { idx -> sampleTweet("t_%03d".format(idx), "Page 2 post $idx") }

        repo.saveAllBookmarks(page1, folderTag = "Synced from X", isSyncedWithX = true, appendOlderPage = false)
        repo.saveAllBookmarks(page2, folderTag = "Synced from X", isSyncedWithX = true, appendOlderPage = true)

        assertEquals(60, dao.getSyncedCount())

        // Put one Page-1 item into a custom folder, then simulate pressing "Sync X" again with 1 brand-new item + Page 1
        repo.updateFolderTag("t_002", "Reading List")
        val refreshedPage1 = listOf(sampleTweet("t_000_new", "Newest bookmark")) + page1.take(39)
        repo.saveAllBookmarks(refreshedPage1, folderTag = "Synced from X", isSyncedWithX = true, appendOlderPage = false)

        val stored = repo.observeBookmarks().first()
        // All 60 original bookmarks + 1 newly added bookmark must still be present (total 61)
        assertEquals(61, stored.size)
        assertEquals("t_000_new", stored.first().second.id)
        // Older page 2 items (beyond 40) must remain below Page 1 in exact order
        val ids = stored.map { it.second.id }
        assertTrue(ids.containsAll((41..60).map { "t_%03d".format(it) }))
        assertTrue(ids.indexOf("t_039") < ids.indexOf("t_041"))
        assertTrue(ids.indexOf("t_041") < ids.indexOf("t_060"))
        // Strict monotonic descending timestamps across all 61 rows
        for (i in 0 until stored.lastIndex) {
            assertTrue(stored[i].first.savedAtEpochMs > stored[i + 1].first.savedAtEpochMs)
        }
        // Custom folder preserved
        assertEquals("Reading List", stored.first { it.second.id == "t_002" }.first.folderTag)

        // Manual saveBookmark should rank #1 above everything else
        repo.saveBookmark(sampleTweet("local_newest", "Local save"), folderTag = "Saved", isSyncedWithX = false)
        val afterLocal = repo.observeBookmarks().first()
        assertEquals("local_newest", afterLocal.first().second.id)
        val folderCounts = computeBookmarkFolders(afterLocal)
        assertEquals(listOf("Synced from X" to 60, "Saved" to 1, "Reading List" to 1), folderCounts)
    }

    @Test
    fun `IlayMediaCache sets 250 MB disk quota and normalizes stream urls`() {
        assertEquals(250L * 1024L * 1024L, IlayMediaCache.MEDIA_DISK_CACHE_MAX_BYTES)
        assertEquals(
            "https://video.twimg.com/ext_tw_video/123/pu/vid/720x1280/clip.mp4?tag=12",
            IlayMediaCache.normalizeMediaStreamUrl(" http://video.twimg.com/ext_tw_video/123/pu/vid/720x1280/clip.mp4?tag=12 "),
        )
        assertEquals(
            "https://video.twimg.com/ext_tw_video/456/pu/pl/master.m3u8",
            IlayMediaCache.normalizeMediaStreamUrl("https://video.twimg.com/ext_tw_video/456/pu/pl/master.m3u8"),
        )
        assertEquals("", IlayMediaCache.normalizeMediaStreamUrl("   "))
    }

    @Test
    fun `IlayImageCache enforces 100 MB disk cache limit and canonicalizes urls`() {
        assertEquals(100L * 1024L * 1024L, IlayImageCache.DISK_CACHE_MAX_BYTES)
        assertEquals(64L * 1024L * 1024L, IlayImageCache.DISK_CACHE_MIN_BYTES)
        assertEquals(
            "https://pbs.twimg.com/media/abc.jpg?format=jpg&name=small",
            IlayImageCache.canonicalKey("http://pbs.twimg.com/media/abc.jpg?utm_source=test&name=small&format=jpg&s=20"),
        )
    }

    @Test
    fun `NitterHtmlParser detects Cloudflare and Anubis challenges`() {
        assertTrue(NitterHtmlParser.isChallengeOrErrorHtml("<html><title>Just a moment...</title><body>Checking your browser</body></html>"))
        assertTrue(NitterHtmlParser.isChallengeOrErrorHtml("<html><body>Making sure you're not a bot · Anubis</body></html>"))
        assertFalse(NitterHtmlParser.isChallengeOrErrorHtml("<html><body><div class=\"timeline-item\"><div class=\"tweet-content\">Hello</div></div></body></html>"))
    }

    @Test
    fun `AnubisChallengeSolver parses JSON payload solves PoW and builds pass-challenge url`() = runBlocking {
        val html = """
            <html>
            <head>
              <script id="anubis_base_prefix" type="application/json">"/_anubis"</script>
              <script id="anubis_challenge" type="application/json">
                {"rules":{"algorithm":"fast","difficulty":2},"challenge":{"id":"chal-42","randomData":"ilay-test-salt"}}
              </script>
            </head>
            <body>Making sure you're not a bot!</body>
            </html>
        """.trimIndent()

        val parsed = AnubisChallengeSolver.parseChallengeHtml(html)
        assertNotNull(parsed)
        assertEquals("chal-42", parsed!!.id)
        assertEquals("ilay-test-salt", parsed.randomData)
        assertEquals(2, parsed.difficulty)
        assertEquals("fast", parsed.algorithm)
        assertEquals("/_anubis", parsed.basePrefix)

        val solution = AnubisChallengeSolver.solveProofOfWork(
            randomData = parsed.randomData,
            difficulty = parsed.difficulty,
        )
        assertNotNull(solution)
        assertEquals(64, solution!!.hashHex.length)
        assertTrue(solution.hashHex.startsWith("00"))

        val expectedDigest = MessageDigest.getInstance("SHA-256")
            .digest("${parsed.randomData}${solution.nonce}".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(expectedDigest, solution.hashHex)

        val submitUrl = AnubisChallengeSolver.buildPassChallengeUrl(
            originUrl = "https://nitter.netbub.com",
            challenge = parsed,
            solution = solution,
            redirectUrl = "https://nitter.netbub.com/elonmusk",
        )
        assertTrue(submitUrl.startsWith("https://nitter.netbub.com/_anubis/.within.website/x/cmd/anubis/api/pass-challenge?"))
        assertTrue(submitUrl.contains("id=chal-42"))
        assertTrue(submitUrl.contains("response=${solution.hashHex}"))
        assertTrue(submitUrl.contains("nonce=${solution.nonce}"))

        val metaHtml = """<html><head><meta http-equiv="refresh" content="2;url=/.within.website/step2?foo=1&amp;bar=2"></head></html>"""
        val meta = AnubisChallengeSolver.parseMetaRefresh(metaHtml)
        assertNotNull(meta)
        assertEquals("/.within.website/step2?foo=1&bar=2", meta!!.first)
        assertEquals(2, meta.second)
    }

    @Test
    fun `NitterChallengeClassifier classifies Anubis Cloudflare CAPTCHA and error panels accurately`() {
        val anubisHtml = """
            <html><script id="anubis_challenge" type="application/json">{"rules":{"algorithm":"fast","difficulty":3},"challenge":"abc-salt"}</script></html>
        """.trimIndent()
        val anubisDet = NitterChallengeClassifier.classify(anubisHtml)
        assertTrue(anubisDet is NitterChallengeDetection.AnubisPow)
        assertEquals(3, (anubisDet as NitterChallengeDetection.AnubisPow).difficulty)

        val metaDet = NitterChallengeClassifier.classify("""<html><head><meta http-equiv="refresh" content="1;url=/verify"></head></html>""")
        assertTrue(metaDet is NitterChallengeDetection.MetaRefresh)

        val cfDet = NitterChallengeClassifier.classify("""<html><title>Just a moment...</title><div id="cf-turnstile"></div></html>""")
        assertTrue(cfDet is NitterChallengeDetection.InteractiveCaptcha)
        assertEquals("Cloudflare", (cfDet as NitterChallengeDetection.InteractiveCaptcha).provider)

        val hcaptchaDet = NitterChallengeClassifier.classify("""<html><script src="https://js.hcaptcha.com/1/api.js"></script></html>""")
        assertTrue(hcaptchaDet is NitterChallengeDetection.InteractiveCaptcha)

        val notFoundDet = NitterChallengeClassifier.classify("""<div class="error-panel"><span>User "nobody" not found</span></div>""")
        assertTrue(notFoundDet is NitterChallengeDetection.MirrorError)
        assertTrue((notFoundDet as NitterChallengeDetection.MirrorError).isNotFound)

        val rateDet = NitterChallengeClassifier.classify("""<div class="error-panel"><span>Rate limit exceeded, please try again later</span></div>""")
        assertTrue(rateDet is NitterChallengeDetection.MirrorError)
        assertFalse((rateDet as NitterChallengeDetection.MirrorError).isNotFound)
    }

    @Test
    fun `NitterCookieStore scopes mirror cookies and blocks X domains`() {
        val store = NitterCookieStore(context = null)
        val mirrorUrl = "https://nitter.netbub.com/elonmusk".toHttpUrl()
        val xUrl = "https://x.com/home".toHttpUrl()

        val clearance = Cookie.Builder()
            .name("techaro.lol-anubis-auth")
            .value("jwt-token-123")
            .domain("nitter.netbub.com")
            .path("/")
            .secure()
            .build()
        val blockedXCookie = Cookie.Builder()
            .name("auth_token")
            .value("secret-session")
            .domain("x.com")
            .path("/")
            .secure()
            .build()

        store.saveFromResponse(mirrorUrl, listOf(clearance))
        store.saveFromResponse(xUrl, listOf(blockedXCookie))

        val loadedMirror = store.loadForRequest(mirrorUrl)
        assertEquals(1, loadedMirror.size)
        assertEquals("techaro.lol-anubis-auth", loadedMirror.first().name)
        assertTrue(store.loadForRequest(xUrl).isEmpty())
        assertTrue(store.hasClearanceCookieForUrl("https://nitter.netbub.com"))
        assertEquals(1, store.cookieCountForHost("nitter.netbub.com"))

        val importedCount = store.importRawCookieHeader(
            url = "https://xcancel.com/",
            cookieHeader = "cf_clearance=cf-abc; other_pref=1",
        )
        assertEquals(2, importedCount)
        assertTrue(store.hasClearanceCookieForUrl("https://xcancel.com"))
        assertEquals(3, store.totalCookieCount.value)

        store.clearHost("nitter.netbub.com")
        assertEquals(0, store.cookieCountForHost("nitter.netbub.com"))
        assertEquals(2, store.cookieCountForHost("xcancel.com"))

        store.clearAll()
        assertEquals(0, store.totalCookieCount.value)
    }

    @Test
    fun `NitterMirrorCoordinator honors autoFallback toggle and cooldowns`() {
        val coordinator = NitterMirrorCoordinator()
        val now = 1_700_000_000_000L

        val strictOnly = coordinator.orderedCandidateUrls(
            customProxyBaseUrl = "https://xcancel.com",
            autoFallbackEnabled = false,
            nowMs = now,
        )
        assertEquals(listOf("https://xcancel.com"), strictOnly)

        val candidatesInitial = coordinator.orderedCandidateUrls(
            customProxyBaseUrl = "",
            autoFallbackEnabled = true,
            nowMs = now,
        )
        assertEquals("https://nitter.netbub.com", candidatesInitial.first())
        assertTrue(candidatesInitial.size >= 5)

        coordinator.markTemporaryFailure(
            baseUrl = "https://nitter.netbub.com",
            reason = "HTTP 503",
            cooldownMs = 60_000L,
            nowMs = now,
        )
        coordinator.markInteractiveRequired(
            baseUrl = "https://xcancel.com",
            reason = "Cloudflare",
            cooldownMs = 60_000L,
            nowMs = now,
        )
        assertEquals(2, coordinator.cooldownMirrorCount.value)
        assertEquals(MirrorHealthStatus.INTERACTIVE_REQUIRED, coordinator.statusSummary("https://xcancel.com", nowMs = now).status)

        val rotated = coordinator.orderedCandidateUrls(
            customProxyBaseUrl = "",
            autoFallbackEnabled = true,
            nowMs = now + 5_000L,
        )
        assertFalse(rotated.take(3).contains("https://nitter.netbub.com"))
        assertFalse(rotated.take(3).contains("https://xcancel.com"))
        assertEquals("https://nitter.poast.org", rotated.first())

        coordinator.markHealthy("https://nitter.netbub.com", nowMs = now + 5_000L)
        assertEquals("https://nitter.netbub.com", coordinator.activeMirrorBaseUrl.value)
        assertEquals(1, coordinator.cooldownMirrorCount.value)
    }

    @Test
    fun `WebViewLifecycleSupport detects Cuttlefish GCE and Ranchu emulators without misclassifying physical devices`() {
        assertTrue(
            com.example.ui.components.WebViewLifecycleSupport.isEmulatorDeviceProperties(
                fingerprint = "google/aosp_cf_x86_64_phone/vsoc_x86_64:15/AP3A/123:userdebug/dev-keys",
                hardware = "cutf_cvm",
                product = "aosp_cf_x86_64_phone",
                model = "Cuttlefish x86_64 phone",
                brand = "google",
                device = "vsoc_x86_64",
            ),
        )
        assertTrue(
            com.example.ui.components.WebViewLifecycleSupport.isEmulatorDeviceProperties(
                fingerprint = "google/sdk_gphone64_arm64/emu64a:14/UE1A/123:userdebug/dev-keys",
                hardware = "ranchu",
                product = "sdk_gphone64_arm64",
                model = "sdk_gphone64_arm64",
                brand = "google",
                device = "emu64a",
            ),
        )
        assertTrue(
            com.example.ui.components.WebViewLifecycleSupport.isEmulatorDeviceProperties(
                fingerprint = "google/cf_x86_64_phone/cf_x86_64:15/AP3A/123:userdebug/dev-keys",
                hardware = "virtio",
                product = "cf_x86_64_phone",
                model = "Virtual Device",
                brand = "google",
                device = "cf_x86_64",
            ),
        )
        assertFalse(
            com.example.ui.components.WebViewLifecycleSupport.isEmulatorDeviceProperties(
                fingerprint = "google/tokay/tokay:15/AP4A.241205.013/12621605:user/release-keys",
                hardware = "tokay",
                product = "tokay",
                model = "Pixel 9",
                brand = "google",
                device = "tokay",
            ),
        )
    }

    @Test
    fun `AnubisChallengeSolver runs on dedicated low-priority background dispatcher`() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        var executedThreadName = ""
        var executedThreadPriority = -1
        var isDaemon = false

        kotlinx.coroutines.withContext(AnubisChallengeSolver.solverDispatcher) {
            val thread = Thread.currentThread()
            executedThreadName = thread.name
            executedThreadPriority = thread.priority
            isDaemon = thread.isDaemon
        }

        assertTrue(executedThreadName.startsWith(AnubisChallengeSolver.SOLVER_THREAD_PREFIX))
        assertFalse(executedThreadName == callerThreadName)
        assertEquals(Thread.MIN_PRIORITY, executedThreadPriority)
        assertTrue(isDaemon)

        val solution = AnubisChallengeSolver.solveProofOfWork(
            randomData = "dedicated-dispatcher-salt",
            difficulty = 3,
        )
        assertNotNull(solution)
        assertTrue(solution!!.hashHex.startsWith("000"))
    }

    @Test
    fun `NitterInstanceDirectoryParser filters defunct or unhealthy hosts and ranks 95 percent uptime RSS mirrors first`() {
        val statusJson = """
            {
              "hosts": [
                {"domain": "xcancel.com", "healthy": true, "is_bad_host": false, "rss": true, "uptime": 99.9, "ping": 50},
                {"domain": "nitter.net", "healthy": true, "is_bad_host": false, "rss": true, "uptime": 99.0, "ping": 40},
                {"domain": "bad.nitter.example", "healthy": false, "is_bad_host": false, "rss": true, "uptime": 98.0, "ping": 20},
                {"domain": "flagged.nitter.example", "healthy": true, "is_bad_host": true, "rss": true, "uptime": 97.5, "ping": 25},
                {"domain": "nitter3456.onion", "healthy": true, "is_bad_host": false, "rss": true, "uptime": 99.0, "ping": 30},
                {"domain": "slow96.nitter.example", "healthy": true, "is_bad_host": false, "rss": false, "uptime": "96.2%", "ping": 180},
                {"domain": "fast99.nitter.example", "healthy": true, "is_bad_host": false, "rss": true, "uptime_30d": 0.992, "ping": 65},
                {"domain": "mid82.nitter.example", "healthy": true, "is_bad_host": false, "rss": true, "uptime": 82.0, "ping": 15}
              ]
            }
        """.trimIndent()

        val parsed = NitterInstanceDirectoryParser.parseStatusD420Json(statusJson)
        assertEquals(
            listOf(
                "https://fast99.nitter.example",
                "https://slow96.nitter.example",
                "https://mid82.nitter.example",
            ),
            parsed.map { it.baseUrl },
        )
        assertEquals(99.2, parsed.first().uptimePercent, 0.05)
        assertTrue(parsed.first().hasRss)

        val libRedirectJson = """
            {
              "nitter": {
                "clearnet": [
                  "https://xcancel.com",
                  "https://nitter.net/",
                  "https://nitter.poast.org/",
                  "https://nitter.tiekoetter.com"
                ],
                "tor": ["http://example.onion"]
              }
            }
        """.trimIndent()
        val libParsed = NitterInstanceDirectoryParser.parseLibRedirectJson(libRedirectJson)
        assertEquals(
            listOf("https://nitter.poast.org", "https://nitter.tiekoetter.com"),
            libParsed.map { it.baseUrl },
        )
    }

    @Test
    fun `NitterMirrorCoordinator prioritizes discovered 95 percent uptime mirrors and preserves custom pin`() {
        val coordinator = NitterMirrorCoordinator()
        val now = 1_700_000_000_000L

        // Static default pool should exclude defunct xcancel.com
        assertFalse(NitterMirrorCoordinator.DEFAULT_MIRRORS.contains("https://xcancel.com"))

        val discovered = NitterInstanceDirectoryParser.parseStatusD420Json(
            """
            {
              "hosts": [
                {"domain": "nitter.tiekoetter.com", "healthy": true, "rss": true, "uptime": 99.4, "ping": 45},
                {"domain": "nitter.poast.org", "healthy": true, "rss": true, "uptime": 97.1, "ping": 80},
                {"domain": "flaky.mirror.org", "healthy": true, "rss": false, "uptime": 74.0, "ping": 25}
              ]
            }
            """.trimIndent()
        )
        coordinator.updateDiscoveredMirrors(discovered)
        assertEquals(3, coordinator.discoveredMirrorCount.value)

        // With no custom URL, sticky active default stays eligible, followed by 95%+ discovered mirrors before <95% mirrors
        val autoOrdered = coordinator.orderedCandidateUrls(
            customProxyBaseUrl = "",
            autoFallbackEnabled = true,
            nowMs = now,
        )
        assertTrue(autoOrdered.indexOf("https://nitter.tiekoetter.com") < autoOrdered.indexOf("https://flaky.mirror.org"))
        assertTrue(autoOrdered.indexOf("https://nitter.poast.org") < autoOrdered.indexOf("https://flaky.mirror.org"))

        // If default fails, next healthy mirror rotates to top discovered 95%+ mirror
        coordinator.markTemporaryFailure("https://nitter.netbub.com", "Timeout", nowMs = now)
        assertEquals("https://nitter.tiekoetter.com", coordinator.activeMirrorBaseUrl.value)

        // When user explicitly pins a custom mirror, it stays first even when live mirrors exist
        val customOrdered = coordinator.orderedCandidateUrls(
            customProxyBaseUrl = "https://custom.nitter.my",
            autoFallbackEnabled = true,
            nowMs = now,
        )
        assertEquals("https://custom.nitter.my", customOrdered.first())
    }
}
