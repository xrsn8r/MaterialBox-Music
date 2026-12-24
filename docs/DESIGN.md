# How it's put together

**Look.** Minimal, dark and a little hazy, like MaterialBox. DM Sans for titles, the system font for the rest. Corners: 12 for thumbnails in a list, 20 for covers and cards, 28 for the big cover and sheets; buttons and chips are pills. Colour comes from the cover on album and player pages, and from the wallpaper elsewhere.

**Library** (`data/`). `TorBox` lists the account's files, `MusicParser` turns their names into albums, and `MusicLibrary` corrects that with tags as songs are played or covers are looked up. The file list, tags and covers are kept on the phone.

**Playback** (`player/`). A song's address inside the app is `torbox://type/download/file` and never changes. `TorBoxSource` swaps it for a real link when a song loads, and gets a new one if TorBox has closed it (after three hours). The cache is keyed by the lasting address, so it survives new links.

**The TorBox token** goes into link requests as part of the address, because the API wants it there. So network errors are never passed on as they are, and `TorBoxSource` reports only the lasting address.
