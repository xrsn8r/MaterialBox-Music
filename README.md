# MaterialBox Music

A music player for Android and Windows, for the music in your own [TorBox](https://torbox.app) account. It streams straight from TorBox, so there's nothing to download first and no server to run. Take albums offline when you want to.

![Home, the player, lyrics, an album and the library, with made-up albums](docs/screens.webp)

- **Your library, sorted out:** folders and files become artists, albums and songs. Titles, covers and years are read from the songs themselves where possible. Songs saved to TorBox one by one come together as albums. Missing covers and names are looked up on Deezer: the app sends it the artist and title, which you can turn off in Settings.
- **Add music from the app:** paste a magnet or web link, choose a torrent file, or open one from another app. TorBox fetches it, and it shows up in your library.
- **Your own playlists:** make one and add songs, albums or what's playing from their menus, drag them into order, and take out what you don't want. The same works for imported ones.
- **Spotify playlists:** paste or share the link of a public playlist, and its songs are found in your TorBox and addons. Songs that aren't certain (a live version, another length, another artist) are left for you to pick, with suggestions and a search. Spotify lists the first 100 songs of a playlist; no account is needed, and no music comes from Spotify.
- **Playlists you describe:** write what you want to hear, and an AI model of your choice makes a playlist from your music, or from your addons too. It runs through your own [OpenRouter](https://openrouter.ai) key, and nothing is sent without one. Each request holds what you wrote and the artists, albums and songs in your library, what you played lately and your liked songs.
- **Addons:** paste an addon's `manifest.json` link in Settings to use music from other places together with yours: one search covers everything, and Home suggests albums you don't have yet, by artists you play and similar ones (looked up on Deezer, with the same switch as covers). Turn each one on or off, and drag them into your order: when several have the same song, the highest one's copy is used, and the others step in when it can't play. Works with web addons in the format BeatBoss and Eclipse Music use, and with [Sheem addons](https://docs.sheem.co): those can also only have lyrics, or only have files for songs that are then looked up on Deezer. The app comes with none, and their songs can be downloaded in the app, but are never added to TorBox. Choose the quality under **Settings → Playback**: Low (128 kbps), Medium (320 kbps) or Lossless, separately for Wi-Fi, mobile data and downloads, and on each device. When an addon only hands out a smaller file although you chose Lossless, the app tries its other choices and then your other addons. Songs of an addon you removed play from the ones you have. Songs in TorBox are single files and always play as they are. When an addon can't play a song, because it's down, too slow or its file is broken, another one that has the same song steps in, also halfway through it.
- **Two app styles** on Android, under **Settings → Appearance**. Material is the usual one, coloured by your covers. Liquid glass is black, with controls of clear glass above it. Each is a lens: it bends the page at its edges, splits light a little there, and swells under your finger. A drop of glass marks the open tab, and you can drag it to the other one. Buttons stay at the top while the page slides below them, and menus, sheets and most of the player's buttons are glass too. Before Android 13 and in Battery Saver it's plain and dark.
- **Player styles** on Android: four looks for the full player, under **Settings → Appearance**. In the usual one the cover fills the top and melts into its own colour, with the line being sung above the title. It can also look like Spotify's, Tidal's or Apple Music's player. Tidal's has soft blobs in the cover's colours drifting slowly behind it.
- **Moving covers:** some albums have a short looping clip as their cover. On Android it fills the top of the player in every style; on Windows it plays in the player and next to every page. Album pages have it too. Your own [MaterialBox server](https://github.com/xrsn8r/MaterialBox/tree/main/server#moving-covers-for-mb-music) (1.18.0 or later) finds them with an optional extra container, which reads Apple Music's public pages, so it isn't an official source. Turn it on there first, then under **Settings → Covers and lyrics**. Clips are kept on the device, and on a phone they wait for Wi-Fi like downloads do. Each device has its own switch. In the MB Music and Apple Music styles its colours carry on behind the controls.
- **Artist pages:** a photo, the most played songs, what you have, what your addons could play, and similar artists, looked up on Deezer with the same switch as covers. Some have the artist's signature, from a [volunteer collection](https://github.com/PandaFron-t/bitchord-artist-signatures-api) that isn't checked; Settings has a switch for that.
- **Lyrics** that follow the song, some of them word by word with a light that glides through them (and two lines lit when two people sing at once), from two free collections: [LRCLIB](https://lrclib.net) and [Unison](https://unison.boidu.dev). Turn each on or off in Settings. Tap a line to jump there. When it isn't certain that the words belong to the song, none are shown, and you can search for the right ones yourself. The app sends them the song's name, artist, album and length, and only when you open the lyrics.
- **Close at hand:** what you played last fills the top of Home. Swipe the cover for Liked Songs, up to four pinned playlists and more albums, or tap one of the cards below it, and the whole app takes on the colours of that cover. The bar at the bottom holds what's playing, the four pages and the search field in one piece. Swipe a song right to queue it, or left to play it next, and swipe the cover or the small player to change songs.
- **Search that helps you start:** before you type, it shows your last searches, the artists you play most, and your albums by decade.
- **Endless queue:** when the queue is almost over, related songs from your own music and your addons join it. Turn it off in the player's menu or at the end of the queue. With an OpenRouter key, your AI model can choose those songs instead: it goes by what you put on, plays them in an order that fits, and stays away from songs like the ones you skip.
- **Mix the queue:** tap **Mix** above the queue, and your AI model puts what's still to come in an order that flows. A switch in Settings → Playback does that for every new queue. Both ask OpenRouter with the names of the songs in the queue, those you skipped, your liked songs and the artists you own.
- **Radio:** choose **Start radio** in any song's menu to hear songs that go with it. The song that's playing carries on, and the rest of the queue makes way.
- **Listening history:** your most played songs, artists and albums of the week, the month, the year or all time. A song counts once you've heard half of it. It stays on your devices, and with syncing they count together. Turn it off under **Settings → Playback**.
- **New releases:** Home shows what the artists you play put out in the last three months. They're looked up on Deezer about once a day, with the same switch as covers.
- **ListenBrainz:** connect your account to keep a record of what you play on [ListenBrainz](https://listenbrainz.org), a free and open service. It gets the title, artist, album and time of each song that counts as heard, and profiles there are public. Nothing is sent unless you add your token in Settings.
- **Correct what's wrong:** change a song's or an album's title, artist, year or cover from its menu. Covers come from Deezer or your own pictures. Your files stay as they are, and corrections sync.
- **Clean up:** finds albums you have twice, ones with missing songs and ones without an artist or cover. You can remove a copy from TorBox, and your stars and playlists go on with the one you keep. It's under **Settings → TorBox**.
- **Share with Apple Music:** send a song or album as a link to its page there, from its menu. It's found by barcode on Deezer and Apple, without an account.
- **Take your playlists along:** save a playlist as a CSV file from its menu, or all of them at once under **Settings → Downloads and storage**, for a spreadsheet or another music service. Only on Android.
- **Playlists that fill themselves:** what's on repeat, your most played, what's new, what you haven't heard in a while and what you've never played. They're on Home and in the library.
- **Your year in music:** how long you listened, your top artists, songs and albums, and when you listen most, with a card to share. Home shows it in December and January, and the listening history has every year.
- **Even volume:** quiet and loud songs play about equally loud. The app uses what a file says about its loudness, or measures a song the first time it plays. An album keeps its own quiet and loud songs. Turn it off under **Settings → Playback**.
- **Automix:** mixes songs like a DJ. It listens ahead to the end of one song and the beginning of the next, finds their beat, brings them to the same tempo and changes the bass over at the right moment. Songs that don't go together blend as usual, without the silence between them. It all happens on your device, without any AI service. Turn it on under **Settings → Playback**.
- **Crossfade:** songs blend into each other for up to 12 seconds. An album played in its order stays as it was made. Turn it on under **Settings → Playback**.
- **Bit-perfect over USB** on Android 14 and later: with a DAC or USB headphones that support it, songs reach them exactly as they are in the file, without Android mixing, resampling or changing the volume. Turn it on under **Settings → Playback**, and turn your device down first: the phone's volume buttons may do nothing then. Even volume, crossfade and the equalizer rest meanwhile.
- **Equalizer:** seven bands you can drag, and presets to start from. It's in the player's menu, and each device keeps its own.
- **Sleep timer:** the music fades out after a set time, or stops at the end of the song. It's in the player's menu, and works for a device you control with Connect too.
- **Liked Songs:** tap the star on the player, and the song goes into a playlist in your library.
- **Keep it for good:** a switch puts your music into TorBox's Airlock by itself, so it isn't deleted after 30 days without use. If you need the space, one button empties the Airlock.
- **Start fresh:** **Settings → TorBox → Start fresh** lists all the music in your TorBox account and deletes what you leave ticked, for good. Films and series aren't on the list, and things that look like audiobooks are only deleted if you tick them. Your stars and playlists stay, and find their songs again when you add that music back.
- **The same on every device:** sign in to your own [MaterialBox server](https://github.com/xrsn8r/MaterialBox/tree/main/server) (1.14.0 or later) to sync liked songs, playlists, listening history, corrections, addons and settings. It's all encrypted on your device first, so the server can't read it.
- **At home with [MaterialBox](https://github.com/xrsn8r/MaterialBox) and [MB Books](https://github.com/xrsn8r/MB-Books)** on the same Android phone: continue with the account you use there, open the soundtrack of a film or show from its page, and go from a soundtrack back to the film. MB Books can use the artists you play for its suggestions, once you turn that on there. Your picture in Settings leads to the other apps.
- **Connect:** all your devices share one queue. See what's playing on another one, control it from the one in your hand, and move the music over without losing your place. It goes through the same server (1.15.0 or later), which can't read what you play.
- **Offline:** download albums or songs to your phone, on Wi-Fi only unless you say otherwise. On Windows they're ordinary music files in a folder you can open.
- **Android Auto:** Home plays with one tap, and there are tabs for albums, artists and playlists, with search, voice, a star and shuffle. It needs [one setting](#android-auto) first.
- **Plays in the background**, with controls on the lock screen, headphones and watches, and with the media keys on a PC.
- **Home screen widget** on Android: the cover and the controls on the player's blurred background, from a small button to a big card. Add it from your home screen, or under **Settings → Appearance**.
- **Everything in view** on Windows: a wide window has your library on the left and what's playing on the right, with what comes next. Each can be hidden with its own button.
- **Mini player** on Windows: a small window that stays on top of the others. It's next to the window's buttons, or press Ctrl+M. If you close the app while music plays, it goes on with an icon by the clock. Turn that off under **Settings → Playback**.
- **Keeps what you've played** for a while (up to 2 GB), so hearing it again uses no data.
- **Material 3 Expressive**, coloured by the album you're listening to and the ones you played last.

Plays FLAC, MP3, AAC (M4A), Ogg Vorbis, Opus and WAV on Android 12 and later, and on 64-bit Windows 10 and 11.

It has no search for downloads. Only add music you have the right to use.

## Install

Get the `.apk` for Android or the `.msi` for Windows from [Releases](../../releases/latest). After that the app updates itself from **Settings → Updates**.

The Windows installer isn't signed with a paid certificate, so Windows may warn about it the first time: choose **More info**, then **Run anyway**. It needs no administrator rights and brings its own player, [mpv](https://mpv.io).

The first time, choose **Sign in with TorBox** and enter the code on TorBox's page. Your sign-in stays on that device and isn't part of Android's backup.

## Android Auto

Android Auto hides apps that don't come from the Play Store until you allow them, once:

1. On your phone, open **Settings → Connected devices → Connection preferences → Android Auto**.
2. At the bottom, tap **Version**, then tap **Version and permission info** ten times and choose **OK**.
3. Open the three-dot menu there, choose **Developer settings**, and turn on **Unknown sources**.
4. Connect to the car again. If the app isn't there yet, add it under **Customize launcher** on the same page.

## Build

Some of the code comes from [MaterialBox's repository](https://github.com/xrsn8r/MaterialBox/tree/main/common), as a submodule. Clone with `git clone --recurse-submodules`, or run this in a clone you have:

```bash
git submodule update --init
```

Then:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The Windows app is a build of its own. It also runs on Linux for trying things out, with mpv installed:

```bash
./gradlew -p desktop test run
```

What's planned is in [ROADMAP.md](ROADMAP.md). See [RELEASING.md](RELEASING.md) for signed releases and [docs/DESIGN.md](docs/DESIGN.md) for how it's put together.
