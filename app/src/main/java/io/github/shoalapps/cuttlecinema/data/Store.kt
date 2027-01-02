package io.github.shoalapps.cuttlecinema.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Settings(
    /** 0 follows the phone, 1 is light, 2 is dark. */
    val theme: Int = 0,
    val dynamicColor: Boolean = true,
    val pitchBlack: Boolean = false,
    val autoPip: Boolean = true,
    val backgroundPlay: Boolean = false,
    val swipeGestures: Boolean = false,
    val doubleTapSeconds: Int = 10,
    /** Full screen cuts the picture's edges off instead of leaving black bars. Changed by pinching. */
    val fillScreen: Boolean = false,
    /** Asks IntroDB when intros, recaps and credits are. */
    val skipButtons: Boolean = true,
    /** From before [intros]: jumps over every intro and recap without a tap. */
    val autoSkip: Boolean = false,
    /** 0 leaves it to the button, 1 plays each different one once and then skips it, 2 always skips. */
    val intros: Int = 1,
    val credits: Int = 0,
    /** Reads the start and end of episodes a second time, to know an intro again by its sound. */
    val listenForIntros: Boolean = true,
    /** Goes on to the next episode when one ends. */
    val autoplayNext: Boolean = true,
    /** Two-letter codes. Blank leaves the choice to the file. */
    val soundLanguage: String = "",
    val subtitleLanguage: String = "",
    /** For when there's nothing in the first. */
    val soundSecond: String = "",
    val subtitleSecond: String = "",
    /** 0 always shows them, 1 only when the sound is in another language, 2 never. */
    val subtitles: Int = 0,
    /** The best quality to play by itself, as lines from top to bottom. 0 leaves it to the sources. */
    val streamQuality: Int = 0,
    /** The same on mobile data. 0 is no different there. */
    val streamQualityMobile: Int = 0,
    /** The largest to play by itself. 0 is any size. */
    val streamGigabytes: Int = 0,
    val torrents: Boolean = true,
    val torrentsOnMobileData: Boolean = false,
    /** Gets any stream ready, torrents or not, as soon as its page is open. Without it, only for what you were already watching. */
    val torrentsEarly: Boolean = false,
    /** Has read what playing a torrent means. */
    val torrentNoticeRead: Boolean = false,
) {
    val introsNow get() = if (autoSkip) 2 else intros
}

/** A source as it's kept: an add-on with its manifest, or a media server ("server") with its [SavedServer]. */
@Serializable
private data class SavedSource(val base: String, val manifest: String, val hidden: Set<String> = emptySet(), val kind: String = "addon")

/** Everything the app remembers, on this phone. */
class Store(context: Context, private val client: AddonClient, private val log: ErrorLog) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** Kept apart because sources can hold keys: this file is left out of cloud backups. */
    private val sourcePrefs = context.getSharedPreferences("sources", Context.MODE_PRIVATE)

    private var saved: List<SavedSource> = read(sourcePrefs.getString("sources", null)) ?: emptyList()

    private val _settings = MutableStateFlow(read<Settings>(prefs.getString("settings", null)) ?: Settings())
    val settings: StateFlow<Settings> = _settings
    private val _sources = MutableStateFlow(entries())
    /** In the order they were put in, which is the order of Home and of a title's versions. */
    val sources: StateFlow<List<SourceEntry>> = _sources
    // Kept with the sources: a title you're part way through notes which source it came from.
    private val _watching = MutableStateFlow(read<List<Watching>>(sourcePrefs.getString("watching", null)) ?: emptyList())
    /** Most recent first, one entry for each title. */
    val watching: StateFlow<List<Watching>> = _watching

    private val _choices = MutableStateFlow(read<List<Choice>>(sourcePrefs.getString("choices", null)) ?: emptyList())
    /** The sound and subtitles picked for each show and film. */
    val choices: StateFlow<List<Choice>> = _choices

    private val _seen = MutableStateFlow(read<List<SeenShow>>(sourcePrefs.getString("seen", null)) ?: emptyList())
    /** Which episodes have been watched, whether or not they were watched here. */
    val seen: StateFlow<List<SeenShow>> = _seen

    fun mergeSeen(shows: List<SeenShow>) {
        val next = shows.fold(_seen.value) { list, show -> SeenList.merge(list, show.title, show.marks) }
        if (next == _seen.value) return
        _seen.value = next
        sourcePrefs.edit().putString("seen", json.encodeToString(next)).apply()
    }

    fun forgetSeen() {
        _seen.value = emptyList()
        sourcePrefs.edit().remove("seen").apply()
    }

    fun markSeen(title: Title, episodes: Collection<String>, on: Boolean) {
        val known = SeenList.marks(_seen.value, title)
        val now = System.currentTimeMillis()
        // Only what changes, as this is asked for again and again near the end of an episode.
        mergeSeen(listOf(SeenShow(title, episodes.filter { (known[it]?.on == true) != on }.associateWith { SeenMark(on, now) })))
    }

    private inline fun <reified T> read(text: String?): T? = text?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private fun entries() = saved.mapNotNull { s ->
        runCatching {
            val source = when (s.kind) {
                "addon" -> AddonSource(AddonParser.manifest(s.base, s.manifest), client, log)
                "server" -> ServerSource(json.decodeFromString<SavedServer>(s.manifest), client, log)
                else -> return@mapNotNull null
            }
            SourceEntry(source, s.hidden)
        }.getOrNull()
    }

    fun updateSettings(change: (Settings) -> Settings) {
        _settings.value = change(_settings.value)
        prefs.edit().putString("settings", json.encodeToString(_settings.value)).apply()
    }

    /** Adds an add-on at the end, or brings the one at the same address up to date. */
    fun saveAddon(base: String, manifest: String) = save(SavedSource(base, manifest))

    /** The same for a media server, which is one source for each person signed in to it. */
    fun saveServer(server: SavedServer) = save(SavedSource(server.key, json.encodeToString(server), kind = "server"))

    private fun save(new: SavedSource) =
        saveSources(if (saved.any { it.base == new.base }) saved.map { if (it.base == new.base) it.copy(manifest = new.manifest) else it } else saved + new)

    fun removeSource(key: String) = saveSources(saved.filter { it.base != key })

    fun reorderSources(keys: List<String>) = saveSources(saved.sortedBy { s -> keys.indexOf(s.base).let { if (it < 0) Int.MAX_VALUE else it } })

    /** Moves a source [by] places. False when it's already at that end. */
    fun moveSource(key: String, by: Int): Boolean {
        val from = saved.indexOfFirst { it.base == key }
        if (from < 0 || from + by !in saved.indices) return false
        saveSources(saved.toMutableList().apply { add(from + by, removeAt(from)) })
        return true
    }

    fun hideCategory(key: String, category: String, hidden: Boolean) =
        saveSources(saved.map { if (it.base == key) it.copy(hidden = if (hidden) it.hidden + category else it.hidden - category) else it })

    private fun saveSources(list: List<SavedSource>) {
        saved = list
        sourcePrefs.edit().putString("sources", json.encodeToString(saved)).apply()
        _sources.value = entries()
    }

    fun position(title: Title, episodeKey: String?): Watching? =
        _watching.value.firstOrNull { it.title.sameAs(title) && it.episodeKey == episodeKey }

    fun watched(entry: Watching) = saveWatching(WatchList.update(_watching.value, entry.copy(at = System.currentTimeMillis())))
    fun nextUp(title: Title, episode: Episode) = saveWatching(WatchList.nextUp(_watching.value, title, episode, System.currentTimeMillis()))
    fun mergeWatching(others: List<Watching>) { if (others.isNotEmpty()) saveWatching(WatchList.merge(_watching.value, others)) }
    fun choice(title: Title): Choice? = Choices.of(_choices.value, title)
    fun choose(title: Title, change: (Choice) -> Choice) = saveChoices(Choices.update(_choices.value, title, change))
    fun forgetChoices() = saveChoices(emptyList())

    private fun saveChoices(list: List<Choice>) {
        _choices.value = list
        sourcePrefs.edit().putString("choices", json.encodeToString(list)).apply()
    }

    fun forget(title: Title) = saveWatching(_watching.value.filterNot { it.title.sameAs(title) })

    private fun saveWatching(list: List<Watching>) {
        _watching.value = list
        sourcePrefs.edit().putString("watching", json.encodeToString(list)).apply()
    }
}

object WatchList {
    private const val KEEP = 50

    /** Nothing is kept from the first few seconds, and a finished video leaves the list. */
    fun update(list: List<Watching>, entry: Watching): List<Watching> {
        if (entry.durationMs <= 0 || entry.positionMs < 10_000) return list
        val others = list.filterNot { it.title.sameAs(entry.title) }
        return if (finished(entry.positionMs, entry.durationMs)) others else (listOf(entry) + others).take(KEEP)
    }

    /** What was watched elsewhere. For a title that's in both, the later one stays. */
    fun merge(list: List<Watching>, others: List<Watching>): List<Watching> {
        val new = others.filter { o -> list.none { it.title.sameAs(o.title) && it.at >= o.at } }
        return (list.filter { l -> new.none { it.title.sameAs(l.title) } } + new).sortedByDescending { it.at }.take(KEEP)
    }

    /** The next episode takes the place of the one that was finished. */
    fun nextUp(list: List<Watching>, title: Title, episode: Episode, at: Long = 0): List<Watching> =
        (listOf(Watching(title, episode.key, episode.label, 0, 0, at)) + list.filterNot { it.title.sameAs(title) }).take(KEEP)

    /** The last few minutes are credits, up to a twentieth of the running time. */
    fun finished(positionMs: Long, durationMs: Long) = durationMs > 0 && positionMs >= durationMs * 95 / 100
}
