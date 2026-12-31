# Stow for Android

The phone follows channels and reads YouTube itself; it has nothing to do with the Mac app. Signing
in to YouTube on the phone is optional (Home, Subscriptions, members-only videos, watched sync).

- **Build:** `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`
  (needs the signing key in `keystore/` and, until the handover below goes, an
  `app/google-services.json`, which can be a placeholder; both stay out of git).
- **Install:** `adb install -r app/build/outputs/apk/release/app-release.apk`. Updates must be
  signed with the same key (`keystore/stow.jks`) or Android refuses them; keep a backup of it.

## How it works

- `data/Repository.kt`: the channels' and feeds' videos merged with local download state (`LocalStore`).
- `sync/`: one `DownloadWorker` per download (Wi-Fi only by default), and `SyncWorker`, the hourly
  update check and clean-up. yt-dlp comes from youtubedl-android (bundled Python, ffmpeg and QuickJS
  for YouTube's JS challenges) and updates itself daily.
- `player/PlaybackService.kt`: Media3 session service for background and lock-screen playback.
- `update/`: once a day (and from Settings › About) asks GitHub for the latest release
  (`/releases/latest`, which skips the iPhone's and Mac's pre-releases; tag `v<version>` with an
  `.apk`), and on Update downloads it and installs it with Android's package installer. Debug
  builds read the feed URL from `files/update-feed` if it exists, to test against a local server.
  When Android doesn't install it (cancelled, blocked), the dialog says so with the steps past it
  (`UpdateHelp`): on a Galaxy with Android 14 or later, turning off Samsung's Auto Blocker, which
  stops updates from outside an app store. A Galaxy also gets those steps, folded, before updating.
  Galaxys refuse an app that installs itself with an install session (`INSTALL_FAILED_ABORTED: Self
  update is blocked by unknown source package`), so there, and wherever a session was refused, the
  phone's own install screen opens the APK (`SystemInstall`).

## Channels and feeds

- `standalone/Standalone.kt` is the engine (plain Kotlin, tested on the JVM): channels, checks,
  YouTube's feeds, member access, watched sync. Everything lives in `files/standalone.json`
  (`StandaloneStore`); the YouTube cookies in `files/youtube/cookies.bin`, encrypted with an
  AndroidKeyStore AES-GCM key (`account/CookieVault`), excluded from backups.
- YouTube's own pages: while the app is on screen, Subscriptions is read every minute and Home every
  5 minutes, each on its own timer (`StowApplication.whileOnScreen`), with one page request and the
  phone's cookies. yt-dlp (`:ytsubs`, `:ytrec`) stands in when a page can't be read, at most every
  20 minutes. A followed channel's video on the Subscriptions page joins that channel right away.
- Loading ahead (`player/LoadAhead`): once a video resting on screen has been looked up, its first
  seconds (about 1 MB at 720p, 1.6 MB at 1080p; only the index of one you're partway through) go
  into a small cache the player reads first. Always on Wi-Fi; on mobile data only with Settings ›
  Playback › Load ahead on mobile data, never with Data Saver. A tap stops it. In the emulator the
  first frame came at a median of 320 ms after the tap with it and 585 ms without (6 taps each).
  On an unmetered network, once every video on screen has its first seconds, each gets more (about
  10 s).
- Reading a stream (`player/PartSource`): in requests of 5 MB. YouTube sends one for much more than
  10 MB, so also the player's usual "the rest of the file", at only twice the video's average
  bitrate (4 instead of 84 Mbit/s, measured 2026-12-27), which stalls wherever a video is busier
  than that. The player keeps up to 2 minutes loaded, in at most 80 MB of memory, and the last 20 s.
- Likes (the thumb on the watch page, only when signed in): `standalone/VideoLikes` reads whether
  the account likes the video from InnerTube's `next` once it plays, and sets it with `like/like`
  and `like/removelike`, signed like the web page's requests (cookies and SAPISIDHASH, with the
  settings the last feed page came with: `YouTubeClient`). The button changes at once and goes back
  if YouTube didn't take it. Not a published API.
- Language (Settings › General): the phone's language by default, or English or 한국어 picked
  there; it changes at once. The sources are written in English, and `i18n/Korean.kt` holds the
  Korean by that English text (`tr("Saved to %s", name)`; `Format.count` for "동영상 3개"). The
  app's own `ui/Text` translates what reaches it untranslated (an option's name from an enum), and
  titles, names and comments go in as `plain(…)` so they're never translated. `KoreanTest` reads
  the sources and fails when a text has no Korean.
- Settings is five tabs (General, Account, Playback, Downloads, About) instead of one long list;
  the sign-in notification opens it on Account.
- Video size (Settings › General): Home, Subscriptions and search results at Large (the
  default, YouTube's card), Medium (a smaller card, side by side: `VideoTile`) or Small (a list:
  `VideoRow`), so more videos fit on a screen. `VideoSize.columns` says how many go side by side
  at each width; the picker's little screen (`ui/FeedPreview`) is drawn to scale from the same
  numbers (`FeedPreviewRules`), with the feed's own pictures.
- Channel checks: `CheckWorker` (WorkManager, unique `standalone-check`, about every 15 minutes while
  online), at launch, back on screen (ProcessLifecycleOwner) and pull to refresh (or the tab you're
  on tapped again: it goes to the top of the list, then refreshes; `ui/TabTaps`). `CheckPlan`
  decides which feeds each check reads: uploads from RSS (`UULF…`, long-form only) every time,
  past streams (yt-dlp Live tab + `UULV` RSS) every 6 h, members-only feeds hourly when signed in.
  YouTube lets RSS be cached for 15 minutes, so asking more often wouldn't be faster. When its
  playlist RSS feeds answer 5xx (they did for days in Nov 2026) uploads come from the Videos tab
  through yt-dlp instead.
- Starting a video: `sync/DirectLookup.kt` asks YouTube's player endpoint for the stream itself
  (about 0.2 s). yt-dlp (2-3 s) takes over when that isn't answered: members-only, live, refusals.
  Chapters and seek previews don't come with it and are looked up once the video plays. "Sign in to
  confirm you're not a bot" stops looking ahead for 10 min.
- Full screen (`ui/ScreenLevels.kt`): a drag up or down the left half sets the brightness; down
  the right half leaves full screen.
- HTTP 429/5xx stops every automatic read for 30 min, doubling up to 4 h (pull ignores it).
- Sign-in: `ui/SignInScreen.kt` (a WebView that says it's one: with Chrome's user agent, up to
  0.9.20, Google's page kept going back to its first step on some phones; the cookies go to the vault and the web view is wiped) or a cookies.txt file from a desktop browser.
- `standalone/MacHandover.kt`: up to 0.9.15 a phone could be paired with the Mac through Firebase. A
  phone that still is reads its channels, groups and watched videos from there once, keeps them, and
  forgets the pairing. It's the only use of Firebase and goes in a later release.

### Debug hooks (debug builds only)

Files in the app's `files/` folder, read at start (`Repository.start()`):

| File | Effect |
|---|---|
| `demo` | Sample channels and feeds instead of YouTube's; its own state file (kept) |
| `standalone-reset` | Deletes standalone.json and the YouTube sign-in (deleted) |
| `standalone-channels` | One channel per line (UC id, @handle or URL), followed at start (deleted) |
| `debug-cookies.txt` | Imported as the YouTube sign-in without checking it with YouTube (deleted right away) |

```
adb -s emulator-5554 push fake-cookies.txt /data/local/tmp/c.txt
adb -s emulator-5554 shell run-as dev.stow.android cp /data/local/tmp/c.txt files/debug-cookies.txt
adb -s emulator-5554 shell rm /data/local/tmp/c.txt
```

`app/src/test/resources/fake-cookies.txt` is obviously fake (the next check marks it signed out).
The intent extra `stow.route` (`settings`, `account`, `channels`, `import`, `search`) opens a
screen at launch: `adb shell am start -n dev.stow.android/.MainActivity --es stow.route channels`.

## Modules

- `:core`: what both apps use: YouTube's web requests and yt-dlp (`standalone/`, `sync/`), the YouTube
  sign-in page and cookies.txt (`account/`, `ui/SignInScreen.kt`), the self-update (`update/`), Korean
  for both (`i18n/`), the themes and small controls (`ui/`). Its files keep Stow's package names.
- `:app`: Stow. `:music`: Stow Music. Neither knows the other.

## Stow Music

- **Where songs come from** (`youtube/`): plain YouTube, asked the way its web page asks (InnerTube
  `search`, `browse`, `next`), signed out. YouTube Music's own service answers only Premium accounts in
  Korea. `SongTitle` works a song's title and artist out of the video's title and channel.
- **Library** (`library/`): `files/library.json` holds the songs, playlists, likes, plays and skips, the
  queue and the downloads. `Importer` reads the account's playlists and likes once: the cookies stay in
  memory and go when the screen closes, and nothing is written to the account.
- **Quick picks** (`QuickPicks`, `HomeFeed`): YouTube's mixes for five songs weighted by plays, likes
  and skips, taken in turns, at most two songs an artist, redone every four hours. Until a few songs
  have been played it's the Korean chart (a public playlist of YouTube Music's).
- **Favorite artists** (`library.json`'s `artists`): two of every five quick picks are theirs, and Home has a
  row for each. Their songs come from two of their albums at a time, for at most two artists a refresh, once
  a day, since a search for a name mostly finds teasers and shows.
- **Official or not** (`youtube/Official`): told by the channel's mark (artist, or verified for labels), its
  name and words in the title; an album's songs are official. Null when it can't be told, as in mixes, which
  carry no marks. Search and artist pages split on it, and what the app picks by itself leaves the others'
  versions out (a setting).
- **From a song** (the player and the ⋮ menu): its artist (`youtube/Artists`: the channel the song is on
  when that's the artist's, else the verified one a search finds; songs, albums and singles), songs like
  it, and your playlists it's in. The queue keeps the route of the screen it was started from.
- **Offline mode** (`offline/`): the downloaded songs, laid out as Galaxy phones' own music app does (with
  icons and colours of its own). The switch is at the top of Home, Library and the offline screens; the app
  opens as it was left, or offline when there's no connection. Library, player and queue are the online
  mode's. Nothing there asks YouTube: switching takes the queue's songs that aren't on the phone out (not
  the one playing) and puts them back when it returns unchanged, and lyrics are only looked up when asked.
- **Lyrics** (`lyrics/`): from LRCLIB, asked with the title and artist when a song's lyrics are opened,
  and kept in `files/lyrics`. Timed ones follow the song when the recording is as long as this one (3 s);
  else only when asked to. The listener can move them by half seconds.
- **Even loudness** (`loudness/`): each song is turned down by what it's over YouTube's -14 LUFS.
  YouTube says it with the song's link (`loudnessDb`); a song without it is measured while it plays, for
  the next time. Quiet songs aren't turned up.
- **Backup** (`library/Backup`): the library as a JSON file, from Settings. Restoring adds what's missing
  and takes nothing away. Android's own backup takes `library.json` alone (`backup_rules.xml`: over
  25 MB it would take nothing). Songs marked as downloaded without their file are downloaded again.
- **Karaoke** (`karaoke/`): a song without its voice, made on the phone once and kept next to the song as
  `<id>.karaoke.m4a`. The model is "Inst HQ 3" of the Ultimate Vocal Remover project (MDX-Net, ONNX
  Runtime), downloaded from UVR's own releases the first time and checked by its checksum. Use UVR's own
  numbers for it (`Remover`): converted copies elsewhere carry a wrong transform size.
  - It runs in a process of its own (`RemoverProcess`, ":remover"): it takes 1.4 GB while it works, and the
    music goes on if the phone ends it. Without memory planning ONNX Runtime needs half the memory. The
    fastest way (4 or 6 threads, or the AI chip through NNAPI) is found once per phone.
  - `KaraokeRenderer` mixes it in between the decoder and the speaker, where each sample's place in the song
    is known; `SongSound` decodes with the player's own extractor so the two agree to the sample. An AAC
    encoder puts silence in front, how much depends on the phone: it's measured and kept with the song.
  - The listener picks lines (or, without timed lyrics, marks parts): the voice is out there (`Cuts`) and
    the rest is the song itself, untouched. Choices are kept in `files/karaoke.json`, also when the version
    is deleted. Singing can start before it's all made, once the rest will be ready in time.
- **Playing** (`player/`): the whole queue goes to Media3 as `stowmusic://song/<id>`; `SongSource` turns
  one into the downloaded file, the cached stream (512 MB), or a stream looked up when its bytes are
  needed. `MusicQueue` holds the order; shuffling reorders the queue itself. Near the queue's end, songs
  like the last one are added (a setting).
- **Downloads** (`downloads/`): one song at a time, AAC as YouTube has it, into the app's Music folder.
  When YouTube asks to confirm it isn't a bot, downloads wait 10 minutes and the player stays with
  what's on the phone.
- `adb shell am start -n dev.stow.music/.MainActivity --es route settings` opens a screen in debug builds.
