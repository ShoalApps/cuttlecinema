@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.shoalapps.cuttlecinema.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.shoalapps.cuttlecinema.AppGraph
import io.github.shoalapps.cuttlecinema.data.Episode
import io.github.shoalapps.cuttlecinema.data.SeenList
import io.github.shoalapps.cuttlecinema.data.Title
import io.github.shoalapps.cuttlecinema.data.Version
import io.github.shoalapps.cuttlecinema.player.PlayerModel
import io.github.shoalapps.cuttlecinema.player.SourceVersions
import io.github.shoalapps.cuttlecinema.player.formatDuration

/** Everything about a film or show, with what there is to watch of it beside it. */
@Composable
fun TitlePage(vm: PlayerModel, onWatch: () -> Unit, onBack: () -> Unit) {
    val title = vm.title ?: return
    val surface = MaterialTheme.colorScheme.surface
    Box(Modifier.fillMaxSize().background(surface)) {
        AsyncImage(title.background ?: title.poster, null, Modifier.fillMaxWidth().height(460.dp), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxWidth().height(460.dp).background(Brush.horizontalGradient(listOf(surface.copy(alpha = 0.85f), surface.copy(alpha = 0.35f)))))
        Box(Modifier.fillMaxWidth().height(461.dp).background(Brush.verticalGradient(0f to Color.Transparent, 1f to surface)))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 1000.dp
            Row(Modifier.fillMaxSize()) {
                Scrolling(Modifier.weight(1f).fillMaxHeight().testTag("title-page"), key = title.key) {
                    item(key = "about") { About(vm, title, onWatch) }
                    if (vm.episodes.size > 1) episodes(vm)
                    if (!wide) streams(vm)
                }
                if (wide) Surface(Modifier.width(400.dp).fillMaxHeight().padding(top = 24.dp, end = 24.dp, bottom = 24.dp), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f)) {
                    Scrolling(Modifier.fillMaxSize(), key = title.key) { streams(vm) }
                }
            }
        }
        IconButton(onBack, Modifier.padding(20.dp).background(surface.copy(alpha = 0.6f), RoundedCornerShape(50))) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
    }
}

@Composable
private fun Scrolling(modifier: Modifier, key: Any, content: LazyListScope.() -> Unit) = Box(modifier) {
    val state = remember(key) { androidx.compose.foundation.lazy.LazyListState() }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = 40.dp), content = content)
    VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).padding(2.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun About(vm: PlayerModel, title: Title, onWatch: () -> Unit) = Column(Modifier.padding(start = Edge, end = Edge, top = 120.dp).widthIn(max = 760.dp)) {
    NameOrLogo(title, 120.dp)
    Text(
        listOfNotNull(title.releaseInfo, title.runtime, title.rating?.let { "IMDb $it" }, title.genres.take(3).joinToString(", ").ifEmpty { null }).joinToString("  ·  "),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp),
    )
    val episode = vm.episode
    val resume = vm.resume
    FlowRow(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Button({ if (vm.started) onWatch() else vm.playFirst() }, Modifier.height(52.dp).testTag("play"), enabled = vm.canPlay && !vm.playWhenFound, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
            if (vm.playWhenFound) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.PlayArrow, null)
            val what = episode?.label?.takeIf { vm.episodes.size > 1 }.orEmpty()
            Text(if (vm.started) if (episode != null && vm.episodes.size > 1) "Back to $what" else "Back to the film" else if (resume != null) "Carry on $what".trim() else "Play $what".trim(), Modifier.padding(start = 10.dp, end = 6.dp), style = MaterialTheme.typography.titleMedium)
        }
        if (resume != null && !vm.started) {
            OutlinedButton({ if (episode != null) vm.picked { playEpisode(episode, fromStart = true) } else { AppGraph.store.forget(title); vm.picked { playFirst() } } }, Modifier.height(52.dp)) {
                Icon(Icons.Rounded.Replay, null, Modifier.size(20.dp))
                Text("From the start", Modifier.padding(start = 8.dp))
            }
            Text("${formatDuration(resume.positionMs / 1000)} of ${formatDuration(resume.durationMs / 1000)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (episode != null && vm.episodes.size > 1 && episode.overview != null) {
        Text(listOf(episode.label, episode.title).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 24.dp))
        Text(episode.overview, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
    }
    title.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 20.dp)) }
    if (vm.loadingPage && title.description == null) Waiting()
    Fact("Directed by", title.directors)
    Fact("Cast", title.cast)
}

@Composable
private fun Fact(label: String, values: List<String>) {
    if (values.isEmpty()) return
    Row(Modifier.padding(top = 10.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(values.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------- Episodes ----------------

private fun LazyListScope.episodes(vm: PlayerModel) = item(key = "episodes") {
    val seasons = remember(vm.episodes) { vm.episodes.map { it.season }.distinct() }
    var season by remember(vm.title?.key, vm.episode?.season) { mutableStateOf(vm.episode?.season ?: seasons.firstOrNull()) }
    val marks by AppGraph.store.seen.collectAsState()
    val watching by AppGraph.store.watching.collectAsState()
    val watched = remember(marks, vm.title) { vm.title?.let { SeenList.watched(marks, it) }.orEmpty() }
    Column(Modifier.padding(top = 28.dp)) {
        Text("Episodes", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = Edge))
        if (seasons.size > 1) androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = Edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(seasons) { s -> Chip(if (s == null) "Other" else if (s == 0) "Specials" else "Season $s", season == s) { season = s } }
        }
        vm.episodes.filter { it.season == season }.forEach { e ->
            EpisodeRow(vm, e, watched, remember(watching, vm.title, e.key) { vm.placeIn(e)?.fraction })
        }
    }
}

/** What can be done with an episode, from its button or a click with the other mouse button. */
private fun options(vm: PlayerModel, episode: Episode, watched: Set<String>): List<Pair<String, () -> Unit>> = buildList {
    val seen = episode.key in watched
    val part = vm.placeIn(episode) != null
    val before = SeenList.before(episode, vm.episodes, vm.today).filter { it.key !in watched }
    val season = SeenList.out(vm.episodes.filter { it.season == episode.season }, vm.today)
    val seasonSeen = season.isNotEmpty() && season.all { it.key in watched }
    add((if (part) "Carry on" else "Play") to { vm.picked { playEpisode(episode) } })
    if (part) add("Play from the start" to { vm.picked { playEpisode(episode, fromStart = true) } })
    add("Choose a stream" to { vm.choose(episode) })
    add((if (seen) "Mark as unwatched" else "Mark as watched") to { vm.markWatched(listOf(episode), !seen) })
    if (before.isNotEmpty()) add("Mark all before this as watched" to { vm.markWatched(before, true) })
    if (season.size > 1) add("Mark ${when (episode.season) { null -> "all of these"; 0 -> "all specials"; else -> "season ${episode.season}" }} as ${if (seasonSeen) "unwatched" else "watched"}" to {
        vm.markWatched(if (seasonSeen) season else season.filter { it.key !in watched }, !seasonSeen)
    })
}

@Composable
private fun EpisodeRow(vm: PlayerModel, e: Episode, watched: Set<String>, place: Float?) = ContextMenuArea({ options(vm, e, watched).map { (name, act) -> ContextMenuItem(name, act) } }) {
    val chosen = e.key == vm.episode?.key
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Edge - 12.dp, vertical = 2.dp).clip(RoundedCornerShape(18.dp))
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f) else Color.Transparent)
            .clickable { vm.picked { playEpisode(e) } }.pointerHoverIcon(PointerIcon.Hand).padding(12.dp).testTag("episode"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WatchedPicture(e.thumbnail, e.label, Modifier.width(184.dp).height(103.dp), e.key in watched, place)
        Column(Modifier.weight(1f).padding(start = 18.dp, end = 8.dp)) {
            Text(listOf(e.number?.toString(), e.title).filter { !it.isNullOrBlank() }.joinToString(". ").ifEmpty { e.label }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            e.released?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            e.overview?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${e.label}") }
            DropdownMenu(menu, { menu = false }) { if (menu) options(vm, e, watched).forEach { (name, act) -> DropdownMenuItem({ Text(name) }, { menu = false; act() }) } }
        }
    }
}

// ---------------- Streams ----------------

fun LazyListScope.streams(vm: PlayerModel) {
    item(key = "streams") {
        Text(vm.episode?.label?.takeIf { it.isNotEmpty() && vm.episodes.size > 1 }?.let { "Streams for $it" } ?: "Streams", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 24.dp, top = 22.dp, bottom = 4.dp))
    }
    if (vm.loadingPage && vm.versions.isEmpty()) return item(key = "loading") { Waiting() }
    if (vm.title?.type == "series" && vm.episodes.isEmpty()) return item(key = "no-episodes") { Note("None of your sources list this show's episodes. Add one that has descriptions for shows.") }
    if (vm.versions.isEmpty()) item(key = "none") { Note(vm.noStreams) }
    vm.versions.forEach { from(vm, it) }
}

/** One source's versions under its name, with its own progress and its own problems. */
private fun LazyListScope.from(vm: PlayerModel, entry: SourceVersions) {
    val key = entry.source.key
    val usable = vm.ordered(entry.versions.filter(vm::usable))
    item(key = "h$key") {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(entry.source.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            if (entry.loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
    itemsIndexed(usable, key = { i, _ -> "v$i$key" }) { _, v -> Stream(v, entry.source.name, v == vm.playing) { if (v.kind == Version.Kind.OPEN) openInBrowser(v.url) else vm.picked { play(v) } } }
    if (entry.loading) return
    val problem = entry.problem
    if (problem != null) item(key = "p$key") { Note(problem); TextButton({ vm.retry(entry) }, Modifier.padding(horizontal = 12.dp)) { Text("Try again") } }
    else if (entry.unasked) item(key = "a$key") { Note("This source couldn't be asked. It finds titles by a kind of id that your other sources don't give for this one.") }
    else if (entry.versions.isEmpty()) item(key = "n$key") { Note("Has no streams for this.") }
    val torrents = entry.versions.count { it.torrent && !vm.usable(it) }
    val others = entry.versions.size - usable.size - torrents
    if (torrents > 0) item(key = "t$key") { Note("$torrents ${if (torrents == 1) "torrent" else "torrents"}. Torrents are turned off in Settings.") }
    if (others > 0) item(key = "o$key") { Note("$others of a kind that CuttleCinema can't play.") }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))

@Composable
private fun Stream(version: Version, from: String, playing: Boolean, onClick: () -> Unit) {
    val quiet = if (playing) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(onClick, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).testTag("stream").pointerHoverIcon(PointerIcon.Hand), shape = RoundedCornerShape(16.dp), color = if (playing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (version.kind == Version.Kind.OPEN) Icons.AutoMirrored.Rounded.OpenInNew else if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, if (version.kind == Version.Kind.OPEN) "Opens in your browser" else null, tint = if (playing) quiet else MaterialTheme.colorScheme.primary)
            Column(Modifier.padding(start = 14.dp)) {
                Text(version.name.ifEmpty { from }.replace('\n', ' '), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (version.torrent) Text("Torrent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (version.detail.isNotEmpty()) Text(version.detail, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** What to do when something is picked while another thing is still on in the corner. */
internal var whenPicked: () -> Unit = {}

/** Plays what someone picked, large. The next episode by itself stays where the last one was. */
private fun PlayerModel.picked(what: PlayerModel.() -> Unit) {
    what()
    if (started) whenPicked()
}
