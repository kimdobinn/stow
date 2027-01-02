# Stow for iPhone

The iPhone version of Stow's phone app. It does what the Android app does: it follows channels and
checks them for new videos, shows YouTube's Home and Subscriptions when you sign in, searches and
channel pages, and downloads what you pick, so you can watch it offline.

It works on its own: no Mac, no server and no account needed (see
[How it finds new videos](#how-it-finds-new-videos)). Up to 0.2.13 it could also be paired with the
Mac app; an update of a paired phone copies the Mac's channels once
([Moving from the Mac](#moving-from-the-mac)).

It is a native SwiftUI app (iOS 17 and later, iPhone only, bundle id `dev.stow.ios`), meant to be
sideloaded with SideStore or AltStore on a free Apple ID. The Android app in `android/` is the
reference: this one ports its behaviour, not its code.

## Building

You need Xcode 26 (iOS 26 SDK) and [XcodeGen](https://github.com/yonaskolb/XcodeGen)
(`brew install xcodegen`). Run everything from the repository root.

1. **Python and yt-dlp.** Download the embedded CPython (BeeWare's Python-Apple-support, which
   is CPython's official iOS build), yt-dlp, yt-dlp-ejs and certifi into `ios/Vendor/`. Every
   download is pinned and checked against its sha256.

   ```sh
   ios/scripts/fetch-python.sh            # --force downloads again
   ```

   To update yt-dlp, change `YTDLP_VERSION` and its sha256 in the script (and yt-dlp-ejs to the
   version yt-dlp pins), then run it again.

2. **Firebase settings** (only for phones 0.2.13 or older paired with the Mac, so they can copy its
   channels). Write `ios/Stow/Config/Firebase.plist` (project id and API key) from the Android
   app's `google-services.json`. The plist is git-ignored, and the script never prints the key.
   Without it the app works the same; a paired phone just keeps waiting for a build that has it.

   ```sh
   ios/scripts/firebase-config.sh         # [google-services.json [output.plist]]
   ```

3. **The Xcode project.** It's generated from `ios/project.yml`; never edit `Stow.xcodeproj` by
   hand (it's git-ignored).

   ```sh
   cd ios && xcodegen generate
   ```

4. **Build, test, run.**

   ```sh
   # Simulator build and the app's tests (Swift Testing, hosted in the app)
   xcodebuild -project Stow.xcodeproj -scheme Stow -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
       -derivedDataPath build/sim test

   # The data layer's tests (no simulator needed)
   cd StowKit && swift test

   # Device build, unsigned (SideStore/AltStore sign it when installing)
   xcodebuild -project Stow.xcodeproj -scheme Stow -sdk iphoneos -configuration Release \
       -destination 'generic/platform=iOS' -derivedDataPath build/device CODE_SIGNING_ALLOWED=NO build
   ```

   To publish a version for SideStore and AltStore: bump `CFBundleShortVersionString` and
   `CFBundleVersion` in `project.yml`, commit and push, then run `ios/release.sh`. It builds
   `Stow-<version>.ipa` (unsigned; SideStore signs it with your Apple ID), publishes it as the GitHub
   pre-release `ios-v<version>`, and adds it to `source.json`. The app is about 54 MB, most of it
   Python.

### Launch arguments

For trying the app in the simulator:

| Argument | What it does |
| --- | --- |
| `-demo` | Demo mode: sample channels and videos (the same as Android's `DemoData`), and nothing read from YouTube by itself. A file named `demo` in Application Support does the same. |
| `-tab downloads\|subscriptions` | Opens on that tab. |
| `-open settings,report,…` | Opens screens: `search`, `settings` (or `settings:<tab>`: `general`, `account`, `playback`, `downloads`, `about`), `video-size` (Settings › Video size), `video-titles` (Settings › Video titles), `report`, `groups`, `history`, `ytdlp`, `channel:<id>`, `group:<id>`, `playlist:<id\|first>`, `save:<video id>`, `update` (the update sheet, once a check finds one). |
| `-search <query>` | Runs a search once. |
| `-play <video id>` | Opens the player on that video. |
| `-theme system\|light\|dark\|paper`, `-calm YES`, `-grayscale YES`, `-downloadQuality p480`, `-videoSize large\|medium\|small`, `-language system\|en\|ko`, `-titleLanguage original\|english` | Settings for this launch only. |
| `-updates-url <url>` | Debug builds only: the update check reads this releases list instead of GitHub's, at every launch (a fake one served from the Mac). |
| `-ytdlp-selftest [-ytdlp-selftest-exit] [-ytdlp-nojs] [-ytdlp-debug]` | Runs yt-dlp's self-test against public videos and prints `SELFTEST PASS/FAIL` lines. |
| `-reset` | Debug builds: deletes standalone.json and the Keychain's YouTube cookies before start. |
| `-channels <ref>,<ref>` | Debug builds: follows each (UC id, @handle or URL) at launch, skipping followed ones, and checks them. |
| `-cookies <path>` | Debug builds: imports that cookies.txt (a path in the app's data container, e.g. `Library/Application Support/test-cookies.txt`) without asking YouTube first, so fake cookies get stored. |

`-open` also takes `account` (Settings on its Account tab), `channels-manage`, `import`, `add-channel` and `signin`.

```sh
xcrun simctl launch <simulator> dev.stow.ios -demo -open search -search "big buck bunny"
log stream --level debug --predicate 'subsystem == "dev.stow.ios"'   # categories: repository, downloads, player, standalone, sign-in

# From scratch, with NASA followed
xcrun simctl launch <simulator> dev.stow.ios -reset -channels UCLA_DiR1FfKNvjuUpBHmylQ
```

## How it finds new videos

- **Channels** live in `Application Support/standalone.json` (unknown keys are kept), with each
  channel's 30 newest videos. Follow from a channel page, a video's ⋯ menu, Settings › Channels
  (a URL, @handle, channel ID or video link) or, signed in, Import from YouTube (nothing is picked
  for you). Groups are stored there too; a group's channels are followed.
- **YouTube's Subscriptions, every minute** while the app is on screen, when signed in: one page
  request covers every channel you subscribe to. New videos by channels followed here join those
  channels at once. YouTube only says "2 hours ago", so the date worked out the first time stays
  until the channel's own feed gives the exact one, and a read with nothing new changes nothing on
  screen.
- **YouTube's Home, every 5 minutes** on its own timer (it isn't in time order, so more often would
  only reshuffle it). Both are also read when the app comes on screen and on pull to refresh (or the tab you're on
  tapped again: it goes to the top of the list, then refreshes; `TabTap.swift`), and
  one failing leaves the other alone. When a page can't be read, yt-dlp stands in, by itself at
  most every 5 minutes.
- **Channel checks, about every 15 minutes** (`StandaloneEngine`, `CheckPlan`): uploads from the
  `UULF` RSS feed over plain HTTP (if YouTube's playlist feeds keep answering 5xx, the Videos tab
  through yt-dlp, whose dates are approximate: kept in the tab's order, and never replacing a date
  already known), past streams from the Live tab every 6 hours, members-only videos hourly when
  signed in. At launch, back on screen and every minute while open when 14 minutes have passed
  since the last check started (a check that couldn't reach YouTube doesn't count), on
  pull-to-refresh, and in the background refresh task (only the RSS round and a due watched sync:
  iOS gives it about 30 s). A Live tab listed without each entry's `live_status` isn't counted as
  read.
- **Likes**, only when signed in (`VideoLikes`, the thumb on the watch page): once a video plays,
  InnerTube's `next` says whether the account likes it; a tap sends `like/like` or
  `like/removelike`. The requests are signed like the web page's own (the cookies and their
  SAPISIDHASH, with the settings the last Home or Subscriptions page came with: `YouTubeClient`).
  The button changes at once and goes back if YouTube didn't take it. This isn't a published API:
  YouTube can change it, and then only likes stop working.
- **Slowing down.** HTTP 429 or 5xx from any of these stops everything automatic for 30 minutes,
  doubling to 4 hours. A pull still goes ahead, and a clean one ends it.
- **YouTube sign-in is optional**: Google's login in a non-persistent web view with Mobile
  Safari's user agent, or a cookies.txt file. The cookies live only in the Keychain
  (`dev.stow.ios.youtube`, this device only). Signed in, the phone reads YouTube's Home and
  Subscriptions, members-only videos and syncs watched with YouTube's history; when YouTube stops
  taking the cookies, a notification and a Home banner say so once.
- **Nothing downloads by itself**: downloads are what you tap.
- **Streams start with one request** (`DirectStream`): YouTube is asked directly for the video's HLS
  address, which takes a fraction of a second. Members-only and live videos, and anything that
  request can't settle (or a stream that stopped working), go through yt-dlp. The description's
  chapters and the seek bar's previews come from yt-dlp once the first picture shows. After YouTube
  answers "confirm you're not a bot", nothing is looked up ahead of a tap for 10 minutes.
- **The start of videos on screen loads before a tap** (`LoadAhead`): once a feed is still, the first
  two of the videos looked up ahead each load a few seconds (up to about 2 MB) into a paused, muted player
  of their own, and the tapped one's player becomes the app's. (An `AVPlayerItem` belongs to one
  player for good, so the player moves, not the item.) Always on Wi-Fi; on mobile data only with
  Settings › Playback › Load ahead on mobile data; never in Low Data Mode (`LoadAheadRules`).
  Another tap, leaving the feed or the app, or a memory warning drops them.

### Moving from the Mac

A phone that 0.2.13 or older paired with the Mac works on its own as soon as it's updated. In the
background it reads the Mac's channels, groups and watched videos from Firebase once (it writes
nothing there), adds them to its own, suggests signing in to YouTube here, and forgets the
pairing. If Firebase can't be reached it tries again at the next launch or when the app comes back;
if the Mac had dropped the phone, it just forgets the pairing. Downloads, places, history and
playlists stay as they are. The code is in `StowKit/Sources/StowKit/MacHandover` and is the only
part that knows Firebase; it can go in a later release, once every phone has been updated.

## How it's built

```
ios/
  project.yml            XcodeGen: the Stow app, its test bundle, the StowKit package
  scripts/               fetch-python.sh, install-python.sh (build phase), firebase-config.sh, make-icon.swift
  Vendor/                Python.xcframework and site-packages (fetched, git-ignored)
  StowKit/               Swift package: everything that isn't UI or yt-dlp
    Sources/StowKit/
      Models/            Video, LocalVideo, VideoItem…; YouTube listings, feeds, comments
      MacHandover/       copies a paired phone's channels from the Mac's Firebase, once
      Store/             Prefs (UserDefaults), LocalStore (downloads), playlists, watch stats
      Sync/              Repository (the app's state), DownloadManager, YouTubeTool protocol, DemoData
      Standalone/        following channels: the engine, YouTube's feeds, check plan, RSS, channel resolver, subscriptions import, likes
      Account/           Netscape cookies.txt, the Keychain cookie vault, the sign-in's state
    Tests/StowKitTests/  stubbed youtube.com (URLProtocol), fake yt-dlp, fixtures
  Stow/
    App/                 @main, AppServices (wiring), background tasks, YtDlpTool (StowKit ↔ yt-dlp), launch arguments
    YtDlp/               embedded CPython bridge (C), stow_ytdlp.py, YtDlp client, AVFoundation merger
    Playback/            PlaybackController (AVPlayer), Now Playing, Picture in Picture, scrub frames
    Downloads/           BackgroundDownloads (background time for a running download)
    UI/                  Shell (tabs, routes), Components, Feeds (Home, Subscriptions, groups), Player,
                         Downloads, Search, Channel, Library (playlists), Settings, Account, You
  StowTests/             app tests by area: YtDlp, Shell, Player, Screens
```

- **Language** (Settings › General, `Prefs.language`): the phone's own (the default), English or
  Korean. Everything the app writes goes through `tr("English text")` (StowKit's
  `Localization/Language.swift`), which gives the English itself or its Korean from the one table,
  `Localization/Korean.swift`, keyed by the English. `%@` in a text takes a value
  (`tr("Saved to %@", name)`; `%1$@`, `%2$@` where Korean turns the order round), and
  `Format` writes counts and times for either language ("3 videos" / "동영상 3개"). There are no
  .lproj files: `tr` reads `AppLanguage.shared`, which is observable, so every view that called
  it is drawn again when the language changes and the switch needs no restart. iOS's own words
  (Cancel in a search field, the keyboard) follow from the next launch, through
  `CFBundleLocalizations` and "AppleLanguages" in the app's defaults. Video titles, channel
  names, comments and what YouTube or yt-dlp answer stay as they are. A new text needs its line
  in `Korean.swift`: `LocalizationTests` reads the sources and fails for text on screen that
  isn't looked up or has no Korean.
- **Settings** is a row of tabs over one group of rows at a time (`SettingsTab`): General
  (language, video titles, theme, video size, calm mode, black and white), Account (the YouTube sign-in, your
  channels, import, channel groups), Playback (autoplay, streaming quality, your week), Downloads
  and About (the app's version and updates, yt-dlp). It opens on General; the account's
  shortcuts open it on Account.
- **Video size** (Settings › General, `Prefs.videoSize`): Home, Subscriptions and search results
  draw their videos through `FeedVideos`: Large is the feed as it always was (one across), Medium
  two across (`CompactVideoCard`), Small a list (`VideoRow`). The picker shows the feed in small
  (`FeedPreview`, drawn from the same measurements as the real one, `FeedLayout`).
- **Video titles** (Settings › General, `Prefs.titleLanguage`): original or the channel's English
  ones, by the app's language until picked. The lists bring either (YouTube's pages and yt-dlp are
  read in English, RSS gives the original), so `VideoTitles` looks up the picked one in batches of
  50 (`TitleLookup`), keeps them in `titles.json`, and `Repository.rebuildItems` writes them in.
- **StowKit** holds the data and checking logic and knows nothing about UIKit or Python, so it's
  tested with `swift test` on the Mac. `Repository` is `@Observable`; every screen reads it from
  the environment. It talks to YouTube only through the `YouTubeTool` protocol.
- **yt-dlp** runs in the app on an embedded CPython 3.14. One Swift thread starts the
  interpreter; each call runs on its own Python thread, and the GIL is released during network
  waits. yt-dlp's JavaScript challenges run in JavaScriptCore (Android bundles QuickJS). The
  build phase `install-python.sh` copies the standard library into the app and turns each
  compiled module into a framework, as CPython's iOS guide requires.
- **The app** wires StowKit to yt-dlp (`YtDlpTool`), keeps the background tasks
  going (`AppServices`, `BackgroundWork`, `BackgroundDownloads`), and draws the screens. `Shell`
  holds navigation, the player request, sheets and toasts.

## What's different from Android, and why

- **No push and little background.** iOS decides when the background refresh
  (`dev.stow.ios.refresh`) runs, so new videos show up when you open the app, or when iOS gives it time.
- **Home and Subscriptions stop at YouTube's first page** (about 20 and 100 videos, plus what
  earlier reads had); Android goes on past it.
- **Downloads stop at 1080p, H.264 and AAC.** There is no ffmpeg on iOS. yt-dlp downloads the
  video and audio separately and AVFoundation merges them into an .mp4 without re-encoding, so
  the video must be H.264, which YouTube offers only up to 1080p. Settings offers 1080p, 720p
  and 480p. Streams play YouTube's HLS manifests in AVPlayer, also capped at 1080p.
- **Background limits.** iOS gives a running download only a short while (often about 30
  seconds) after you leave the app. If that runs out, the download stops cleanly,
  keeps what it has, and a quiet notification says "Open Stow to finish the download"; it
  resumes when you open Stow, or when iOS runs the background processing task
  (`dev.stow.ios.downloads`), often overnight while charging. A background `URLSession` isn't
  used because yt-dlp does the downloading in Python.
- **Updates go through SideStore.** An app can't install itself, so Stow only looks: once a day
  (at launch, when it comes back, or in the background refresh) and from Settings › About, it reads
  GitHub's releases, keeps the iPhone ones (`ios-v*` pre-releases, not Android's `v*` or the Mac's
  `mac-v*`) and compares the newest with its own version. A new one shows in Settings and as a
  one-line banner on Home (closable, per version). "Update in SideStore" opens
  `sidestore://install?url=<Stow-x.y.z.ipa>` (AltStore's `altstore://install?url=` when SideStore
  isn't there, the release page when neither is); SideStore asks before it installs. SideStore can
  also update Stow from its Updates list, from `source.json`. SideStore doesn't tell Stow how it
  went, so the sheet has what it needs (Wi-Fi, LocalDevVPN, no other VPN) folded under "Before you
  update", and opens on it when that version was tried and still isn't installed.
- **yt-dlp updates with the app.** Android updates yt-dlp by itself every day; here the pinned
  version changes only when you run `fetch-python.sh` with a new version and rebuild.
- **Not on iPhone:** Android's
  check for low storage before a download. Several downloads at once aren't supported; they run
  one at a time.

## Testing

- **StowKit** (`cd ios/StowKit && swift test`): the ported Android tests for listings and feeds, the
  stores, downloads with retries, Wi-Fi rules and pauses, cookies.txt, the channel resolver's
  inputs, the channel page, RSS, past streams, members and access parsers, the subscriptions
  walker and SAPISIDHASH, likes (the request, its answers, and the button's rules), failure classes, the check plan, the merge rules, standalone.json, the
  import picker, the language (the phone's or a picked one, Korean counts and times, and the
  sources read for text without Korean), and the Repository end to end on a stubbed youtube.com and a fake yt-dlp with
  Firebase's hosts as a tripwire: follow, pull, each feed's own schedule, one failing alone,
  backoff, reads that change nothing, groups, downloads, expiry and sign-out. The move from the
  Mac runs against a fake source and a stubbed Firestore.
- **The app** (`xcodebuild … test`): the Python bridge (threads, cancellation, progress),
  yt-dlp's output parsing, merging H.264 and AAC into an .mp4, the Shell's navigation and
  playback rules on a demo Repository, the player on generated files (resume, autoplay, speed,
  seeking, marking watched), and the screens' logic. The Keychain is tested inside
  the app, where the Keychain is available.
- **yt-dlp against YouTube**: `-ytdlp-selftest` runs info, search, a channel, comments, an HLS
  stream, a download and merge, and cancelling, against public videos, in the simulator.
- **By hand, in the simulator, in demo mode.** Nothing in the tests or scripts talks to the real
  Firebase project. Picture in Picture, the lock screen controls and background tasks can't be checked in the simulator.
