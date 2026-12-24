# MaterialBox Music

An Android music player for the music in your own [TorBox](https://torbox.app) account. It streams straight from TorBox, so there's nothing to download first and no server to run. Take albums offline when you want to.

![Home, an album, the player and the library, with made-up albums](docs/screens.webp)

- **Your library, sorted out:** folders and files become artists, albums and songs. Titles, covers and years are read from the songs themselves where possible. Albums without a cover get one from Deezer: the app sends it the artist and title, which you can turn off in Settings.
- **Add music from the app:** paste a magnet or web link, choose a torrent file, or open one from another app. TorBox fetches it, and it shows up in your library.
- **Addons:** paste an addon's `manifest.json` link in Settings to search and stream from other places. Turn each one on or off, and choose whether Home opens with your library or an addon. Works with web addons in the format BeatBoss and Eclipse Music use. The app comes with none, and their songs are only streamed: never saved to TorBox or the phone.
- **Offline:** download albums or songs to your phone, on Wi-Fi only unless you say otherwise.
- **Plays in the background**, with controls on the lock screen, headphones and watches.
- **Keeps what you've played** for a while (up to 2 GB), so hearing it again uses no data.
- **Material 3 Expressive**, coloured by the album you're listening to.

Plays FLAC, MP3, AAC (M4A), Ogg Vorbis, Opus and WAV on Android 12 and later.

It has no search for downloads. Only add music you have the right to use.

## Install

Get the APK from [Releases](../../releases/latest). After that the app updates itself from **Settings → Updates**.

The first time, choose **Sign in with TorBox** and enter the code on TorBox's page. Your sign-in stays on your phone and isn't part of Android's backup.

## Build

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

See [RELEASING.md](RELEASING.md) for signed releases and [docs/DESIGN.md](docs/DESIGN.md) for how it's put together.
