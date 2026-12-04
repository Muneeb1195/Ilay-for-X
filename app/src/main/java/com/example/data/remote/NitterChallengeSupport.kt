package com.example.data.remote

import android.content.Context
import android.os.Process
import android.webkit.CookieManager
import androidx.core.content.edit
import com.squareup.moshi.JsonReader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Classification of Nitter / mirror HTML responses.
 */
sealed interface NitterChallengeDetection {
    data object None : NitterChallengeDetection

    data class AnubisPow(
        val id: String,
        val randomData: String,
        val difficulty: Int,
        val algorithm: String,
        val basePrefix: String,
    ) : NitterChallengeDetection

    data class MetaRefresh(
        val targetPathOrUrl: String,
        val delaySeconds: Int,
    ) : NitterChallengeDetection

    data class InteractiveCaptcha(
        val provider: String,
        val summary: String,
    ) : NitterChallengeDetection

    data class MirrorError(
        val isNotFound: Boolean,
        val summary: String,
    ) : NitterChallengeDetection
}

/**
 * Thrown when all eligible Nitter mirrors require human interaction (e.g. Cloudflare Turnstile,
 * hCaptcha, reCAPTCHA, or an extreme PoW threshold) so UI screens can surface a "Verify Mirror" CTA.
 */
class NitterInteractiveChallengeException(
    val mirrorBaseUrl: String,
    val targetUrl: String,
    val host: String,
    val reason: String,
) : IllegalStateException(reason)

fun Throwable.findNitterChallengeException(): NitterInteractiveChallengeException? {
    var cursor: Throwable? = this
    var depth = 0
    while (cursor != null && depth < 8) {
        if (cursor is NitterInteractiveChallengeException) return cursor
        cursor = cursor.cause
        depth++
    }
    return null
}

fun NitterInteractiveChallengeException.toVerificationRequest(): NitterVerificationRequest =
    NitterVerificationRequest(
        mirrorBaseUrl = mirrorBaseUrl,
        targetUrl = targetUrl,
        host = host,
        reason = reason,
    )

object NitterChallengeClassifier {
    private val CLOUDFLARE_MARKERS = arrayOf(
        "just a moment...",
        "cf-browser-verification",
        "cf-turnstile",
        "challenges.cloudflare.com",
        "/cdn-cgi/challenge-platform",
        "checking your browser before accessing",
        "verify you are human",
        "attention required! | cloudflare",
    )

    private val CAPTCHA_MARKERS = arrayOf(
        "hcaptcha.com/1/api.js",
        "g-recaptcha",
        "recaptcha/api.js",
        "frc-captcha",
        "friendly-challenge",
        "captcha-delivery",
        "px-captcha",
        "please complete the captcha",
    )

    private val ERROR_PANEL_REGEX = Regex(
        """<div[^>]*class="[^"]*error-panel[^"]*"[^>]*>(.*?)</div>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    fun classify(html: String, httpStatusCode: Int = 200): NitterChallengeDetection {
        if (html.isBlank()) {
            return if (httpStatusCode == 403 || httpStatusCode == 429) {
                NitterChallengeDetection.InteractiveCaptcha(
                    provider = "Bot Gate",
                    summary = "Mirror returned empty HTTP $httpStatusCode response",
                )
            } else {
                NitterChallengeDetection.MirrorError(
                    isNotFound = false,
                    summary = "Empty response from mirror (HTTP $httpStatusCode)",
                )
            }
        }

        // 1. Anubis Proof-of-Work script payload takes priority
        AnubisChallengeSolver.parseChallengeHtml(html)?.let { parsed ->
            return NitterChallengeDetection.AnubisPow(
                id = parsed.id,
                randomData = parsed.randomData,
                difficulty = parsed.difficulty,
                algorithm = parsed.algorithm,
                basePrefix = parsed.basePrefix,
            )
        }

        // 2. Meta-refresh Anubis / clearance redirect (if no real timeline/profile markup is present)
        val hasNitterMarkup = html.contains("""class="timeline-item"""") ||
            html.contains("""class="profile-card"""") ||
            html.contains("""class="main-tweet"""")
        if (!hasNitterMarkup) {
            AnubisChallengeSolver.parseMetaRefresh(html)?.let { meta ->
                return NitterChallengeDetection.MetaRefresh(
                    targetPathOrUrl = meta.first,
                    delaySeconds = meta.second,
                )
            }
        }

        val headLower = html.take(12_000).lowercase(Locale.US)

        // 3. Cloudflare Turnstile / Waiting Room / interactive CAPTCHA gates
        if (CLOUDFLARE_MARKERS.any { headLower.contains(it) }) {
            return NitterChallengeDetection.InteractiveCaptcha(
                provider = "Cloudflare",
                summary = "Cloudflare human verification required",
            )
        }
        if (CAPTCHA_MARKERS.any { headLower.contains(it) }) {
            return NitterChallengeDetection.InteractiveCaptcha(
                provider = "CAPTCHA",
                summary = "Interactive CAPTCHA verification required",
            )
        }
        if (headLower.contains("making sure you're not a bot") ||
            (headLower.contains("anubis") && (
                headLower.contains("proof of work") ||
                    headLower.contains("proof-of-work") ||
                    headLower.contains("challenge")
                ))
        ) {
            // Anubis screen without parseable JSON payload -> escalate to WebView
            return NitterChallengeDetection.InteractiveCaptcha(
                provider = "Anubis",
                summary = "Anubis verification required",
            )
        }

        // 4. Nitter error panel (distinguish permanent 404 "not found" from rate limits / blocks)
        val panelMatch = ERROR_PANEL_REGEX.find(html.take(16_000))
        if (panelMatch != null || html.contains("""class="error-panel"""")) {
            val panelText = panelMatch?.groupValues?.getOrNull(1)
                ?.replace(Regex("<[^>]+>"), " ")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                .orEmpty()
            val panelLower = panelText.lowercase(Locale.US)
            val isNotFound = panelLower.contains("not found") ||
                panelLower.contains("no items found") ||
                panelLower.contains("doesn't exist") ||
                panelLower.contains("account suspended") ||
                panelLower.contains("has been suspended")
            val isRateOrBlock = panelLower.contains("rate limit") ||
                panelLower.contains("too many requests") ||
                panelLower.contains("blocked") ||
                panelLower.contains("captcha") ||
                panelLower.contains("try again")
            return if (!isRateOrBlock && isNotFound) {
                NitterChallengeDetection.MirrorError(
                    isNotFound = true,
                    summary = panelText.ifBlank { "Requested X content not found on mirror" },
                )
            } else {
                NitterChallengeDetection.MirrorError(
                    isNotFound = false,
                    summary = panelText.ifBlank { "Mirror returned a temporary error" },
                )
            }
        }

        if (httpStatusCode == 403 || httpStatusCode == 429) {
            return NitterChallengeDetection.InteractiveCaptcha(
                provider = if (httpStatusCode == 429) "Rate Limit" else "Mirror Gate",
                summary = "Mirror returned HTTP $httpStatusCode",
            )
        }

        return NitterChallengeDetection.None
    }
}

data class AnubisParsedChallenge(
    val id: String,
    val randomData: String,
    val difficulty: Int,
    val algorithm: String,
    val basePrefix: String,
)

data class AnubisSolution(
    val nonce: Long,
    val hashHex: String,
    val elapsedTimeMs: Long,
)

object AnubisChallengeSolver {
    const val MAX_AUTO_DIFFICULTY = 6
    const val MAX_SOLVE_DURATION_MS = 12_000L
    internal const val SOLVER_THREAD_PREFIX = "Ilay-Anubis-PoW-"

    private val solverThreadCounter = AtomicInteger(1)

    /**
     * Dedicated serialized low-priority background [CoroutineDispatcher] for CPU-bound SHA-256
     * Hashcash solving. Keeps `Dispatchers.Main` and `Dispatchers.Default` free for UI composition,
     * animations, and timeline rendering, and automatically reclaims its idle thread after 30s.
     */
    val solverDispatcher: CoroutineDispatcher by lazy {
        ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
        ) { runnable ->
            Thread(
                {
                    runCatching {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    }
                    runnable.run()
                },
                "$SOLVER_THREAD_PREFIX${solverThreadCounter.getAndIncrement()}",
            ).apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }.apply {
            allowCoreThreadTimeOut(true)
        }.asCoroutineDispatcher()
    }

    private val ANUBIS_CHALLENGE_SCRIPT_REGEX = Regex(
        """<script[^>]*id=["']anubis_challenge["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val ANUBIS_BASE_PREFIX_REGEX = Regex(
        """<script[^>]*id=["']anubis_base_prefix["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val META_REFRESH_REGEX = Regex(
        """<meta[^>]*http-equiv=["']refresh["'][^>]*content=["']([^"']+)["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val META_REFRESH_URL_ALT_REGEX = Regex(
        """<meta[^>]*content=["']([^"']+)["'][^>]*http-equiv=["']refresh["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun parseChallengeHtml(html: String): AnubisParsedChallenge? {
        val scriptMatch = ANUBIS_CHALLENGE_SCRIPT_REGEX.find(html) ?: return null
        val rawJson = scriptMatch.groupValues.getOrNull(1)?.trim().orEmpty()
        if (rawJson.isBlank()) return null

        val basePrefix = ANUBIS_BASE_PREFIX_REGEX.find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?.removeSurrounding("\"")
            ?.removeSuffix("/")
            .orEmpty()

        return runCatching {
            val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
            reader.isLenient = true
            var id = ""
            var randomData = ""
            var difficulty = 4
            var algorithm = "fast"
            var nestedChallengeDiff: Int? = null
            var nestedChallengeMethod: String? = null

            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "rules" -> {
                        if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "difficulty" -> {
                                        if (reader.peek() == JsonReader.Token.NUMBER) {
                                            difficulty = reader.nextInt()
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    "algorithm" -> {
                                        if (reader.peek() == JsonReader.Token.STRING) {
                                            algorithm = reader.nextString().ifBlank { algorithm }
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    "challenge" -> {
                        when (reader.peek()) {
                            JsonReader.Token.BEGIN_OBJECT -> {
                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "id" -> {
                                            if (reader.peek() == JsonReader.Token.STRING) {
                                                id = reader.nextString().trim()
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        "randomData", "random_data" -> {
                                            if (reader.peek() == JsonReader.Token.STRING) {
                                                randomData = reader.nextString().trim()
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        "difficulty" -> {
                                            if (reader.peek() == JsonReader.Token.NUMBER) {
                                                nestedChallengeDiff = reader.nextInt()
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        "method" -> {
                                            if (reader.peek() == JsonReader.Token.STRING) {
                                                nestedChallengeMethod = reader.nextString().trim()
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()
                            }
                            JsonReader.Token.STRING -> {
                                randomData = reader.nextString().trim()
                            }
                            else -> reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()

            if (nestedChallengeDiff != null && nestedChallengeDiff > 0) {
                difficulty = nestedChallengeDiff
            }
            if (!nestedChallengeMethod.isNullOrBlank()) {
                algorithm = nestedChallengeMethod
            }

            if (randomData.isBlank()) return null
            difficulty = if (algorithm.equals("metarefresh", ignoreCase = true)) {
                difficulty.coerceAtLeast(0)
            } else {
                difficulty.coerceAtLeast(1)
            }

            AnubisParsedChallenge(
                id = id,
                randomData = randomData,
                difficulty = difficulty,
                algorithm = algorithm.lowercase(Locale.US),
                basePrefix = basePrefix,
            )
        }.getOrNull()
    }

    /**
     * Parses `<meta http-equiv="refresh" content="2;url=...">` returning `targetUrl to delaySeconds`.
     */
    fun parseMetaRefresh(html: String): Pair<String, Int>? {
        val content = META_REFRESH_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: META_REFRESH_URL_ALT_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: return null
        val parts = content.split(";", limit = 2)
        val delay = parts.firstOrNull()?.trim()?.toIntOrNull()?.coerceIn(0, 10) ?: 1
        val urlPart = parts.getOrNull(1)?.trim() ?: return null
        val eqIdx = urlPart.indexOf('=')
        if (eqIdx < 0) return null
        val key = urlPart.substring(0, eqIdx).trim()
        if (!key.equals("url", ignoreCase = true)) return null
        val urlValue = urlPart.substring(eqIdx + 1)
            .trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .replace("&amp;", "&")
        return urlValue.takeIf { it.isNotBlank() }?.let { it to delay }
    }

    /**
     * Zero-allocation per-iteration SHA-256 Hashcash solver. Executes on the dedicated low-priority
     * [solverDispatcher] background thread with a pre-allocated digest output buffer, cooperative
     * coroutine yielding, and strict difficulty/time caps so UI frames stay smooth.
     */
    suspend fun solveProofOfWork(
        randomData: String,
        difficulty: Int,
        maxDurationMs: Long = MAX_SOLVE_DURATION_MS,
        maxIterations: Long = 20_000_000L,
        dispatcher: CoroutineDispatcher = solverDispatcher,
    ): AnubisSolution? = withContext(dispatcher) {
        if (difficulty <= 0 || difficulty > MAX_AUTO_DIFFICULTY) return@withContext null
        val startedMs = System.currentTimeMillis()
        val digest = MessageDigest.getInstance("SHA-256")
        val prefixBytes = randomData.toByteArray(StandardCharsets.UTF_8)
        val buffer = ByteArray(prefixBytes.size + 24)
        System.arraycopy(prefixBytes, 0, buffer, 0, prefixBytes.size)
        val hashOut = ByteArray(digest.digestLength)

        val fullZeroBytes = difficulty / 2
        val hasHalfZeroByte = (difficulty and 1) == 1
        val coroutineCtx = currentCoroutineContext()

        var nonce = 0L
        while (nonce < maxIterations) {
            if ((nonce and 4095L) == 0L) {
                coroutineCtx.ensureActive()
                if (System.currentTimeMillis() - startedMs > maxDurationMs) {
                    return@withContext null
                }
                if (nonce > 0L && (nonce and 32_767L) == 0L) {
                    yield()
                }
            }

            val nonceLen = writeAsciiLong(nonce, buffer, prefixBytes.size)
            digest.reset()
            digest.update(buffer, 0, prefixBytes.size + nonceLen)
            digest.digest(hashOut, 0, hashOut.size)

            if (hasLeadingZeroHexNibbles(hashOut, fullZeroBytes, hasHalfZeroByte)) {
                val elapsed = max(1L, System.currentTimeMillis() - startedMs)
                return@withContext AnubisSolution(
                    nonce = nonce,
                    hashHex = toLowerHex(hashOut),
                    elapsedTimeMs = elapsed,
                )
            }
            nonce++
        }
        null
    }

    fun buildPassChallengeUrl(
        originUrl: String,
        challenge: AnubisParsedChallenge,
        solution: AnubisSolution,
        redirectUrl: String,
    ): String {
        val origin = originUrl.trimEnd('/')
        val prefix = challenge.basePrefix.let { p ->
            when {
                p.isBlank() -> ""
                p.startsWith("/") -> p.trimEnd('/')
                else -> "/${p.trimEnd('/')}"
            }
        }
        val params = buildList {
            if (challenge.id.isNotBlank()) {
                add("id=${urlEncode(challenge.id)}")
            }
            add("response=${urlEncode(solution.hashHex)}")
            add("nonce=${solution.nonce}")
            add("elapsedTime=${solution.elapsedTimeMs}")
            add("redir=${urlEncode(redirectUrl)}")
        }
        return "$origin$prefix/.within.website/x/cmd/anubis/api/pass-challenge?${params.joinToString("&")}"
    }

    internal fun hasLeadingZeroHexNibbles(
        hash: ByteArray,
        fullZeroBytes: Int,
        hasHalfZeroByte: Boolean,
    ): Boolean {
        for (i in 0 until fullZeroBytes) {
            if (hash[i].toInt() != 0) return false
        }
        if (hasHalfZeroByte && (hash[fullZeroBytes].toInt() and 0xF0) != 0) {
            return false
        }
        return true
    }

    private fun writeAsciiLong(value: Long, out: ByteArray, offset: Int): Int {
        if (value == 0L) {
            out[offset] = '0'.code.toByte()
            return 1
        }
        var v = value
        var len = 0
        while (v > 0L) {
            v /= 10L
            len++
        }
        v = value
        for (i in len - 1 downTo 0) {
            out[offset + i] = ('0'.code + (v % 10L).toInt()).toByte()
            v /= 10L
        }
        return len
    }

    private fun toLowerHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val b = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[b ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[b and 0x0F]
        }
        return String(chars)
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8")
}

/**
 * Isolated host-scoped [CookieJar] strictly for Nitter mirrors so X session cookies (`auth_token`/`ct0`)
 * are never mixed with mirror clearance cookies (`techaro.lol-anubis-auth`, `cf_clearance`, etc.).
 *
 * Accepts nullable [context] so unit tests run directly on the JVM without Android dependencies.
 */
class NitterCookieStore(
    context: Context? = null,
) : CookieJar {

    private data class StoredCookie(
        val name: String,
        val value: String,
        val domain: String,
        val path: String,
        val expiresAtMs: Long,
        val secure: Boolean,
        val httpOnly: Boolean,
        val hostOnly: Boolean,
    ) {
        fun matches(url: HttpUrl, nowMs: Long): Boolean {
            if (expiresAtMs <= nowMs) return false
            if (secure && !url.isHttps) return false
            val host = url.host.lowercase(Locale.US)
            val domainMatches = if (hostOnly) {
                host == domain
            } else {
                host == domain || host.endsWith(".$domain")
            }
            if (!domainMatches) return false
            val urlPath = url.encodedPath.ifBlank { "/" }
            return urlPath == path || (path == "/" || urlPath.startsWith(if (path.endsWith("/")) path else "$path/"))
        }

        fun toOkHttpCookie(): Cookie = Cookie.Builder()
            .name(name)
            .value(value)
            .apply {
                if (hostOnly) hostOnlyDomain(domain) else domain(domain)
                path(path)
                expiresAt(expiresAtMs)
                if (secure) secure()
                if (httpOnly) httpOnly()
            }
            .build()

        fun toJson(): JSONObject = JSONObject()
            .put("name", name)
            .put("value", value)
            .put("domain", domain)
            .put("path", path)
            .put("expiresAtMs", expiresAtMs)
            .put("secure", secure)
            .put("httpOnly", httpOnly)
            .put("hostOnly", hostOnly)

        companion object {
            fun fromJson(obj: JSONObject): StoredCookie? {
                val name = obj.optString("name").trim()
                val domain = obj.optString("domain").trim().lowercase(Locale.US)
                if (name.isBlank() || domain.isBlank()) return null
                return StoredCookie(
                    name = name,
                    value = obj.optString("value", ""),
                    domain = domain,
                    path = obj.optString("path", "/").ifBlank { "/" },
                    expiresAtMs = obj.optLong("expiresAtMs", 0L),
                    secure = obj.optBoolean("secure", true),
                    httpOnly = obj.optBoolean("httpOnly", false),
                    hostOnly = obj.optBoolean("hostOnly", false),
                )
            }
        }
    }

    private val prefs = context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val cookiesByKey = LinkedHashMap<String, StoredCookie>()

    private val _totalCookieCount = MutableStateFlow(0)
    val totalCookieCount: StateFlow<Int> = _totalCookieCount.asStateFlow()

    init {
        loadFromPrefs()
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            for (cookie in cookies) {
                val cleanDomain = cookie.domain.lowercase(Locale.US).trimStart('.')
                if (cleanDomain.isBlank() || isBlockedXDomain(cleanDomain)) continue
                val key = cookieKey(cookie.name, cleanDomain, cookie.path)
                val isDeletion = cookie.value.isEmpty() || (cookie.persistent && cookie.expiresAt <= now)
                if (isDeletion) {
                    cookiesByKey.remove(key)
                } else {
                    val effectiveExpiry = if (cookie.persistent) {
                        cookie.expiresAt
                    } else {
                        // Retain session clearance cookies across requests for up to 12 hours
                        now + SESSION_COOKIE_TTL_MS
                    }
                    cookiesByKey[key] = StoredCookie(
                        name = cookie.name,
                        value = cookie.value,
                        domain = cleanDomain,
                        path = cookie.path.ifBlank { "/" },
                        expiresAtMs = effectiveExpiry,
                        secure = cookie.secure,
                        httpOnly = cookie.httpOnly,
                        hostOnly = cookie.hostOnly,
                    )
                }
            }
            pruneExpiredLocked(now)
            persistLocked()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val expiredRemoved = pruneExpiredLocked(now)
            if (expiredRemoved) persistLocked()
            return cookiesByKey.values
                .filter { it.matches(url, now) }
                .map { it.toOkHttpCookie() }
        }
    }

    /**
     * Imports semicolon-separated cookie header strings (e.g. from `android.webkit.CookieManager.getCookie`)
     * into [url]'s host scope. Returns the number of cookies imported.
     */
    fun importRawCookieHeader(url: String, cookieHeader: String?): Int {
        val httpUrl = url.toHttpUrlOrNull() ?: return 0
        val parsed = parseCookieHeader(cookieHeader)
        if (parsed.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val host = httpUrl.host.lowercase(Locale.US)
        if (isBlockedXDomain(host)) return 0

        synchronized(lock) {
            for ((name, value) in parsed) {
                val key = cookieKey(name, host, "/")
                cookiesByKey[key] = StoredCookie(
                    name = name,
                    value = value,
                    domain = host,
                    path = "/",
                    expiresAtMs = now + WEBVIEW_CLEARANCE_TTL_MS,
                    secure = httpUrl.isHttps,
                    httpOnly = false,
                    hostOnly = false,
                )
            }
            pruneExpiredLocked(now)
            persistLocked()
        }
        return parsed.size
    }

    fun importFromWebViewCookieManager(url: String): Int {
        val raw = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        return importRawCookieHeader(url, raw)
    }

    fun exportToWebViewCookieManager(baseUrl: String) {
        val httpUrl = baseUrl.toHttpUrlOrNull() ?: return
        val matching = loadForRequest(httpUrl)
        if (matching.isEmpty()) return
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            matching.forEach { cookie ->
                val attr = buildString {
                    append("${cookie.name}=${cookie.value}; Path=${cookie.path}; Domain=${cookie.domain}")
                    if (cookie.secure) append("; Secure")
                }
                cm.setCookie(baseUrl, attr)
            }
            cm.flush()
        }
    }

    fun hasClearanceCookieForUrl(url: String): Boolean {
        val httpUrl = url.toHttpUrlOrNull() ?: return false
        return loadForRequest(httpUrl).any { cookie ->
            val lower = cookie.name.lowercase(Locale.US)
            lower.contains("anubis") ||
                lower == "cf_clearance" ||
                lower.contains("clearance") ||
                lower == "__cf_bm"
        }
    }

    fun cookieCountForHost(hostOrUrl: String): Int {
        val host = extractHost(hostOrUrl) ?: return 0
        val now = System.currentTimeMillis()
        synchronized(lock) {
            return cookiesByKey.values.count {
                it.expiresAtMs > now && (host == it.domain || host.endsWith(".${it.domain}"))
            }
        }
    }

    fun clearHost(hostOrUrl: String) {
        val host = extractHost(hostOrUrl) ?: return
        synchronized(lock) {
            val iterator = cookiesByKey.entries.iterator()
            var changed = false
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                if (host == entry.domain || host.endsWith(".${entry.domain}")) {
                    iterator.remove()
                    changed = true
                }
            }
            if (changed) persistLocked()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            cookiesByKey.clear()
            persistLocked()
        }
    }

    private fun loadFromPrefs() {
        val raw = prefs?.getString(KEY_COOKIES_JSON, null) ?: return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val item = StoredCookie.fromJson(obj) ?: continue
                    if (item.expiresAtMs > now && !isBlockedXDomain(item.domain)) {
                        cookiesByKey[cookieKey(item.name, item.domain, item.path)] = item
                    }
                }
            }
            _totalCookieCount.value = cookiesByKey.size
        }
    }

    private fun pruneExpiredLocked(nowMs: Long): Boolean {
        var removed = false
        val iter = cookiesByKey.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.expiresAtMs <= nowMs) {
                iter.remove()
                removed = true
            }
        }
        return removed
    }

    private fun persistLocked() {
        _totalCookieCount.value = cookiesByKey.size
        val prefsRef = prefs ?: return
        val arr = JSONArray()
        cookiesByKey.values.forEach { arr.put(it.toJson()) }
        prefsRef.edit { putString(KEY_COOKIES_JSON, arr.toString()) }
    }

    companion object {
        private const val PREFS_NAME = "ilay_nitter_cookies"
        private const val KEY_COOKIES_JSON = "cookies_json"
        private const val SESSION_COOKIE_TTL_MS = 12L * 60L * 60L * 1000L
        private const val WEBVIEW_CLEARANCE_TTL_MS = 24L * 60L * 60L * 1000L

        fun parseCookieHeader(rawHeader: String?): Map<String, String> {
            if (rawHeader.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            rawHeader.split(";").forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val name = part.substring(0, idx).trim()
                    val value = part.substring(idx + 1).trim()
                    if (name.isNotBlank() && value.isNotBlank()) {
                        out[name] = value
                    }
                }
            }
            return out
        }

        private fun cookieKey(name: String, domain: String, path: String): String =
            "$domain|$path|$name"

        private fun isBlockedXDomain(domain: String): Boolean =
            domain == "x.com" ||
                domain.endsWith(".x.com") ||
                domain == "twitter.com" ||
                domain.endsWith(".twitter.com")

        private fun extractHost(hostOrUrl: String): String? {
            val trimmed = hostOrUrl.trim()
            if (trimmed.isBlank()) return null
            return if (trimmed.contains("://")) {
                runCatching { URI(trimmed).host?.lowercase(Locale.US) }.getOrNull()
            } else {
                trimmed.lowercase(Locale.US)
            }
        }
    }
}

enum class MirrorHealthStatus {
    HEALTHY,
    COOLDOWN,
    INTERACTIVE_REQUIRED,
}

data class DiscoveredMirrorEntry(
    val baseUrl: String,
    val uptimePercent: Double = 0.0,
    val hasRss: Boolean = false,
    val latencyMs: Long = Long.MAX_VALUE,
)

/**
 * Pure-Kotlin JSON parsers for live public Nitter instance health directories
 * (`https://status.d420.de/api/v1/instances` and `libredirect/instances/data.json`).
 * Filters out suspended/defunct hosts (`nitter.net`, `xcancel.com`), bad/unhealthy mirrors,
 * and onion/i2p addresses, ranking 95%+ uptime RSS-enabled mirrors first.
 */
object NitterInstanceDirectoryParser {
    const val HIGH_UPTIME_THRESHOLD_PERCENT = 95.0
    const val STATUS_D420_API_URL = "https://status.d420.de/api/v1/instances"
    const val LIBREDIRECT_INSTANCES_URL =
        "https://raw.githubusercontent.com/libredirect/instances/main/data.json"

    private val KNOWN_DEFUNCT_HOSTS = setOf(
        "nitter.net",
        "xcancel.com",
    )

    fun isDefunctHost(host: String): Boolean {
        val clean = host.lowercase(Locale.US).removePrefix("www.")
        return clean in KNOWN_DEFUNCT_HOSTS || clean.endsWith(".onion") || clean.endsWith(".i2p")
    }

    fun normalizePublicHttpsMirror(rawUrlOrDomain: String): String? {
        val trimmed = rawUrlOrDomain.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val candidate = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val parsed = candidate.toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase(Locale.US)
        if (host.isBlank() || isDefunctHost(host)) return null
        return "https://$host"
    }

    fun parseStatusD420Json(json: String): List<DiscoveredMirrorEntry> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val reader = JsonReader.of(Buffer().writeUtf8(json))
            reader.isLenient = true
            val entries = mutableListOf<DiscoveredMirrorEntry>()
            when (reader.peek()) {
                JsonReader.Token.BEGIN_ARRAY -> readHostArray(reader, entries)
                JsonReader.Token.BEGIN_OBJECT -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "hosts", "instances", "data" -> {
                                if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                                    readHostArray(reader, entries)
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                else -> Unit
            }
            dedupeAndRank(entries)
        }.getOrDefault(emptyList())
    }

    fun parseLibRedirectJson(json: String): List<DiscoveredMirrorEntry> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val reader = JsonReader.of(Buffer().writeUtf8(json))
            reader.isLenient = true
            val entries = mutableListOf<DiscoveredMirrorEntry>()
            if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                reader.beginObject()
                while (reader.hasNext()) {
                    if (reader.nextName() == "nitter" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            if (reader.nextName() == "clearnet" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    if (reader.peek() == JsonReader.Token.STRING) {
                                        val normalized = normalizePublicHttpsMirror(reader.nextString())
                                        if (normalized != null) {
                                            entries += DiscoveredMirrorEntry(
                                                baseUrl = normalized,
                                                uptimePercent = 0.0,
                                                hasRss = false,
                                            )
                                        }
                                    } else {
                                        reader.skipValue()
                                    }
                                }
                                reader.endArray()
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                    } else {
                        reader.skipValue()
                    }
                }
                reader.endObject()
            }
            dedupeAndRank(entries)
        }.getOrDefault(emptyList())
    }

    fun dedupeAndRank(entries: List<DiscoveredMirrorEntry>): List<DiscoveredMirrorEntry> {
        val byBase = LinkedHashMap<String, DiscoveredMirrorEntry>()
        for (entry in entries) {
            val normalized = normalizePublicHttpsMirror(entry.baseUrl) ?: continue
            val existing = byBase[normalized]
            val candidate = entry.copy(baseUrl = normalized)
            if (existing == null || candidate.uptimePercent > existing.uptimePercent) {
                byBase[normalized] = candidate
            }
        }
        return byBase.values.sortedWith(
            compareByDescending<DiscoveredMirrorEntry> { it.uptimePercent >= HIGH_UPTIME_THRESHOLD_PERCENT }
                .thenByDescending { it.uptimePercent }
                .thenByDescending { it.hasRss }
                .thenBy { it.latencyMs }
        )
    }

    private fun readHostArray(reader: JsonReader, out: MutableList<DiscoveredMirrorEntry>) {
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                readHostObject(reader)?.let(out::add)
            } else {
                reader.skipValue()
            }
        }
        reader.endArray()
    }

    private fun readHostObject(reader: JsonReader): DiscoveredMirrorEntry? {
        var domain = ""
        var healthy = true
        var isBadHost = false
        var hasRss = false
        var uptime: Double? = null
        var uptime30d: Double? = null
        var uptimeAll: Double? = null
        var latencyMs = Long.MAX_VALUE

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "domain", "host", "url", "instance" -> {
                    if (reader.peek() == JsonReader.Token.STRING) {
                        val v = reader.nextString().trim()
                        if (v.isNotBlank()) domain = v
                    } else {
                        reader.skipValue()
                    }
                }
                "healthy" -> {
                    healthy = readLenientBoolean(reader, defaultValue = true)
                }
                "status" -> {
                    if (reader.peek() == JsonReader.Token.STRING) {
                        val s = reader.nextString().trim().lowercase(Locale.US)
                        if (s.isNotBlank() && s !in setOf("up", "healthy", "ok", "online")) {
                            healthy = false
                        }
                    } else {
                        reader.skipValue()
                    }
                }
                "is_bad_host", "bad_host" -> {
                    isBadHost = readLenientBoolean(reader, defaultValue = false)
                }
                "rss" -> {
                    hasRss = readLenientBoolean(reader, defaultValue = false)
                }
                "uptime", "uptime_percentage", "uptime_3h" -> {
                    readPercentNumber(reader)?.let { uptime = it }
                }
                "uptime_30d", "uptime30d" -> {
                    readPercentNumber(reader)?.let { uptime30d = it }
                }
                "uptime_all", "uptimeAll" -> {
                    readPercentNumber(reader)?.let { uptimeAll = it }
                }
                "ping", "latency", "response_time", "ping_avg" -> {
                    readLongNumber(reader)?.let { latencyMs = it.coerceAtLeast(1L) }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (!healthy || isBadHost) return null
        val normalized = normalizePublicHttpsMirror(domain) ?: return null
        val effectiveUptime = uptime30d ?: uptime ?: uptimeAll ?: 0.0
        return DiscoveredMirrorEntry(
            baseUrl = normalized,
            uptimePercent = effectiveUptime.coerceIn(0.0, 100.0),
            hasRss = hasRss,
            latencyMs = latencyMs,
        )
    }

    private fun readLenientBoolean(reader: JsonReader, defaultValue: Boolean): Boolean =
        when (reader.peek()) {
            JsonReader.Token.BOOLEAN -> reader.nextBoolean()
            JsonReader.Token.NUMBER -> reader.nextInt() != 0
            JsonReader.Token.STRING -> reader.nextString().trim().equals("true", ignoreCase = true)
            else -> {
                reader.skipValue()
                defaultValue
            }
        }

    private fun readPercentNumber(reader: JsonReader): Double? =
        when (reader.peek()) {
            JsonReader.Token.NUMBER -> {
                val raw = reader.nextDouble()
                if (raw > 0.0 && raw <= 1.0) raw * 100.0 else raw
            }
            JsonReader.Token.STRING -> {
                val raw = reader.nextString().trim().removeSuffix("%").toDoubleOrNull()
                if (raw != null && raw > 0.0 && raw <= 1.0) raw * 100.0 else raw
            }
            else -> {
                reader.skipValue()
                null
            }
        }

    private fun readLongNumber(reader: JsonReader): Long? =
        when (reader.peek()) {
            JsonReader.Token.NUMBER -> reader.nextDouble().toLong()
            JsonReader.Token.STRING -> reader.nextString().trim().removeSuffix("ms").toDoubleOrNull()?.toLong()
            else -> {
                reader.skipValue()
                null
            }
        }
}

data class MirrorHealthRecord(
    val baseUrl: String,
    val status: MirrorHealthStatus = MirrorHealthStatus.HEALTHY,
    val cooldownUntilMs: Long = 0L,
    val lastReason: String = "",
)

/**
 * Coordinates mirror selection, health cooldowns, live directory discovery (95%+ uptime mirrors
 * from `status.d420.de` / `libredirect`), and auto-fallback across curated Nitter mirrors.
 */
class NitterMirrorCoordinator {
    private val stateByHost = ConcurrentHashMap<String, MirrorHealthRecord>()

    @Volatile
    private var discoveredMirrors: List<DiscoveredMirrorEntry> = emptyList()

    private val _activeMirrorBaseUrl = MutableStateFlow(NitterHtmlParser.DEFAULT_NITTER_BASE_URL)
    val activeMirrorBaseUrl: StateFlow<String> = _activeMirrorBaseUrl.asStateFlow()

    private val _cooldownMirrorCount = MutableStateFlow(0)
    val cooldownMirrorCount: StateFlow<Int> = _cooldownMirrorCount.asStateFlow()

    private val _discoveredMirrorCount = MutableStateFlow(0)
    val discoveredMirrorCount: StateFlow<Int> = _discoveredMirrorCount.asStateFlow()

    fun updateDiscoveredMirrors(entries: List<DiscoveredMirrorEntry>) {
        val ranked = NitterInstanceDirectoryParser.dedupeAndRank(entries)
        discoveredMirrors = ranked
        _discoveredMirrorCount.value = ranked.size
    }

    fun orderedCandidateUrls(
        customProxyBaseUrl: String,
        autoFallbackEnabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): List<String> {
        val primary = NitterHtmlParser.normalizeBaseUrl(customProxyBaseUrl)
        if (!autoFallbackEnabled) {
            return listOf(primary)
        }

        val hasCustomPin = customProxyBaseUrl.trim().isNotBlank()
        val liveMirrors = discoveredMirrors
        val highUptimeLive = liveMirrors.filter {
            it.uptimePercent >= NitterInstanceDirectoryParser.HIGH_UPTIME_THRESHOLD_PERCENT
        }
        val otherLive = liveMirrors.filter {
            it.uptimePercent < NitterInstanceDirectoryParser.HIGH_UPTIME_THRESHOLD_PERCENT
        }

        val pool = LinkedHashSet<String>()
        if (hasCustomPin && isEligible(primary, nowMs)) {
            pool.add(primary)
        }

        val sticky = _activeMirrorBaseUrl.value.takeIf {
            it.isNotBlank() && !NitterInstanceDirectoryParser.isDefunctHost(hostOf(it))
        }
        if (sticky != null && isEligible(sticky, nowMs)) {
            pool.add(sticky)
        }

        // Prioritize live 95%+ uptime mirrors verified by status.d420.de
        for (entry in highUptimeLive) {
            if (isEligible(entry.baseUrl, nowMs)) {
                pool.add(entry.baseUrl)
            }
        }

        if (isEligible(primary, nowMs)) {
            pool.add(primary)
        }
        for (mirror in DEFAULT_MIRRORS) {
            if (isEligible(mirror, nowMs)) {
                pool.add(mirror)
            }
        }
        for (entry in otherLive) {
            if (isEligible(entry.baseUrl, nowMs)) {
                pool.add(entry.baseUrl)
            }
        }

        // If every mirror is currently in cooldown or marked interactive, keep primary + discovered + defaults as fallback tail
        if (pool.isEmpty()) {
            pool.add(primary)
            liveMirrors.forEach { pool.add(it.baseUrl) }
            DEFAULT_MIRRORS.forEach { pool.add(it) }
        }
        return pool.toList()
    }

    fun pickPreferredMirrorForSettings(customProxyBaseUrl: String): String {
        val current = _activeMirrorBaseUrl.value
        val normalizedCustom = customProxyBaseUrl.trim()
        return if (normalizedCustom.isNotBlank()) {
            NitterHtmlParser.normalizeBaseUrl(normalizedCustom)
        } else {
            current.ifBlank { NitterHtmlParser.DEFAULT_NITTER_BASE_URL }
        }
    }

    fun markHealthy(baseUrl: String, nowMs: Long = System.currentTimeMillis()) {
        val normalized = NitterHtmlParser.normalizeBaseUrl(baseUrl)
        val host = hostOf(normalized)
        stateByHost[host] = MirrorHealthRecord(
            baseUrl = normalized,
            status = MirrorHealthStatus.HEALTHY,
            cooldownUntilMs = 0L,
            lastReason = "",
        )
        _activeMirrorBaseUrl.value = normalized
        refreshCooldownCount(nowMs)
    }

    fun markTemporaryFailure(
        baseUrl: String,
        reason: String,
        cooldownMs: Long = DEFAULT_FAILURE_COOLDOWN_MS,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val normalized = NitterHtmlParser.normalizeBaseUrl(baseUrl)
        val host = hostOf(normalized)
        stateByHost[host] = MirrorHealthRecord(
            baseUrl = normalized,
            status = MirrorHealthStatus.COOLDOWN,
            cooldownUntilMs = nowMs + cooldownMs,
            lastReason = reason,
        )
        if (_activeMirrorBaseUrl.value == normalized) {
            val nextHealthy = findNextHealthyMirror(excluding = normalized, nowMs = nowMs)
            if (nextHealthy != null) {
                _activeMirrorBaseUrl.value = nextHealthy
            }
        }
        refreshCooldownCount(nowMs)
    }

    fun markInteractiveRequired(
        baseUrl: String,
        reason: String,
        cooldownMs: Long = INTERACTIVE_COOLDOWN_MS,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val normalized = NitterHtmlParser.normalizeBaseUrl(baseUrl)
        val host = hostOf(normalized)
        stateByHost[host] = MirrorHealthRecord(
            baseUrl = normalized,
            status = MirrorHealthStatus.INTERACTIVE_REQUIRED,
            cooldownUntilMs = nowMs + cooldownMs,
            lastReason = reason,
        )
        if (_activeMirrorBaseUrl.value == normalized) {
            val nextHealthy = findNextHealthyMirror(excluding = normalized, nowMs = nowMs)
            if (nextHealthy != null) {
                _activeMirrorBaseUrl.value = nextHealthy
            }
        }
        refreshCooldownCount(nowMs)
    }

    fun clearHostState(baseUrl: String, nowMs: Long = System.currentTimeMillis()) {
        val normalized = NitterHtmlParser.normalizeBaseUrl(baseUrl)
        stateByHost.remove(hostOf(normalized))
        _activeMirrorBaseUrl.value = normalized
        refreshCooldownCount(nowMs)
    }

    fun clearAllHealth(primaryBaseUrl: String = NitterHtmlParser.DEFAULT_NITTER_BASE_URL) {
        stateByHost.clear()
        _activeMirrorBaseUrl.value = NitterHtmlParser.normalizeBaseUrl(primaryBaseUrl)
        _cooldownMirrorCount.value = 0
    }

    fun statusSummary(baseUrl: String, nowMs: Long = System.currentTimeMillis()): MirrorHealthRecord {
        val normalized = NitterHtmlParser.normalizeBaseUrl(baseUrl)
        val record = stateByHost[hostOf(normalized)] ?: return MirrorHealthRecord(baseUrl = normalized)
        return if (record.status != MirrorHealthStatus.HEALTHY && record.cooldownUntilMs <= nowMs) {
            MirrorHealthRecord(baseUrl = normalized)
        } else {
            record
        }
    }

    private fun findNextHealthyMirror(excluding: String, nowMs: Long): String? =
        discoveredMirrors
            .map { it.baseUrl }
            .firstOrNull { it != excluding && isEligible(it, nowMs) }
            ?: DEFAULT_MIRRORS.firstOrNull { it != excluding && isEligible(it, nowMs) }

    private fun isEligible(baseUrl: String, nowMs: Long): Boolean {
        val rec = stateByHost[hostOf(baseUrl)] ?: return true
        return rec.status == MirrorHealthStatus.HEALTHY || rec.cooldownUntilMs <= nowMs
    }

    private fun refreshCooldownCount(nowMs: Long = System.currentTimeMillis()) {
        _cooldownMirrorCount.value = stateByHost.values.count {
            it.status != MirrorHealthStatus.HEALTHY && it.cooldownUntilMs > nowMs
        }
    }

    private fun hostOf(baseUrl: String): String =
        NitterHtmlParser.displayHost(baseUrl).lowercase(Locale.US)

    companion object {
        val DEFAULT_MIRRORS: List<String> = listOf(
            "https://nitter.netbub.com",
            "https://nitter.poast.org",
            "https://nitter.privacyredirect.com",
            "https://nitter.tiekoetter.com",
            "https://nuku.trabun.org",
            "https://nitter.catsarch.com",
            "https://nitter.kareem.one",
            "https://twiiit.com",
            "https://lightbrd.com",
        )
        const val DEFAULT_FAILURE_COOLDOWN_MS = 90_000L
        const val INTERACTIVE_COOLDOWN_MS = 120_000L
    }
}

data class NitterVerificationRequest(
    val mirrorBaseUrl: String,
    val targetUrl: String,
    val host: String,
    val reason: String,
    val requestedAtEpochMs: Long = System.currentTimeMillis(),
)

/**
 * Coordinates foreground-safe interactive WebView verification for Nitter mirrors and emits
 * [verifiedHostEvents] so active screens auto-retry once clearance cookies are obtained.
 */
class NitterVerificationCoordinator {
    private val _activeRequest = MutableStateFlow<NitterVerificationRequest?>(null)
    val activeRequest: StateFlow<NitterVerificationRequest?> = _activeRequest.asStateFlow()

    private val _verifiedHostEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val verifiedHostEvents: SharedFlow<String> = _verifiedHostEvents.asSharedFlow()

    private val dismissedAtByHost = ConcurrentHashMap<String, Long>()

    fun requestVerification(
        mirrorBaseUrl: String,
        targetUrl: String = mirrorBaseUrl,
        reason: String = "Human verification required by Nitter mirror",
        userInitiated: Boolean = true,
    ) {
        val normalized = NitterHtmlParser.normalizeBaseUrl(mirrorBaseUrl)
        val host = NitterHtmlParser.displayHost(normalized).lowercase(Locale.US)
        if (!userInitiated) {
            val lastDismissed = dismissedAtByHost[host] ?: 0L
            if (System.currentTimeMillis() - lastDismissed < AUTO_PROMPT_COOLDOWN_MS) {
                return
            }
        }
        val current = _activeRequest.value
        if (current != null && current.host == host) return
        _activeRequest.value = NitterVerificationRequest(
            mirrorBaseUrl = normalized,
            targetUrl = targetUrl.ifBlank { normalized },
            host = host,
            reason = reason,
        )
    }

    fun markVerified(mirrorBaseUrl: String) {
        val normalized = NitterHtmlParser.normalizeBaseUrl(mirrorBaseUrl)
        val host = NitterHtmlParser.displayHost(normalized).lowercase(Locale.US)
        dismissedAtByHost.remove(host)
        _activeRequest.value = null
        _verifiedHostEvents.tryEmit(normalized)
    }

    fun dismiss() {
        val current = _activeRequest.value
        if (current != null) {
            dismissedAtByHost[current.host] = System.currentTimeMillis()
        }
        _activeRequest.value = null
    }

    companion object {
        private const val AUTO_PROMPT_COOLDOWN_MS = 60_000L
    }
}
