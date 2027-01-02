# CuttleCinema

CuttleCinema is an app for films and shows from sources you add yourself, for Android and for computers. It comes with nothing to watch built in.
It's one of the [Cuttle Apps](https://cuttleapps.github.io), and shares its layout and Material You style with
[CuttleTube](https://github.com/CuttleApps/cuttletube).

It's at an early stage, so expect rough edges. Install it with [Cuttle Apps](https://github.com/CuttleApps/cuttleapps), which keeps it
up to date, or download `CuttleCinema.apk` from the [latest release](../../releases/latest). You need Android 8 or newer.

## On a computer

Get it from the [desktop release](../../releases/tag/desktop-latest):

- **Linux**: `CuttleCinema-linux.AppImage` runs on most systems from 2024 on. Allow it to run as a program in its properties, then
  open it. There's also a `.deb` for Ubuntu 24.04, Debian 13 and newer, and a `.tar.gz`.
- **Windows**: `CuttleCinema-windows.msi`. It isn't signed yet, so Windows warns you the first time.
- **Mac**: `CuttleCinema-mac.dmg`, for Macs with Apple's own processors (M1 and later). It isn't signed yet either.

It does what the phone app does, apart from playing on a TV and syncing with Nuvio while it's closed. Space pauses, the arrows jump
and change the volume, F fills the screen, and Settings lists the other keys. The film can also go in a small window that stays on top.

## What it does

- Takes Stremio add-on links, which Nuvio uses too. Paste one, or press Install on an add-on's page
- Puts every source's categories on Home, each in its own row that loads by itself, so a slow source doesn't hold up the rest
- Merges the same film or episode by its IMDb id and lists every source's versions on its page
- Lets you reorder sources and hide categories
- Plays the quality and size you set, going by what each stream says about itself, unless you pick one yourself
- Carries on where you left off, whichever source you used
- Hold an episode to play it from the start, pick a stream, or mark it, everything before it or its season as watched
- Skips intros, recaps and credits, using times from [IntroDB](https://introdb.app). It needs no account. IntroDB is told the
  IMDb id, season and episode of what you play or are about to, and of the episode after it, unless you turn this off in Settings
- Plays each different intro once, then skips it by itself, with a button to go back. Where nobody has timed an episode, as with
  fan edits, it uses the file's chapters or knows the intro again by its sound. That reads part of the episode a second time,
  only on Wi-Fi, and what it learns stays on your phone. An episode that opens with an intro you skip starts after it, without
  loading it first
- Signs in to [Nuvio](https://nuvio.tv) for your add-ons, library, languages and where you got to, and sends back what you
  watch. It does this by itself, also every few hours while the app is closed, unless you turn that off
- Plays with [mpv](https://mpv.io), with background play, a mini player, speed control, and a choice of sound and subtitles
- Plays on a TV with Google Cast or AirPlay on the same Wi-Fi. TVs play fewer kinds of file than the app does, and they get the
  file's own first sound track, without subtitles. What a TV can't fetch by itself, such as a torrent, goes through your phone

A source can give torrents too. While one plays, other people can see your internet address and your phone sends them
parts of it. The app says so before the first one, keeps to Wi-Fi unless you allow mobile data, and deletes what it
downloaded when you close the video. You can turn torrents off in Settings.

It doesn't run Nuvio plugins: they're code from other people, where an add-on only
answers questions over the web.

An add-on sees what you look up and play with it. Its link can contain your own keys, so the app leaves links out of
Android's cloud backup and shows only the site's name.

## Working on it

You need JDK 17 and the Android SDK.

- `./gradlew testDebugUnitTest` runs the unit tests on your computer.
- `./gradlew connectedDebugAndroidTest` uses the app on a phone or emulator, with two small add-ons running on the device.
  One is slow and partly broken on purpose.

The version for computers is in [`desktop`](desktop). Its screens are its own, but everything behind them (`data`, `skip`, `torrent` and
most of `player`) is the phone app's code, compiled a second time. So that code can only use the few parts of Android that
[`desktop/src/main/kotlin/android`](desktop/src/main/kotlin/android) stands in for. To run it, install mpv and use JDK 21 with
`./gradlew :desktop:run`. [`desktop/packaging`](desktop/packaging) puts mpv inside the packages.

Everything that can offer films and shows is a [`Source`](app/src/main/java/io/github/shoalapps/cuttlecinema/data/Source.kt):
it has categories, search, details and versions. `AddonSource` is for add-ons and `ServerSource` for media servers. Another kind of source needs its own
`Source`, somewhere to add it in the Sources tab, and storage in `Store`. The rest of the app doesn't need to know.

### Releases

Every push to `main` builds the app, signs it with the key all Cuttle apps share and publishes it as `build-<n>`. Without the signing
secrets, the workflow only builds and tests. Put what's worth telling people at the top of `ci/whats-new.json`: new entries there
become the release's notes, which the website shows too. Without any, the notes are the commit titles. `tools/set-signing-key.sh` sets them.

### Why mpv

CuttleTube uses Media3, which mostly relies on the formats a phone supports. Films often use ones that phones lack, such as
Dolby Digital Plus and TrueHD. mpv has FFmpeg's decoders built in, so there are no codecs to download. It adds about 12 MB to the
app, which comes to about 15 MB on most phones.

## Next

1. A test of BBC iPlayer
2. Trakt, with comments under the description
3. Plex, playlists and network shares

## AI disclosure

This app was mostly made by AI. Claude, from Anthropic, wrote most of the code, the tests and this README. Parts of the layout and
player were adapted from CuttleTube.

## Licence

[GPL-3.0](LICENSE). The app includes [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android), mpv and FFmpeg,
which have their own licences.
