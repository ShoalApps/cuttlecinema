@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.shoalapps.cuttlecinema.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import io.github.shoalapps.common.expressive.SettingsChoices
import io.github.shoalapps.common.expressive.SettingsLink
import io.github.shoalapps.common.expressive.SettingsToggle
import io.github.shoalapps.common.expressive.settingsGroup
import io.github.shoalapps.cuttlecinema.AppGraph
import kotlinx.coroutines.launch
import io.github.shoalapps.cuttlecinema.BuildConfig
import io.github.shoalapps.cuttlecinema.data.Wish
import io.github.shoalapps.cuttlecinema.player.Tracks
import io.github.shoalapps.cuttlecinema.ui.components.AS_THE_FILE_HAS_IT
import io.github.shoalapps.cuttlecinema.ui.components.LanguagePicker
import io.github.shoalapps.cuttlecinema.ui.components.LocalBottomPadding
import io.github.shoalapps.cuttlecinema.ui.components.listPadding
import io.github.shoalapps.cuttlecinema.ui.components.openExternal
import io.github.shoalapps.common.ui.LocalisedIcon as Icon
import io.github.shoalapps.common.ui.LocalisedText as Text

private const val SOUND = "Sound"
private const val SOUND_SECOND = "Sound when that's missing"
private const val SUBTITLES = "Subtitles"
private const val SUBTITLES_SECOND = "Subtitles when those are missing"
private const val NO_SECOND = "No second choice"

@Composable
fun SettingsScreen(onBack: () -> Unit, onLog: () -> Unit, onNuvio: () -> Unit) {
    val settings by AppGraph.store.settings.collectAsState()
    val choices by AppGraph.store.choices.collectAsState()
    val context = LocalContext.current
    val update = AppGraph.store::updateSettings
    var picking by remember { mutableStateOf<String?>(null) }
    picking?.let { what ->
        val picked = when (what) {
            SOUND -> settings.soundLanguage
            SOUND_SECOND -> settings.soundSecond
            SUBTITLES -> settings.subtitleLanguage
            else -> settings.subtitleSecond
        }
        LanguagePicker(what, picked, if (what == SOUND || what == SUBTITLES) AS_THE_FILE_HAS_IT else NO_SECOND, { code ->
            update { s ->
                when (what) {
                    SOUND -> s.copy(soundLanguage = code)
                    SOUND_SECOND -> s.copy(soundSecond = code)
                    SUBTITLES -> s.copy(subtitleLanguage = code)
                    else -> s.copy(subtitleSecond = code)
                }
            }
        }) { picking = null }
    }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).testTag("settings"), contentPadding = listPadding(LocalBottomPadding.current)) {
            settingsGroup("Appearance") {
                row { SettingsChoices("Theme", null, listOf("System", "Light", "Dark"), settings.theme, it) { i -> update { s -> s.copy(theme = i) } } }
                if (Build.VERSION.SDK_INT >= 31) row {
                    SettingsToggle("Colours from your wallpaper", "Off uses CuttleCinema's violet", settings.dynamicColor, it) { on -> update { s -> s.copy(dynamicColor = on) } }
                }
                row { SettingsToggle("Pitch black", "Black backgrounds in the dark theme", settings.pitchBlack, it) { on -> update { s -> s.copy(pitchBlack = on) } } }
            }
            settingsGroup("Player") {
                row { SettingsToggle("Picture-in-picture", "Keep watching in a small window when you leave the app", settings.autoPip, it) { on -> update { s -> s.copy(autoPip = on) } } }
                row { SettingsToggle("Play in the background", "Carry on with sound only when the app isn't on screen", settings.backgroundPlay, it) { on -> update { s -> s.copy(backgroundPlay = on) } } }
                row { SettingsToggle("Load before you press play", "On Wi-Fi, gets every title ready as you open its page. When it's off, only ones you're part way through.", settings.torrentsEarly, it) { on -> update { s -> s.copy(torrentsEarly = on) } } }
                row { SettingsToggle("Play the next episode", "When one ends, with the stream most like it", settings.autoplayNext, it) { on -> update { s -> s.copy(autoplayNext = on) } } }
                row { SettingsToggle("Swipe for brightness and volume", "In full screen: left side for brightness, right side for volume", settings.swipeGestures, it) { on -> update { s -> s.copy(swipeGestures = on) } } }
                row {
                    val steps = listOf(5, 10, 15, 30)
                    SettingsChoices("Double tap to skip", null, steps.map { s -> "${s}s" }, steps.indexOf(settings.doubleTapSeconds), it) { i -> update { s -> s.copy(doubleTapSeconds = steps[i]) } }
                }
            }
            settingsGroup("Accounts") {
                row { SettingsLink("Nuvio", if (AppGraph.nuvio.signedIn) "Signed in" else "Bring over your add-ons, library, languages and where you got to", it, onClick = onNuvio) }
            }
            settingsGroup("Languages") {
                fun name(code: String, blank: String = AS_THE_FILE_HAS_IT) = if (code.isEmpty()) blank else Tracks.languageName(code)
                row { SettingsLink(SOUND, name(settings.soundLanguage), it) { picking = SOUND } }
                if (settings.soundLanguage.isNotEmpty()) row { SettingsLink(SOUND_SECOND, name(settings.soundSecond, NO_SECOND), it) { picking = SOUND_SECOND } }
                row { SettingsLink(SUBTITLES, name(settings.subtitleLanguage), it) { picking = SUBTITLES } }
                if (settings.subtitleLanguage.isNotEmpty()) row { SettingsLink(SUBTITLES_SECOND, name(settings.subtitleSecond, NO_SECOND), it) { picking = SUBTITLES_SECOND } }
                row { SettingsChoices("Show subtitles", "If foreign shows them when the sound is in another language. Your add-ons are asked when the file has none.", listOf("Always", "If foreign", "Never"), settings.subtitles, it) { i -> update { s -> s.copy(subtitles = i) } } }
                if (choices.isNotEmpty()) row {
                    SettingsLink("Forget what I picked for each show", "What you pick while watching is used for the next episode, ahead of these settings", it) { AppGraph.store.forgetChoices() }
                }
            }
            settingsGroup("Skipping") {
                row { SettingsToggle("Skip buttons", "For intros, recaps and credits. Asks introdb.app about what you play or are about to.", settings.skipButtons, it) { on -> update { s -> s.copy(skipButtons = on) } } }
                if (settings.skipButtons) {
                    val ways = listOf("Button", "After once", "Always")
                    row { SettingsChoices("Skip intros", "After once plays each different intro the first time, then skips it by itself. Always skips recaps too.", ways, settings.introsNow, it) { i -> update { s -> s.copy(intros = i, autoSkip = false) } } }
                    row { SettingsChoices("Skip credits", "After once is the same for each different ending", ways, settings.credits, it) { i -> update { s -> s.copy(credits = i) } } }
                    row { SettingsToggle("Recognise intros by sound", "For episodes nobody has timed, such as fan edits. Reads the start and end of an episode a second time, only on Wi-Fi. What it learns stays on your phone.", settings.listenForIntros, it) { on -> update { s -> s.copy(listenForIntros = on) } } }
                    row { SettingsLink("Play every intro again", "Forgets which ones you've seen", it) { AppGraph.scope.launch { AppGraph.sounds.clear() } } }
                }
            }
            settingsGroup("Streams") {
                fun names(all: List<Int>, blank: String) = all.map { q -> if (q == 0) blank else if (q == 2160) "4K" else "${q}p" }
                row { SettingsChoices("Best quality", "What plays when you don't pick a stream yourself. If there's nothing in this quality, the next one down.", names(Wish.QUALITIES, "Any"), Wish.QUALITIES.indexOf(settings.streamQuality), it) { i -> update { s -> s.copy(streamQuality = Wish.QUALITIES[i]) } } }
                row { SettingsChoices("On mobile data", null, names(Wish.QUALITIES_MOBILE, "Same"), Wish.QUALITIES_MOBILE.indexOf(settings.streamQualityMobile), it) { i -> update { s -> s.copy(streamQualityMobile = Wish.QUALITIES_MOBILE[i]) } } }
                row { SettingsChoices("Largest size", "Larger ones only play by themselves when there's nothing else", Wish.SIZES.map { g -> if (g == 0) "Any" else "$g GB" }, Wish.SIZES.indexOf(settings.streamGigabytes), it) { i -> update { s -> s.copy(streamGigabytes = Wish.SIZES[i]) } } }
            }
            settingsGroup("Torrents") {
                row { SettingsToggle("Play torrents", "Others can see your internet address, and your phone uploads while you watch", settings.torrents, it) { on -> update { s -> s.copy(torrents = on) } } }
                if (settings.torrents) row { SettingsToggle("Use mobile data for torrents", "Uses a lot of data, both down and up", settings.torrentsOnMobileData, it) { on -> update { s -> s.copy(torrentsOnMobileData = on) } } }
            }
            settingsGroup("Help") {
                row { SettingsLink("Error log", "What went wrong lately, to read or share. Nothing is sent by itself.", it, onClick = onLog) }
            }
            settingsGroup("About") {
                row { SettingsLink("Version ${BuildConfig.VERSION_NAME}", "One of the Cuttle Apps", it) { openExternal(context, "https://cuttleapps.github.io") } }
                row { SettingsLink("Player: mpv and FFmpeg", "Free software under the GNU GPL, as is this app", it) { openExternal(context, "https://github.com/jarnedemeulemeester/libmpv-android") } }
                row { SettingsLink("Skip times: IntroDB", "Timed by the people who use it, and free for everyone", it) { openExternal(context, "https://introdb.app") } }
                row { SettingsLink("Torrents: libtorrent", "Free software under the BSD and MIT licences", it) { openExternal(context, "https://github.com/aldenml/libtorrent4j") } }
            }
        }
    }
}
