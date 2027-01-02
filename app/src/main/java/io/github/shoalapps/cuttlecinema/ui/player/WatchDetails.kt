@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.shoalapps.cuttlecinema.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.shoalapps.common.ui.LocalisedIcon as Icon
import io.github.shoalapps.common.ui.LocalisedText as Text
import io.github.shoalapps.cuttlecinema.AppGraph
import io.github.shoalapps.cuttlecinema.data.Episode
import io.github.shoalapps.cuttlecinema.data.SeenList
import io.github.shoalapps.cuttlecinema.data.Title
import io.github.shoalapps.cuttlecinema.data.Version
import io.github.shoalapps.cuttlecinema.player.PlayerModel
import io.github.shoalapps.cuttlecinema.player.SourceVersions
import io.github.shoalapps.cuttlecinema.ui.components.LoadingRow
import io.github.shoalapps.cuttlecinema.ui.components.Picture
import io.github.shoalapps.cuttlecinema.ui.components.openExternal
import io.github.shoalapps.cuttlecinema.ui.components.pressScale

/** Everything under the video: the name, the description, then episodes and versions. */
@Composable
internal fun WatchDetails(vm: PlayerModel, modifier: Modifier, includeChoices: Boolean = true) {
    val title = vm.title ?: return
    var showDescription by remember(title.key) { mutableStateOf(false) }
    // The description opens in place of the details, under the video, so it stays in view.
    if (showDescription) {
        BackHandler { showDescription = false }
        DescriptionPanel(vm, title, modifier) { showDescription = false }
        return
    }
    val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val state = rememberLazyListState()
    val onEpisode = toStreams(state, 3)
    LazyColumn(modifier.fillMaxWidth().testTag("details"), state, contentPadding = PaddingValues(bottom = 24.dp + navPad)) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().clickable { showDescription = true }.padding(12.dp)) {
                Text(
                    title.name,
                    localise = false,
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                vm.episode?.let {
                    Text(listOf(it.label, it.title).filter(String::isNotBlank).joinToString(" · "), localise = false, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                }
                val meta = listOfNotNull(title.releaseInfo, title.runtime, title.rating?.let { "IMDb $it" }).joinToString("  ")
                if (meta.isNotEmpty()) Text(meta, localise = false, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        }
        item(key = "description") { DescriptionTeaser(vm, title) { showDescription = true } }
        if (includeChoices) choices(vm, onEpisode)
    }
}

/** Episodes and versions, for the right-hand column of the wide watch page. */
@Composable
internal fun ChoicesPane(vm: PlayerModel, modifier: Modifier) {
    val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val state = rememberLazyListState()
    val onEpisode = toStreams(state, 1)
    LazyColumn(modifier, state, contentPadding = PaddingValues(end = 8.dp, bottom = 24.dp + navPad)) { choices(vm, onEpisode) }
}

/** Brings the streams, at [index], up into view: they start below the episodes, where a tap on one seemed to do nothing. */
@Composable
private fun toStreams(state: LazyListState, index: Int): () -> Unit {
    val scope = rememberCoroutineScope()
    return { scope.launch { state.animateScrollToItem(index) } }
}

/** The first lines of the description, on a card like CuttleTube's comments. */
@Composable
private fun DescriptionTeaser(vm: PlayerModel, title: Title, onOpen: () -> Unit) {
    val text = vm.episode?.overview ?: title.description
    if (text == null && !vm.loadingPage) return
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(12.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Description", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(text ?: "Loading…", localise = text == null, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun DescriptionPanel(vm: PlayerModel, title: Title, modifier: Modifier, onDismiss: () -> Unit) {
    val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(modifier.fillMaxWidth().testTag("description-panel")) {
        PanelHeader("Description", onDismiss)
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp + navPad)) {
            item {
                Text(title.name, localise = false, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    title.rating?.let { Stat(it, "IMDb") }
                    title.releaseInfo?.let { Stat(it, "Released") }
                    title.runtime?.let { Stat(it, "Length") }
                }
                vm.episode?.let { e -> TextCard(listOf(e.label, e.title).filter(String::isNotBlank).joinToString(" · "), listOfNotNull(e.overview, e.released?.let { "First shown $it" }).joinToString("\n\n")) }
                title.description?.let { TextCard(if (vm.episode != null) "About the show" else null, it) }
                Facts("Genres", title.genres)
                Facts("Directed by", title.directors)
                Facts("Cast", title.cast)
            }
        }
    }
}

@Composable
private fun TextCard(heading: String?, text: String) {
    if (text.isBlank() && heading == null) return
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(14.dp)) {
            heading?.let { Text(it, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = if (text.isBlank()) 0.dp else 6.dp)) }
            if (text.isNotBlank()) Text(text, localise = false, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Facts(label: String, values: List<String>) {
    if (values.isEmpty()) return
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(values.joinToString(", "), localise = false, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    }
}

private fun LazyListScope.choices(vm: PlayerModel, onEpisode: () -> Unit) {
    if (vm.episodes.size > 1) item(key = "episodes") { Episodes(vm, onEpisode) }
    // A slow source doesn't hide what the others have already said.
    if (vm.loadingPage && vm.versions.isEmpty()) {
        item(key = "loading-page") { LoadingRow() }
        return
    }
    if (vm.title?.type == "series" && vm.episodes.isEmpty()) {
        item(key = "no-episodes") { Note("None of your sources list this show's episodes. Add one that has descriptions for shows.") }
        return
    }
    item(key = "versions-head") {
        Text(vm.episode?.label?.ifEmpty { null }?.let { "Streams for $it" } ?: "Streams", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
    }
    if (vm.versions.isEmpty()) item(key = "no-versions") { Note(vm.noStreams) }
    vm.versions.forEach { entry -> sourceVersions(vm, entry) }
}

/** One source's versions under its name, with its own progress and its own problems. */
private fun LazyListScope.sourceVersions(vm: PlayerModel, entry: SourceVersions) {
    val key = entry.source.key
    val usable = vm.ordered(entry.versions.filter(vm::usable))
    val unsupported = entry.versions.size - usable.size
    item(key = "h$key") {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(entry.source.name, localise = false, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (entry.loading) LoadingIndicator(Modifier.size(28.dp))
        }
    }
    itemsIndexed(usable, key = { i, _ -> "v$i$key" }) { _, v -> VersionRow(v, entry.source.name, v == vm.playing) { vm.play(v) } }
    if (entry.loading) return
    if (entry.problem != null) item(key = "p$key") {
        Note(entry.problem)
        TextButton(onClick = { vm.retry(entry) }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Try again") }
    } else if (entry.unasked) item(key = "a$key") {
        Note("This source couldn't be asked. It finds titles by a kind of id that your other sources don't give for this one.")
    } else if (entry.versions.isEmpty()) item(key = "n$key") { Note("Has no streams for this.") }
    if (unsupported > 0) item(key = "u$key") {
        val torrents = entry.versions.count { it.torrent && !vm.usable(it) }
        val others = unsupported - torrents
        val what = listOfNotNull(
            if (torrents == 1) "1 torrent" else if (torrents > 1) "$torrents torrents" else null,
            if (others == 1) "1 of another kind" else if (others > 1) "$others of other kinds" else null,
        ).joinToString(" and ")
        // Said outright when it's all there is, or the source looks broken.
        if (torrents > 0 && !vm.torrentsOn) Note("$what. Torrents are turned off in Settings.")
        else Note(if (usable.isEmpty()) "This source works, but it only sent $what, which CuttleCinema can't play." else "Also $what, which CuttleCinema can't play.")
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
)

@Composable
private fun VersionRow(version: Version, from: String, playing: Boolean, onPlay: () -> Unit) {
    val context = LocalContext.current
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = { if (version.kind == Version.Kind.OPEN) openExternal(context, version.url) else onPlay() },
        interactionSource = press,
        shape = RoundedCornerShape(16.dp),
        color = if (playing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).pressScale(press).testTag("version"),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (version.kind == Version.Kind.OPEN) Icons.AutoMirrored.Rounded.OpenInNew else if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
                if (version.kind == Version.Kind.OPEN) "Opens in another app" else null,
                tint = if (playing) LocalContentColor.current else MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.padding(start = 14.dp)) {
                Text(version.name.ifEmpty { from }.replace('\n', ' '), localise = false, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (version.torrent) Text("Torrent", style = MaterialTheme.typography.labelMedium, color = if (playing) LocalContentColor.current else MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                val detail = version.detail
                if (detail.isNotEmpty()) Text(detail, localise = false, style = MaterialTheme.typography.bodySmall, color = if (playing) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** The episode after this one, to go on to with one tap. */
@Composable
private fun NextUp(next: Episode, onPlay: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onPlay,
        interactionSource = press,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).pressScale(press).testTag("next-episode"),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(next.thumbnail, next.label, Modifier.width(112.dp).aspectRatio(16f / 9f))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Next up", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(listOf(next.label, next.title).filter(String::isNotBlank).joinToString(" · "), localise = false, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.PlayArrow, "Play", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

/** A row of episodes, a season at a time. */
@Composable
private fun Episodes(vm: PlayerModel, onChosen: () -> Unit) {
    val seasons = remember(vm.episodes) { vm.episodes.map { it.season }.distinct() }
    var season by remember(vm.title?.key, vm.episode?.season) { mutableStateOf(vm.episode?.season ?: seasons.firstOrNull()) }
    val shown = remember(vm.episodes, season) { vm.episodes.filter { it.season == season } }
    val marks by AppGraph.store.seen.collectAsState()
    val watching by AppGraph.store.watching.collectAsState()
    val watched = remember(marks, vm.title) { vm.title?.let { SeenList.watched(marks, it) }.orEmpty() }
    var held by remember(vm.title?.key) { mutableStateOf<Episode?>(null) }
    held?.let { EpisodeMenu(vm, it, watched, onStreams = { vm.choose(it); onChosen() }) { held = null } }
    // A tapped episode plays. If there turns out to be nothing to play, the streams come up instead, to say why.
    var tapped by remember(vm.title?.key) { mutableStateOf(false) }
    LaunchedEffect(tapped, vm.playWhenFound, vm.torrentAsk) {
        if (!tapped || vm.playWhenFound || vm.torrentAsk != null) return@LaunchedEffect
        tapped = false
        if (!vm.started) onChosen()
    }
    val state = rememberLazyListState()
    LaunchedEffect(shown, vm.episode?.key) {
        val at = shown.indexOfFirst { it.key == vm.episode?.key }
        state.scrollToItem(at.coerceAtLeast(0))
    }
    Column {
        vm.nextEpisode?.let { next -> NextUp(next) { vm.playEpisode(next) } }
        if (seasons.size > 1) Text("Seasons", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
        if (seasons.size > 1) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(seasons) { s ->
                FilterChip(season == s, { season = s }, { Text(if (s == null) "Other" else if (s == 0) "Specials" else "Season $s") })
            }
        }
        Text(
            if (season == null) "Episodes" else if (season == 0) "Specials" else "Season $season episodes",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        LazyRow(Modifier.testTag("episodes"), state = state, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.key }) { e ->
                val chosen = e.key == vm.episode?.key
                val on = MaterialTheme.colorScheme.onSecondaryContainer
                Column(
                    Modifier
                        .width(176.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .combinedClickable(onLongClickLabel = "Options", onLongClick = { held = e }) { vm.playEpisode(e); tapped = true }
                        .padding(6.dp)
                        .testTag("episode"),
                ) {
                    val place = remember(watching, vm.title, e.key) { vm.placeIn(e)?.fraction }
                    EpisodePicture(e, e.key in watched, place)
                    Text(e.label, localise = false, style = MaterialTheme.typography.labelMedium, color = if (chosen) on else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                    Text(e.title, localise = false, style = MaterialTheme.typography.labelLarge, color = if (chosen) on else MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun PanelHeader(title: String, onClose: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close ${title.lowercase()}") }
        }
        HorizontalDivider()
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, localise = false, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
