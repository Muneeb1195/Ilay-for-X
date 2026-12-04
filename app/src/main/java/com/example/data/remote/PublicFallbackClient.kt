package com.example.data.remote

import com.example.domain.model.LinkPreview
import com.example.domain.model.MediaAttachment
import com.example.domain.model.MediaType
import com.example.domain.model.QuotedTweet
import com.example.domain.model.SearchTab
import com.example.domain.model.ThreadConversation
import com.example.domain.model.TimelinePage
import com.example.domain.model.Tweet
import com.example.domain.model.TweetMetrics
import com.example.domain.model.XUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private class NitterNotFoundException(message: String) : IllegalStateException(message)

/**
 * Unified 2-tier public/fallback client for Ilay for X:
 * 1. **Challenge-aware Nitter Mirror Pipeline** (default `https://nitter.netbub.com` or custom Settings URL,
 *    with automatic backup mirror failover):
 *    - Persists host-scoped clearance cookies in an isolated [NitterCookieStore] (never touching X GraphQL cookies).
 *    - Uses [XEndpointRegistry.WEB_USER_AGENT] consistently with the in-app verification WebView.
 *    - Automatically solves Anubis SHA-256 Proof-of-Work & meta-refresh challenges in Kotlin under a per-host mutex.
 *    - Escalates unsolvable Cloudflare Turnstile / CAPTCHA gates via [NitterInteractiveChallengeException].
 * 2. **FxTwitter Open API (`api.fxtwitter.com`)** as a focused JSON safety net for single-post
 *    lookups and profile hydration/enrichment when mirrors are throttled.
 */
class PublicFallbackClient(
    okHttpClient: OkHttpClient,
    val cookieStore: NitterCookieStore = NitterCookieStore(),
    val mirrorCoordinator: NitterMirrorCoordinator = NitterMirrorCoordinator(),
) {
    private val fxClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val nitterClient: OkHttpClient = okHttpClient.newBuilder()
        .cookieJar(cookieStore)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val hostChallengeMutexes = ConcurrentHashMap<String, Mutex>()
    private val directoryRefreshMutex = Mutex()
    @Volatile
    private var lastDirectorySuccessMs: Long = 0L
    @Volatile
    private var lastDirectoryAttemptMs: Long = 0L

    private val handleTimelineCache = BoundedTtlCache<String, List<Tweet>>(
        maxEntries = 48,
        defaultTtlMs = PUBLIC_HANDLE_CACHE_TTL_MS,
    )
    private val handleCoalescer = RequestCoalescer<String, Result<List<Tweet>>>()

    private val profileCache = BoundedTtlCache<String, XUser>(
        maxEntries = 60,
        defaultTtlMs = PUBLIC_PROFILE_CACHE_TTL_MS,
    )
    private val profileCoalescer = RequestCoalescer<String, Result<XUser>>()

    private val rfc822Format: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    fun clearCaches() {
        handleTimelineCache.clear()
        profileCache.clear()
    }

    suspend fun fetchPublicProfile(
        handle: String,
        customProxyBaseUrl: String = "",
        forceRefresh: Boolean = false,
        autoFallbackMirrors: Boolean = true,
    ): Result<XUser> {
        val clean = handle.trim().removePrefix("@")
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("Empty handle"))
        val primaryBaseUrl = NitterHtmlParser.normalizeBaseUrl(customProxyBaseUrl)
        val cacheKey = "${clean.lowercase(Locale.US)}|$primaryBaseUrl"
        if (!forceRefresh) {
            profileCache.get(cacheKey)?.let { return Result.success(it) }
        }
        return profileCoalescer.coalesce(cacheKey) {
            withContext(Dispatchers.IO) {
                // Tier 1: Challenge-resilient Nitter HTML profile page (with optional backup mirror failover)
                val nitterResult = executeWithMirrorFailover(
                    customProxyBaseUrl = customProxyBaseUrl,
                    autoFallbackMirrors = autoFallbackMirrors,
                ) { candidateBase ->
                    val html = fetchMirrorHtml(candidateBase, "/$clean")
                    NitterHtmlParser.parseProfile(html, clean, candidateBase)
                        ?: error("Nitter profile unavailable on ${NitterHtmlParser.displayHost(candidateBase)}")
                }
                if (nitterResult.isSuccess) {
                    val user = nitterResult.getOrThrow()
                    profileCache.put(cacheKey, user)
                    return@withContext Result.success(user)
                }

                // Tier 2: FxTwitter JSON safety net
                val fxRes = fetchFxProfile(clean)
                if (fxRes.isSuccess) {
                    val user = fxRes.getOrThrow()
                    profileCache.put(cacheKey, user)
                    return@withContext Result.success(user)
                }

                // Preserve interactive challenge info if Nitter hit a CAPTCHA and FxTwitter didn't resolve it
                nitterResult.exceptionOrNull()?.findNitterChallengeException()?.let {
                    Result.failure(it)
                } ?: fxRes
            }
        }
    }

    suspend fun fetchPublicTweet(
        handle: String,
        tweetId: String,
        customProxyBaseUrl: String = "",
        autoFallbackMirrors: Boolean = true,
    ): Result<Tweet> = withContext(Dispatchers.IO) {
        val clean = handle.trim().removePrefix("@").ifBlank { "i" }
        withTimeoutOrNull(10_000L) {
            // Fast JSON lookup via FxTwitter first for single tweet embeds/metadata, then Nitter HTML
            val fxRes = fetchFxTweet(clean, tweetId)
            if (fxRes.isSuccess) return@withTimeoutOrNull fxRes

            executeWithMirrorFailover(
                customProxyBaseUrl = customProxyBaseUrl,
                autoFallbackMirrors = autoFallbackMirrors,
            ) { candidateBase ->
                val html = fetchMirrorHtml(candidateBase, "/$clean/status/$tweetId")
                val conv = NitterHtmlParser.parseThreadConversation(html, tweetId, candidateBase)
                    ?: error("Nitter tweet unavailable")
                conv.focalTweet
            }
        } ?: Result.failure(IllegalStateException("Public tweet lookup timed out"))
    }

    /**
     * Loads a full thread conversation (ancestors, focal tweet, and replies) from healthy
     * Nitter mirrors (solving Anubis PoW automatically and failing over across backups),
     * falling back to FxTwitter for the focal post if no mirror succeeds.
     */
    suspend fun fetchPublicThread(
        handle: String,
        tweetId: String,
        customProxyBaseUrl: String = "",
        autoFallbackMirrors: Boolean = true,
    ): Result<ThreadConversation> = withContext(Dispatchers.IO) {
        val clean = handle.trim().removePrefix("@").ifBlank { "i" }

        val nitterThread = withTimeoutOrNull(12_000L) {
            executeWithMirrorFailover(
                customProxyBaseUrl = customProxyBaseUrl,
                autoFallbackMirrors = autoFallbackMirrors,
            ) { candidateBase ->
                val html = fetchMirrorHtml(candidateBase, "/$clean/status/$tweetId")
                NitterHtmlParser.parseThreadConversation(html, tweetId, candidateBase)
                    ?: error("Nitter thread unavailable")
            }
        }
        if (nitterThread != null && nitterThread.isSuccess) {
            return@withContext nitterThread
        }

        // Preserve explicit CAPTCHA challenge when mirrors require human verification and caller wants full replies,
        // unless FxTwitter can still provide the focal post cleanly.
        val interactiveErr = nitterThread?.exceptionOrNull()?.findNitterChallengeException()
        if (interactiveErr != null) {
            return@withContext Result.failure(interactiveErr)
        }

        // Tier 2: FxTwitter safety net (focal tweet only)
        fetchFxTweet(clean, tweetId).map { focal ->
            ThreadConversation(
                ancestors = emptyList(),
                focalTweet = focal,
                replies = emptyList(),
            )
        }
    }

    suspend fun fetchPublicTimelineForHandle(
        handle: String,
        customProxyBaseUrl: String = "",
        tabPath: String = "",
        forceRefresh: Boolean = false,
        autoFallbackMirrors: Boolean = true,
    ): Result<List<Tweet>> {
        val clean = handle.trim().removePrefix("@")
        if (clean.isBlank()) return Result.success(emptyList())
        val primaryBase = NitterHtmlParser.normalizeBaseUrl(customProxyBaseUrl)
        val normalizedTab = tabPath.trim().trim('/')
        val cacheKey = "${clean.lowercase(Locale.US)}|$normalizedTab|$primaryBase"
        if (!forceRefresh) {
            handleTimelineCache.get(cacheKey)?.let { return Result.success(it) }
        }

        return handleCoalescer.coalesce(cacheKey) {
            val result = withContext(Dispatchers.IO) {
                executeWithMirrorFailover(
                    customProxyBaseUrl = customProxyBaseUrl,
                    autoFallbackMirrors = autoFallbackMirrors,
                ) { candidateBase ->
                    fetchNitterHandleTimelineOnMirror(clean, candidateBase, normalizedTab)
                }
            }
            if (result.isSuccess && result.getOrNull().orEmpty().isNotEmpty()) {
                handleTimelineCache.put(cacheKey, result.getOrThrow())
            }
            result
        }
    }

    private suspend fun fetchNitterHandleTimelineOnMirror(
        cleanHandle: String,
        baseUrl: String,
        tabPath: String,
    ): List<Tweet> {
        val host = NitterHtmlParser.displayHost(baseUrl)
        val path = if (tabPath.isNotBlank()) "/$cleanHandle/$tabPath" else "/$cleanHandle"

        // 1. Primary: full Nitter HTML timeline (solves Anubis PoW automatically if challenged)
        val htmlResult = runSuspendCatching {
            val html = fetchMirrorHtml(baseUrl, path)
            val page = NitterHtmlParser.parseTimelinePage(
                html = html,
                baseUrl = baseUrl,
                sourceInfo = "Nitter ($host)",
            )
            page.tweets
        }
        if (htmlResult.isSuccess && htmlResult.getOrNull().orEmpty().isNotEmpty()) {
            return htmlResult.getOrThrow()
        }

        // Propagate hard CAPTCHA immediately unless RSS resolves cleanly without challenge
        val interactiveErr = htmlResult.exceptionOrNull()?.findNitterChallengeException()

        // 2. Lightweight Nitter RSS backup if HTML is unavailable (main timeline only)
        if (tabPath.isBlank()) {
            val rssResult = runSuspendCatching {
                fetchMirrorRss(baseUrl, "/$cleanHandle/rss", cleanHandle, host)
            }
            if (rssResult.isSuccess && rssResult.getOrNull().orEmpty().isNotEmpty()) {
                mirrorCoordinator.markHealthy(baseUrl)
                return rssResult.getOrThrow()
            }
        }

        if (interactiveErr != null) throw interactiveErr
        htmlResult.exceptionOrNull()?.let { throw it }
        error("No posts returned from $host")
    }

    suspend fun fetchPublicDiscoveryFeed(
        handles: List<String>,
        customProxyBaseUrl: String = "",
        forceRefresh: Boolean = false,
        autoFallbackMirrors: Boolean = true,
    ): Result<TimelinePage> = coroutineScope {
        val targetHandles = handles.ifEmpty { listOf("AndroidDev", "kotlin", "NASA", "GitHub") }.take(6)
        val results = targetHandles.map { handle ->
            async(Dispatchers.IO) {
                fetchPublicTimelineForHandle(
                    handle = handle,
                    customProxyBaseUrl = customProxyBaseUrl,
                    forceRefresh = forceRefresh,
                    autoFallbackMirrors = autoFallbackMirrors,
                )
            }
        }.awaitAll()

        val sorted = results
            .flatMap { it.getOrDefault(emptyList()) }
            .distinctBy { it.id }
            .sortedByDescending { it.createdAtEpochMs }

        if (sorted.isNotEmpty()) {
            val activeHost = NitterHtmlParser.displayHost(
                mirrorCoordinator.pickPreferredMirrorForSettings(customProxyBaseUrl)
            )
            Result.success(
                TimelinePage(
                    tweets = sorted,
                    nextCursor = null,
                    isFromPublicFallback = true,
                    sourceInfo = "Nitter ($activeHost)",
                )
            )
        } else {
            val interactiveChallenge = results.firstNotNullOfOrNull {
                it.exceptionOrNull()?.findNitterChallengeException()
            }
            if (interactiveChallenge != null) {
                Result.failure(interactiveChallenge)
            } else {
                val firstErr = results.firstNotNullOfOrNull { it.exceptionOrNull() }
                    ?: IllegalStateException("Unable to load public X timelines. Check your connection or sign in to X.")
                Result.failure(firstErr)
            }
        }
    }

    /**
     * Global & profile search via challenge-resilient Nitter mirrors (`/search?f=tweets&q=...`),
     * supporting `#hashtags`, `from:@handle`, Media filtering, and cursor pagination.
     */
    suspend fun searchPublicGlobalTweets(
        query: String,
        tab: SearchTab,
        customProxyBaseUrl: String = "",
        cursor: String? = null,
        autoFallbackMirrors: Boolean = true,
    ): Result<TimelinePage> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(TimelinePage(emptyList()))

        executeWithMirrorFailover(
            customProxyBaseUrl = customProxyBaseUrl,
            autoFallbackMirrors = autoFallbackMirrors,
        ) { candidateBase ->
            val host = NitterHtmlParser.displayHost(candidateBase)
            val searchUrlBuilder = "$candidateBase/search".toHttpUrl().newBuilder()
                .addQueryParameter("f", "tweets")
                .addQueryParameter("q", trimmed)
            if (tab == SearchTab.MEDIA) {
                searchUrlBuilder.addQueryParameter("f-images", "on")
                searchUrlBuilder.addQueryParameter("f-videos", "on")
            }
            if (!cursor.isNullOrBlank()) {
                searchUrlBuilder.addQueryParameter("cursor", cursor)
            }
            val fullSearchUrl = searchUrlBuilder.build().toString()
            val pathAndQuery = fullSearchUrl.removePrefix(candidateBase)

            // 1. Primary: Nitter HTML search with full metadata & cursor pagination
            val htmlSearch = runSuspendCatching {
                val html = fetchMirrorHtml(candidateBase, pathAndQuery)
                val page = NitterHtmlParser.parseTimelinePage(
                    html = html,
                    baseUrl = candidateBase,
                    sourceInfo = "Nitter Search ($host)",
                )
                val filtered = page.tweets
                    .let { items -> if (tab == SearchTab.MEDIA) items.filter { it.media.isNotEmpty() } else items }
                    .let { items ->
                        when (tab) {
                            SearchTab.LATEST -> items.sortedByDescending { it.createdAtEpochMs }
                            SearchTab.TOP -> items.sortedByDescending { it.metrics.likes + it.metrics.reposts * 2L }
                            else -> items
                        }
                    }
                page.copy(tweets = filtered)
            }
            if (htmlSearch.isSuccess && htmlSearch.getOrNull()?.tweets.orEmpty().isNotEmpty()) {
                return@executeWithMirrorFailover htmlSearch.getOrThrow()
            }

            val interactiveErr = htmlSearch.exceptionOrNull()?.findNitterChallengeException()

            // 2. Lightweight Nitter RSS search backup (first page only)
            if (cursor == null) {
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                val rssList = runSuspendCatching {
                    fetchMirrorRss(candidateBase, "/search/rss?f=tweets&q=$encoded", "x", host)
                }.getOrNull().orEmpty()
                    .let { items -> if (tab == SearchTab.MEDIA) items.filter { it.media.isNotEmpty() } else items }
                    .let { items -> if (tab == SearchTab.LATEST) items.sortedByDescending { it.createdAtEpochMs } else items }
                if (rssList.isNotEmpty()) {
                    mirrorCoordinator.markHealthy(candidateBase)
                    return@executeWithMirrorFailover TimelinePage(
                        tweets = rssList,
                        isFromPublicFallback = true,
                        sourceInfo = "Nitter RSS Search ($host)",
                    )
                }
            }

            if (interactiveErr != null) throw interactiveErr
            htmlSearch.exceptionOrNull()?.let { throw it }
            error("Nitter search ($host) returned no results.")
        }
    }

    suspend fun searchPublicUsers(
        query: String,
        customProxyBaseUrl: String = "",
        autoFallbackMirrors: Boolean = true,
    ): Result<List<XUser>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())
        executeWithMirrorFailover(
            customProxyBaseUrl = customProxyBaseUrl,
            autoFallbackMirrors = autoFallbackMirrors,
        ) { candidateBase ->
            val url = "$candidateBase/search".toHttpUrl().newBuilder()
                .addQueryParameter("f", "users")
                .addQueryParameter("q", trimmed)
                .build()
                .toString()
            val html = fetchMirrorHtml(candidateBase, url.removePrefix(candidateBase))
            NitterHtmlParser.parseUsersSearch(html, candidateBase)
        }
    }

    /**
     * Fetches live public Nitter instance health data from `status.d420.de` (and falls back to
     * `libredirect/instances` when fewer than 2 high-uptime mirrors are reported), updating
     * [mirrorCoordinator] with 95%+ uptime verified mirrors. Uses [fxClient] so Nitter clearance
     * cookies are never sent to third-party directory hosts.
     */
    suspend fun refreshMirrorDirectoryIfNeeded(force: Boolean = false): Int {
        val preCheckNow = System.currentTimeMillis()
        if (!force && shouldSkipDirectoryRefresh(preCheckNow)) {
            return mirrorCoordinator.discoveredMirrorCount.value
        }

        return directoryRefreshMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && shouldSkipDirectoryRefresh(now)) {
                return@withLock mirrorCoordinator.discoveredMirrorCount.value
            }
            lastDirectoryAttemptMs = now

            val statusEntries = runSuspendCatching {
                fetchDirectoryJson(NitterInstanceDirectoryParser.STATUS_D420_API_URL)
            }.getOrNull()?.let { json ->
                NitterInstanceDirectoryParser.parseStatusD420Json(json)
            }.orEmpty()

            val highUptimeCount = statusEntries.count {
                it.uptimePercent >= NitterInstanceDirectoryParser.HIGH_UPTIME_THRESHOLD_PERCENT
            }
            val combined = if (highUptimeCount < 2) {
                val libRedirectEntries = runSuspendCatching {
                    fetchDirectoryJson(NitterInstanceDirectoryParser.LIBREDIRECT_INSTANCES_URL)
                }.getOrNull()?.let { json ->
                    NitterInstanceDirectoryParser.parseLibRedirectJson(json)
                }.orEmpty()
                statusEntries + libRedirectEntries
            } else {
                statusEntries
            }

            val ranked = NitterInstanceDirectoryParser.dedupeAndRank(combined)
            if (ranked.isNotEmpty()) {
                mirrorCoordinator.updateDiscoveredMirrors(ranked)
                lastDirectorySuccessMs = System.currentTimeMillis()
                ranked.size
            } else {
                mirrorCoordinator.discoveredMirrorCount.value
            }
        }
    }

    private fun shouldSkipDirectoryRefresh(nowMs: Long): Boolean {
        if (lastDirectorySuccessMs > 0L &&
            nowMs - lastDirectorySuccessMs < DIRECTORY_REFRESH_TTL_MS &&
            mirrorCoordinator.discoveredMirrorCount.value > 0
        ) {
            return true
        }
        if (lastDirectoryAttemptMs > 0L &&
            nowMs - lastDirectoryAttemptMs < DIRECTORY_FAILURE_BACKOFF_MS
        ) {
            return true
        }
        return false
    }

    private suspend fun fetchDirectoryJson(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "IlayForX/1.0 (+https://github.com/ilayforx)")
            .header("Accept", "application/json")
            .build()
        return fxClient.newCall(req).awaitUse { resp ->
            if (!resp.isSuccessful) error("Directory HTTP ${resp.code}")
            resp.body.string()
        }
    }

    /**
     * Executes [block] against ordered candidate Nitter mirrors, respecting cooldowns and
     * propagating [NitterInteractiveChallengeException] when all mirrors require human verification.
     */
    private suspend fun <T> executeWithMirrorFailover(
        customProxyBaseUrl: String,
        autoFallbackMirrors: Boolean,
        block: suspend (candidateBaseUrl: String) -> T,
    ): Result<T> {
        if (autoFallbackMirrors) {
            withTimeoutOrNull(DIRECTORY_REFRESH_TIMEOUT_MS) {
                runSuspendCatching { refreshMirrorDirectoryIfNeeded() }
            }
        }
        val candidates = mirrorCoordinator.orderedCandidateUrls(
            customProxyBaseUrl = customProxyBaseUrl,
            autoFallbackEnabled = autoFallbackMirrors,
        )
        var lastInteractiveChallenge: NitterInteractiveChallengeException? = null
        var lastError: Throwable? = null

        for (candidateBase in candidates) {
            try {
                val value = block(candidateBase)
                mirrorCoordinator.markHealthy(candidateBase)
                return Result.success(value)
            } catch (c: CancellationException) {
                throw c
            } catch (notFound: NitterNotFoundException) {
                return Result.failure(notFound)
            } catch (interactive: NitterInteractiveChallengeException) {
                mirrorCoordinator.markInteractiveRequired(candidateBase, interactive.reason)
                lastInteractiveChallenge = interactive
                lastError = interactive
            } catch (t: Throwable) {
                mirrorCoordinator.markTemporaryFailure(candidateBase, t.message ?: "Unavailable")
                lastError = t
            }
        }

        return Result.failure(
            lastInteractiveChallenge ?: lastError ?: IllegalStateException("No Nitter mirrors available")
        )
    }

    /**
     * Fetches HTML from [baseUrl] + [pathAndQuery], solving Anubis PoW or meta-refresh challenges
     * transparently under a per-host mutex so parallel requests reuse the earned clearance cookie.
     */
    private suspend fun fetchMirrorHtml(baseUrl: String, pathAndQuery: String): String {
        val normalizedBase = NitterHtmlParser.normalizeBaseUrl(baseUrl)
        val cleanPath = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
        val targetUrl = "$normalizedBase$cleanPath"
        val host = NitterHtmlParser.displayHost(normalizedBase)

        val firstResp = executeGetHtml(targetUrl, referer = "$normalizedBase/")
        val detection = NitterChallengeClassifier.classify(firstResp.body, firstResp.code)

        when (detection) {
            is NitterChallengeDetection.None -> {
                if (!firstResp.isSuccessful) {
                    error("Nitter HTTP ${firstResp.code} ($host)")
                }
                return firstResp.body
            }

            is NitterChallengeDetection.MirrorError -> {
                if (detection.isNotFound) {
                    throw NitterNotFoundException(detection.summary)
                }
                error("${detection.summary} ($host)")
            }

            is NitterChallengeDetection.InteractiveCaptcha -> {
                throw NitterInteractiveChallengeException(
                    mirrorBaseUrl = normalizedBase,
                    targetUrl = targetUrl,
                    host = host,
                    reason = "${detection.summary} ($host)",
                )
            }

            is NitterChallengeDetection.AnubisPow -> {
                return solveAnubisUnderMutex(
                    baseUrl = normalizedBase,
                    targetUrl = targetUrl,
                    host = host,
                    initialHtml = firstResp.body,
                    initialPow = detection,
                )
            }

            is NitterChallengeDetection.MetaRefresh -> {
                return solveMetaRefreshUnderMutex(
                    baseUrl = normalizedBase,
                    targetUrl = targetUrl,
                    host = host,
                    initialMeta = detection,
                )
            }
        }
    }

    private suspend fun solveAnubisUnderMutex(
        baseUrl: String,
        targetUrl: String,
        host: String,
        initialHtml: String,
        initialPow: NitterChallengeDetection.AnubisPow,
    ): String {
        val hostMutex = hostChallengeMutexes.computeIfAbsent(host.lowercase(Locale.US)) { Mutex() }
        return hostMutex.withLock {
            // Re-check with stored cookies first in case a sibling coroutine just solved this host
            val recheckResp = executeGetHtml(targetUrl, referer = "$baseUrl/")
            val recheckDetection = NitterChallengeClassifier.classify(recheckResp.body, recheckResp.code)
            when (recheckDetection) {
                is NitterChallengeDetection.None -> {
                    if (recheckResp.isSuccessful) return@withLock recheckResp.body
                }
                is NitterChallengeDetection.MirrorError -> {
                    if (recheckDetection.isNotFound) throw NitterNotFoundException(recheckDetection.summary)
                }
                is NitterChallengeDetection.InteractiveCaptcha -> {
                    throw NitterInteractiveChallengeException(
                        mirrorBaseUrl = baseUrl,
                        targetUrl = targetUrl,
                        host = host,
                        reason = "${recheckDetection.summary} ($host)",
                    )
                }
                else -> Unit
            }

            val parsed = AnubisChallengeSolver.parseChallengeHtml(recheckResp.body)
                ?: AnubisChallengeSolver.parseChallengeHtml(initialHtml)
                ?: AnubisParsedChallenge(
                    id = initialPow.id,
                    randomData = initialPow.randomData,
                    difficulty = initialPow.difficulty,
                    algorithm = initialPow.algorithm,
                    basePrefix = initialPow.basePrefix,
                )

            // Handle Anubis metarefresh algorithm if configured via script payload
            if (parsed.algorithm == "metarefresh") {
                val meta = AnubisChallengeSolver.parseMetaRefresh(recheckResp.body)
                    ?: AnubisChallengeSolver.parseMetaRefresh(initialHtml)
                if (meta != null) {
                    return@withLock executeMetaRefreshStep(
                        baseUrl = baseUrl,
                        targetUrl = targetUrl,
                        host = host,
                        redirectTarget = meta.first,
                        delaySeconds = meta.second,
                    )
                }
            }

            if (parsed.difficulty > AnubisChallengeSolver.MAX_AUTO_DIFFICULTY) {
                throw NitterInteractiveChallengeException(
                    mirrorBaseUrl = baseUrl,
                    targetUrl = targetUrl,
                    host = host,
                    reason = "Anubis difficulty ${parsed.difficulty} on $host requires browser verification",
                )
            }

            val solution = AnubisChallengeSolver.solveProofOfWork(
                randomData = parsed.randomData,
                difficulty = parsed.difficulty,
            ) ?: throw NitterInteractiveChallengeException(
                mirrorBaseUrl = baseUrl,
                targetUrl = targetUrl,
                host = host,
                reason = "Anubis proof-of-work timed out on $host",
            )

            val passUrl = AnubisChallengeSolver.buildPassChallengeUrl(
                originUrl = baseUrl,
                challenge = parsed,
                solution = solution,
                redirectUrl = targetUrl,
            )

            val passResp = executeGetHtml(passUrl, referer = targetUrl)
            val passClass = NitterChallengeClassifier.classify(passResp.body, passResp.code)
            if (passClass == NitterChallengeDetection.None && passResp.isSuccessful) {
                return@withLock passResp.body
            }

            // Re-request targetUrl cleanly now that CookieJar captured the Anubis cookie
            val verifiedResp = executeGetHtml(targetUrl, referer = "$baseUrl/")
            val verifiedClass = NitterChallengeClassifier.classify(verifiedResp.body, verifiedResp.code)
            if (verifiedClass == NitterChallengeDetection.None && verifiedResp.isSuccessful) {
                return@withLock verifiedResp.body
            }
            if (verifiedClass is NitterChallengeDetection.MirrorError && verifiedClass.isNotFound) {
                throw NitterNotFoundException(verifiedClass.summary)
            }

            throw NitterInteractiveChallengeException(
                mirrorBaseUrl = baseUrl,
                targetUrl = targetUrl,
                host = host,
                reason = "Mirror $host still requires browser verification after proof-of-work",
            )
        }
    }

    private suspend fun solveMetaRefreshUnderMutex(
        baseUrl: String,
        targetUrl: String,
        host: String,
        initialMeta: NitterChallengeDetection.MetaRefresh,
    ): String {
        val hostMutex = hostChallengeMutexes.computeIfAbsent(host.lowercase(Locale.US)) { Mutex() }
        return hostMutex.withLock {
            val recheckResp = executeGetHtml(targetUrl, referer = "$baseUrl/")
            val recheckClass = NitterChallengeClassifier.classify(recheckResp.body, recheckResp.code)
            if (recheckClass == NitterChallengeDetection.None && recheckResp.isSuccessful) {
                return@withLock recheckResp.body
            }
            val meta = (recheckClass as? NitterChallengeDetection.MetaRefresh) ?: initialMeta
            executeMetaRefreshStep(
                baseUrl = baseUrl,
                targetUrl = targetUrl,
                host = host,
                redirectTarget = meta.targetPathOrUrl,
                delaySeconds = meta.delaySeconds,
            )
        }
    }

    private suspend fun executeMetaRefreshStep(
        baseUrl: String,
        targetUrl: String,
        host: String,
        redirectTarget: String,
        delaySeconds: Int,
    ): String {
        val waitMs = (delaySeconds.coerceIn(0, 3) * 1000L).coerceAtLeast(350L)
        delay(waitMs)
        val resolvedUrl = baseUrl.toHttpUrlOrNull()?.resolve(redirectTarget)?.toString()
            ?: if (redirectTarget.startsWith("http", ignoreCase = true)) redirectTarget
            else "$baseUrl/${redirectTarget.trimStart('/')}"

        val refreshResp = executeGetHtml(resolvedUrl, referer = targetUrl)
        val refreshClass = NitterChallengeClassifier.classify(refreshResp.body, refreshResp.code)
        if (refreshClass == NitterChallengeDetection.None && refreshResp.isSuccessful) {
            return refreshResp.body
        }

        val finalResp = executeGetHtml(targetUrl, referer = resolvedUrl)
        val finalClass = NitterChallengeClassifier.classify(finalResp.body, finalResp.code)
        if (finalClass == NitterChallengeDetection.None && finalResp.isSuccessful) {
            return finalResp.body
        }

        throw NitterInteractiveChallengeException(
            mirrorBaseUrl = baseUrl,
            targetUrl = targetUrl,
            host = host,
            reason = "Mirror $host requires browser verification",
        )
    }

    private data class HtmlHttpResult(
        val code: Int,
        val isSuccessful: Boolean,
        val body: String,
    )

    private suspend fun executeGetHtml(url: String, referer: String): HtmlHttpResult {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", XEndpointRegistry.WEB_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", referer)
            .build()
        return nitterClient.newCall(req).awaitUse { resp ->
            HtmlHttpResult(
                code = resp.code,
                isSuccessful = resp.isSuccessful,
                body = resp.body.string(),
            )
        }
    }

    private suspend fun fetchMirrorRss(
        baseUrl: String,
        rssPathAndQuery: String,
        fallbackHandle: String,
        host: String,
    ): List<Tweet> {
        val req = Request.Builder()
            .url("$baseUrl$rssPathAndQuery")
            .header("User-Agent", XEndpointRegistry.WEB_USER_AGENT)
            .header("Accept", "application/rss+xml,application/xml,text/xml,*/*")
            .header("Referer", "$baseUrl/")
            .build()
        return nitterClient.newCall(req).awaitUse { resp ->
            if (!resp.isSuccessful) error("Nitter RSS HTTP ${resp.code}")
            val body = resp.body.string()
            if (NitterChallengeClassifier.classify(body, resp.code) != NitterChallengeDetection.None) {
                error("Nitter RSS returned verification challenge")
            }
            parseRssTimeline(body, fallbackHandle, host)
        }
    }

    private suspend fun fetchFxProfile(cleanHandle: String): Result<XUser> = runSuspendCatching {
        val req = Request.Builder()
            .url("https://api.fxtwitter.com/$cleanHandle")
            .header("User-Agent", "IlayForX/1.0 (+https://github.com/ilayforx)")
            .build()
        fxClient.newCall(req).awaitUse { resp ->
            if (!resp.isSuccessful) error("FxTwitter profile HTTP ${resp.code}")
            val root = JSONObject(resp.body.string())
            val u = root.optJSONObject("user") ?: error("Profile not found")
            parseFxUser(u)
        }
    }

    private suspend fun fetchFxTweet(cleanHandle: String, tweetId: String): Result<Tweet> = runSuspendCatching {
        val req = Request.Builder()
            .url("https://api.fxtwitter.com/$cleanHandle/status/$tweetId")
            .header("User-Agent", "IlayForX/1.0")
            .build()
        fxClient.newCall(req).awaitUse { resp ->
            if (!resp.isSuccessful) error("FxTwitter status HTTP ${resp.code}")
            val root = JSONObject(resp.body.string())
            val t = root.optJSONObject("tweet") ?: error("Tweet not found")
            parseFxTweet(t)
        }
    }

    private fun parseFxUser(u: JSONObject): XUser {
        val handle = u.optString("screen_name", "user")
        val followers = u.optLong("followers", -1L).takeIf { it >= 0L }
            ?: u.optLong("followers_count", 0L)
        val following = u.optLong("following", -1L).takeIf { it >= 0L }
            ?: u.optLong("friends_count", 0L)
        return XUser(
            id = u.optString("id", handle),
            handle = handle,
            displayName = u.optString("name", handle),
            avatarUrl = u.optString("avatar_url").replace("_normal", "_400x400"),
            bannerUrl = u.optString("banner_url"),
            bio = u.optString("description"),
            location = u.optString("location"),
            websiteUrl = u.optJSONObject("website")?.optString("url").orEmpty(),
            isVerified = u.optString("verification").isNotBlank() && u.optString("verification") != "null",
            followersCount = followers,
            followingCount = following,
            tweetsCount = u.optLong("tweets"),
            joinedLabel = u.optString("joined"),
        )
    }

    private fun parseFxTweet(t: JSONObject): Tweet {
        val id = t.optString("id")
        val authorObj = t.optJSONObject("author") ?: JSONObject()
        val author = parseFxUser(authorObj)
        val media = mutableListOf<MediaAttachment>()
        val mediaObj = t.optJSONObject("media")
        val photos = mediaObj?.optJSONArray("photos")
        if (photos != null) {
            for (i in 0 until photos.length()) {
                val p = photos.optJSONObject(i) ?: continue
                media.add(
                    MediaAttachment(
                        id = "$id-p$i",
                        type = MediaType.PHOTO,
                        url = p.optString("url"),
                        width = p.optInt("width", 1200),
                        height = p.optInt("height", 675),
                        altText = p.optString("altText"),
                    )
                )
            }
        }
        val videos = mediaObj?.optJSONArray("videos")
        if (videos != null) {
            for (i in 0 until videos.length()) {
                val v = videos.optJSONObject(i) ?: continue
                val (bestVideoUrl, dataSaverVideoUrl) = AdaptiveImageQualitySelector.pickVideoVariants(
                    v.optJSONArray("variants")
                )
                val resolvedBestUrl = bestVideoUrl ?: v.optString("url").takeIf { it.isNotBlank() }
                media.add(
                    MediaAttachment(
                        id = "$id-v$i",
                        type = if (v.optString("type") == "gif") MediaType.GIF else MediaType.VIDEO,
                        url = v.optString("thumbnail_url"),
                        thumbnailUrl = v.optString("thumbnail_url"),
                        videoUrl = resolvedBestUrl,
                        dataSaverVideoUrl = dataSaverVideoUrl,
                        width = v.optInt("width", 1200),
                        height = v.optInt("height", 675),
                    )
                )
            }
        }

        val poll = XPollParser.parsePublicPollJson(t.optJSONObject("poll"))

        val qtObj = t.optJSONObject("quote")
        val quoted = qtObj?.let { parseFxTweet(it) }?.let { qt ->
            QuotedTweet.fromTweet(qt)
        }

        val timestamp = t.optLong("created_timestamp", 0L).let { sec ->
            if (sec > 0L) sec * 1000L else XGraphqlParser.parseTwitterDate(t.optString("created_at"))
        }

        val fxArticle = t.optJSONObject("article")?.let { articleObj ->
            XGraphqlParser.parseArticleNode(articleObj, id, author.handle)
        }

        val rawFxText = t.optString("text")
        val matchedUrl = URL_REGEX.find(rawFxText)?.value?.takeIf {
            !it.contains("x.com/") && !it.contains("twitter.com/") && !it.contains("t.co/")
        }
        val fxLinkPreview = if (fxArticle == null) {
            matchedUrl?.let { link ->
                val dom = runCatching { java.net.URI(link).host?.removePrefix("www.").orEmpty() }.getOrDefault("")
                LinkPreview(url = link, displayUrl = dom.ifBlank { link }, domain = dom)
            }
        } else {
            null
        }
        val cleanedFxText = if (matchedUrl != null) rawFxText.replace(matchedUrl, "").trim() else rawFxText

        return Tweet(
            id = id,
            conversationId = id,
            author = author,
            text = cleanedFxText,
            createdAtEpochMs = timestamp,
            media = media,
            poll = poll,
            quotedTweet = quoted,
            quotedTweetId = quoted?.id,
            article = fxArticle,
            linkPreview = fxLinkPreview,
            replyToHandle = t.optString("replying_to").takeIf { it.isNotBlank() && it != "null" },
            replyToTweetId = t.optString("replying_to_status").takeIf { it.isNotBlank() && it != "null" },
            metrics = TweetMetrics(
                replies = t.optLong("replies"),
                reposts = t.optLong("retweets"),
                quotes = t.optLong("quotes"),
                likes = t.optLong("likes"),
                views = t.optLong("views"),
            ),
            lang = t.optString("lang"),
            sourceLabel = "FxTwitter Open API",
        )
    }

    private fun parseRssTimeline(xml: String, fallbackHandle: String, host: String): List<Tweet> {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))
        val tweets = mutableListOf<Tweet>()
        var inItem = false
        var title = ""
        var link = ""
        var pubDate = ""
        var creator = fallbackHandle

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase(Locale.US)) {
                        "item" -> {
                            inItem = true
                            title = ""
                            link = ""
                            pubDate = ""
                            creator = fallbackHandle
                        }
                        "title" -> if (inItem) title = parser.nextText()
                        "link" -> if (inItem) link = parser.nextText()
                        "pubdate" -> if (inItem) pubDate = parser.nextText()
                        "creator" -> if (inItem) creator = parser.nextText().removePrefix("@")
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true) && inItem) {
                        val id = STATUS_ID_REGEX.find(link)?.groupValues?.getOrNull(1)
                            ?: "rss_${title.hashCode()}"
                        val ts = runCatching { rfc822Format.get()?.parse(pubDate)?.time }.getOrNull()
                            ?: System.currentTimeMillis()
                        if (title.isNotBlank()) {
                            tweets.add(
                                Tweet(
                                    id = id,
                                    author = XUser(id = creator, handle = creator, displayName = "@$creator"),
                                    text = title.trim(),
                                    createdAtEpochMs = ts,
                                    sourceLabel = "Nitter RSS ($host)",
                                )
                            )
                        }
                        inItem = false
                    }
                }
            }
            eventType = parser.next()
        }
        return tweets
    }

    companion object {
        private const val PUBLIC_HANDLE_CACHE_TTL_MS = 3L * 60 * 1000L
        private const val PUBLIC_PROFILE_CACHE_TTL_MS = 2L * 60 * 1000L
        private const val DIRECTORY_REFRESH_TTL_MS = 15L * 60L * 1000L
        private const val DIRECTORY_FAILURE_BACKOFF_MS = 2L * 60L * 1000L
        private const val DIRECTORY_REFRESH_TIMEOUT_MS = 2_500L
        private val URL_REGEX = Regex("""https?://\S+""")
        private val STATUS_ID_REGEX = Regex("/status/(\\d+)")
    }
}
