package io.github.shoalapps.cuttlecinema.player

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.shoalapps.common.player.cast.CastSource
import io.github.shoalapps.common.player.cast.CastVideo
import io.github.shoalapps.common.player.cast.Casting
import io.github.shoalapps.common.player.cast.WebFile
import io.github.shoalapps.cuttlecinema.data.SourceException
import io.github.shoalapps.cuttlecinema.data.Episode
import io.github.shoalapps.cuttlecinema.data.Episodes
import io.github.shoalapps.cuttlecinema.data.ErrorLog
import io.github.shoalapps.cuttlecinema.data.Fault
import io.github.shoalapps.cuttlecinema.data.Kept
import io.github.shoalapps.cuttlecinema.data.Merge
import io.github.shoalapps.cuttlecinema.data.Playback
import io.github.shoalapps.cuttlecinema.data.SeenList
import io.github.shoalapps.cuttlecinema.data.SeenMark
import io.github.shoalapps.cuttlecinema.data.SeenShow
import io.github.shoalapps.cuttlecinema.data.Skip
import io.github.shoalapps.cuttlecinema.data.SkipTimes
import io.github.shoalapps.cuttlecinema.data.Source
import io.github.shoalapps.cuttlecinema.data.Step
import io.github.shoalapps.cuttlecinema.data.Store
import io.github.shoalapps.cuttlecinema.data.SubtitleLink
import io.github.shoalapps.cuttlecinema.data.Title
import io.github.shoalapps.cuttlecinema.data.TitlePage
import io.github.shoalapps.cuttlecinema.data.TrackPick
import io.github.shoalapps.cuttlecinema.data.Version
import io.github.shoalapps.cuttlecinema.data.Watching
import io.github.shoalapps.cuttlecinema.skip.EpisodeId
import io.github.shoalapps.cuttlecinema.skip.Foresight
import io.github.shoalapps.cuttlecinema.skip.NowPlaying
import io.github.shoalapps.cuttlecinema.skip.Opening
import io.github.shoalapps.cuttlecinema.skip.Part
import io.github.shoalapps.cuttlecinema.skip.SkipFinder
import io.github.shoalapps.cuttlecinema.skip.SoundRecords
import io.github.shoalapps.cuttlecinema.skip.SoundSource
import io.github.shoalapps.cuttlecinema.torrent.TorrentEngine
import io.github.shoalapps.cuttlecinema.data.WatchList
import io.github.shoalapps.cuttlecinema.data.WatchSync
import io.github.shoalapps.cuttlecinema.data.Wish
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** What's open in the player sheet: the title, its episodes and versions, and the playback itself. */
class PlayerModel(
    context: Context, private val scope: CoroutineScope, private val store: Store, private val log: ErrorLog, private val skipTimes: SkipTimes, private val sounds: SoundRecords,
    private val sync: WatchSync, private val kept: Kept, private val http: OkHttpClient, startTorrents: () -> TorrentEngine,
) : MpvEngine.Events {
    // ---------------- The sheet, as in CuttleTube ----------------
    /** 0 is the mini player, 1 is the open page. */
    val expand = Animatable(0f)
    var sheetVisible by mutableStateOf(false); private set
    var sheetTarget = 1f; private set
    var sheetNonce by mutableIntStateOf(0); private set
    var fullscreen by mutableStateOf(false)

    fun showSheet(target: Float) { sheetVisible = true; sheetTarget = target; sheetNonce++ }
    fun collapse() { fullscreen = false; showSheet(0f) }
    /** The finger already moved the sheet; just remember where it's heading. */
    fun restSheet(target: Float) { sheetTarget = target }

    // ---------------- What's open ----------------
    /** Everything the sources know about it, merged. */
    var title by mutableStateOf<Title?>(null); private set
    var episodes by mutableStateOf<List<Episode>>(emptyList()); private set
    private var episodeKey by mutableStateOf<String?>(null)
    val episode: Episode? get() = episodeKey?.let { k -> episodes.firstOrNull { it.key == k } }
    /** Sources still to say what they know about it. */
    private var detailsWaiting by mutableIntStateOf(0)
    val loadingPage get() = detailsWaiting > 0
    /** Each source's versions, in the order the sources are in. */
    var versions by mutableStateOf<List<SourceVersions>>(emptyList()); private set
    val loadingVersions get() = versions.any { it.loading }
    /** What's in the player. Null until something is played. */
    var playing by mutableStateOf<Version?>(null); private set
    var subtitles by mutableStateOf<List<SubtitleLink>>(emptyList()); private set
    /** Play was pressed before there was a version to play. */
    var playWhenFound by mutableStateOf(false); private set

    private val detailJobs = mutableListOf<Job>()
    private val pages = HashMap<String, TitlePage>()
    private val versionJobs = HashMap<String, Job>()
    private var subtitleJob: Job? = null
    private var saver: Job? = null

    /** What's playing, and the start of what's next. */
    private val films by lazy { FilmCache(http, File(app.cacheDir, "films")) }
    private val subtitleDir = File(context.cacheDir, "subtitles")

    private var engine: MpvEngine? by mutableStateOf(null)
    private val app = context
    /** Started when first needed: it's a lot to load for someone who's only browsing. */
    val player: MpvEngine get() = engine ?: MpvEngine(app, this).also { engine = it }

    var onSessionChange: () -> Unit = {}

    val started get() = playing != null
    /** Something is open in the player that hasn't been asked for yet, which the screens don't show. */
    var preparing by mutableStateOf(false); private set
    /** It's open, so playing it takes no time. */
    val prepared get() = preparing && engine?.loaded == true
    private val shown get() = engine?.takeIf { !preparing }
    val isPlaying get() = if (onTv) Casting.remote.playing else shown?.isPlaying == true
    val error get() = torrentProblem ?: shown?.error
    val positionMs get() = if (onTv) Casting.remote.positionMs else shown?.positionMs ?: 0
    val durationMs get() = Casting.remote.durationMs.takeIf { onTv && it > 0 } ?: shown?.durationMs ?: 0
    val bufferedMs get() = if (onTv) 0 else shown?.bufferedMs ?: 0
    val buffering get() = playWhenFound || findingTorrent || starting || if (onTv) Casting.remote.waiting else shown?.buffering == true
    /** The last picture, while the next one is on its way. */
    val heldFrame get() = engine?.held
    val firstFrame get() = onTv || shown?.firstFrame == true
    val aspect get() = shown?.aspect ?: 0f
    /** Where the picture is on the screen: left, top, right and bottom. */
    var pictureArea by mutableStateOf<List<Float>?>(null)
    fun fill(amount: Float) { engine?.fill(amount) }
    val speed get() = engine?.speed ?: 1f
    val tracks get() = shown?.tracks.orEmpty()
    val paused get() = if (onTv) !Casting.remote.playing && !Casting.remote.waiting else shown?.paused ?: true
    val opening get() = findingTorrent || starting || shown?.opening == true
    /** Something plays on this phone or is about to, so the screen stays on. */
    val awake get() = !onTv && error == null && (isPlaying || playWhenFound || findingTorrent || starting || (shown?.opening == true && !paused))

    // ---------------- On a TV ----------------
    /** What's playing, as the TV knows it. New every time something is played. */
    private var tvKey by mutableStateOf<Any?>(null)
    /** The TV has it. mpv keeps the file open here, paused, because it knows the chapters and what kind of file it is. */
    val onTv get() = Casting.on && tvKey != null && Casting.key === tvKey

    init {
        Casting.onEnded = { if (onTv) finish() }
        scope.launch {
            // What's playing goes over when a TV is connected, and so does anything played while it is.
            snapshotFlow { tvKey.takeIf { Casting.on && playing != null && shown?.loaded == true } }.collect { if (it != null) toTv(it) }
        }
        scope.launch {
            // Back on the phone, paused where the TV had got to.
            snapshotFlow { Casting.left }.collect { left ->
                if (left != null) {
                    Casting.left = null
                    if (left.key === tvKey) engine?.seekTo(left.positionMs, exact = true)
                }
            }
        }
        scope.launch { snapshotFlow { onTv }.collect { onSessionChange() } }
    }

    private fun toTv(key: Any) {
        if (Casting.key === key) return
        val title = title ?: return
        val (url, headers) = sent ?: engine?.source ?: return
        val at = positionMs
        engine?.pause()
        val type = TvFormat.of(engine?.format)
        if (type == null) {
            Casting.refuse()
            engine?.resume()
            return
        }
        // A torrent is on this phone, where only the phone can get at it.
        val source = if (playing?.torrent == true) CastSource.File(WebFile(url, headers), type) else CastSource.Web(url, type, headers)
        val name = episode?.let { "${it.label} ${it.title}".trim() }?.ifEmpty { null }
        Casting.play(key, CastVideo(name ?: title.name, source, if (name != null) title.name else title.releaseInfo, title.background ?: title.poster), at)
    }

    /** So that the last thing doesn't go on over there while the next is being found. */
    private fun quietTv() {
        if (onTv && !Casting.remote.ended) Casting.remote.pause()
        tvKey = null
    }

    // ---------------- Torrents ----------------
    private val torrentEngine = lazy(startTorrents)
    private val torrents by torrentEngine
    private var torrentJob: Job? = null
    private var torrentStop: Job? = null
    private var torrentWatch: Job? = null
    private var torrentProblem by mutableStateOf<String?>(null)
    /** Looking for people to get it from, before there's anything to give the player. */
    private var findingTorrent by mutableStateOf(false)
    /** How a torrent is doing, to show while it's being waited for. */
    var torrentStatus by mutableStateOf<String?>(null); private set
    /** The first torrent ever picked, held until the notice about them has been read. */
    var torrentAsk by mutableStateOf<Version?>(null); private set
    var torrentsOn by mutableStateOf(store.settings.value.torrents); private set
    private val network = context.getSystemService(ConnectivityManager::class.java)

    init { scope.launch { store.settings.collect { torrentsOn = it.torrents } } }

    fun answerTorrentNotice(yes: Boolean) {
        val version = torrentAsk ?: return
        torrentAsk = null
        if (!yes) return
        store.updateSettings { it.copy(torrentNoticeRead = true) }
        play(version)
    }

    private fun wrongNetwork() = network.isActiveNetworkMetered && !store.settings.value.torrentsOnMobileData

    private fun playTorrent(version: Version, at: Long) {
        engine?.stop()
        sent = null
        films.close()
        if (wrongNetwork()) {
            torrentProblem = "Torrents wait for Wi-Fi. You can allow mobile data in Settings."
            return
        }
        findingTorrent = true
        torrentStatus = "Finding people who share this…"
        val stopping = torrentStop
        torrentJob = scope.launch {
            try {
                // Or it could stop this one instead of the last.
                stopping?.join()
                val address = torrents.open(version.url, version.fileIndex, version.filename, if (at > 0) resume?.fraction ?: fraction(openingNow()) else 0f)
                findingTorrent = false
                player.play(address, emptyMap(), at, wishes(), start = !Casting.on)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The engine is native, so a phone it can't run on throws something other than an exception.
                val said = e as? SourceException
                torrentProblem = said?.message ?: "Torrents don't work on this phone. The error log in Settings has the details."
                log.failed(versions.firstOrNull { s -> s.versions.any { it == version } }?.source?.key, Step.TORRENT, title?.type, said?.fault ?: Fault.UNEXPECTED, error = if (said == null) e else null)
                stopTorrent()
            }
        }
        torrentWatch = scope.launch {
            var idle = 0
            while (isActive) {
                delay(1_000)
                val waiting = wrongNetwork()
                idle = if (findingTorrent || isPlaying || buffering) 0 else idle + 1
                // Left paused for a while: nobody's watching, so don't keep sending it to others.
                val now = withContext(Dispatchers.IO) { torrents.hold(waiting || idle > 300); torrents.progress }
                torrentStatus = when {
                    waiting -> "Waiting for Wi-Fi"
                    now == null || now.people == 0 -> "Finding people who share this…"
                    else -> "From ${now.people} ${if (now.people == 1) "person" else "people"} at ${"%.1f".format(now.bytesPerSecond / 1_000_000.0)} MB/s"
                }
            }
        }
    }

    // ---------------- Getting the next episode ready ----------------
    /** What the sources have for the next episode, and the one of those to play. */
    private class Next(val key: String, val versions: List<SourceVersions>, val pick: Version) {
        private val found = SystemClock.elapsedRealtime()
        /** Some addresses only work for a few hours. */
        val fresh get() = SystemClock.elapsedRealtime() - found < FRESH_MS
        var fetching = false
        /** Where it will start, when what it opens with is to be skipped. */
        var opening: Opening? = null
    }
    private var next: Next? = null
    private var nextFor: String? = null
    private var nextJob: Job? = null
    /** Picked ahead of time, and played as soon as its episode is opened. */
    private var picked: Version? = null
    /** What was watched of the episode before, and the source it came from. The next should be the same kind. */
    private var like: Version? = null
    private var likeSource: String? = null
    private var likeJob: Job? = null
    /** That source has taken too long to answer, so anything will do. */
    private var likeOver = false

    /**
     * Called every so often while something plays. Finds the next episode, and fetches its start once this one has
     * enough saved ahead, so that it's there whenever you go on. On mobile data, and for a torrent, that waits until near the end.
     */
    private fun getNextReady() {
        val title = title ?: return
        val now = playing ?: return
        val episode = nextEpisode ?: return
        if (durationMs <= 0) return
        val nearEnd = durationMs - positionMs <= READY_MS
        val metered = network.isActiveNetworkMetered
        if (!nearEnd && (metered || !this.now.spare)) return
        if (metered && !store.settings.value.autoplayNext) return
        val known = next
        if (nextFor == episode.key && (known == null || known.fresh)) {
            if (known != null && !known.fetching) fetchNext(known, nearEnd)
            return
        }
        nextFor = episode.key
        next = null
        nextJob?.cancel()
        nextJob = scope.launch {
            val sources = store.sources.value.map { it.source }
            val from = versions.firstOrNull { s -> s.versions.any { it == now } }?.source?.key
            val about = about(title, episode, sources)
            val found = sources.mapNotNull { source ->
                val ask = source.versionsKey(about, episode)
                val sent = pages[source.key]?.episodes?.firstOrNull { it.key == episode.key }?.versions.orEmpty()
                if (ask == null) return@mapNotNull if (sent.isEmpty()) null else SourceVersions(source, null, sent)
                try { SourceVersions(source, ask, (sent + source.versions(about, episode)).distinct()) } catch (e: SourceException) { null }
            }
            fun playable(s: SourceVersions) = s.versions.filter { it.kind == Version.Kind.PLAY && usable(it) }
            // The same add-on first: another's could be another cut or language.
            val pick = wish.alike(now, found.filter { it.source.key == from }.flatMap(::playable)) ?: wish.alike(now, found.flatMap(::playable)) ?: return@launch
            next = Next(episode.key, found, pick).also { fetchNext(it, nearEnd) }
        }
    }

    // ---------------- Starting after an intro ----------------
    /** What was found out about how the episode with this key begins. */
    private var foreseen: Pair<String, Opening?>? = null
    private var foreseeJob: Job? = null
    /** The episode people's times are being asked for. */
    private var asking: String? = null
    /** Where what's being got ready was opened at. */
    private var earlyAt: Long? = null
    /** What was left out by starting after it, until that has been said. */
    private var jumped: Opening? = null
    private val nextFinder by lazy { SkipFinder(scope, sounds, soundReader) {} }

    private fun idOf(title: Title, episode: Episode?): EpisodeId? = episode?.takeIf { episodes.size > 1 }?.let {
        // Every cut of a show goes by the show's number here, as they share their openings.
        val names = listOfNotNull(title.imdb ?: title.linkedImdb) + title.refs.map { r -> "${r.source}|${r.id}" }
        EpisodeId(names, "${title.refs.first().id}|${it.key}", it.season ?: 0)
    }

    private fun keyOf(title: Title, episode: Episode) = "${title.key}|${episode.key}"

    /** [ask] also asks for shared times, which is only done for what's played or about to be. */
    private suspend fun openingOf(title: Title, episode: Episode, ask: Boolean): Opening? {
        val settings = store.settings.value
        if (!settings.skipButtons || settings.introsNow == 0) return null
        val id = idOf(title, episode) ?: return null
        // Unless every intro is skipped, it takes one that has been on here, which nobody else knows.
        val timed = if (ask && settings.introsNow == 2) skipTimes.question(title, episode)?.let { skipTimes.find(it, title.type) }.orEmpty() else emptyList()
        return Foresight.opening(sounds.of(id.show), id, timed, always = settings.introsNow == 2)
    }

    /** Looks up how the open episode begins while its streams are being found. */
    private fun foresee(ask: Boolean) {
        val title = title ?: return
        val episode = episode ?: return
        val key = keyOf(title, episode)
        if (foreseen?.let { it.first == key && it.second != null } == true) return
        // This is called again as more is found out about the title, which is no reason to start over.
        if (foreseeJob?.isActive == true && asking == key) return
        foreseeJob?.cancel()
        asking = key.takeIf { ask }
        foreseeJob = scope.launch { foreseen = key to openingOf(title, episode, ask) }
    }

    private var waitJob: Job? = null
    /** What to play once that's over. */
    private var waiting: Version? = null
    private var waitedFor: String? = null

    /** Knowing where it begins takes less time than loading an intro nobody wants, so [next] waits a moment for that. */
    private fun waitToKnow(next: Version): Boolean {
        val key = keyOf(title ?: return false, episode ?: return false)
        if (playing != null || resume != null || waitedFor == key || (preparing && next == early)) return false
        waiting = next
        if (waitJob?.isActive == true) return true
        foresee(ask = true)
        val asked = foreseeJob?.takeIf { it.isActive } ?: return false
        playWhenFound = true
        waitJob = scope.launch {
            withTimeoutOrNull(KNOW_MS) { asked.join() }
            waitJob = null
            waitedFor = key
            waiting?.let(::play)
        }
        return true
    }

    private fun stopWaiting() {
        waitJob?.cancel()
        waitJob = null
        waitedFor = null
        playWhenFound = false
    }

    /** Null for what doesn't start at its beginning anyway. */
    private fun openingNow(): Opening? {
        val settings = store.settings.value
        if (!settings.skipButtons || settings.introsNow == 0) return null
        val key = keyOf(title ?: return null, episode ?: return null)
        return foreseen?.takeIf { it.first == key }?.second?.takeIf { resume == null }
    }

    /** Whether going through the sound of [next]'s opening would tell more. */
    private suspend fun worthStudying(id: EpisodeId): Boolean {
        val settings = store.settings.value
        if (!settings.skipButtons || settings.introsNow == 0 || !settings.listenForIntros || network.isActiveNetworkMetered) return false
        return sounds.of(id.show).let { Foresight.comparable(it, id) && !Foresight.studied(it, id) }
    }

    /** This episode's opening is over, so it can count as one that has been on. */
    private fun pastOpening() = finder.openingDone && positionMs > (parts.firstOrNull { it.skip.kind == Skip.Kind.INTRO }?.skip?.endMs ?: 0) + 5_000

    /** Has what comes after each part that can be skipped here before it's skipped, and then what was left out at the start. */
    private suspend fun fetchAroundSkips() {
        val done = mutableSetOf<Long>()
        while (scope.isActive) {
            delay(1_000)
            if (playing?.torrent != false || onTv || !isPlaying || !firstFrame || network.isActiveNetworkMetered || !now.spare) continue
            val end = parts.firstNotNullOfOrNull { p -> p.skip.endMs?.takeIf { it > positionMs && it < durationMs - 10_000 && it !in done } }
            if (end != null) {
                done += end
                films.getPart(FilmCache.Moment(end, durationMs), PART_BYTES)
            } else if (leftOut) {
                leftOut = false
                films.getBefore(BEFORE_BYTES)
            }
        }
    }
    private var leftOut = false
    private var aroundJob: Job? = null

    private fun fetchNext(next: Next, nearEnd: Boolean) {
        val pick = next.pick
        val title = title ?: return
        val episode = nextEpisode ?: return
        val id = idOf(title, episode)
        if (pick.torrent) {
            if (!nearEnd || playing?.torrent != true || wrongNetwork() || !store.settings.value.autoplayNext) return
            next.fetching = true
            nextJob = scope.launch {
                next.opening = openingOf(title, episode, ask = true)
                torrents.prepare(pick.url, pick.fileIndex, pick.filename, fraction(next.opening))
                if (next.opening != null || id == null || !worthStudying(id)) return@launch
                study(next, title, episode, id, torrents.readFrom() ?: return@launch, emptyMap())
                if (next.opening != null) torrents.prepare(pick.url, pick.fileIndex, pick.filename, fraction(next.opening))
            }
        } else if (pick.own == null) {
            // A media server gives the address out when something starts, so there's nothing to fetch before.
            next.fetching = true
            nextJob = scope.launch {
                val length = durationMs
                next.opening = openingOf(title, episode, ask = true)
                if (next.opening == null && id != null && worthStudying(id)) {
                    // It can only be known again once this one has been on.
                    if (!nearEnd && !pastOpening()) { next.fetching = false; return@launch }
                    films.readFrom(pick.url, pick.headers, STUDY_BYTES)?.let { study(next, title, episode, id, it, pick.headers) }
                }
                films.getReady(pick.url, pick.headers, START_BYTES, next.opening?.let { FilmCache.Moment(it.endMs, it.lengthMs ?: length) })
            }
        }
    }

    private suspend fun study(next: Next, title: Title, episode: Episode, id: EpisodeId, url: String, headers: Map<String, String>) {
        val timed = skipTimes.question(title, episode)?.let { skipTimes.find(it, title.type) }.orEmpty()
        withTimeoutOrNull(STUDY_MS) { nextFinder.study(id, SoundSource(url, headers, null), timed) { !now.spare } }
        next.opening = openingOf(title, episode, ask = true)
    }

    /** How far into it an opening ends. Episodes of a show are about as long as each other. */
    private fun fraction(opening: Opening?): Float {
        val length = opening?.lengthMs ?: durationMs
        return if (opening == null || length <= 0) 0f else (opening.endMs.toFloat() / length).coerceIn(0f, 1f)
    }

    // ---------------- Getting this one ready ----------------
    private var early: Version? = null
    private var earlyJob: Job? = null

    /**
     * Opens what the play button would play, or fetches its start if it's a torrent. Whoever sends it can see
     * that, so it's only for something that was already being watched, unless it's been turned on for everything.
     */
    private fun getThisReady() {
        if (early != null || playing != null || playWhenFound || loadingVersions || loadingPage) return
        val settings = store.settings.value
        val pick = firstPlayable() ?: return
        // A media server is told when something starts, so its own aren't opened early.
        if (pick.own != null) return
        if (if (pick.torrent) !settings.torrentNoticeRead || wrongNetwork() else network.isActiveNetworkMetered) return
        val title = title ?: return
        if (!settings.torrentsEarly && store.watching.value.none { it.title.sameAs(title) }) return
        val stopping = torrentStop
        early = pick
        earlyJob = scope.launch {
            delay(EARLY_MS)
            if (!pick.torrent) return@launch openEarly(pick)
            foresee(ask = true)
            foreseeJob?.join()
            val from = resume?.fraction ?: fraction(openingNow())
            stopping?.join()
            if (playing != null) return@launch
            try { torrents.prepare(pick.url, pick.fileIndex, pick.filename, from) } catch (e: CancellationException) { throw e } catch (e: Throwable) { /* Playing it says what's wrong. */ }
            // It isn't kept going for a page that was left open.
            for (i in 1..KEEP_READY_SECONDS) {
                delay(1_000)
                if (playing != null) return@launch
                if (wrongNetwork()) break
            }
            stopTorrent()
        }
    }

    private suspend fun openEarly(pick: Version) {
        if (playing != null) return
        preparing = true
        earlyAt = null
        // On a phone it can't run on, playing it says so.
        foresee(ask = true)
        foreseeJob?.join()
        if (playing != null) { preparing = false; return }
        val at = resume?.positionMs ?: openingNow()?.endMs ?: 0
        earlyAt = at
        runCatching { player.prepare(films.play(pick.url, pick.headers), pick.headers, at, wishes()) }.onFailure { preparing = false; return }
        soundPicked = false
        subtitlesPicked = false
        withTimeoutOrNull(KEEP_READY_SECONDS * 1_000L) { pickLikeLastTime(); awaitCancellation() }
        if (playing == null) dropPrepared()
    }

    private fun dropPrepared() {
        if (!preparing) return
        engine?.stop()
        films.close()
        preparing = false
    }

    /** Starting the player takes a moment, so it's done while the page is being read. */
    private fun warmUpPlayer() {
        if (engine != null || versions.none { s -> s.versions.any { it.kind == Version.Kind.PLAY && usable(it) } }) return
        scope.launch { delay(EARLY_MS / 2); if (title != null) runCatching { player } }
    }

    private fun forgetEarly() {
        earlyJob?.cancel()
        earlyJob = null
        early = null
    }

    private fun forgetNext() {
        nextJob?.cancel()
        next = null
        nextFor = null
    }

    /** Knowing the network before the first tap saves the wait for it. Nothing is downloaded by this. */
    private fun warmUpTorrents() {
        if (torrentEngine.isInitialized() || !torrentsOn || !store.settings.value.torrentNoticeRead || wrongNetwork()) return
        if (versions.none { s -> s.versions.any { it.torrent } }) return
        scope.launch { try { torrents.warmUp() } catch (e: CancellationException) { throw e } catch (e: Throwable) { /* Playing one says what's wrong. */ } }
    }

    /** Another torrent is about to be opened, which lets go of this one itself and keeps what it can use. */
    private fun letTorrentGo() {
        torrentWatch?.cancel()
        torrentJob?.cancel()
        torrentJob = null
        findingTorrent = false
        torrentStatus = null
    }

    private fun stopTorrent() {
        val job = torrentJob
        letTorrentGo()
        if (!torrentEngine.isInitialized()) { job?.cancel(); return }
        val before = torrentStop
        torrentStop = scope.launch { job?.cancel(); before?.join(); torrents.stop() }
    }

    // ---------------- Intros, recaps and credits ----------------
    private var parts by mutableStateOf<List<Part>>(emptyList())
    private var skipQuestion: String? = null
    private var timesJob: Job? = null
    private var autoSkipper: Job? = null
    private val soundReader = PhoneSoundReader(context)
    private val finder = SkipFinder(scope, sounds, soundReader) { parts = it }
    /** What can be skipped right now. */
    val skip: Skip? get() = part?.skip
    private val part: Part? get() = if (firstFrame && !opening && store.settings.value.skipButtons) parts.firstOrNull { it.skip.covers(positionMs) } else null
    /** What was just skipped by itself, for as long as there's a way back to it. */
    var skipped by mutableStateOf<Skip?>(null); private set
    /** Skipping this leads to the next episode rather than to more of this one. */
    fun leadsOn(skip: Skip) = skip.kind == Skip.Kind.CREDITS && nextEpisode != null && skip.toEnd(durationMs)

    /** Asked again when the title's id is only found out while it plays. */
    private fun findSkips() {
        val title = title ?: return
        if (playing == null || !store.settings.value.skipButtons) return
        val question = skipTimes.question(title, episode) ?: return
        if (question == skipQuestion) return
        skipQuestion = question
        timesJob?.cancel()
        finder.times(null)
        timesJob = scope.launch { finder.times(skipTimes.find(question, title.type)) }
    }

    private val now = object : NowPlaying {
        override val ready get() = shown?.underWay == true
        override val moving get() = isPlaying && firstFrame && !buffering
        override val positionMs get() = this@PlayerModel.positionMs
        override val durationMs get() = this@PlayerModel.durationMs
        override val chapters get() = shown?.chapters.orEmpty()
        override val spare get() = !buffering && (bufferedMs - positionMs > SPARE_MS || bufferedMs > durationMs - 5_000)
        override val sound: SoundSource? get() {
            val (url, headers) = shown?.source ?: return null
            val torrent = playing?.torrent == true
            // A torrent is on the phone already. Anything else would be downloaded twice.
            if (!store.settings.value.listenForIntros || (!torrent && network.isActiveNetworkMetered)) return null
            // An address on this phone, from either of them, has a way to read without getting in the player's way.
            val quiet = if (torrent) TorrentEngine.QUIET else if (url != sent?.first) FilmCache.QUIET else ""
            return SoundSource(url + quiet, headers, tracks.firstOrNull { it.kind == Track.Kind.AUDIO && it.selected && !it.external }?.id)
        }
    }

    /** Called when something starts to play: finds what can be skipped in it, and skips what should be. */
    private fun watchSkips() {
        val title = title ?: return
        autoSkipper?.cancel()
        skipped = null
        if (!store.settings.value.skipButtons) return finder.stop()
        finder.start(idOf(title, episode), now)
        aroundJob?.cancel()
        aroundJob = scope.launch { fetchAroundSkips() }
        autoSkipper = scope.launch {
            // Each one once, so going back to an intro plays it.
            val done = mutableSetOf<Skip.Kind>()
            jumped?.let { opening ->
                jumped = null
                done += opening.parts.map { it.kind }
                while (!firstFrame || opening.lengthMs != null && durationMs <= 0) delay(100)
                // Learnt from another cut of it, so where it began is anyone's guess.
                if (opening.lengthMs != null && kotlin.math.abs(opening.lengthMs - durationMs) > 2_000) { done.clear(); leftOut = false; goTo(0, exact = true) }
                else {
                    skipped = opening.parts.last()
                    delay(BACK_MS)
                    skipped = null
                }
            }
            while (isActive) {
                delay(300)
                val part = part ?: continue
                val settings = store.settings.value
                val way = when (part.skip.kind) {
                    Skip.Kind.RECAP -> if (settings.introsNow == 2) 2 else 0
                    Skip.Kind.INTRO -> settings.introsNow
                    Skip.Kind.CREDITS -> settings.credits
                }
                if (!isPlaying || way == 0 || (way == 1 && part.seen != true)) continue
                // Going on to the next episode is a choice of its own, and after the last one there's nothing to go on to.
                if (part.skip.kind == Skip.Kind.CREDITS && part.skip.toEnd(durationMs) && !(leadsOn(part.skip) && settings.autoplayNext)) continue
                if (!done.add(part.skip.kind)) continue
                val onward = leadsOn(part.skip)
                skip(part.skip)
                if (onward) return@launch
                skipped = part.skip
                delay(BACK_MS)
                skipped = null
            }
        }
    }

    /** Back to what was skipped by itself. */
    fun unskip() {
        val back = skipped ?: return
        skipped = null
        goTo(back.startMs, exact = true)
    }

    private fun clearSkips() {
        autoSkipper?.cancel()
        aroundJob?.cancel()
        jumped = null
        leftOut = false
        timesJob?.cancel()
        skipQuestion = null
        skipped = null
        finder.stop()
    }

    fun skip(what: Skip) {
        val next = nextEpisode
        if (next != null && leadsOn(what)) {
            val done = title
            val was = episode
            choose(next)
            // Only its credits were left, so it isn't something to carry on with.
            done?.let { moveOn(it, next, was) }
            playFirst()
        } else {
            goTo(what.endMs?.coerceAtMost(durationMs) ?: durationMs, exact = true)
        }
    }

    val resume: Watching? get() = title?.let { store.position(it, episodeKey) }?.takeIf { !it.isNext }

    /** The picture shown where the video will be. */
    val artwork get() = episode?.thumbnail ?: title?.let { it.background ?: it.poster }
    /** Something can be played, or might be once the sources have answered. */
    val canPlay get() = loadingPage || loadingVersions || firstPlayable() != null

    /** Opens a title's page, at the episode with key [at] or where you left off. */
    fun open(next: Title, at: String? = null) {
        val same = title?.sameAs(next) == true
        showSheet(1f)
        // Opening what's already there brings it back rather than starting again.
        if (same && (at == null || at == episodeKey)) return
        stopPlayback()
        clear()
        title = next
        episodeKey = at ?: store.watching.value.firstOrNull { it.title.sameAs(next) }?.episodeKey
        findDetails(next)
        findVersions()
    }

    /** Asks every source at once. The page fills in as they answer, so a slow one holds nothing up. */
    private fun findDetails(opened: Title) {
        val sources = store.sources.value.map { it.source }
        val able = sources.filter { it.detailsKey(opened) != null }
        detailsWaiting = able.size
        able.forEach { source ->
            detailJobs += scope.launch {
                val key = "${source.key}|${source.detailsKey(opened)}"
                // What it said last time, until it answers.
                kept.page(key)?.let { pages[source.key] = it; showDetails(opened, sources) }
                try {
                    source.details(opened)?.let { pages[source.key] = it; takeMarks(it); launch { kept.keep(key, it) } }
                } catch (e: SourceException) {
                    // The page does without it. Its versions say what's wrong, if it has any.
                } finally {
                    if (isActive) {
                        detailsWaiting--
                        showDetails(opened, sources)
                    }
                }
            }
        }
    }

    /** Puts together what the sources have said so far. */
    private fun showDetails(opened: Title, sources: List<Source>) {
        // Always merged in the sources' order, so who answers first makes no difference.
        val known = sources.mapNotNull { pages[it.key] }
        if (known.isNotEmpty()) {
            val page = known.reduce(Merge::pages)
            // It keeps the name you tapped, whatever the others call it.
            val whole = Merge.titles(page.title, opened)
            title = whole.copy(
                name = opened.name.ifEmpty { page.title.name },
                refs = Merge.titles(opened, page.title).refs,
                // Opened as one of several versions, so it doesn't turn into the usual one.
                imdb = if (opened.imdb == null && opened.linkedImdb != null) null else whole.imdb,
            )
            episodes = page.episodes
        }
        // Where you left off may be an episode that only a slower source knows about.
        if (episode == null && (episodeKey == null || !loadingPage)) episodeKey = episodes.firstOrNull()?.key
        findVersions()
    }

    fun choose(next: Episode) {
        if (next.key == episodeKey) return
        val ready = this.next?.takeIf { it.key == next.key && it.fresh }
        playing?.let { now -> like = now; likeSource = versions.firstOrNull { s -> s.versions.any { it == now } }?.source?.key }
        // The torrent engine keeps what it has of the next one if that's opened before it's told to stop.
        stopPlayback(keepTorrent = ready?.pick?.torrent == true)
        clearVersions()
        episodeKey = next.key
        if (ready != null) {
            versions = ready.versions
            picked = ready.pick
            title?.let { foreseen = keyOf(it, next) to ready.opening }
        }
        findVersions()
    }

    val nextEpisode: Episode? get() = episode?.let { Episodes.after(it, episodes, LocalDate.now().toString()) }

    /** Done with this episode: the next one is lined up on Home, or the show is over for now. */
    private fun moveOn(title: Title, next: Episode?, done: Episode? = episode) {
        done?.let { store.markSeen(title, listOf(it.key), true) }
        if (next != null) store.nextUp(title, next) else store.forget(title)
    }

    // ---------------- Marking episodes by hand ----------------
    val today: String get() = LocalDate.now().toString()

    fun markWatched(these: List<Episode>, on: Boolean) {
        val title = title ?: return
        if (these.isEmpty()) return
        store.markSeen(title, these.map { it.key }, on)
        sync.mark(title, these, on)
        val entry = store.watching.value.firstOrNull { it.title.sameAs(title) }
        val at = entry?.let { e -> episodes.indexOfFirst { it.key == e.episodeKey } } ?: -1
        val keys = these.map { it.key }.toSet()
        if (on) {
            // What you were on is done with, so the next one takes its place on Home.
            if (entry != null && entry.episodeKey !in keys) return
            val last = episodes.lastOrNull { it.key in keys } ?: return
            val next = SeenList.next(last, episodes, SeenList.watched(store.seen.value, title), today)
            if (next != null) store.nextUp(title, next) else store.forget(title)
        } else {
            // Taken back, so it's next again, unless you've started something since.
            val first = episodes.firstOrNull { it.key in keys } ?: return
            if (entry?.isNext == true && at > episodes.indexOf(first)) store.nextUp(title, first)
        }
    }

    /** Where you got to in [of], when that's part way through it. */
    fun placeIn(of: Episode): Watching? = title?.let { store.position(it, of.key) }?.takeIf { !it.isNext }

    fun playEpisode(which: Episode, fromStart: Boolean = false) {
        val title = title ?: return
        if (which.key == episodeKey && playing != null) {
            if (fromStart) seekTo(0)
            if (paused) togglePlay()
            return
        }
        choose(which)
        if (fromStart && placeIn(which) != null) store.nextUp(title, which)
        playFirst()
    }

    /** Watched on a media server, as far as its episodes say. */
    private fun takeMarks(page: TitlePage) =
        store.mergeSeen(listOf(SeenShow(page.title, page.episodes.mapNotNull { e -> e.watchedAt?.let { e.key to SeenMark(true, it) } }.toMap())))

    private fun clearVersions() {
        versionJobs.values.forEach { it.cancel() }
        versionJobs.clear()
        subtitleJob?.cancel()
        versions = emptyList()
        subtitles = emptyList()
        stopWaiting()
        picked = null
    }

    private fun clear() {
        detailJobs.forEach { it.cancel() }
        detailJobs.clear()
        pages.clear()
        detailsWaiting = 0
        clearVersions()
        episodes = emptyList()
        episodeKey = null
        like = null
        likeSource = null
    }

    /**
     * Asks each source for its versions, each on its own. Called again whenever more is known about
     * the title, and then only asks the sources that can now be asked something new.
     */
    private fun findVersions() {
        val title = title ?: return
        val episode = episode
        // A show is watched an episode at a time, and its episodes aren't known yet.
        if (episode == null && (title.type == "series" || episodeKey != null)) return
        val before = versions.associateBy { it.source.key }
        val asks = mutableListOf<SourceVersions>()
        val sources = store.sources.value.map { it.source }
        val about = about(title, episode, sources)
        versions = sources.mapNotNull { source ->
            val ask = source.versionsKey(about, episode)
            // Sent along with the details, so there's nothing to wait for.
            val sent = pages[source.key]?.episodes?.firstOrNull { it.key == episode?.key }?.versions.orEmpty()
            val known = before[source.key]
            when {
                ask == null && sent.isEmpty() -> source.takeIf { !loadingPage }?.missingIds(about, episode)?.let { takes ->
                    log.missingIds(source.key, title.type, listOfNotNull(title.imdb) + title.refs.map { it.id } + episode?.refs.orEmpty().map { it.id }, takes)
                    SourceVersions(source, null, unasked = true)
                }
                ask == null -> SourceVersions(source, null, sent)
                known?.ask == ask -> known.copy(versions = (sent + known.versions).distinct())
                else -> SourceVersions(source, ask, sent, loading = true).also { asks += it }
            }
        }
        asks.forEach { entry ->
            versionJobs.remove(entry.source.key)?.cancel()
            versionJobs[entry.source.key] = scope.launch {
                var problem: String? = null
                val answer = try { entry.source.versions(about, episode) } catch (e: SourceException) { problem = e.message; emptyList() }
                versions = versions.map { if (it.source.key == entry.source.key) it.copy(versions = (it.versions + answer).distinct(), problem = problem, loading = false) else it }
                warmUpPlayer()
                playIfWaiting()
                warmUpTorrents()
                getThisReady()
            }
        }
        foresee(ask = false)
        findSkips()
        if (versions.isEmpty() && !loadingPage) log.failed(null, Step.VERSIONS, title.type, Fault.NO_ADDON)
        playIfWaiting()
        getThisReady()
    }

    /**
     * A cut of a show numbers its episodes in its own way, so the show's number would find the wrong ones.
     * It's only worth a try when nobody can be asked by the ids it came with.
     */
    private fun about(title: Title, episode: Episode?, sources: List<Source>): Title {
        val sure = title.copy(linkedImdb = null)
        return if (episode != null && sources.any { it.versionsKey(sure, episode) != null }) sure else title
    }

    /** Why nothing was asked for streams. */
    val noStreams get() =
        if (store.sources.value.none { it.source.hasStreams }) "None of your sources give streams. They only have lists, descriptions or subtitles, so add one that gives streams too."
        else "None of your sources that give streams cover this one."

    fun retry(entry: SourceVersions) {
        versions = versions.filterNot { it.source.key == entry.source.key }
        findVersions()
    }

    fun usable(version: Version) = version.kind != Version.Kind.UNSUPPORTED && (!version.torrent || torrentsOn)

    private val wish get() = Wish.of(store.settings.value, network.isActiveNetworkMetered)
    /** As they're listed: what would be played first comes first. */
    fun ordered(versions: List<Version>) = wish.order(versions)

    /** Something sent from a site starts sooner than a torrent, so torrents only come first when that's all there is. */
    private fun firstPlayable(): Version? {
        val all = versions.flatMap { s -> s.versions.filter { it.kind == Version.Kind.PLAY && usable(it) } }
        picked?.let { if (it in all) return it }
        like?.let { like ->
            val source = versions.firstOrNull { it.source.key == likeSource }
            if (source?.loading == true && !likeOver) return null
            wish.alike(like, all.filter { it in source?.versions.orEmpty() })?.let { return it }
        }
        val best = wish.order(all.filter { !it.torrent }).firstOrNull() ?: return wish.order(all).firstOrNull()?.takeIf { !loadingVersions && !loadingPage }
        // A source that hasn't answered yet may have just what's wanted.
        return best.takeIf { likeOver || !loadingVersions || wish.met(it) }
    }

    private fun playIfWaiting() {
        if (!playWhenFound) return
        val first = firstPlayable()
        if (first != null) play(first) else if (!canPlay) playWhenFound = false
    }

    /** The big play button: the first version there is, or the first to arrive. */
    fun playFirst() {
        playWhenFound = true
        likeOver = false
        foresee(ask = true)
        likeJob?.cancel()
        likeJob = scope.launch { delay(LIKE_MS); likeOver = true; playIfWaiting() }
        playIfWaiting()
    }

    fun play(next: Version) {
        if (next.kind != Version.Kind.PLAY || !usable(next)) return
        if (next.torrent && !store.settings.value.torrentNoticeRead) { playWhenFound = false; torrentAsk = next; return }
        val title = title ?: return
        if (waitToKnow(next)) return
        // Changing version part way through carries on from the same place.
        var at = if (playing != null && positionMs > 0 && !finished) positionMs else resume?.positionMs ?: 0
        var opening = if (at == 0L && playing == null) openingNow() else null
        // Opened already, and not worth opening again somewhere else.
        if (preparing && next == early && at == 0L) earlyAt?.takeIf { it != opening?.endMs }?.let { opening = null; at = it }
        opening?.let { at = it.endMs }
        savePosition()
        tellStopped()
        finished = false
        playWhenFound = false
        quietTv()
        playing = next
        tvKey = Any()
        preparing = false
        // If it's still being looked for, playing it waits for that instead of starting over.
        if (next != early) forgetEarly()
        picked = null
        forgetNext()
        findSkips()
        subtitles = next.subtitles
        if (next.torrent) letTorrentGo() else stopTorrent()
        torrentProblem = null
        startJob?.cancel()
        starting = false
        when {
            next.torrent -> playTorrent(next, at)
            next.own != null -> playOwn(next, at)
            else -> playWeb(next.url, next.headers, at)
        }
        // Only now, or it would still see the last one.
        jumped = opening
        leftOut = opening != null
        watchSkips()
        subtitleJob?.cancel()
        loadJob?.cancel()
        soundPicked = false
        subtitlesPicked = false
        subtitleJob = scope.launch {
            val asked = store.sources.value.map { (source) ->
                launch {
                    try { subtitles = (subtitles + source.subtitles(title, episode, next)).distinctBy { it.url } } catch (e: SourceException) { }
                }
            }
            pickLikeLastTime()
            findSubtitles { asked.all { it.isCompleted } }
        }
        saver?.cancel()
        saver = scope.launch {
            while (isActive) { delay(10_000); if (isPlaying) { savePosition(); getNextReady() } }
        }
    }

    /** Where what's open really comes from, when the player gets it from [films]. */
    private var sent: Pair<String, Map<String, String>>? = null

    private fun playWeb(url: String, headers: Map<String, String>, at: Long) {
        sent = url to headers
        player.play(films.play(url, headers), headers, at, wishes(), start = !Casting.on)
    }

    private var startJob: Job? = null
    /** Letting a media server know, before there's anything to give the player. */
    private var starting by mutableStateOf(false)

    private fun playOwn(version: Version, at: Long) {
        engine?.stop()
        val source = versions.firstOrNull { s -> s.versions.any { it == version } }?.source
        starting = true
        startJob = scope.launch {
            // It may still play when the server can't say more about it. If not, the player says so.
            val link = try { source?.start(version) } catch (e: SourceException) { null }
            starting = false
            playWeb(link ?: version.url, version.headers, at)
        }
    }

    /** Played to the end, so playing it again starts from the beginning. */
    private var finished = false

    fun togglePlay() {
        when {
            playing == null -> playFirst()
            // Nothing to pause yet, so it's called off.
            findingTorrent || starting -> stopPlayback()
            // Over, or the TV couldn't play it: sent again.
            onTv -> if (Casting.remote.ended) playing?.let(::play) else { Casting.remote.toggle(); savePosition() }
            isPlaying || (opening && !paused) -> { player.pause(); savePosition() }
            // Finished, or failed: start the same version again.
            !player.loaded && !opening -> playing?.let(::play)
            else -> player.resume()
        }
    }

    fun pause() {
        // Still on its way: it mustn't start by itself after you've left.
        stopWaiting()
        if (findingTorrent || starting) return stopPlayback()
        if (started) { if (onTv) Casting.remote.pause() else player.pause(); savePosition() }
    }
    fun seekTo(ms: Long) { goTo(ms); savePosition() }
    fun seekBy(ms: Long) { goTo(positionMs + ms, exact = true) }
    private fun goTo(ms: Long, exact: Boolean = false) {
        if (onTv) Casting.remote.seekTo(ms.coerceIn(0, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)) else player.seekTo(ms, exact)
    }
    fun changeSpeed(value: Float) = player.changeSpeed(value)

    private var speedBeforeHold: Float? = null
    /** Double speed for as long as a finger is held on the video. */
    fun holdFast(held: Boolean): Boolean {
        if (onTv) return Casting.remote.hold(held)
        if (held) {
            if (!isPlaying) return false
            speedBeforeHold = speed
            player.changeSpeed(2f)
            return true
        }
        speedBeforeHold?.let { player.changeSpeed(it) }
        speedBeforeHold = null
        return false
    }

    // Picked by hand, so it's remembered for the next episode, or for this film another day.
    fun selectAudio(track: Track) {
        soundPicked = true
        player.selectAudio(track.id)
        title?.let { t -> store.choose(t) { it.copy(sound = Tracks.pick(track)) } }
    }
    fun selectSubtitles(track: Track?) {
        subtitlesPicked = true
        loadJob?.cancel()
        player.selectSubtitles(track?.id)
        title?.let { t -> store.choose(t) { it.copy(subtitles = track?.let(Tracks::pick), noSubtitles = track == null) } }
    }
    fun addSubtitles(link: SubtitleLink) {
        subtitlesPicked = true
        load(link)
        title?.let { t -> store.choose(t) { it.copy(subtitles = TrackPick(Languages.code(link.lang), fromSource = true), noSubtitles = false) } }
    }
    private var loadJob: Job? = null
    /** Fetched before the player hears of it, which would otherwise hold everything up while it waits. */
    private fun load(link: SubtitleLink) {
        val version = playing ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            val file = SubtitleFiles.fetch(http, link.url, version, subtitleDir) ?: return@launch
            if (playing === version) player.addSubtitles(file.path, Tracks.languageName(link.lang), link.lang)
        }
    }

    private fun wishes() = store.settings.value.let {
        Tracks.wishes(title?.let(store::choice), listOf(it.soundLanguage, it.soundSecond), listOf(it.subtitleLanguage, it.subtitleSecond), it.subtitles)
    }

    /** Chosen by hand in what's playing, so they're left alone. */
    private var soundPicked = false
    private var subtitlesPicked = false

    /** The languages are asked for as a file opens. This finds the very track that was picked last time, where it has several in one language. */
    private suspend fun pickLikeLastTime() {
        val last = title?.let(store::choice) ?: return
        // Changing the sound while a file is still starting can leave mpv waiting for ever.
        while (engine?.underWay != true || engine?.tracks.isNullOrEmpty()) delay(50)
        val tracks = engine?.tracks.orEmpty()
        last.sound?.takeIf { !soundPicked }?.let { Tracks.like(it, tracks, Track.Kind.AUDIO) }?.takeIf { !it.selected }?.let { player.selectAudio(it.id) }
        last.subtitles?.takeIf { !subtitlesPicked && !it.fromSource }?.let { Tracks.like(it, tracks, Track.Kind.SUBTITLES) }?.let {
            if (!it.selected) player.selectSubtitles(it.id)
            // So nothing is fetched to go in its place.
            subtitlesPicked = true
        }
    }

    /** When the file has no subtitles in the languages asked for, takes them from a source that does. [answered] says every source has. */
    private suspend fun findSubtitles(answered: () -> Boolean) {
        val wishes = wishes()
        if (wishes.subtitles.isEmpty() || wishes.mode == 2) return
        while (tracks.isEmpty()) delay(250)
        // Sources can take a while, but subtitles that turn up much later would only surprise.
        for (i in 1..60) {
            if (subtitlesPicked) return
            when (val found = Tracks.subtitlesToAdd(tracks, subtitles, wishes, all = answered() || i == 60)) {
                is Tracks.Add.Nothing -> return
                is Tracks.Add.One -> return load(found.link)
                is Tracks.Add.NotYet -> delay(500)
            }
        }
    }

    fun savePosition() {
        val title = title ?: return
        if (playing == null || engine?.loaded != true) return
        tell()
        if (episodeKey != null && WatchList.finished(positionMs, durationMs)) return moveOn(title, nextEpisode)
        store.watched(Watching(title, episodeKey, episode?.label.orEmpty(), positionMs, durationMs))
    }

    /** What was last said about what's playing. */
    private var told: Playback? = null

    private fun tell() {
        val version = playing ?: return
        val title = title ?: return
        if (durationMs <= 0 || finished) return
        val source = versions.firstOrNull { s -> s.versions.any { it == version } }?.source ?: told?.takeIf { it.version == version }?.source
        val stage = if (told?.version == version) Playback.Stage.GOING else Playback.Stage.STARTED
        told = Playback(title, episode, source, version, positionMs, durationMs, paused, stage).also(sync::tell)
    }

    private fun tellStopped(atEnd: Boolean = false) {
        val last = told ?: return
        told = null
        sync.tell(last.copy(stage = Playback.Stage.STOPPED, positionMs = if (atEnd) last.durationMs else last.positionMs))
    }

    private fun stopPlayback(keepTorrent: Boolean = false) {
        savePosition()
        quietTv()
        tellStopped()
        saver?.cancel()
        subtitleJob?.cancel()
        forgetNext()
        forgetEarly()
        if (keepTorrent) letTorrentGo() else stopTorrent()
        startJob?.cancel()
        starting = false
        torrentProblem = null
        torrentAsk = null
        clearSkips()
        playing = null
        engine?.stop()
        sent = null
        films.close()
        preparing = false
        onSessionChange()
    }

    fun close() {
        val tv = onTv
        stopPlayback()
        // Closing it closes it on the TV too.
        if (tv) Casting.leave()
        clear()
        fullscreen = false
        sheetVisible = false
        title = null
        scope.launch { expand.snapTo(0f) }
    }

    override fun onFailed(code: Int) {
        // Nobody asked for it yet. If they do, it's tried again, and says so then.
        if (playing == null || onTv) return
        val from = versions.firstOrNull { s -> s.versions.any { it == playing } }
        log.failed(from?.source?.key, Step.PLAYING, title?.type, Fault.PLAYER, code)
    }

    override fun onChanged() = onSessionChange()

    /** Not while the TV has it: only the TV knows when that's over. */
    override fun onEnded() { if (!onTv) finish() }

    private fun finish() {
        if (playing == null) return
        // Playing it again then starts afresh, wherever that is.
        if (onTv) engine?.stop()
        finished = true
        tellStopped(atEnd = true)
        saver?.cancel()
        val next = nextEpisode
        title?.let { moveOn(it, next) }
        if (next == null) return stopTorrent()
        choose(next)
        if (store.settings.value.autoplayNext) playFirst()
    }
}

/** How long a torrent is kept ready for someone who hasn't pressed play. */
private const val KEEP_READY_SECONDS = 180

/** Long enough to tell looking from passing by. */
private const val EARLY_MS = 1_000L
/** How long playing waits to know whether an episode starts with something to skip. */
private const val KNOW_MS = 1_000L

/** How much has to be saved ahead before anything else may use the connection. */
private const val SPARE_MS = 15_000L

/** How much of the next episode is fetched ahead of time: about half a minute of a good copy. */
private const val START_BYTES = 24L * 1024 * 1024

/** The most that's kept of the next episode while its opening is looked for. All of it is of use once it plays. */
private const val STUDY_BYTES = 192L * 1024 * 1024
private const val STUDY_MS = 10 * 60_000L

/** What's fetched from the end of an intro on, before it's skipped. */
private const val PART_BYTES = 16L * 1024 * 1024

/** An intro that was left out is fetched afterwards, unless it's larger than this. */
private const val BEFORE_BYTES = 160L * 1024 * 1024

private const val FRESH_MS = 2 * 60 * 60_000L

/** How long the source of the last episode may take before another's is played. */
private const val LIKE_MS = 5_000L

/** How long there's a way back to what was skipped. */
private const val BACK_MS = 8_000L

/** How long before the end the next episode is looked for. */
private const val READY_MS = 5 * 60_000L

/** What one source has to watch. */
data class SourceVersions(
    val source: Source,
    /** What it was asked, so it isn't asked the same thing twice. */
    val ask: String?,
    val versions: List<Version> = emptyList(),
    val loading: Boolean = false,
    val problem: String? = null,
    /** Couldn't be asked, because nobody gave an id it knows this by. */
    val unasked: Boolean = false,
)
