package io.github.shoalapps.cuttlecinema

import android.graphics.Bitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.shoalapps.common.player.cast.Casting
import io.github.shoalapps.cuttlecinema.player.Track
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentBuilder
import org.libtorrent4j.TorrentInfo

/** Two add-ons on this phone, one of them slow and partly broken, used the way a person would. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class WatchTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val film = instrumentation.context.assets.open("film.mkv").readBytes()
    private val server = MockWebServer()
    /** The test film as a torrent, shared from this phone to itself. */
    private val shared = File(instrumentation.targetContext.cacheDir, "seed/film.mkv").apply { parentFile!!.mkdirs(); writeBytes(film) }
    private val seed by lazy { TorrentInfo(TorrentBuilder().path(shared).generate().entry().bencode()) }
    private var seeder: SessionManager? = null
    private val player get() = AppGraph.player

    private fun json(text: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(text)

    private fun video(request: RecordedRequest, film: ByteArray = if (severalTracks) tracks else this.film): MockResponse {
        val from = request.getHeader("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
        val part = Buffer().write(film, from, film.size - from)
        return MockResponse().setResponseCode(if (request.getHeader("Range") != null) 206 else 200)
            .setHeader("Content-Type", "video/x-matroska").setHeader("Accept-Ranges", "bytes")
            .setHeader("Content-Range", "bytes $from-${film.size - 1}/${film.size}").setBody(part)
    }

    /** Sends a film with Japanese and two kinds of English sound, and two kinds of English subtitles. */
    @Volatile private var severalTracks = false
    private val tracks by lazy { instrumentation.context.assets.open("tracks.mkv").readBytes() }

    /** The add-ons stop answering, as with no signal. The film still plays. */
    @Volatile private var silent = false

    /** What the app sent to be kept, in order. */
    private val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()

    /** White on nothing, as logos are. */
    private val logo by lazy {
        val b = Bitmap.createBitmap(400, 130, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.WHITE; textSize = 60f; isAntiAlias = true; isFakeBoldText = true }
        android.graphics.Canvas(b).drawText("HARBOUR", 8f, 90f, paint)
        java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Before fun start() {
        val answers = mapOf(
            "/alpha/manifest.json" to """{"id":"alpha","name":"Alpha","version":"1.0.0","description":"A test add-on","types":["movie","series"],"idPrefixes":["tt"],"resources":["catalog","meta","stream"],
                "catalogs":[{"type":"movie","id":"films","name":"Popular","extra":[{"name":"search"}]},{"type":"series","id":"shows","name":"New shows"}]}""",
            "/alpha/catalog/movie/films.json" to """{"metas":[{"id":"tt1","type":"movie","name":"The Long Tide","releaseInfo":"1968"},{"id":"tt2","type":"movie","name":"Low Water","releaseInfo":"1971"}]}""",
            "/alpha/catalog/movie/films/search=tide.json" to """{"metas":[{"id":"tt1","type":"movie","name":"The Long Tide"}]}""",
            "/alpha/catalog/series/shows.json" to """{"metas":[{"id":"tt0000009","type":"series","name":"Harbour Lights","releaseInfo":"2024-"},{"id":"tt0000010","type":"series","name":"Deep Quay"}]}""",
            "/alpha/meta/series/tt0000010.json" to """{"meta":{"id":"tt0000010","type":"series","name":"Deep Quay","videos":[${(1..3).joinToString { """{"id":"tt0000010:1:$it","season":1,"episode":$it,"title":"Part $it"}""" }}]}}""",
            "/alpha/stream/series/tt0000010%3A1%3A1.json" to """{"streams":[{"name":"Part 1","url":"${server.url("/episode1.mkv")}"}]}""",
            "/alpha/stream/series/tt0000010%3A1%3A2.json" to """{"streams":[{"name":"Part 2","url":"${server.url("/episode2.mkv")}"}]}""",
            "/alpha/stream/series/tt0000010%3A1%3A3.json" to """{"streams":[{"name":"Part 3","url":"${server.url("/episode3.mkv")}"}]}""",
            "/alpha/meta/movie/tt1.json" to """{"meta":{"id":"tt1","type":"movie","name":"The Long Tide","releaseInfo":"1968","runtime":"97 min","imdbRating":"7.9","description":"A lighthouse keeper counts the ships that never arrive.","genres":["Drama","Mystery"],"cast":["Ann Other"],"director":["A. N. Example"]}}""",
            "/alpha/meta/series/tt0000009.json" to """{"meta":{"id":"tt0000009","type":"series","name":"Harbour Lights","logo":"${server.url("/logo.png")}","description":"Night shifts on the quay.","videos":[{"id":"tt0000009:1:1","season":1,"episode":1,"title":"Moorings"},{"id":"tt0000009:1:2","season":1,"episode":2,"title":"Slack Tide"}]}}""",
            "/alpha/stream/movie/tt1.json" to """{"streams":[{"name":"360p","description":"HEVC 10-bit, Dolby Digital Plus 5.1","url":"${server.url("/film.mkv")}"},{"name":"Torrent","infoHash":"00"}]}""",
            "/alpha/stream/series/tt0000009%3A1%3A2.json" to """{"streams":[{"name":"Episode two","url":"${server.url("/film.mkv?two")}"}]}""",
            "/alpha/stream/series/tt0000009%3A1%3A1.json" to """{"streams":[{"name":"Episode one","url":"${server.url("/film.mkv")}"}]}""",
            "/skips/segments?imdb_id=tt0000009&season=1&episode=1" to """{"intro":{"start_ms":1000,"end_ms":20000},"recap":null,"outro":{"start_ms":25000,"end_ms":40000}}""",
            "/alpha/meta/movie/tt2.json" to """{"meta":{"id":"tt2","type":"movie","name":"Low Water","description":"Only shared as a torrent."}}""",
            "/alpha/stream/movie/tt2.json" to """{"streams":[{"name":"Shared copy","url":"magnet:?xt=urn:btih:${seed.infoHash().toHex()}&x.pe=127.0.0.1:16881"}]}""",
            "/nuvio/auth/v1/token?grant_type=password" to """{"access_token":"a","expires_in":3600,"refresh_token":"r"}""",
            "/nuvio/rest/v1/rpc/sync_pull_profiles" to """[{"profile_index":1,"name":"Main"},{"profile_index":2,"name":"Quay"}]""",
            "/nuvio/rest/v1/addons?select=*&profile_id=eq.2&order=sort_order" to """[{"url":"${server.url("/alpha/manifest.json")}","enabled":true},{"url":"${server.url("/beta")}","enabled":false}]""",
            "/nuvio/rest/v1/rpc/sync_pull_library" to """[{"content_id":"tt2","content_type":"movie","name":"Low Water"}]""",
            "/nuvio/rest/v1/rpc/sync_pull_watch_progress" to """[{"content_id":"tt0000009","content_type":"series","season":1,"episode":1,"position":39000,"duration":40000,"last_watched":2},
                {"content_id":"tt2","content_type":"movie","position":15000,"duration":40000,"last_watched":1}]""",
            "/nuvio/rest/v1/rpc/sync_pull_watched_items" to """[{"content_id":"tt0000010","content_type":"series","season":1,"episode":2,"watched_at":1}]""",
            "/nuvio/rest/v1/rpc/sync_pull_profile_settings_blob" to """[{"settings_json":{"subtitle_language":"en"}}]""",
            "/home/System/Info/Public" to """{"ServerName":"The shed","Version":"12.1.0","ProductName":"Jellyfin Server","Id":"s1"}""",
            "/home/QuickConnect/Enabled" to "true",
            "/home/Users/AuthenticateByName" to """{"AccessToken":"shed-token","User":{"Id":"u1","Name":"sam"}}""",
            "/home/UserViews?userId=u1" to """{"Items":[{"Id":"l1","Name":"Shed films","CollectionType":"movies"},{"Id":"l2","Name":"Songs","CollectionType":"music"}]}""",
            "/beta/manifest.json" to """{"id":"beta","name":"Beta","version":"2.0.0","description":"","types":["movie"],"resources":["catalog","meta",{"name":"stream","types":["movie"],"idPrefixes":["lib:"]}],
                "catalogs":[{"type":"movie","id":"slow","name":"Slow shelf"},{"type":"movie","id":"broken","name":"Broken shelf"},{"type":"movie","id":"find","name":"Find","extra":[{"name":"search","isRequired":true}]}]}""",
            "/beta/catalog/movie/find/search=tide.json" to """{"metas":[{"id":"lib:1","imdb_id":"tt1","type":"movie","name":"Long Tide, The"}]}""",
            "/beta/meta/movie/tt1.json" to """{"meta":{"id":"lib:1","imdb_id":"tt1","type":"movie","name":"Long Tide, The"}}""",
            "/beta/stream/movie/lib%3A1.json" to """{"streams":[{"name":"Beta's copy","url":"${server.url("/film.mkv")}"}]}""",
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                asked += path
                if (request.method == "POST") sent += path to request.body.clone().readUtf8()
                return when {
                    path == "/logo.png" -> MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(logo))
                    path.startsWith("/film.mkv") -> video(request)
                    path.startsWith("/episode") -> video(request, instrumentation.context.assets.open(path.drop(1)).readBytes())
                    silent -> MockResponse().setResponseCode(503)
                    // Only for whoever is signed in, so the player has to say so too.
                    path.startsWith("/home/Videos/f1/stream") -> if ("shed-token" in request.getHeader("Authorization").orEmpty()) video(request) else MockResponse().setResponseCode(401)
                    path.startsWith("/home/Sessions/Playing") || path.endsWith("/sync_push_watch_progress") || path.endsWith("/sync_push_watched_items") -> MockResponse().setResponseCode(204)
                    path.startsWith("/home/Items/f1/PlaybackInfo") -> json("""{"PlaySessionId":"p1"}""")
                    path.startsWith("/home/UserItems/Resume") -> json("""{"Items":[]}""")
                    path.startsWith("/home/Items?") -> json("""{"Items":[{"Id":"f1","Name":"Boathouse","Type":"Movie","ProductionYear":2019,"Overview":"Two brothers mend a boat.",
                        "MediaSources":[{"Id":"m1","Name":"The good copy","Size":2500000,"MediaStreams":[{"Type":"Video","Codec":"hevc","Width":640,"Height":360}]}]}],"TotalRecordCount":1}""")
                    path == "/beta/catalog/movie/slow.json" -> json("""{"metas":[]}""").setHeadersDelay(30, TimeUnit.SECONDS)
                    path.endsWith("/sync_pull_watch_progress") && elsewhere != null -> json(elsewhere!!)
                    path == "/alpha/stream/movie/tt1.json" && severalQualities -> json("""{"streams":[{"name":"Alpha 4K","description":"20 GB","url":"${server.url("/broken.mkv")}"},
                        {"name":"Alpha 1080p HDCAM","url":"${server.url("/broken.mkv")}"},{"name":"Alpha 720p","url":"${server.url("/broken.mkv")}"},{"name":"Alpha 1080p","url":"${server.url("/film.mkv")}"}]}""")
                    path in answers -> json(answers.getValue(path))
                    else -> MockResponse().setResponseCode(if ("broken" in path) 500 else 404)
                }
            }
        }
        AppGraph.nuvioApi.base = server.url("/nuvio").toString()
        AppGraph.skipTimes.base = server.url("/skips").toString()
        shell("settings put secure immersive_mode_confirmations confirmed")
        // Its offer to save a password would stay in front of the app for the rest of the tests.
        shell("settings put secure autofill_service null")
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, "android.permission.POST_NOTIFICATIONS")
    }

    @After fun stop() {
        instrumentation.runOnMainSync {
            Casting.leave()
            player.close()
            AppGraph.nuvio.signOut()
            AppGraph.store.updateSettings { it.copy(subtitleLanguage = "") }
            AppGraph.store.sources.value.forEach { AppGraph.store.removeSource(it.source.key) }
            AppGraph.store.watching.value.forEach { AppGraph.store.forget(it.title) }
            AppGraph.store.forgetChoices()
            AppGraph.store.forgetSeen()
        }
        kotlinx.coroutines.runBlocking { AppGraph.sounds.clear() }
        // It complains about the answer it is still holding back.
        runCatching { server.shutdown() }
        seeder?.stop()
    }

    private fun shell(command: String) =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(700)
        val file = File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png")
        instrumentation.uiAutomation.takeScreenshot()?.let { b -> file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }

    /** The test film is all bright colours, so a black screen doesn't pass for a picture. */
    private fun waitForPicture(what: String) {
        val until = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < until) {
            compose.waitForIdle()
            val area = compose.onAllNodesWithTag("video-surface", useUnmergedTree = true).onFirst().fetchSemanticsNode().let { it.positionOnScreen to it.size }
            val screen = instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)
            if (screen != null) {
                val colours = (1..19).flatMap { x -> (1..19).map { y -> area.first.x + area.second.width * x / 20f to area.first.y + area.second.height * y / 20f } }
                    .filter { (x, y) -> x.toInt() in 0 until screen.width && y.toInt() in 0 until screen.height }
                    .count { (x, y) -> FloatArray(3).also { android.graphics.Color.colorToHSV(screen.getPixel(x.toInt(), y.toInt()), it) }.let { it[1] > 0.6f && it[2] > 0.4f } }
                if (colours > 80) return
            }
            Thread.sleep(300)
        }
        shot("no-picture")
        var state = ""
        instrumentation.runOnMainSync { state = player.player.describePicture() }
        // Something of the phone's own can be in front.
        val front = shell("dumpsys window").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it }.joinToString { it.trim() }
        throw AssertionError("No picture: $what ($state) in front: $front")
    }

    /** In and out of full screen, and into the mini player, without the player starting its picture again or stopping to load. */
    private fun changeSizes(what: String) {
        val starts = player.player.pictureStarts
        val waits = mutableListOf<Long>()
        fun step(change: () -> Unit) {
            instrumentation.runOnMainSync(change)
            val from = player.positionMs
            val until = System.currentTimeMillis() + 10_000
            // Two seconds of film have to go by, watched closely.
            while (player.positionMs < from + 2_000) {
                if (player.buffering) waits += player.positionMs
                if (System.currentTimeMillis() > until) throw AssertionError("$what stopped at ${player.positionMs}")
                Thread.sleep(50)
            }
            waitForPicture(what)
        }
        repeat(2) { step { player.fullscreen = true }; step { player.fullscreen = false } }
        step { player.collapse() }
        step { player.showSheet(1f) }
        assertEquals("$what: the picture was started again", starts, player.player.pictureStarts)
        assertEquals("$what: it stopped to load", emptyList<Long>(), waits)
    }

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)

    private fun add(name: String) {
        compose.onNodeWithTag("addon-link").performTextInput(server.url("/$name/manifest.json").toString())
        compose.onNodeWithTag("addon-link").performImeAction()
        compose.waitUntilAtLeastOneExists(hasTestTag("addon-confirm"), 10_000)
        compose.onNodeWithTag("addon-confirm").performClick()
        compose.waitUntil(5_000) { AppGraph.store.sources.value.any { it.source.name.equals(name, true) } }
    }

    private fun addBoth() {
        waitFor("Bring your own films")
        shot("1-empty")
        compose.onNodeWithText("Add a source").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("addon-link"), 5_000)
        // The slow one first, so that it would hold things up if it could.
        add("beta")
        add("alpha")
        shot("2-sources")
        compose.onNodeWithText("Home").performClick()
        waitFor("Slow shelf")
    }

    @Test fun aSlowSourceDoesNotHoldUpTheRestAndTheSameFilmIsMerged() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithTag("shelves").performScrollToNode(hasTestTag("source-chips"))
        shot("3-home")
        // A chip narrows Home to one source.
        compose.onNodeWithTag("shelves").performScrollToNode(hasTestTag("source-chips"))
        compose.onAllNodesWithText("Alpha").onFirst().performClick()
        compose.onAllNodesWithText("Slow shelf").assertCountEquals(0)
        waitFor("The Long Tide")
        compose.onNodeWithText("The Long Tide").performClick()
        waitFor("A lighthouse keeper")
        compose.onNodeWithTag("details").performScrollToNode(hasText("The Long Tide"))
        // Alpha knows the film as tt1 and Beta as lib:1, which only its details say.
        waitFor("Beta's copy")
        waitFor("360p")
        waitFor("1 torrent")
        shot("4-film")
        compose.onNodeWithText("A lighthouse keeper", substring = true).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("description-panel"), 5_000)
        waitFor("Directed by")
        shot("5-description")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

        compose.onNodeWithText("360p").performClick()
        compose.waitUntil(30_000) { player.firstFrame && player.positionMs >= 3_000 }
        assertEquals(null, player.error)
        assertTrue(player.tracks.toString(), player.tracks.any { "Dolby Digital Plus 5.1" in it.label && it.selected })
        assertTrue("${player.durationMs}", player.durationMs in 39_000..41_000)
        waitForPicture("on the page")
        shot("6-playing")
        changeSizes("A stream")

        // Changing version carries on from the same place, and so does coming back later.
        instrumentation.runOnMainSync { player.seekTo(20_000) }
        compose.waitUntil(15_000) { player.positionMs >= 21_000 && !player.buffering }
        compose.onNodeWithTag("details").performScrollToNode(hasText("Beta's copy"))
        compose.onNodeWithText("Beta's copy").performClick()
        compose.waitUntil(20_000) { player.firstFrame && player.playing?.name == "Beta's copy" && player.positionMs >= 21_000 }
        instrumentation.runOnMainSync { player.fullscreen = true; player.player.selectSubtitles(1) }
        waitForPicture("full screen")
        shot("7-fullscreen")
        instrumentation.runOnMainSync { player.pause(); player.collapse() }
        compose.waitUntil(30_000) { player.expand.value == 0f }
        waitForPicture("mini player")
        // Alpha is still picked. What you're part way through is under All, first.
        compose.onNodeWithTag("shelves").performScrollToNode(hasTestTag("source-chips"))
        compose.onNodeWithText("All").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("carry-on"), 10_000)
        shot("8-carry-on")
        instrumentation.runOnMainSync { player.close() }
        assertTrue(AppGraph.store.watching.value.single().positionMs >= 20_000)
    }

    @Test fun theErrorLogSaysWhatFailedAndNotWhere() {
        AppGraph.log.clear()
        addBoth()
        waitFor("Broken shelf")
        compose.waitUntil(15_000) { !AppGraph.log.isEmpty }
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Settings")).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("settings"), 5_000)
        compose.onNodeWithTag("settings").performScrollToNode(hasText("Error log"))
        compose.onNodeWithText("Error log").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("log-text"), 5_000)
        shot("12-log")
        waitFor("it answered with an error (500)")
        compose.onAllNodesWithText("Beta", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("${server.port}", substring = true).assertCountEquals(0)
    }

    @Test fun aTorrentPlaysAfterItsNotice() {
        seeder = SessionManager().apply {
            start(SessionParams(SettingsPack().listenInterfaces("127.0.0.1:16881")))
            download(seed, shared.parentFile)
        }
        instrumentation.runOnMainSync { AppGraph.store.updateSettings { it.copy(torrents = true, torrentNoticeRead = false, torrentsOnMobileData = true) } }
        addBoth()
        waitFor("Low Water")
        compose.onNodeWithText("Low Water").performClick()
        waitFor("Shared copy")
        shot("13-torrent")
        compose.onNodeWithText("Shared copy").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("torrent-play"), 5_000)
        assertEquals(null, player.playing)
        shot("14-torrent-notice")
        compose.onNodeWithTag("torrent-play").performClick()
        compose.waitUntil(60_000) { player.error != null || (player.firstFrame && player.positionMs >= 3_000) }
        assertEquals(null, player.error)
        waitForPicture("a torrent")
        changeSizes("A torrent")
        instrumentation.runOnMainSync { player.seekTo(25_000) }
        compose.waitUntil(30_000) { player.positionMs >= 26_000 && !player.buffering }
        shot("15-torrent-playing")
        instrumentation.runOnMainSync { player.close() }
        // Nothing of it stays on the phone.
        val folder = File(instrumentation.targetContext.cacheDir, "torrents")
        compose.waitUntil(10_000) { folder.walk().none { it.isFile } }

        // It was being watched, so opening it again gets it ready without a tap, and leaving lets it go.
        val film = AppGraph.store.watching.value.single().title
        instrumentation.runOnMainSync { player.open(film) }
        compose.waitUntil(30_000) { folder.walk().any { it.isFile } }
        assertEquals(null, player.playing)
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.firstFrame && player.positionMs >= 25_000 }
        instrumentation.runOnMainSync { player.close() }
        compose.waitUntil(10_000) { folder.walk().none { it.isFile } }
    }

    /** The app does less on such a network, so a test can fail when the emulator moves to one. */
    private fun metered() = instrumentation.targetContext.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered

    @Test fun whatWasSeenBeforeIsThereAtOnce() {
        addBoth()
        waitFor("The Long Tide")
        compose.onNodeWithText("The Long Tide").performClick()
        waitFor("360p")
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.firstFrame }
        instrumentation.runOnMainSync { player.seekTo(20_000) }
        compose.waitUntil(30_000) { player.positionMs >= 21_000 && !player.buffering }
        instrumentation.runOnMainSync { player.close() }

        // Part way through it, so its page opens it too, without playing or showing it.
        val film = AppGraph.store.watching.value.single()
        instrumentation.runOnMainSync { player.open(film.title) }
        val opened = runCatching { compose.waitUntil(30_000) { player.prepared } }
        assertTrue("metered ${metered()}, ${player.versions.map { "${it.loading} ${it.versions.size} ${it.problem}" }}, " + player.player.describePicture(), opened.isSuccess)
        Thread.sleep(1_500)
        assertEquals(null, player.playing)
        assertEquals(false, player.isPlaying)
        assertEquals(film, AppGraph.store.watching.value.single())
        shot("24-ready")
        val pressed = System.currentTimeMillis()
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(10_000) { player.isPlaying && player.firstFrame }
        android.util.Log.i("WatchTest", "Ready stream started in ${System.currentTimeMillis() - pressed} ms")
        compose.waitUntil(10_000) { player.positionMs >= film.positionMs + 1_000 }
        waitForPicture("a stream opened early")
        // There isn't enough film left for all of these. The place changes before the jump is made, so it waits for film after it.
        instrumentation.runOnMainSync { player.seekTo(1_000) }
        compose.waitUntil(10_000) { player.positionMs in 2_500..10_000 && !player.buffering }
        changeSizes("A stream opened early")
        instrumentation.runOnMainSync { player.close() }

        // Nothing answers now, and Home and the page still have what they had.
        silent = true
        instrumentation.runOnMainSync { AppGraph.catalogues.refresh() }
        waitFor("Low Water")
        instrumentation.runOnMainSync { player.open(film.title.copy(description = null, runtime = null)) }
        waitFor("A lighthouse keeper counts")
        instrumentation.runOnMainSync { player.close() }
    }

    @Test fun theNextEpisodeKeepsTheSoundAndSubtitles() {
        severalTracks = true
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithText("Harbour Lights").performClick()
        waitFor("Episode one")
        fun picked(kind: Track.Kind) = player.tracks.firstOrNull { it.kind == kind && it.selected }?.name
        fun track(name: String) = player.tracks.first { it.name == name }
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.firstFrame && player.tracks.size == 6 }
        instrumentation.runOnMainSync { player.selectAudio(track("Dub")); player.selectSubtitles(track("Dialogue")) }
        compose.waitUntil(10_000) { picked(Track.Kind.AUDIO) == "Dub" && picked(Track.Kind.SUBTITLES) == "Dialogue" }
        instrumentation.runOnMainSync { player.choose(player.episodes[1]); player.playFirst() }
        compose.waitUntil(30_000) { player.playing?.name == "Episode two" && player.firstFrame }
        compose.waitUntil(10_000) { picked(Track.Kind.AUDIO) == "Dub" && picked(Track.Kind.SUBTITLES) == "Dialogue" }
        // Off stays off too.
        instrumentation.runOnMainSync { player.selectSubtitles(null); player.choose(player.episodes[0]); player.playFirst() }
        val back = runCatching { compose.waitUntil(30_000) { player.playing?.name == "Episode one" && player.firstFrame } }
        assertTrue("episode ${player.episode?.key} playing ${player.playing?.name} waiting ${player.playWhenFound} opening ${player.opening} at ${player.positionMs} error ${player.error}, ${player.versions.map { "${it.loading} ${it.versions.size} ${it.problem}" }}, " + player.player.describePicture(), back.isSuccess)
        compose.waitUntil(10_000) { picked(Track.Kind.AUDIO) == "Dub" }
        assertEquals(null, picked(Track.Kind.SUBTITLES))
        instrumentation.runOnMainSync { player.close() }
    }

    @Test fun introsAndCreditsCanBeSkipped() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithText("Harbour Lights").performClick()
        waitFor("Episode one")
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.skip != null }
        assertEquals("Skip intro", player.skip!!.kind.label)
        compose.waitUntilAtLeastOneExists(hasTestTag("skip"), 5_000)
        shot("16-skip-intro")
        compose.onNodeWithTag("skip").performClick()
        compose.waitUntil(10_000) { player.positionMs in 20_000..24_000 && player.skip == null }
        // By the credits there's nothing left but the next episode.
        instrumentation.runOnMainSync { player.seekTo(26_000) }
        waitFor("Next episode")
        shot("17-next-episode")
        compose.onNodeWithTag("skip").performClick()
        compose.waitUntil(30_000) { player.episode?.number == 2 && player.playing?.name == "Episode two" && player.firstFrame }
    }

    /** With every intro skipped, one at the start is never loaded first, and is still there to go back to. */
    @Test fun anEpisodeStartsAfterItsIntro() {
        addBoth()
        instrumentation.runOnMainSync { AppGraph.store.updateSettings { it.copy(intros = 2) } }
        try {
            compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
            waitFor("Harbour Lights")
            compose.onNodeWithText("Harbour Lights").performClick()
            waitFor("Episode one")
            // Known before it's played, as it is when the episode before has just been on.
            kotlinx.coroutines.runBlocking { AppGraph.skipTimes.find("imdb_id=tt0000009&season=1&episode=1", "series") }
            val places = java.util.concurrent.CopyOnWriteArrayList<Long>()
            val watcher = kotlin.concurrent.thread { runCatching { while (true) { if (player.isPlaying && player.firstFrame) places += player.positionMs; Thread.sleep(50) } } }
            instrumentation.runOnMainSync { player.playFirst() }
            val said = runCatching { compose.waitUntil(30_000) { player.skipped != null } }.isSuccess
            watcher.interrupt()
            assertTrue("at ${player.positionMs}, $places, " + player.player.describePicture(), said && places.first() >= 19_000)
            compose.onNodeWithTag("unskip").performClick()
            compose.waitUntil(10_000) { player.positionMs in 1_000..8_000 && !player.buffering }
            compose.waitUntil(10_000) { player.positionMs in 4_000..15_000 }
            assertEquals(null, player.error)
        } finally {
            instrumentation.runOnMainSync { player.close(); AppGraph.store.updateSettings { it.copy(intros = 1) } }
        }
    }

    @Test fun theLogoAndEpisodeShowAndTheSmallWindowPlaysOn() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithText("Harbour Lights").performClick()
        waitFor("Episode one")
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.firstFrame && player.isPlaying }
        // Kept up by pausing, and after a while it says what it's about.
        instrumentation.runOnMainSync { player.fullscreen = true; player.togglePlay() }
        compose.waitUntilAtLeastOneExists(hasTestTag("logo"), 10_000)
        waitFor("S1 E1 · Moorings")
        compose.waitUntilAtLeastOneExists(hasTestTag("about"), 10_000)
        shot("20-logo-paused")
        instrumentation.runOnMainSync { player.togglePlay(); player.fullscreen = false }
        waitForPicture("before the small window")

        val starts = player.player.pictureStarts
        fun small() = compose.activity.isInPictureInPictureMode
        fun wait(what: String, until: () -> Boolean) = assertTrue(
            "$what: small ${small()} playing ${player.isPlaying} at ${player.positionMs} error ${player.error}, " + player.player.describePicture(),
            runCatching { compose.waitUntil(20_000, until) }.isSuccess,
        )
        // Long enough for Android to have been told.
        Thread.sleep(500)
        shell("input keyevent KEYCODE_HOME")
        wait("no small window") { small() }
        val from = player.positionMs
        wait("it stopped in the small window") { player.isPlaying && player.positionMs >= from + 2_000 }
        shot("21-small-window")
        val app = instrumentation.targetContext
        app.sendBroadcast(SmallWindow.intent(app, SmallWindow.TOGGLE))
        wait("the small window's button didn't pause it") { !player.isPlaying }
        app.sendBroadcast(SmallWindow.intent(app, SmallWindow.TOGGLE))
        wait("the small window's button didn't start it") { player.isPlaying }
        shell("am start -n ${app.packageName}/${MainActivity::class.java.name}")
        wait("it didn't come back") { !small() && compose.onAllNodesWithTag("playerVideo").fetchSemanticsNodes().isNotEmpty() }
        waitForPicture("after the small window")
        assertTrue("paused by coming back", player.isPlaying)
        assertEquals("the picture was started again", starts, player.player.pictureStarts)
        instrumentation.runOnMainSync { player.close() }
    }

    @Test fun holdingAnEpisodeGivesItsOptions() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Deep Quay")
        compose.onNodeWithText("Deep Quay").performClick()
        waitFor("Part 1")
        val title = player.title!!
        fun watched() = io.github.shoalapps.cuttlecinema.data.SeenList.watched(AppGraph.store.seen.value, title)
        fun hold(name: String, option: String) {
            compose.onNode(hasTestTag("episodes")).performScrollToNode(hasText(name))
            compose.onNode(hasTestTag("episode") and hasText(name)).performTouchInput { longClick() }
            compose.waitUntilAtLeastOneExists(hasTestTag("episode-menu"), 5_000)
            waitFor(option)
            if (option == "Mark all before") shot("19-episode-menu")
            compose.onNode(hasText(option, substring = true) and hasAnyAncestor(hasTestTag("episode-menu"))).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("episode-menu").fetchSemanticsNodes().isEmpty() }
        }
        hold("Part 3", "Mark all before")
        compose.waitUntil(5_000) { watched() == setOf("1:1", "1:2") }
        assertEquals("1:3", AppGraph.store.watching.value.single().episodeKey)
        hold("Part 2", "Mark as unwatched")
        compose.waitUntil(5_000) { watched() == setOf("1:1") }
        assertEquals("1:2", AppGraph.store.watching.value.single().episodeKey)
        compose.onAllNodesWithTag("watched", useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("${it.size}", it.size <= 1) }
        shot("20-watched")
        hold("Part 2", "Mark season 1 as watched")
        compose.waitUntil(5_000) { watched().size == 3 }
        assertEquals(0, AppGraph.store.watching.value.size)
        hold("Part 1", "Play")
        compose.waitUntil(30_000) { player.episode?.number == 1 && player.firstFrame && player.positionMs >= 12_000 }
        instrumentation.runOnMainSync { player.pause() }
        hold("Part 1", "Play from the start")
        compose.waitUntil(20_000) { player.isPlaying && player.positionMs in 1_000..9_000 }
        instrumentation.runOnMainSync { player.close() }
    }

    /** Nobody has timed these. The first two share an opening, at different times, and the third has a new one. */
    @Test fun anOpeningPlaysOnceAndIsThenSkippedByItsSound() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Deep Quay")
        compose.onNodeWithText("Deep Quay").performClick()
        waitFor("Part 1")
        instrumentation.runOnMainSync { player.playFirst() }
        fun known() = kotlinx.coroutines.runBlocking { AppGraph.sounds.of(listOf("tt0000010")) }
        val heard = runCatching { compose.waitUntil(60_000) { player.positionMs >= 21_000 && known().any { it.stretches.isNotEmpty() && it.watched.size >= 4 } } }
        assertTrue("metered ${metered()}, at ${player.positionMs}, ${known().map { r -> "${r.stretches.map { it.prints.size }} ${r.watched}" }}, ${player.player.describePicture()}", heard.isSuccess)
        assertEquals(null, player.skipped)

        instrumentation.runOnMainSync { player.choose(player.episodes[1]); player.playFirst() }
        val skipped = runCatching { compose.waitUntil(40_000) { player.skipped != null } }
        assertTrue("at ${player.positionMs}, ${known().map { r -> "${r.stretches.map { it.prints.size }} ${r.marks} ${r.watched}" }}", skipped.isSuccess)
        compose.waitUntilAtLeastOneExists(hasTestTag("unskip"), 5_000)
        shot("18-watch-intro")
        compose.waitUntil(10_000) { player.positionMs in 23_500..32_000 }
        // Going back to it plays it.
        compose.onNodeWithTag("unskip").performClick()
        compose.waitUntil(10_000) { player.positionMs in 2_000..6_000 && !player.buffering }
        compose.waitUntil(20_000) { player.positionMs in 9_000..20_000 }
        assertEquals("Skip intro", player.skip?.kind?.label)

        instrumentation.runOnMainSync { player.choose(player.episodes[2]); player.playFirst() }
        compose.waitUntil(40_000) { player.playing?.name == "Part 3" && player.firstFrame && player.positionMs >= 14_000 }
        assertTrue("${player.positionMs}", player.positionMs < 20_000)
        assertEquals(null, player.skipped)
        assertEquals(null, player.error)
        instrumentation.runOnMainSync { player.close() }
    }

    /** A pretend one, so this is about where the film goes and what the buttons do, not whether a real TV plays it. */
    @Test fun aTvTakesOverAndGivesBack() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithText("Harbour Lights").performClick()
        waitFor("Episode one")
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.firstFrame && player.positionMs >= 2_000 }
        PretendChromecast().use { tv ->
            fun state() = "tv ${tv.told} ${tv.loads.map { "${it.title} ${it.type} ${it.startMs} ${it.answer} ${it.firstBytes}" }}, on ${player.onTv}, playing ${player.isPlaying} at ${player.positionMs}, ${Casting.stage} ${Casting.problem}, episode ${player.episode?.number}, " + player.player.describePicture()
            fun wait(what: String, until: () -> Boolean) = assertTrue("$what: " + state(), runCatching { compose.waitUntil(30_000, until) }.isSuccess)

            instrumentation.runOnMainSync { Casting.connect(instrumentation.targetContext, tv.tv) }
            wait("goes over") { player.onTv && player.isPlaying }
            tv.loads.single().let {
                assertEquals("video/x-matroska", it.type)
                assertEquals("1a45dfa3", it.firstBytes)
                assertTrue(state(), it.startMs >= 2_000)
            }
            assertTrue(state(), player.player.paused)
            // The video is one button to a screen reader, so what's on it is only in the unmerged tree.
            wait("says so") { compose.onAllNodesWithTag("onTv", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            shot("19-on-a-tv")

            // The skip button works over there too.
            instrumentation.runOnMainSync { player.seekTo(0) }
            wait("has an intro to skip") { player.skip != null }
            instrumentation.runOnMainSync { player.skip(player.skip!!) }
            wait("skips it") { tv.positionMs in 20_000..30_000 }
            instrumentation.runOnMainSync { player.togglePlay() }
            wait("pauses") { !player.isPlaying && tv.told.last() == "PAUSE" }
            instrumentation.runOnMainSync { player.togglePlay() }
            wait("plays on") { player.isPlaying && tv.told.last() == "PLAY" }

            tv.finish()
            wait("goes on to the next one") { tv.loads.size == 2 && player.episode?.number == 2 && player.onTv && player.isPlaying }

            instrumentation.runOnMainSync { player.seekTo(12_000) }
            wait("moves") { tv.positionMs in 12_000..20_000 }
            instrumentation.runOnMainSync { Casting.leave() }
            wait("comes back") { !player.onTv && player.positionMs in 12_000..25_000 && player.paused }
            wait("stops the TV") { "STOP" in tv.told }
            instrumentation.runOnMainSync { player.togglePlay() }
            val from = player.positionMs
            wait("plays here again") { player.isPlaying && player.positionMs > from + 1_000 }
        }
        instrumentation.runOnMainSync { player.close() }
    }

    @Test fun theNextEpisodePlaysWhenOneEnds() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithText("Harbour Lights").performClick()
        waitFor("Episode one")
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(30_000) { player.firstFrame && player.positionMs >= 1_000 }
        // Long enough for the next one to be looked for before this one ends.
        compose.waitUntil(20_000) { player.positionMs >= 12_000 }
        // Its start is fetched while this one still plays.
        assertTrue("asked for: $asked", runCatching { compose.waitUntil(15_000) { "/film.mkv?two" in asked } }.isSuccess)
        assertEquals(1, player.episode?.number)
        instrumentation.runOnMainSync { player.seekTo(37_000) }
        compose.waitUntil(30_000) { player.episode?.number == 2 && player.playing?.name == "Episode two" && player.firstFrame && player.positionMs in 1_000..20_000 }
        assertEquals(null, player.error)
        // Finishing one puts the next on Home, before any of it has been watched.
        instrumentation.runOnMainSync { player.choose(player.episodes.first()); player.playFirst() }
        compose.waitUntil(30_000) { player.episode?.number == 1 && player.firstFrame }
        instrumentation.runOnMainSync { player.seekTo(39_000); player.close() }
        assertEquals("1:2" to true, AppGraph.store.watching.value.single().let { it.episodeKey to it.isNext })
        // Home is still scrolled down to the show, and the row is near the top.
        compose.waitUntilAtLeastOneExists(hasTestTag("shelves"), 10_000)
        compose.onNodeWithTag("shelves").performScrollToNode(hasTestTag("next-up"))
        compose.onNodeWithTag("next-up").assertIsDisplayed()
    }

    @Test fun aMediaServerCanBeSignedInToAndPlays() {
        waitFor("Bring your own films")
        compose.onNodeWithText("Add a source").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("add-server"), 5_000)
        compose.onNodeWithTag("add-server").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("server-address"), 5_000)
        // As it would be typed, without the "http".
        compose.onNodeWithTag("server-address").performTextInput(server.url("/home").toString().removePrefix("http://"))
        compose.onNodeWithTag("server-address").performImeAction()
        waitFor("The shed")
        shot("19-server")
        compose.onNodeWithTag("server-name").performTextInput("sam")
        compose.onNodeWithTag("server-password").performTextInput("hunter2")
        compose.onNodeWithTag("server-password").performImeAction()
        compose.waitUntil(10_000) { AppGraph.store.sources.value.singleOrNull()?.source?.name == "The shed" }
        assertEquals(listOf("Shed films"), AppGraph.store.sources.value.single().source.categories.map { it.name })
        waitFor("Home")
        compose.onNodeWithText("Home").performClick()
        waitFor("Boathouse")
        compose.onNodeWithText("Boathouse").performClick()
        waitFor("The good copy")
        shot("20-server-film")
        instrumentation.runOnMainSync { player.playFirst() }
        compose.waitUntil(20_000) { player.firstFrame && player.positionMs > 1_000 }
        waitForPicture("from a media server")
        instrumentation.runOnMainSync { player.seekTo(12_000); player.close() }
        compose.waitUntil(10_000) { sent.any { it.first == "/home/Sessions/Playing/Stopped" } }
        assertEquals("/home/Sessions/Playing", sent.map { it.first }.first { it.startsWith("/home/Sessions") })
        fun kept() = File(instrumentation.targetContext.dataDir, "shared_prefs").listFiles().orEmpty()
        // Android keeps a .bak beside a file only while it writes it, so it could go before it's read here.
        compose.waitUntil(10_000) { kept().none { it.extension == "bak" } }
        val kept = kept()
        assertTrue(kept.none { "hunter2" in it.readText() })
        assertTrue("shed" !in AppGraph.log.text("", AppGraph.store.sources.value.map { it.source }).lowercase())
    }

    /** What Nuvio says of what was watched, once that's something new. */
    @Volatile private var elsewhere: String? = null

    /** Nobody presses anything: coming back to the app is enough, and what couldn't be sent goes later. */
    @Test fun nuvioSyncsByItself() {
        val account = AppGraph.nuvio
        val app = instrumentation.targetContext
        fun pushes() = sent.count { it.first.endsWith("/sync_push_watched_items") }
        instrumentation.runOnMainSync { account.signIn("me@example.com", "hunter2") }
        compose.waitUntil(15_000) { account.profiles.size == 2 }
        instrumentation.runOnMainSync { account.choose(account.profiles[1]) }
        compose.waitUntil(15_000) { account.syncedAt > 0 && !account.busy }
        account.gapMs = 0
        try {
            // Watched on another device meanwhile.
            elsewhere = """[{"content_id":"tt0000010","content_type":"series","season":1,"episode":3,"position":12000,"duration":60000,"last_watched":${System.currentTimeMillis()}}]"""
            shell("input keyevent KEYCODE_HOME")
            Thread.sleep(1_500)
            shell("am start -n ${app.packageName}/${MainActivity::class.java.name}")
            compose.waitUntil(15_000) { AppGraph.store.watching.value.firstOrNull()?.let { it.title.name == "Deep Quay" && it.episodeKey == "1:3" && it.positionMs == 12_000L } == true }

            // Nuvio can't be reached, so this waits for Android to call.
            val jobs = app.getSystemService(android.app.job.JobScheduler::class.java)
            val title = AppGraph.store.watching.value.first().title
            silent = true
            instrumentation.runOnMainSync { account.marked(title, listOf(io.github.shoalapps.cuttlecinema.data.Episode(emptyList(), "Part 1", 1, 1)), true) }
            compose.waitUntil(15_000) { jobs.allPendingJobs.size == 2 }
            val before = pushes()
            silent = false
            shell("cmd jobscheduler run -f ${app.packageName} 1")
            compose.waitUntil(15_000) { pushes() > before }

            // Turned off, it leaves Nuvio alone.
            instrumentation.runOnMainSync { account.syncByItself(false) }
            assertEquals(0, jobs.allPendingJobs.size)
            Thread.sleep(1_000)
            val asks = asked.count { "/nuvio/" in it }
            instrumentation.runOnMainSync { AppGraph.sync.refreshIfOld() }
            Thread.sleep(1_500)
            assertEquals(asks, asked.count { "/nuvio/" in it })
        } finally { account.gapMs = 60_000 }
    }

    @Volatile private var severalQualities = false

    @Test fun theWantedQualityPlays() {
        severalQualities = true
        addBoth()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Settings")).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("settings"), 5_000)
        compose.onNodeWithTag("settings").performScrollToNode(hasText("Best quality"))
        shot("25-streams")
        compose.onAllNodesWithText("1080p")[0].performClick()
        compose.waitUntil(5_000) { AppGraph.store.settings.value.streamQuality == 1080 }
        try {
            instrumentation.runOnMainSync { player.open(io.github.shoalapps.cuttlecinema.data.Title("movie", "The Long Tide", listOf(io.github.shoalapps.cuttlecinema.data.Ref("test", "tt1")), imdb = "tt1")); player.playFirst() }
            compose.waitUntil(30_000) { player.firstFrame }
            assertEquals("Alpha 1080p", player.playing?.name)
            val alpha = player.versions.first { it.source.name == "Alpha" }
            assertEquals(listOf("Alpha 1080p", "Alpha 720p", "Alpha 4K", "Alpha 1080p HDCAM"), player.ordered(alpha.versions).map { it.name })
        } finally { instrumentation.runOnMainSync { AppGraph.store.updateSettings { it.copy(streamQuality = 0) } } }
    }

    @Test fun nuvioBringsOverWhatIsThere() {
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Settings")).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("settings"), 5_000)
        compose.onNodeWithTag("settings").performScrollToNode(hasText("Nuvio"))
        compose.onNodeWithText("Nuvio").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("nuvio-email"), 5_000)
        compose.onNodeWithTag("nuvio-email").performTextInput("me@example.com")
        compose.onNodeWithTag("nuvio-password").performTextInput("hunter2")
        compose.onNodeWithTag("nuvio-password").performImeAction()
        waitFor("Which profile is yours?")
        compose.onNodeWithText("Quay").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("nuvio-result"), 15_000)
        shot("18-nuvio")
        // The one that's turned off in Nuvio stays away.
        assertEquals(listOf("Alpha"), AppGraph.store.sources.value.map { it.source.name })
        assertEquals("en", AppGraph.store.settings.value.subtitleLanguage)
        // The finished episode leads to the next one, and the film can be carried on with.
        assertEquals(listOf("1:2" to true, null to false), AppGraph.store.watching.value.map { it.episodeKey to it.isNext })
        assertEquals(listOf("Low Water"), AppGraph.nuvio.library.map { it.name })
        assertEquals(setOf("1:2"), io.github.shoalapps.cuttlecinema.data.SeenList.watched(AppGraph.store.seen.value, io.github.shoalapps.cuttlecinema.data.Title("series", "Deep Quay", emptyList(), imdb = "tt0000010")))
        // What's watched here goes back, and that's the only thing that's ever written there.
        instrumentation.runOnMainSync { player.open(AppGraph.store.watching.value.first().title); player.playFirst() }
        // The player remembers its last position until a new film has opened.
        compose.waitUntil(20_000) { player.firstFrame && player.positionMs in 500..14_000 }
        instrumentation.runOnMainSync { player.seekTo(15_000) }
        compose.waitUntil(10_000) { player.positionMs > 15_500 }
        instrumentation.runOnMainSync { player.pause(); player.close() }
        compose.waitUntil(10_000) { sent.any { it.first.endsWith("/sync_push_watch_progress") } }
        assertTrue(sent.last { it.first.endsWith("/sync_push_watch_progress") }.second.contains("\"content_id\":\"tt0000009\",\"content_type\":\"series\",\"video_id\":\"tt0000009:1:2\",\"season\":1,\"episode\":2"))
        assertEquals(setOf("sync_push_watch_progress"), sent.map { it.first.substringAfterLast('/') }.filter { "push" in it || "delete" in it }.toSet())
        // Nothing of the password is left on the phone.
        fun kept() = File(instrumentation.targetContext.dataDir, "shared_prefs").listFiles().orEmpty()
        // Android keeps a .bak beside a file only while it writes it, so it could go before it's read here.
        compose.waitUntil(10_000) { kept().none { it.extension == "bak" } }
        val kept = kept()
        assertTrue(kept.none { "hunter2" in it.readText() || "me@example.com" in it.readText() })
    }

    @Test fun searchMergesEverySource() {
        addBoth()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Search")).performClick()
        compose.onNodeWithTag("search-field").performTextInput("tide")
        compose.onNodeWithTag("search-field").performImeAction()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Tide", substring = true).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(1_000)
        shot("9-search")
        // The two sources call it "The Long Tide" and "Long Tide, The". It shows once.
        compose.onAllNodesWithText("Long Tide", substring = true).assertCountEquals(1)
    }

    @Test fun anEpisodeCanBeChosenAndSourcesReorderedAndHidden() {
        addBoth()
        compose.onNodeWithTag("shelves").performScrollToNode(hasText("New shows"))
        waitFor("Harbour Lights")
        compose.onNodeWithText("Harbour Lights").performClick()
        waitFor("Slack Tide")
        compose.onNodeWithText("Slack Tide").performClick()
        // The tap plays it, and the screen stays on from then, not only once there's a picture.
        fun awake(view: android.view.View): Boolean = view.keepScreenOn || (view is android.view.ViewGroup && (0 until view.childCount).any { awake(view.getChildAt(it)) })
        compose.waitForIdle()
        assertTrue("The screen can turn off", player.awake && awake(compose.activity.window.decorView))
        compose.waitUntil(30_000) { player.playing?.name == "Episode two" && player.firstFrame && player.isPlaying }
        waitFor("Streams for S1 E2")
        shot("10-show")
        instrumentation.runOnMainSync { player.close() }

        val (beta, alpha) = AppGraph.store.sources.value.map { it.source }
        instrumentation.runOnMainSync {
            AppGraph.store.moveSource(alpha.key, -1)
            AppGraph.store.hideCategory(alpha.key, "series|shows", true)
        }
        assertEquals(listOf(alpha.key, beta.key), AppGraph.store.sources.value.map { it.source.key })
        compose.waitForIdle()
        compose.onAllNodesWithText("New shows").assertCountEquals(0)
        compose.onNodeWithText("Sources").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("source-row"), 5_000)
        compose.onAllNodesWithTag("source-row").onFirst().performClick()
        waitFor("Categories on Home")
        shot("11-source")
    }
}
