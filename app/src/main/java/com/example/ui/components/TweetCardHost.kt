package com.example.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.compositionLocalOf
import com.example.data.remote.TranslationResult
import com.example.domain.model.LinkPreview
import com.example.domain.model.Tweet
import com.example.domain.model.XArticle
import java.util.Locale

/**
 * Shared host callbacks provided at app root so every TweetCard, EmbeddedQuotePostCard,
 * FocalTweetCard, and ProfileScreen supports clickable entities, native translation,
 * full-card reply-aware screenshot capture, gallery downloads, link previews, and snackbars.
 */
data class TweetCardHost(
    val translateTweet: suspend (Tweet) -> Result<TranslationResult> = {
        Result.failure(IllegalStateException("Translation unavailable"))
    },
    val downloadMedia: suspend (Tweet) -> Result<Int> = {
        Result.failure(IllegalStateException("Media download unavailable"))
    },
    val resolveLinkPreview: suspend (LinkPreview) -> LinkPreview = { it },
    val votePoll: suspend (Tweet, Int) -> Result<Tweet> = { _, _ ->
        Result.failure(IllegalStateException("Poll voting unavailable"))
    },
    val openProfile: (String) -> Unit = {},
    val openHashtag: (String) -> Unit = {},
    val openUrl: (String) -> Unit = {},
    val openArticle: (Tweet, XArticle) -> Unit = { _, _ -> },
    val capturePostScreenshot: (tweet: Tweet, knownParent: Tweet?, action: ScreenshotCaptureAction) -> Unit = { _, _, _ -> },
    val showMessage: (String) -> Unit = {},
)

val LocalTweetCardHost = compositionLocalOf { TweetCardHost() }

private val NON_TRANSLATABLE_LANGS = setOf("und", "zxx", "qme", "qht", "qam", "art")

/**
 * Determines whether X's "Translate post" action should be displayed for a tweet
 * based on the device's current system language.
 */
fun shouldOfferTranslation(tweet: Tweet): Boolean {
    val cleanText = tweet.text.trim()
    if (cleanText.length < 3) return false
    val systemLang = normalizeLangCode(Locale.getDefault().language)
    val tweetLang = normalizeLangCode(tweet.lang)

    if (tweetLang.isNotBlank()) {
        if (tweetLang in NON_TRANSLATABLE_LANGS) return false
        return tweetLang != systemLang
    }

    // Heuristic fallback when public syndication omits lang metadata: detect non-Latin scripts on English devices
    if (systemLang == "en") {
        val nonLatinCount = cleanText.count { ch ->
            ch.code > 0x024F && Character.isLetter(ch)
        }
        return nonLatinCount >= 3
    }
    return false
}

private fun normalizeLangCode(raw: String): String {
    val base = raw.trim().lowercase().substringBefore("-").substringBefore("_")
    return when (base) {
        "in" -> "id"
        "iw" -> "he"
        "ji" -> "yi"
        else -> base
    }
}

internal fun shareTweetLink(context: Context, tweet: Tweet) {
    val url = "https://x.com/${tweet.author.handle.ifBlank { "i" }}/status/${tweet.id}"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
    }
    context.startActivity(Intent.createChooser(intent, "Share post link"))
}
