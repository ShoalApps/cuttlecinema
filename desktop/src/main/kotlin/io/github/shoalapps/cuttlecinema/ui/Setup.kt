package io.github.shoalapps.cuttlecinema.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.shoalapps.cuttlecinema.AppGraph
import io.github.shoalapps.cuttlecinema.Version
import io.github.shoalapps.cuttlecinema.data.AddonLink
import io.github.shoalapps.cuttlecinema.data.AddonSource
import io.github.shoalapps.cuttlecinema.data.FoundServer
import io.github.shoalapps.cuttlecinema.data.MediaServers
import io.github.shoalapps.cuttlecinema.data.SavedServer
import io.github.shoalapps.cuttlecinema.data.Settings
import io.github.shoalapps.cuttlecinema.data.SignInCode
import io.github.shoalapps.cuttlecinema.data.SourceEntry
import io.github.shoalapps.cuttlecinema.data.SourceException
import io.github.shoalapps.cuttlecinema.data.Wish
import io.github.shoalapps.cuttlecinema.data.typeName
import io.github.shoalapps.cuttlecinema.player.Languages
import io.github.shoalapps.cuttlecinema.player.Tracks
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A page that scrolls as one. */
@Composable
private fun Page(tag: String, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().testTag(tag)) {
    val state = rememberScrollState()
    Column(Modifier.fillMaxSize().verticalScroll(state).padding(bottom = 48.dp)) { content() }
    VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).padding(2.dp))
}

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Problem(text: String?) { if (text != null) Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("problem")) }

// ---------------- Sources ----------------

/** Paste an add-on's link to add one, sign in to a media server, and put them in the order Home should use. */
@Composable
fun SourcesPage(link: String?, onLinkTaken: () -> Unit, onServer: () -> Unit) {
    val store = AppGraph.store
    val sources by store.sources.collectAsState()
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<Pair<AddonSource, String>?>(null) }

    fun check(text: String) {
        if (checking) return
        problem = null
        val base = AddonLink.base(text)
        if (base == null) { problem = "That isn't a link. It should look like https://example.com/manifest.json"; return }
        checking = true
        scope.launch { try { found = AddonSource.fetch(base, AppGraph.client, AppGraph.log) } catch (e: SourceException) { problem = e.message } finally { checking = false } }
    }
    // An Install button on a web page. It fills the box and looks the add-on up, but adding it is up to you.
    LaunchedEffect(link) { if (link != null) { typed = link; onLinkTaken(); check(link) } }

    Page("sources") {
        Heading("Sources")
        Column(Modifier.padding(horizontal = Edge, vertical = 8.dp).widthIn(max = 820.dp)) {
            OutlinedTextField(
                typed, { typed = it; problem = null }, Modifier.fillMaxWidth().testTag("addon-link"), label = { Text("Stremio or Nuvio add-on link") }, singleLine = true, isError = problem != null,
                supportingText = { Text(problem ?: "Links can hold your own keys, so be careful who you share them with.") }, shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { check(typed) }),
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ check(typed) }, Modifier.testTag("addon-check"), enabled = typed.isNotBlank() && !checking) { if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Add") }
                OutlinedButton(onServer) { Text("Silo, Jellyfin or Emby") }
            }
        }
        if (sources.isEmpty()) Empty(Icons.Rounded.Extension, "No sources yet", "Copy an add-on's link from its page and paste it above.")
        else Group("Your sources, in Home's order") { sources.forEachIndexed { i, entry -> SourceRow(entry, i, sources.lastIndex) } }
    }

    found?.let { (addon, manifest) ->
        AlertDialog(
            { found = null }, icon = { Icon(Icons.Rounded.Extension, null) }, title = { Text(addon.name) },
            text = {
                Column {
                    if (addon.manifest.description.isNotEmpty()) Text(addon.manifest.description, maxLines = 6)
                    Text(addon.summary, Modifier.padding(top = 12.dp))
                    Text(
                        if (addon.manifest.needsSetup) "This one has to be set up on its own page first. That gives you a new link to paste here." else "It's run by ${addon.place}, which can see what you look up and play with it.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp),
                    )
                }
            },
            confirmButton = {
                if (addon.manifest.needsSetup) Button({ found = null; openInBrowser(AddonLink.at(addon.key, "configure")) }) { Text("Set up") }
                else Button({ store.saveAddon(addon.key, manifest); found = null; typed = "" }, Modifier.testTag("addon-confirm")) { Text(if (sources.any { it.source.key == addon.key }) "Update" else "Add") }
            },
            dismissButton = { TextButton({ found = null }) { Text("Cancel") } },
        )
    }
}

/** One source, which opens to show which of its categories are on Home. */
@Composable
private fun SourceRow(entry: SourceEntry, place: Int, last: Int) {
    val store = AppGraph.store
    val source = entry.source
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 20.dp, vertical = 10.dp).testTag("source-row"), verticalAlignment = Alignment.CenterVertically) {
        Picture(source.logo, source.name.take(1), Modifier.size(44.dp), 14.dp)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(source.name, style = MaterialTheme.typography.titleMedium)
            val hidden = source.categories.size - entry.shown.size
            Small(source.place + " · " + if (source.categories.isEmpty()) "Nothing to browse" else "${entry.shown.size} on Home" + if (hidden > 0) ", $hidden hidden" else "")
        }
        IconButton({ store.moveSource(source.key, -1) }, enabled = place > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up") }
        IconButton({ store.moveSource(source.key, 1) }, enabled = place < last) { Icon(Icons.Rounded.KeyboardArrowDown, "Move down") }
    }
    if (open) Column(Modifier.padding(start = 60.dp, bottom = 12.dp)) {
        Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp)) { Small(source.summary) }
        source.categories.forEach { c -> Toggle(c.name, typeName(c.type), c.key !in entry.hidden) { on -> store.hideCategory(source.key, c.key, !on) } }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (source is AddonSource) {
                TextButton({ scope.launch { said = try { store.saveAddon(source.key, AddonSource.fetch(source.key, AppGraph.client, AppGraph.log).second); "Up to date" } catch (e: SourceException) { e.message } } }) { Text("Check for changes") }
                if (source.manifest.configurable) TextButton({ openInBrowser(AddonLink.at(source.key, "configure")) }) { Text("Set up") }
            }
            TextButton({ removing = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            said?.let { Small(it) }
        }
    }
    if (removing) AlertDialog(
        { removing = false }, title = { Text("Remove ${source.name}?") }, text = { Text("Its films and shows leave Home. What you were watching stays.") },
        confirmButton = { Button({ removing = false; store.removeSource(source.key) }) { Text("Remove") } }, dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, tag: String, secret: Boolean = false, onDone: () -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth().testTag(tag), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.large,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { onDone() }),
)

/** Finding a Silo, Jellyfin or Emby server and signing in to it. */
@Composable
fun ServerPage(onBack: () -> Unit) {
    val servers = AppGraph.servers
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<FoundServer?>(null) }
    var name by remember { mutableStateOf("") }
    // Only ever held here, until the server has it.
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf<SignInCode?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun work(what: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch { try { what() } catch (e: SourceException) { problem = e.message } finally { busy = false } }
    }
    fun done(server: SavedServer) { AppGraph.store.saveServer(server); AppGraph.sync.refresh(); onBack() }
    fun find() { if (address.isNotBlank()) work { found = servers.find(address) } }
    fun signIn() { val server = found ?: return; if (name.isBlank()) return; val secret = password; password = ""; work { done(servers.signIn(server, name, secret)) } }

    // Looks now and then whether the code has been approved.
    LaunchedEffect(code) {
        val server = found ?: return@LaunchedEffect
        val waiting = code ?: return@LaunchedEffect
        try {
            while (true) { delay(3_000); servers.checkCode(server, waiting)?.let { done(it); return@LaunchedEffect } }
        } catch (e: SourceException) { problem = e.message; code = null }
    }

    Page("server") {
        Heading("Media server", "Watch your own films and shows from Silo, Jellyfin or Emby.", onBack)
        Column(Modifier.padding(horizontal = Edge, vertical = 12.dp).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val server = found
            val waiting = code
            when {
                server == null -> {
                    Field(address, { address = it; problem = null }, "Server address, such as 192.168.1.20:8096", "server-address", onDone = ::find)
                    Button(::find, enabled = address.isNotBlank() && !busy) { Text("Next") }
                }
                waiting != null -> {
                    Text(waiting.code, style = MaterialTheme.typography.displayMedium)
                    Small(if (server.silo) "Approve this code in a Silo app you're signed in to, or on Silo's web page at /activate." else "Approve this code in Jellyfin, where you're signed in: open your profile and choose Quick Connect.")
                    TextButton({ code = null }) { Text("Use a password instead") }
                }
                else -> {
                    Text(server.name, style = MaterialTheme.typography.titleLarge)
                    if (server.plain && !MediaServers.isHome(server.host)) Small("This address isn't secure, so others on the way could read your password. An address that starts with https is safer.")
                    Field(name, { name = it }, "Name", "server-name", onDone = ::signIn)
                    Field(password, { password = it }, "Password", "server-password", secret = true, onDone = ::signIn)
                    if (server.silo) Small("For one of several Silo profiles, put its name after yours, like sam#Alex.")
                    Small("Your password goes straight to your server, and CuttleCinema doesn't keep it.")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(::signIn, enabled = name.isNotBlank() && !busy) { Text("Sign in") }
                        if (server.codes) OutlinedButton({ work { code = servers.code(server) } }, enabled = !busy) { Text("Use a code") }
                        TextButton({ found = null; problem = null }) { Text("Another address") }
                    }
                }
            }
            if (busy) CircularProgressIndicator()
            Problem(problem)
        }
    }
}

/** Signing in to Nuvio, choosing a profile, and what was brought over. */
@Composable
fun NuvioPage(onBack: () -> Unit) {
    val account = AppGraph.nuvio
    LaunchedEffect(Unit) { account.loadProfiles() }
    Page("nuvio") {
        Heading("Nuvio", null, onBack)
        Column(Modifier.padding(horizontal = Edge, vertical = 12.dp).widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Small("This brings over your add-ons, your library, your languages and where you got to. Where you get to here goes back to Nuvio. Nothing else there is changed or deleted.")
            when {
                !account.signedIn -> {
                    var email by remember { mutableStateOf("") }
                    // Only ever held here, until Nuvio has it.
                    var password by remember { mutableStateOf("") }
                    val ready = !account.busy && '@' in email && password.isNotEmpty()
                    val go = { if (ready) { account.signIn(email, password); password = "" } }
                    Field(email, { email = it }, "Email", "nuvio-email", onDone = go)
                    Field(password, { password = it }, "Password", "nuvio-password", secret = true, onDone = go)
                    Small("Your password goes straight to Nuvio to sign in, and CuttleCinema doesn't keep it.")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(go, enabled = ready) { Text("Sign in") }
                        TextButton({ openInBrowser("https://nuvio.tv") }) { Text("Open Nuvio's website") }
                    }
                }
                account.profiles.isNotEmpty() -> {
                    Text("Which profile is yours?", style = MaterialTheme.typography.titleMedium)
                    account.profiles.forEach { p -> OutlinedButton({ account.choose(p) }, Modifier.fillMaxWidth(), enabled = !p.locked && !account.busy) { Text(p.name) } }
                    if (account.profiles.any { it.locked }) Small("Profiles with a PIN can't be used here.")
                    TextButton(account::signOut) { Text("Sign out") }
                }
                else -> {
                    Text(if (account.profileName.isEmpty()) "Signed in" else "Signed in as ${account.profileName}", style = MaterialTheme.typography.titleMedium)
                    account.result?.let { Text(it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(account::sync, enabled = !account.busy) { Text("Sync now") }
                        OutlinedButton(account::signOut) { Text("Sign out") }
                    }
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Toggle("Sync by itself", "While CuttleCinema is open, and as you watch", account.byItself) { account.syncByItself(it) }
                    }
                    if (account.syncedAt > 0) Small("Last synced: " + DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(account.syncedAt).atZone(ZoneId.systemDefault())))
                    Small("Signing out keeps what was brought over.")
                }
            }
            if (account.busy) CircularProgressIndicator()
            Problem(account.problem)
        }
    }
}

// ---------------- Settings ----------------

private enum class Tongue(val label: String, val blank: String, val get: (Settings) -> String, val set: (Settings, String) -> Settings) {
    SOUND("Sound", "As the file has it", { it.soundLanguage }, { s, c -> s.copy(soundLanguage = c) }),
    SOUND_SECOND("Sound when that's missing", "No second choice", { it.soundSecond }, { s, c -> s.copy(soundSecond = c) }),
    SUBTITLES("Subtitles", "As the file has it", { it.subtitleLanguage }, { s, c -> s.copy(subtitleLanguage = c) }),
    SUBTITLES_SECOND("Subtitles when those are missing", "No second choice", { it.subtitleSecond }, { s, c -> s.copy(subtitleSecond = c) }),
}

@Composable
fun SettingsPage(onNuvio: () -> Unit, onLog: () -> Unit) {
    val s by AppGraph.store.settings.collectAsState()
    val choices by AppGraph.store.choices.collectAsState()
    val update = AppGraph.store::updateSettings
    var picking by remember { mutableStateOf<Tongue?>(null) }
    var keys by remember { mutableStateOf(false) }
    picking?.let { what -> LanguageDialog(what, what.get(s), { code -> update { what.set(it, code) } }) { picking = null } }
    if (keys) KeysDialog { keys = false }
    Page("settings") {
        Heading("Settings")
        Group("Accounts") { Link("Nuvio", if (AppGraph.nuvio.signedIn) "Signed in" else "Bring over your add-ons, library, languages and where you got to", onNuvio) }
        Group("Appearance") {
            Choices("Theme", null, listOf("System", "Light", "Dark"), s.theme) { i -> update { it.copy(theme = i) } }
            Toggle("Pitch black", "Black backgrounds in the dark theme", s.pitchBlack) { on -> update { it.copy(pitchBlack = on) } }
        }
        Group("Player") {
            Toggle("Play the next episode", "When one ends, with the stream most like it", s.autoplayNext) { on -> update { it.copy(autoplayNext = on) } }
            Toggle("Load before you press play", "Gets every title ready as you open its page. When it's off, only ones you're part way through.", s.torrentsEarly) { on -> update { it.copy(torrentsEarly = on) } }
            Link("Keyboard shortcuts", "Space, arrows, F for full screen and more") { keys = true }
        }
        Group("Languages") {
            @Composable fun line(t: Tongue) = Link(t.label, t.get(s).let { if (it.isEmpty()) t.blank else Tracks.languageName(it) }) { picking = t }
            line(Tongue.SOUND)
            if (s.soundLanguage.isNotEmpty()) line(Tongue.SOUND_SECOND)
            line(Tongue.SUBTITLES)
            if (s.subtitleLanguage.isNotEmpty()) line(Tongue.SUBTITLES_SECOND)
            Choices("Show subtitles", "If foreign shows them when the sound is in another language. Your add-ons are asked when the file has none.", listOf("Always", "If foreign", "Never"), s.subtitles) { i -> update { it.copy(subtitles = i) } }
            if (choices.isNotEmpty()) Link("Forget what I picked for each show", "What you pick while watching is used for the next episode, ahead of these settings") { AppGraph.store.forgetChoices() }
        }
        Group("Skipping") {
            Toggle("Skip buttons", "For intros, recaps and credits. Asks introdb.app about what you play or are about to.", s.skipButtons) { on -> update { it.copy(skipButtons = on) } }
            if (s.skipButtons) {
                val ways = listOf("Button", "After once", "Always")
                Choices("Skip intros", "After once plays each different intro the first time, then skips it by itself. Always skips recaps too.", ways, s.introsNow) { i -> update { it.copy(intros = i, autoSkip = false) } }
                Choices("Skip credits", "After once is the same for each different ending", ways, s.credits) { i -> update { it.copy(credits = i) } }
                Toggle("Recognise intros by sound", "For episodes nobody has timed, such as fan edits. Reads the start and end of an episode a second time. What it learns stays on your computer.", s.listenForIntros) { on -> update { it.copy(listenForIntros = on) } }
                Link("Play every intro again", "Forgets which ones you've seen") { AppGraph.scope.launch { AppGraph.sounds.clear() } }
            }
        }
        Group("Streams") {
            Choices("Best quality", "What plays when you don't pick a stream yourself. If there's nothing in this quality, the next one down.", Wish.QUALITIES.map { q -> if (q == 0) "Any" else if (q == 2160) "4K" else "${q}p" }, Wish.QUALITIES.indexOf(s.streamQuality)) { i -> update { it.copy(streamQuality = Wish.QUALITIES[i]) } }
            Choices("Largest size", "Larger ones only play by themselves when there's nothing else", Wish.SIZES.map { g -> if (g == 0) "Any" else "$g GB" }, Wish.SIZES.indexOf(s.streamGigabytes)) { i -> update { it.copy(streamGigabytes = Wish.SIZES[i]) } }
        }
        Group("Torrents") { Toggle("Play torrents", "Others can see your internet address, and your computer uploads while you watch", s.torrents) { on -> update { it.copy(torrents = on) } } }
        Group("Help") { Link("Error log", "What went wrong lately, to read or copy. Nothing is sent by itself.", onLog) }
        Group("About") {
            Link("Version $Version", "One of the Cuttle Apps") { openInBrowser("https://cuttleapps.github.io") }
            Link("Player: mpv and FFmpeg", "Free software under the GNU GPL, as is this app") { openInBrowser("https://mpv.io") }
            Link("Skip times: IntroDB", "Timed by the people who use it, and free for everyone") { openInBrowser("https://introdb.app") }
            Link("Torrents: libtorrent", "Free software under the BSD and MIT licences") { openInBrowser("https://github.com/aldenml/libtorrent4j") }
        }
    }
}

@Composable
private fun LanguageDialog(what: Tongue, picked: String, onPick: (String) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismiss, title = { Text(what.label) }, confirmButton = { TextButton(onDismiss) { Text("Close") } },
    text = {
        val all = remember { listOf("") + Languages.choices() }
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(all) { code ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(code); onDismiss() }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (code.isEmpty()) what.blank else Tracks.languageName(code), Modifier.weight(1f))
                    if (code == picked) Icon(Icons.Rounded.Check, "Chosen", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    },
)

@Composable
private fun KeysDialog(onDismiss: () -> Unit) = AlertDialog(
    onDismiss, title = { Text("Keyboard shortcuts") }, confirmButton = { TextButton(onDismiss) { Text("Close") } },
    text = {
        Column {
            listOf(
                "Space or K" to "Play or pause", "Left and right" to "Back or on 10 seconds", "Shift with left and right" to "Back or on a minute", "Up and down, or the wheel" to "Volume", "M" to "Mute",
                "F or a double click" to "Full screen", "S" to "Skip the intro, recap or credits", "N" to "Next episode", "C" to "Next subtitles", "[ and ]" to "Slower or faster", "Z" to "Fill the window",
                "P" to "Small window", "Esc" to "Back", "Ctrl+F" to "Search", "F5" to "Refresh",
            ).forEach { (key, what) -> Row(Modifier.padding(vertical = 4.dp)) { Text(key, Modifier.weight(1f)); Text(what, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    },
)

private fun logText() = AppGraph.log.text("App $Version, ${System.getProperty("os.name")}, ${System.getProperty("os.arch")}", AppGraph.store.sources.value.map { it.source })

/** The error log, shown exactly as it would be shared. */
@Composable
fun LogPage(onBack: () -> Unit) {
    var text by remember { mutableStateOf(logText()) }
    var copied by remember { mutableStateOf(false) }
    Page("log") {
        Heading("Error log", "It stays on your computer until you share it.", onBack) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null); copied = true }) { Text(if (copied) "Copied" else "Copy") }
                OutlinedButton({ AppGraph.log.clear(); text = logText(); copied = false }) { Text("Clear") }
            }
        }
        Surface(Modifier.fillMaxWidth().padding(horizontal = Edge, vertical = 12.dp), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainer) {
            SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(20.dp)) }
        }
    }
}
