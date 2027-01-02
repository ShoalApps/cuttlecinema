package io.github.shoalapps.cuttlecinema.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** What one source calls a title. [videoId] is what it calls the film itself, where that's different. */
@Serializable
data class Ref(val source: String, val id: String, val videoId: String? = null)

/**
 * A film or show. Lists give a few of these fields, and the title's own page gives the rest.
 * The same title from several sources is one of these, with a [Ref] for each: see [Merge].
 */
@Serializable
data class Title(
    val type: String,
    val name: String,
    val refs: List<Ref>,
    /** "tt0063350": what makes a title from one source the same as a title from another. */
    val imdb: String? = null,
    /**
     * An IMDb id this has something to do with, but isn't sure to be: several cuts of one show can all
     * link to it. Good for looking things up, never for deciding that two titles are the same.
     */
    val linkedImdb: String? = null,
    val poster: String? = null,
    val background: String? = null,
    /** Its name as it's drawn on the poster, on nothing. */
    val logo: String? = null,
    val description: String? = null,
    val releaseInfo: String? = null,
    val runtime: String? = null,
    val rating: String? = null,
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
) {
    /** For lists on screen, and for remembering where you got to. */
    val key get() = "$type|" + refs.first().let { "${it.id}|${it.source.hashCode()}" }

    fun sameAs(other: Title): Boolean {
        if (type != other.type) return false
        if (refs.any { a -> other.refs.any { it.source == a.source && it.id == a.id } }) return true
        // What one source lists as two things are two things, whatever number they share.
        if (refs.any { a -> other.refs.any { it.source == a.source } }) return false
        return imdb != null && imdb == other.imdb
    }
}

@Serializable
data class Episode(
    val refs: List<Ref>,
    val title: String,
    val season: Int? = null,
    val number: Int? = null,
    val thumbnail: String? = null,
    val overview: String? = null,
    val released: String? = null,
    /** Some sources send an episode's versions along with it. They go out of date, so they aren't kept. */
    @Transient val versions: List<Version> = emptyList(),
    /** When its source says it was watched. Null when it doesn't say so. */
    @Transient val watchedAt: Long? = null,
) {
    /** The same episode has the same key whichever source it came from, as long as it's numbered. */
    val key get() = if (season != null && number != null) "$season:$number" else refs.first().id
    /** "S1 E4", as far as it's known. */
    val label get() = listOfNotNull(season?.let { if (it == 0) "Special" else "S$it" }, number?.let { "E$it" }).joinToString(" ")
}

object Episodes {
    /** The one after [now] in [all], unless it isn't out by [today] ("2026-12-29"). Specials don't follow the last season. */
    fun after(now: Episode, all: List<Episode>, today: String): Episode? =
        all.getOrNull(all.indexOfFirst { it.key == now.key }.takeIf { it >= 0 }?.plus(1) ?: -1)
            ?.takeIf { it.season != 0 || now.season == 0 }
            ?.takeIf { it.released == null || it.released <= today }
}

data class TitlePage(val title: Title, val episodes: List<Episode>)

data class SubtitleLink(val url: String, val lang: String)

/** One way to watch something, from one source. */
data class Version(
    val name: String,
    val detail: String,
    val kind: Kind,
    /** What to play or open. Blank when the app can do neither. */
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<SubtitleLink> = emptyList(),
    val filename: String? = null,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    /** Shared between people rather than sent from a site. */
    val torrent: Boolean = false,
    /** Which of a torrent's files it is, when the add-on says. */
    val fileIndex: Int? = null,
    /** The same for files that belong together, such as one release of a season. */
    val group: String? = null,
    /** What its source calls it, for telling the source how far you got. */
    val own: String? = null,
) {
    enum class Kind { PLAY, OPEN, UNSUPPORTED }

    val look by lazy(LazyThreadSafetyMode.PUBLICATION) { Look.of(this) }
}

/** Where you got to in a film or episode. */
@Serializable
data class Watching(
    val title: Title,
    /** Null for a film. */
    val episodeKey: String?,
    val label: String,
    val positionMs: Long,
    val durationMs: Long,
    /** When it was last watched. 0 for entries from before this was kept. */
    val at: Long = 0,
) {
    /** Not started: the episode before it was finished. */
    val isNext get() = positionMs == 0L
    val fraction get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}
