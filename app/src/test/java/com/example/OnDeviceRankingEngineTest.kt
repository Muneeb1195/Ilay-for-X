package com.example

import android.database.sqlite.SQLiteDatabase
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.example.data.local.AppPreferences
import com.example.data.local.AuthorAffinityEntity
import com.example.data.local.CachedTweetEntity
import com.example.data.local.IlayDatabase
import com.example.data.local.SeenTweetEntity
import com.example.data.local.TopicInterestEntity
import com.example.data.local.TopicKind
import com.example.data.local.TopicManualState
import com.example.data.remote.NitterHtmlParser
import com.example.data.remote.XGraphqlParser
import com.example.domain.model.FeedType
import com.example.domain.model.QuotedTweet
import com.example.domain.model.Tweet
import com.example.domain.model.TweetMetrics
import com.example.domain.model.XUser
import com.example.domain.ranking.LocalForYouRanker
import com.example.domain.ranking.RankingSignalStore
import com.example.domain.ranking.TweetImpressionEvent
import com.example.ui.screens.InterestInspectorScreen
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnDeviceRankingEngineTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: IlayDatabase
    private lateinit var signalStore: RankingSignalStore
    private val ranker = LocalForYouRanker()

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, IlayDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        signalStore = RankingSignalStore(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleTweet(
        id: String,
        handle: String,
        text: String,
        displayName: String = handle,
        bio: String = "",
        websiteUrl: String = "",
        isSensitive: Boolean = false,
        likes: Long = 100L,
        ageMinutes: Long = 30L,
    ): Tweet {
        val now = 1_750_000_000_000L
        return Tweet(
            id = id,
            author = XUser(
                id = "u_$handle",
                handle = handle,
                displayName = displayName,
                bio = bio,
                websiteUrl = websiteUrl,
            ),
            text = text,
            createdAtEpochMs = now - ageMinutes * 60_000L,
            metrics = TweetMetrics(likes = likes, reposts = 12L, replies = 5L, bookmarks = 8L),
            isSensitive = isSensitive,
        )
    }

    @Test
    fun riskyAndNsfwFirewall_blocksAllLearningEvenAfterProfileVisitDwellAndInteractions() = runBlocking {
        val nsfwUser = XUser(
            id = "u_spicy",
            handle = "spicy_creator",
            displayName = "Luna 18+",
            bio = "Spicy content & VIP link in bio 🔞",
            websiteUrl = "https://onlyfans.com/luna",
        )
        val nsfwTweet = sampleTweet(
            id = "t_nsfw_1",
            handle = "spicy_creator",
            displayName = "Luna 18+",
            bio = nsfwUser.bio,
            websiteUrl = nsfwUser.websiteUrl,
            text = "Check out my new #exclusive #photography set!",
            isSensitive = true,
        )
        // Later, the SAME creator posts a completely innocent plain-text tweet without NSFW keywords
        val innocentTweetBySameCreator = sampleTweet(
            id = "t_nsfw_plain",
            handle = "spicy_creator",
            displayName = "Luna",
            text = "Good morning everyone, loving this coffee today!",
            isSensitive = false,
        )
        val safeTweet = sampleTweet(
            id = "t_safe_1",
            handle = "kotlin",
            displayName = "Kotlin",
            text = "Jetpack Compose performance improvements in #Kotlin 2.1",
        )

        // User spends time on the NSFW profile, dwells 25s on their tweet, likes, bookmarks, and searches NSFW
        signalStore.recordProfileVisit(nsfwUser)
        signalStore.recordViewportImpressions(
            listOf(TweetImpressionEvent(tweet = nsfwTweet, dwellMs = 25_000L, wasInteracted = true))
        )
        signalStore.recordTweetInteraction(nsfwTweet, like = true, bookmark = true, threadOpen = true)
        signalStore.recordSearchInterest("onlyfans nsfw leaks")

        // Assert ZERO topics were learned and creator is flagged risky with ZERO positive affinity
        val topics = db.topicInterestDao().getAllOnce()
        assertTrue("Expected zero learned topics from NSFW activity, got $topics", topics.isEmpty())

        val creatorRow = db.affinityDao().getByHandle("spicy_creator")
        assertNotNull(creatorRow)
        assertTrue(creatorRow!!.isRiskyOrNsfw)
        assertEquals(0, creatorRow.likesGiven)
        assertEquals(0, creatorRow.bookmarksGiven)
        assertEquals(0, creatorRow.profileOpens)
        assertEquals(0L, creatorRow.totalDwellSeconds)

        // Assert BOTH For You AND Following exclude the NSFW tweet AND the innocent plain-text tweet by that creator
        val suppressed = signalStore.getSuppressedRiskyHandles()
        assertTrue("spicy_creator" in suppressed)

        val allAffinities = db.affinityDao().getAllOnce()
        val forYouRanked = ranker.rankForYou(
            tweets = listOf(nsfwTweet, innocentTweetBySameCreator, safeTweet),
            affinities = allAffinities,
            mutedRules = emptyList(),
            prefs = AppPreferences(excludeRiskyAndNsfw = true),
            nowEpochMs = 1_750_000_000_000L,
        )
        assertEquals(listOf("t_safe_1"), forYouRanked.map { it.id })

        val followingFiltered = ranker.filterMuted(
            tweets = listOf(nsfwTweet, innocentTweetBySameCreator, safeTweet),
            mutedRules = emptyList(),
            excludeRiskyAndNsfw = true,
            suppressedRiskyHandles = suppressed,
        )
        assertEquals(listOf("t_safe_1"), followingFiltered.map { it.id })

        // Manual topic input also rejects risky/NSFW terms
        val rejected = signalStore.addManualTopic("onlyfans")
        assertTrue(rejected.isFailure)
    }

    @Test
    fun seenPosts_strictlyDemoteBelowUnseenPostsAndDismissedPostsAreExcluded() {
        val now = 1_750_000_000_000L
        val highViralSeen = sampleTweet(id = "t_seen", handle = "viral", text = "Huge #Android news", likes = 50_000L, ageMinutes = 10L)
        val freshUnseen = sampleTweet(id = "t_unseen", handle = "indie", text = "Quiet Compose tip", likes = 15L, ageMinutes = 40L)
        val dismissed = sampleTweet(id = "t_dismissed", handle = "noisy", text = "Not interested post", likes = 9_000L, ageMinutes = 5L)

        val seenMap = mapOf(
            "t_seen" to SeenTweetEntity(tweetId = "t_seen", authorHandleLower = "viral", viewCount = 2, lastSeenEpochMs = now - 60_000L),
            "t_dismissed" to SeenTweetEntity(tweetId = "t_dismissed", authorHandleLower = "noisy", viewCount = 1, isDismissed = true),
        )

        val ranked = ranker.rankForYou(
            tweets = listOf(highViralSeen, freshUnseen, dismissed),
            affinities = emptyList(),
            mutedRules = emptyList(),
            prefs = AppPreferences(demoteSeenPosts = true),
            nowEpochMs = now,
            seenByTweetId = seenMap,
        )

        assertEquals(listOf("t_unseen", "t_seen"), ranked.map { it.id })
        assertEquals("Seen earlier", ranked[1].localRankReason)
        assertTrue(ranked[0].localRankScore > ranked[1].localRankScore)
    }

    @Test
    fun dwellSkipAndNotInterestedUndo_updateAndReverseOnDeviceSignalsCleanly() = runBlocking {
        val composeTweet = sampleTweet(
            id = "t_compose_1",
            handle = "androiddev",
            displayName = "Android Developers",
            text = "Building smooth #JetpackCompose animations with Material3",
        )
        val skippedTweet = sampleTweet(
            id = "t_skip_1",
            handle = "boringnews",
            text = "Quarterly #spreadsheet report summary",
        )

        signalStore.recordViewportImpressions(
            listOf(
                TweetImpressionEvent(tweet = composeTweet, dwellMs = 8_000L, wasInteracted = false, wasSkipped = false),
                TweetImpressionEvent(tweet = skippedTweet, dwellMs = 600L, wasInteracted = false, wasSkipped = true),
            )
        )

        val androidAff = db.affinityDao().getByHandle("androiddev")
        assertNotNull(androidAff)
        assertTrue(androidAff!!.totalDwellSeconds >= 8L)

        val composeTopic = db.topicInterestDao().getByToken("#jetpackcompose")
        assertNotNull(composeTopic)
        assertTrue(composeTopic!!.positiveScore > 0.0)

        val skippedAff = db.affinityDao().getByHandle("boringnews")
        assertNotNull(skippedAff)
        assertEquals(1, skippedAff!!.skipsCount)

        // Not interested + Undo
        val undoPostToken = signalStore.markNotInterested(composeTweet)
        assertTrue(db.seenTweetDao().getById("t_compose_1")!!.isDismissed)
        signalStore.undoFeedback(undoPostToken)
        assertFalse(db.seenTweetDao().getById("t_compose_1")!!.isDismissed)

        // Show less from author + Undo
        val undoAuthorToken = signalStore.markShowLessFromAuthor(skippedTweet)
        assertTrue(db.affinityDao().getByHandle("boringnews")!!.isSoftDemoted)
        signalStore.undoFeedback(undoAuthorToken)
        assertFalse(db.affinityDao().getByHandle("boringnews")!!.isSoftDemoted)
    }

    @Test
    fun migration4to5_preservesExistingAffinitiesAndCreatesNewTables() {
        val context = RuntimeEnvironment.getApplication()
        val dbFile = context.getDatabasePath("migration_test_v4_v5.db")
        if (dbFile.exists()) dbFile.delete()

        // Create a real v4 author_affinities table with a pre-existing creator row
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `author_affinities` (" +
                "`handleLower` TEXT NOT NULL, `displayName` TEXT NOT NULL, `likesGiven` INTEGER NOT NULL, " +
                "`repostsGiven` INTEGER NOT NULL, `repliesGiven` INTEGER NOT NULL, `bookmarksGiven` INTEGER NOT NULL, " +
                "`profileOpens` INTEGER NOT NULL, `isPinnedBoost` INTEGER NOT NULL, `lastInteractedEpochMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`handleLower`))"
        )
        sqlite.execSQL(
            "INSERT INTO `author_affinities` VALUES ('kotlin', 'Kotlin', 7, 2, 1, 3, 4, 1, 1700000000000)"
        )
        sqlite.close()

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.name)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val writable = helper.writableDatabase
        IlayDatabase.MIGRATION_4_5.migrate(writable)

        writable.query("SELECT handleLower, likesGiven, threadOpens, totalDwellSeconds, isSoftDemoted, isRiskyOrNsfw FROM author_affinities WHERE handleLower = 'kotlin'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("kotlin", c.getString(0))
            assertEquals(7, c.getInt(1))
            assertEquals(0, c.getInt(2))
            assertEquals(0L, c.getLong(3))
            assertEquals(0, c.getInt(4))
            assertEquals(0, c.getInt(5))
        }
        writable.query("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('seen_tweets','topic_interests')").use { c ->
            assertEquals(2, c.count)
        }
        helper.close()
        dbFile.delete()
    }

    @Test
    fun interestInspectorScreen_allowsAddingTopicSwitchingTabsAndTogglingFirewall() {
        var addedTopic: String? = null
        var toggledFirewall: Boolean? = null

        composeTestRule.setContent {
            MaterialTheme {
                InterestInspectorScreen(
                    preferences = AppPreferences(excludeRiskyAndNsfw = true),
                    topics = listOf(
                        TopicInterestEntity(
                            tokenLower = "#kotlin",
                            displayLabel = "#Kotlin",
                            kind = TopicKind.HASHTAG,
                            positiveScore = 8.5,
                            manualState = TopicManualState.BOOSTED,
                        )
                    ),
                    creators = listOf(
                        AuthorAffinityEntity(
                            handleLower = "androiddev",
                            displayName = "Android Developers",
                            likesGiven = 4,
                            totalDwellSeconds = 42L,
                        )
                    ),
                    seenCount = 12,
                    dismissedCount = 2,
                    riskySuppressedCount = 1,
                    onBack = {},
                    onAddTopic = { addedTopic = it },
                    onToggleBoostTopic = {},
                    onToggleDemoteTopic = {},
                    onRemoveTopic = {},
                    onTogglePinCreator = {},
                    onToggleShowLessCreator = {},
                    onResetCreator = {},
                    onSetDemoteSeenPosts = {},
                    onSetBlendMultiSource = {},
                    onSetExcludeRiskyAndNsfw = { toggledFirewall = it },
                    onClearSeenHistory = {},
                    onResetAllSignals = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("inspector_summary_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inspector_topic_input").performTextInput("#Compose")
        composeTestRule.onNodeWithTag("inspector_add_topic_button").performClick()
        assertEquals("#Compose", addedTopic)

        // Switch to Creators tab
        composeTestRule.onNodeWithTag("inspector_tab_1").performClick()
        composeTestRule.onNodeWithText("Android Developers").assertIsDisplayed()

        // Switch to Signals tab & toggle Risky/NSFW firewall
        composeTestRule.onNodeWithTag("inspector_tab_2").performClick()
        composeTestRule.onNodeWithTag("inspector_toggle_nsfw_firewall").performClick()
        assertEquals(false, toggledFirewall)
    }

    @Test
    fun graphqlAndNitterParsers_extractDeepMediaAndProfileSensitivityMarkers() {
        val graphqlJson = JSONObject(
            """
            {
              "__typename": "TweetWithVisibilityResults",
              "mediaVisibilityResults": {
                "blurredImageInterstitial": { "opacity": 1.0 }
              },
              "tweet": {
                "rest_id": "999001",
                "core": {
                  "user_results": {
                    "result": {
                      "rest_id": "u1",
                      "core": { "screen_name": "hidden_spicy", "name": "Promo Creator" },
                      "legacy": {
                        "possibly_sensitive": false,
                        "profile_interstitial_type": "sensitive_media"
                      }
                    }
                  }
                },
                "legacy": {
                  "id_str": "999001",
                  "full_text": "Check this out",
                  "possibly_sensitive": false,
                  "extended_entities": {
                    "media": [
                      {
                        "id_str": "m1",
                        "type": "photo",
                        "media_url_https": "https://pbs.twimg.com/media/sample.jpg",
                        "sensitive_media_warning": { "adult_content": true }
                      }
                    ]
                  }
                }
              }
            }
            """.trimIndent()
        )
        val parsedGql = XGraphqlParser.parseTweetResult(graphqlJson)
        assertNotNull(parsedGql)
        assertTrue(parsedGql!!.isSensitive)
        assertTrue(parsedGql.author.isSensitive)

        val nitterTimelineHtml = """
            <div class="timeline-item">
              <div class="tweet-body">
                <div class="tweet-header">
                  <a class="fullname" href="/adult_promo">Promo</a>
                  <a class="username" href="/adult_promo">@adult_promo</a>
                  <span class="tweet-date"><a href="/adult_promo/status/888111" title="Jan 1, 2026 · 12:00 PM UTC">Jan 1</a></span>
                </div>
                <div class="tweet-content media-body">New post</div>
                <div class="attachments"><div class="sensitive-warning">Potentially sensitive media</div></div>
              </div>
            </div>
        """.trimIndent()
        val nitterPage = NitterHtmlParser.parseTimelinePage(nitterTimelineHtml)
        assertEquals(1, nitterPage.tweets.size)
        assertTrue(nitterPage.tweets.first().isSensitive)

        val nitterProfileHtml = """
            <div class="profile-card">
              <a class="profile-card-fullname" href="/adult_promo">Promo</a>
              <a class="profile-card-username" href="/adult_promo">@adult_promo</a>
              <div class="sensitive-profile">This profile may include potentially sensitive content</div>
            </div>
        """.trimIndent()
        val parsedProfile = NitterHtmlParser.parseProfile(nitterProfileHtml, fallbackHandle = "adult_promo")
        assertNotNull(parsedProfile)
        assertTrue(parsedProfile!!.isSensitive)
    }

    @Test
    fun autoSuppression_flagsOwnSensitiveAndPromoAuthors_withoutPenalizingSafeQuoter() {
        val safeQuoter = Tweet(
            id = "t_safe_quoter",
            author = XUser(id = "u_news", handle = "tech_reporter", displayName = "Tech Reporter"),
            text = "Important thread discussing moderation policies.",
            createdAtEpochMs = 1_750_000_000_000L,
            quotedTweet = QuotedTweet(
                id = "t_quoted_nsfw",
                author = XUser(
                    id = "u_nsfw_q",
                    handle = "spicy_quote",
                    displayName = "Spicy",
                    isSensitive = true,
                ),
                text = "Sensitive quoted media",
                createdAtEpochMs = 1_749_999_000_000L,
            ),
            isSensitive = false,
        )
        assertFalse(LocalForYouRanker.shouldAutoSuppressAuthor(safeQuoter))
        assertTrue(LocalForYouRanker.isRiskyOrNsfwTweet(safeQuoter))

        val promoAuthorTweet = sampleTweet(
            id = "t_promo_1",
            handle = "creator_vip",
            displayName = "Alice",
            text = "New photoset dropped!",
            websiteUrl = "https://fansly.com/alice",
        )
        assertTrue(LocalForYouRanker.shouldAutoSuppressAuthor(promoAuthorTweet))
    }

    @Test
    fun markCreatorAsNsfw_suppressesTimelinesPurgesHomeCachesPreservesProfileCacheAndSupportsUndoAndRestore() = runBlocking {
        val flaggedTweet1 = sampleTweet(
            id = "t_mark_1",
            handle = "sneaky_promo",
            displayName = "Sneaky Promo",
            text = "Good evening everyone",
        )
        val flaggedTweet2 = sampleTweet(
            id = "t_mark_2",
            handle = "sneaky_promo",
            displayName = "Sneaky Promo",
            text = "Second innocent post",
        )
        val safeTweet = sampleTweet(
            id = "t_safe_keep",
            handle = "androiddev",
            displayName = "Android Developers",
            text = "Compose update",
        )

        db.tweetCacheDao().upsertTweets(
            listOf(
                CachedTweetEntity(
                    compositeKey = "${FeedType.FOR_YOU.name}_t_mark_1",
                    tweetId = "t_mark_1",
                    feedBucket = FeedType.FOR_YOU.name,
                    authorHandle = "sneaky_promo",
                    tweetJson = "{}",
                    createdAtEpochMs = 1L,
                ),
                CachedTweetEntity(
                    compositeKey = "${FeedType.FOLLOWING.name}_t_mark_2",
                    tweetId = "t_mark_2",
                    feedBucket = FeedType.FOLLOWING.name,
                    authorHandle = "sneaky_promo",
                    tweetJson = "{}",
                    createdAtEpochMs = 2L,
                ),
                CachedTweetEntity(
                    compositeKey = "PROFILE_sneaky_promo_TWEETS_t_mark_1",
                    tweetId = "t_mark_1",
                    feedBucket = "PROFILE_sneaky_promo_TWEETS",
                    authorHandle = "sneaky_promo",
                    tweetJson = "{}",
                    createdAtEpochMs = 1L,
                ),
            )
        )

        val token = signalStore.markCreatorAsNsfw(
            tweet = flaggedTweet1,
            removedTweets = listOf(flaggedTweet1, flaggedTweet2),
        )
        db.tweetCacheDao().deleteByBucketsAndAuthor(
            buckets = listOf(FeedType.FOR_YOU.name, FeedType.FOLLOWING.name),
            handleLower = "sneaky_promo",
        )

        val suppressed = signalStore.getSuppressedRiskyHandles()
        assertTrue("sneaky_promo" in suppressed)
        assertTrue(db.tweetCacheDao().getFeedOnce(FeedType.FOR_YOU.name).isEmpty())
        assertTrue(db.tweetCacheDao().getFeedOnce(FeedType.FOLLOWING.name).isEmpty())
        assertEquals(1, db.tweetCacheDao().getFeedOnce("PROFILE_sneaky_promo_TWEETS").size)

        val filteredFollowing = ranker.filterMuted(
            tweets = listOf(flaggedTweet1, flaggedTweet2, safeTweet),
            mutedRules = emptyList(),
            excludeRiskyAndNsfw = true,
            suppressedRiskyHandles = suppressed,
        )
        assertEquals(listOf("t_safe_keep"), filteredFollowing.map { it.id })

        // Undo restores creator and dismiss state cleanly
        signalStore.undoFeedback(token)
        assertFalse("sneaky_promo" in signalStore.getSuppressedRiskyHandles())
        assertEquals(null, db.seenTweetDao().getById("t_mark_1"))

        // Re-mark then restore via Interest Inspector action
        signalStore.markCreatorAsNsfw(flaggedTweet1)
        assertTrue("sneaky_promo" in signalStore.getSuppressedRiskyHandles())
        signalStore.unflagRiskyCreator("sneaky_promo")
        assertFalse("sneaky_promo" in signalStore.getSuppressedRiskyHandles())
    }

    @Test
    fun interestInspectorScreen_showsSuppressedCreatorsAndInvokesRestore() {
        var restoredHandle: String? = null
        composeTestRule.setContent {
            MaterialTheme {
                InterestInspectorScreen(
                    preferences = AppPreferences(excludeRiskyAndNsfw = true),
                    topics = emptyList(),
                    creators = emptyList(),
                    seenCount = 4,
                    dismissedCount = 1,
                    riskySuppressedCount = 1,
                    onBack = {},
                    onAddTopic = {},
                    onToggleBoostTopic = {},
                    onToggleDemoteTopic = {},
                    onRemoveTopic = {},
                    onTogglePinCreator = {},
                    onToggleShowLessCreator = {},
                    onResetCreator = {},
                    onSetDemoteSeenPosts = {},
                    onSetBlendMultiSource = {},
                    onSetExcludeRiskyAndNsfw = {},
                    onClearSeenHistory = {},
                    onResetAllSignals = {},
                    suppressedCreators = listOf(
                        AuthorAffinityEntity(
                            handleLower = "hidden_nsfw",
                            displayName = "Hidden NSFW",
                            isRiskyOrNsfw = true,
                        )
                    ),
                    onUnflagSuppressedCreator = { restoredHandle = it },
                )
            }
        }

        composeTestRule.onNodeWithTag("inspector_tab_1").performClick()
        composeTestRule.onNodeWithTag("suppressed_creators_header").assertIsDisplayed()
        composeTestRule.onNodeWithTag("unflag_nsfw_creator_hidden_nsfw").performClick()
        assertEquals("hidden_nsfw", restoredHandle)
    }
}
