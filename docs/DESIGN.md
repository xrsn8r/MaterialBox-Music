# How it's put together

**Look.** Minimal, dark and a little hazy, like MaterialBox. DM Sans for titles, the system font for the rest. Corners: 12 for thumbnails in a list, 20 for covers and cards, 28 for the big cover and sheets; buttons and chips are pills. Colour comes from the cover on album and player pages, and from the wallpaper elsewhere.

**Library** (`data/`). `TorBox` lists the account's files, `MusicParser` turns their names into albums, and `MusicLibrary` corrects that with tags as songs are played or covers are looked up. The file list, tags and covers are kept on the phone.

**Playback** (`player/`). A song's address inside the app is `torbox://type/download/file` and never changes. `TorBoxSource` swaps it for a real link when a song loads, and gets a new one if TorBox has closed it (after three hours). The cache is keyed by the lasting address, so it survives new links.

**Adding** (`Additions.kt`, `TorBox.add`). The library remembers what was added on this phone and shows only that as on its way, because the account can also be fetching films. While something is on its way and the app is open, it looks again every eight seconds.

**Covers** come from, in order: a picture in the album's folder, the first or last song, and Deezer's catalogue when artist and title match. Singles each have their own. When nothing is found, a marker keeps the app from looking again for a week; pulling down to refresh clears it.

**Downloads** (`Offline.kt`) use media3's download manager and a cache of their own that's never cleaned up by itself. The player looks there first, then in the cache of played songs, then at TorBox. Downloaded songs stay in the library even when TorBox no longer has them.

**Addons** (`Addons.kt`, `AddonSource`) answer `/search?q=`, `/album/ID` and `/stream/ID` with JSON. Their songs have ids starting with `addon:` and addresses like `addon://key/id`, and skip the streaming cache. Downloads keep them under that same address, so a downloaded song plays without its addon; its name and cover address are kept with it. All addons that are on act as one: Search asks each of them once typing pauses, and `merged` lets them take turns and drops repeats and what's already in the library. `Discovery` fills Home twice a day at most, or when it's pulled down: what the addons offer by themselves, more from artists you play, and artists Deezer lists as similar. It asks each addon one thing at a time and stops after two failures. An addon that's off is never asked. Its link can hold a private key, so messages and settings show only the host, and copying it is marked as sensitive. Plugins that run their own code aren't supported.

**The player** (`ui/PlayerPage.kt`) is dark in light mode too, with the cover blurred behind it. That blur is a tiny picture stretched large, drawn once per song, and `shadeFor` darkens bright covers more so white text stays readable. Lyrics and the queue take the cover's place on the same page. Landscape has the controls beside them.

**Liked Songs** (`Liked.kt`) are kept whole on the phone, because music leaves TorBox and comes back with new ids. A song is the same when its id or its title, artist and album match. Ones that can't play now stay in the list, greyed out.

**Lyrics** (`Lyrics.kt`) are looked up on LRCLIB when they're opened, and kept on the phone. An answer counts only when artist and title match. Timed lines are used only from a recording within three seconds of the same length; otherwise just the words are shown. "No lyrics" is remembered for a week, trouble with the connection isn't.

**The TorBox token** goes into link requests as part of the address, because the API wants it there. So network errors are never passed on as they are, and `TorBoxSource` reports only the lasting address.

**Playlists from Spotify** (`Spotify.kt`, `Matching.kt`, `Playlists.kt`): the names and lengths come from the page Spotify offers for embedding a playlist, which lists at most 100 songs. A song is only filled in without asking when title, artist, version (live, remix, karaoke…) and length (within 4 seconds) agree. Your own songs come first and may lack a length; an addon's may only when nothing else it found has the same name and artist. Everything else waits as "not certain" with the closest results. When an addon doesn't answer, the search stops with a "Try again" and doesn't count the song as missing. Choices survive an update of the playlist.

**The Airlock** (`Airlock.kt`) is TorBox's storage for things that shouldn't be deleted after 30 days without use. With the switch on, every download that's mostly music is put there, newest first, each time the account was read. That also happens shortly after an addon's song starts, since addons can save what you play into TorBox. The app can't tell who added a download, so it goes by what's in it. Each one is only put there once, so what you take out stays out. TorBox's documentation says an edit can replace the other fields too: only the switch is sent, and the first item is read back. If its name or tags changed, they're put back and the switch goes off.

**Songs that arrive one by one** (`WholeAlbum.kt`): each TorBox item starts as an album of its own. The tags of items with a single song are read in the background, one at a time, and songs whose files hold no album name are looked up on Deezer (with the switch for covers). Songs looked up together agree on an album: one that's already in the library, or else the one most of them are on. Parts of the same album are then joined under the id of the oldest one. Guests in the artist's name don't count. An album that still looks incomplete (three songs or fewer, or numbers missing) is filled from the addons when it's opened: your own songs keep their places and play from TorBox. It also doesn't count as owned, so addons still offer the whole one.

**Opening an album** (`CoverTransition.kt`): the page grows out of the cover that was tapped and folds back into it. It's one scaled and clipped layer, so nothing is laid out again on the way, and a back swipe drives the same animation. Pages that weren't opened from a cover slide instead.
