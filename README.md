<p align="center">
  <img src="docs/icon.png" width="112" alt="Stow icon">
</p>

<h1 align="center">Stow</h1>

<p align="center">
  A calmer YouTube: a Mac app that keeps an eye on the channels you follow and wakes you up with
  their new videos, and phone apps that play and download what you pick, with no Shorts. Each works
  on its own.
</p>

<p align="center">
  <img src="docs/screenshots/phone-home.png" width="200" alt="Phone: Home">
  <img src="docs/screenshots/phone-player.png" width="200" alt="Phone: watch page with comments">
  <img src="docs/screenshots/phone-comments.png" width="200" alt="Phone: comments">
  <img src="docs/screenshots/phone-home-dark.png" width="200" alt="Phone: Home in dark mode">
</p>

<p align="center">
  <img src="docs/screenshots/mac-inbox-paper.png" width="820" alt="Mac: Inbox in the Paper theme">
</p>

## What it does

**On the Mac**
- **Inbox:** new long-form uploads, members-only videos and past live broadcasts from the channels
  you follow. New ones from channels you're subscribed to show up within about a minute; the rest are
  checked every 30 minutes. Everything else stays in Recent, one shelf per channel.
- **Watch in the app:** an mpv player beside the Inbox with YouTube-style controls, timeline
  previews, SponsorBlock skipping, and the video's comments underneath.
- **Morning alarm:** at the alarm time it plays the morning's new videos fullscreen on your speaker,
  and falls back to an older one or an alarm sound when there's nothing to play.
- **Members-only videos, done right:** it checks which ones your membership level can watch. Higher
  tiers and channels you aren't a member of stay hidden, and members-first videos that went public
  lose their badge.
- **Stores no videos.** Everything streams from YouTube.

**On the phone (Android)**
- **Home** with all of YouTube's recommendations, **Subscriptions** like YouTube's, and **channel
  groups** to see only the channels you pick.
- **Search all of YouTube**, with your recent searches; play or download any result.
- **No Shorts anywhere.** Live streams show only once they're over (labelled "Streamed").
- **Download** any video to watch offline (up to 1080p, or the quality you pick, up to 4K), in the background or on the lock screen. Long videos show
  their size first.
- **Upload dates** on every video ("3 days ago"), search results and channel pages included.
- **Player** with double-tap to skip, hold for 2×, comments, playback speed and autoplay.
- **Your week:** time watched per day and per channel. Optional calm mode (no thumbnails) and black and white.
- **Themes:** Automatic, Light, Dark and Paper, on both apps.

<p align="center">
  <img src="docs/screenshots/phone-subscriptions.png" width="200" alt="Phone: Subscriptions">
  <img src="docs/screenshots/phone-downloads.png" width="200" alt="Phone: Downloads">
  <img src="docs/screenshots/phone-settings.png" width="200" alt="Phone: Settings with the theme picker">
</p>

<p align="center">
  <img src="docs/screenshots/mac-alarm-running-light.png" width="410" alt="Mac: the alarm while it plays">
  <img src="docs/screenshots/mac-inbox-dark.png" width="410" alt="Mac: Inbox in dark mode">
</p>

## How it works

The Mac app and the phone apps are separate: they share nothing, and none needs another.

- Signed in to YouTube, each reads your Subscriptions page every minute (the phone while the app is
  open, the Mac while it's awake) and Home every 5 minutes.
- The channels you follow in Stow are also checked one by one: RSS for uploads, yt-dlp for past
  broadcasts and members-only videos. That covers channels you aren't subscribed to, and works
  without signing in.
- The sign-in stays on the device it was made on. With watched sync on, each device syncs with your
  YouTube history, so a video watched on one shows as watched on the others.
- The phone downloads with its own copy of yt-dlp, and only what you ask for.
- With the app closed, Android checks about every 15 minutes, and an iPhone when iOS allows.

## Getting started

**Mac** (macOS 26, Xcode 26)

```sh
brew install xcodegen yt-dlp mpv
cd mac
xcodegen generate
xcodebuild -project Stow.xcodeproj -scheme Stow -configuration Debug -derivedDataPath .build build
open .build/Build/Products/Debug/Stow.app
```

To sign with your own Apple ID, change `DEVELOPMENT_TEAM` and `CODE_SIGN_IDENTITY` in
[mac/project.yml](mac/project.yml) first.

Then sign in to YouTube under **Account** and add channels under **Channels**. After that the Mac
app updates itself: **Account › Updates** offers each new version from GitHub (published with
`mac/release.sh`), and it keeps its own copy of yt-dlp current every day. More in
[mac/README.md](mac/README.md) and [mac/ARCHITECTURE.md](mac/ARCHITECTURE.md).

**Android** (Android 12 or later): put a `google-services.json` in `android/app/` (a placeholder will do), then

```sh
cd android
./gradlew :app:assembleDebug
```

Release builds also need your own signing key in `android/keystore/`. More in
[android/README.md](android/README.md).

### Installing and updating the phone app with Obtainium

Stow isn't on Google Play: Play doesn't allow apps that download from YouTube. Instead,
`android/release.sh` builds the signed APK and publishes it as a
[GitHub release](https://github.com/kimdobinn/stow/releases), and
[Obtainium](https://github.com/ImranR98/Obtainium) on the phone installs it and updates it from
there.

1. Install Obtainium (from its GitHub releases or F-Droid).
2. In Obtainium, tap **Add App**, paste `https://github.com/kimdobinn/stow` (or your fork) and tap
   **Add**, then **Install**.
3. Obtainium checks for new releases in the background and offers each update.

Stow also checks by itself once a day: **Settings › About** shows **Update to …** with what's new, and
installs it after Android asks you to confirm.

To publish an update: bump `versionCode` and `versionName` in
[android/app/build.gradle.kts](android/app/build.gradle.kts), commit and push, then run
`android/release.sh`. Every release must be signed with the same key, or phones can't update over
the installed app.

**iPhone** (iOS 17 or later, new): a SwiftUI version of the phone app, with yt-dlp running on its
own copy of Python. Build it with

```sh
ios/scripts/fetch-python.sh
ios/scripts/firebase-config.sh      # only for phones paired before 0.2.14; needs android/app/google-services.json
cd ios && xcodegen generate
```

then open `ios/Stow.xcodeproj`. More in [ios/README.md](ios/README.md). It differs from Android in
a few ways: iOS decides when it may check in the background; downloads stop a few minutes after you leave the app and continue when you come back;
and downloads go up to 1080p.

### Stow Music

`android/music` is a second Android app, Stow Music: songs from YouTube with playlists, shuffle, a
radio of similar songs, quick picks from what you play, and downloads. It shares `android/core` with
Stow and nothing else; the two install side by side. See [`android/README.md`](android/README.md#stow-music).
Its releases are the GitHub pre-releases tagged `music-v<version>`. [Add it to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.stow.music%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fkimdobinn%2Fstow%22%2C%22author%22%3A%22kimdobinn%22%2C%22name%22%3A%22Stow%20Music%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22fallbackToOlderReleases%5C%22%3Atrue%2C%5C%22filterReleaseTitlesByRegEx%5C%22%3A%5C%22%5EStow%20Music%5C%22%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22Stow-Music%5C%22%2C%5C%22versionExtractionRegEx%5C%22%3A%5C%22music-v%28.%2A%29%5C%22%2C%5C%22matchGroupToUse%5C%22%3A%5C%221%5C%22%2C%5C%22appName%5C%22%3A%5C%22Stow%20Music%5C%22%7D%22%7D)
(the link brings the settings that tell it from Stow, which has the same repository), or install the APK
from there once: it updates itself from **Settings › About**. To publish one: bump `versionCode` and `versionName` in
`android/music/build.gradle.kts`, commit and push, then run `android/release.sh music "What changed"`.

### Installing and updating the iPhone app with SideStore

Apple doesn't allow YouTube downloaders in the App Store either. `ios/release.sh` publishes
`Stow-<version>.ipa` as a GitHub pre-release and lists it in [ios/source.json](ios/source.json), a
source that [SideStore](https://sidestore.io) and [AltStore](https://altstore.io) can follow.

1. Install SideStore on the iPhone (its website explains how; you need a computer once).
2. In SideStore, open **Sources**, tap **+** and add
   `https://raw.githubusercontent.com/kimdobinn/stow/main/ios/source.json`.
3. Install Stow from that source.

Stow checks GitHub once a day and shows when a new version is out; **Update in SideStore** opens
SideStore to install it. With a free Apple ID, apps installed this way stop opening after 7 days unless they're refreshed.
SideStore refreshes them on the phone; AltStore needs your computer on the same Wi-Fi.

## Notes

Stow is a personal project and isn't affiliated with YouTube or Google. It uses your own account;
nothing is sent anywhere else. The screenshots use public music videos as
demo data (`Stow --snapshot <dir> --demo` on the Mac, demo mode on the phone).
