<div align="center">

![ZuneAmp Hero Banner](docs/assets/readme_hero.svg)

<br/>

[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024--36)-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-FF3D47?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Audio Engine](https://img.shields.io/badge/Media3-ExoPlayer%20%2B%20USB%20DAC-FF6B00?style=for-the-badge&logo=musicbrainz&logoColor=white)](https://developer.android.com/media/media3)
[![Plex](https://img.shields.io/badge/Plex-Native%20Integration-E5A00D?style=for-the-badge&logo=plex&logoColor=black)](https://www.plex.tv)

<br/>

**A Zune HD–inspired audiophile music player for Plex, Jellyfin &amp; On-Device Local Music.**  
*Iconic panoramic typography, touch-reactive backdrops, The Zune Effect &amp; Vinyl Warmth DSP, Rotating Vinyl Artwork, 8-band Graphical PEQ, Auto EQ per Device, ReplayGain, On-Device Acoustic Sonic Engine, Zero-Wait Quickplay &amp; curated Radio Stations, Smart Playlists &amp; Sonic Adventure, Room v13 offline mode &amp; bidirectional Plex playlist sync, Keystore-encrypted privacy, Home Screen Widgets, Tablet split-pane, Android Auto, bit-perfect USB DAC audio, and a built-in custom pack market.*

[![Download APK](https://img.shields.io/badge/Download%20APK-ZuneAmp%20v85.0-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://github.com/dryEther/ZuneAmp/releases/download/v85.0/ZuneAmp-v85.0.apk)

[**Direct APK Download (v85.0)**](https://github.com/dryEther/ZuneAmp/releases/download/v85.0/ZuneAmp-v85.0.apk) &nbsp;•&nbsp; [**All Releases**](https://github.com/dryEther/ZuneAmp/releases) &nbsp;•&nbsp; [**Build from Source**](#-building-from-source) &nbsp;•&nbsp; [**Interactive Showcase**](docs/index.html)

</div>

---

## Philosophy

Remember when music players felt **alive**—when massive Swiss-inspired typography swept off the edge of the screen, full-bleed artist photography breathed behind your queue, and every gesture carried kinetic weight?

**ZuneAmp** revives the timeless visual soul of Zune HD and Zune Desktop and pairs it with a modern, resilient **multi-source hi-fi streaming engine** built from the ground up in **Kotlin** and **Jetpack Compose**—supporting **Plex**, **Jellyfin**, and **On-Device Local Music**.

---

## The Zune Effect &amp; Vinyl Warmth

> *"You don't know what it does until you turn it off."*

A mathematically designed psychoacoustic enhancement to the audio signature that adapts in real time to each track's sonic balance and your connected output device (headphones/DAC, car or external speakers, or built-in phone speakers)—keeping bass-heavy masters clean and tight while giving leaner recordings subtle warmth and space. Available in two modes (**Zune Effect** and **Zune Effect +**).

**Double-tap** the middle Special Audio Filter button on Now Playing to switch straight between **The Zune Effect** and **Vinyl Warmth &amp; Crackle**—a real-time 64-bit analog warmth processor with soft-triode 2nd-harmonic tube saturation, cartridge roll-off, elliptical sub-120 Hz mono-anchor, and procedural 33⅓ RPM groove crackle (**Warm**, **Midnight**, and **Vintage** presets, plus customizable Warmth &amp; Crackle sliders and **Rotating Vinyl Record Artwork**).

Centered directly beneath Play/Pause, **PEQ**, **Special Filter (Zune Effect / Vinyl Warmth)**, and **Bit-Perfect** form one mutually exclusive audio group across Portrait and Dock Mode: enabling any one automatically turns off the others.

---

## Highlights & Features

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>Panoramic &amp; Tactile Now Playing</h3>
      <ul>
        <li><strong>Touch-Reactive Spring-Physics Backdrops</strong> — Artwork-extracted floating color orbs glide with 60 fps damped spring physics, subtle touch halos, ripples, and depth parallax.</li>
        <li><strong>Music Videos, Shorts &amp; Reorderable Queue</strong> — Switch seamlessly to a YouTube Music Video &amp; Immersive Shorts stage, drag to reorder your live play queue, and feel audio-transient wavy progress physics.</li>
        <li><strong>Edge-Swipe Panel Gestures</strong> — Swipe down from the top to minimize Now Playing; swipe up from bottom-left for <strong>Sound &amp; Atmosphere</strong>, bottom-center for <strong>Play Queue</strong>, or bottom-right for <strong>Guest DJ</strong>—and swipe down on any panel to dismiss.</li>
        <li><strong>Lyrics, Artist Bio &amp; Cinematic Intro</strong> — Switch cleanly between live time-synced lyrics and artist biographies, backed by kinetic lowercase pivots and the Plex-to-Z 3D launch animation.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Audio Processing, Vinyl Warmth &amp; Bit-Perfect</h3>
      <ul>
        <li><strong>Exclusive 3-Mode Audio Group</strong> — Switch directly beneath Play/Pause between <strong>8-Band Graphical PEQ</strong>, <strong>The Zune Effect / Vinyl Warmth</strong> (double-tap to swap), and <strong>Bit-Perfect</strong>—only one runs at a time.</li>
        <li><strong>Vinyl Warmth &amp; Crackle DSP</strong> — Real-time 64-bit analog warmth, tube saturation, cartridge roll-off, and procedural 33⅓ RPM surface crackle paired with rotating vinyl record artwork.</li>
        <li><strong>Auto EQ per Device &amp; ReplayGain</strong> — Automatically saves and restores 8-Band PEQ, Zune Effect, ReplayGain (Off / Track / Album), and Bit-Perfect profiles per headphone, USB DAC, Bluetooth, car, or speaker output.</li>
        <li><strong>Bit-Perfect USB DAC Routing</strong> — 1:1 <strong>0.0 dB</strong> unity bypass with Android 14+ USB DAC hardware routing, real-time audio bandwidth readout, and automatic unplug pause.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Multi-Source Library &amp; On-Device Sonic Engine</h3>
      <ul>
        <li><strong>Plex, Jellyfin &amp; Local Folders</strong> — Connect multiple <strong>Plex</strong> and <strong>Jellyfin</strong> servers (with Room indexing, playlists, and source-isolated favorites) alongside <strong>On-Device Local Music</strong> via Android SAF folders and a unified source filter bar.</li>
        <li><strong>On-Device Acoustic Sonic Engine</strong> — Pure-Kotlin 28-dimensional audio fingerprinting (LUFS/ReplayGain, BPM, 12-bin chroma, 8-band log-Mel timbre) powers offline Guest DJs, Sonic Adventure, and ReplayGain without requiring a server.</li>
        <li><strong>Clean Multi-Server Isolation</strong> — Disconnecting a server deletes only that server's cached data, LRU metadata, and downloads while leaving all remaining servers and caches untouched.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Zero-Wait Quickplay, Radio &amp; Smart Discovery</h3>
      <ul>
        <li><strong>Home Quickplay Deck &amp; Predictive Radio Cache</strong> — Breadth-first Wi-Fi-aware cache warming preloads lead tracks and lyrics across Radio Stations, Smart Playlists, and Resume Flow—plus on-demand station warming before going offline.</li>
        <li><strong>Curated Whole-Library Radio Stations</strong> — <code>RadioStationEngine</code> samples your entire library while filtering out skits/intros/stubs and deduplicating deluxe editions for cohesive, varied station flows.</li>
        <li><strong>Smart Playlists, Sonic Adventure &amp; 8 Guest DJs</strong> — Auto-updating mixes, multi-step acoustic bridges, hybrid Sonic Sage prompt mixes, and 8 whole-library Guest DJs with language-flow awareness and +30 track auto-refill.</li>
        <li><strong>Glitch-Free Adaptive Streaming</strong> — Starts directly at <strong>Original lossless quality on Wi-Fi</strong> and <strong>192 kbps Opus</strong> on cellular, switching cleanly between tracks and upgrading cellular caches back on Wi-Fi.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Offline Mode, Room v13 &amp; Playlist Sync</h3>
      <ul>
        <li><strong>Room v13 Offline Library &amp; Warm-Start Cache</strong> — Track metadata, playlists, local folders, and acoustic sonic profiles persist in Room v13, backed by a smart warm-start library cache and a dedicated <strong>Offline Mode</strong> toggle.</li>
        <li><strong>Bidirectional Plex Playlist Sync</strong> — Create, rename, add, remove, and reorder tracks online or offline; pending edits queue automatically and sync back to Plex as soon as connectivity returns.</li>
        <li><strong>Bounded Retries &amp; Inline Recovery</strong> — Transient sync failures retry up to 5 times with automatic Plex route-failover URL healing, while permanent HTTP 4xx rejections fail fast with inline <strong>Retry</strong> and <strong>Discard</strong> actions.</li>
        <li><strong>Token-Free Offline Snapshots</strong> — Export and restore library metadata and playlists cleanly without ever writing credentials into backup files.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Widgets, Tablet Layout &amp; Android Auto</h3>
      <ul>
        <li><strong>Compact &amp; Expanded Home Screen Widgets</strong> — Live artwork-tinted backdrops, playback controls, favorite toggle, and Car Mode shortcut right on your Android home screen.</li>
        <li><strong>Adaptive Tablet Split-Pane</strong> — Dedicated Tablet Now Playing side pane pairs panoramic browsing with persistent playback and queue controls on larger screens.</li>
        <li><strong>Upgraded Android Auto &amp; Monochrome Icon</strong> — Browse Recently Added, Quick Mixes, Playlists, Artists, and Queue from your car dashboard with custom vector icons, trusted caller validation, and token-free artwork proxy.</li>
        <li><strong>Generative Atmospheres, Release Alerts &amp; Wear OS</strong> — Procedural stereo weather &amp; Midnight Vinyl synthesis, daily GitHub release alerts with changelogs, Customization Packs market, and Wear OS controls.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Security, Privacy &amp; Production Resilience</h3>
      <ul>
        <li><strong>Hardware-Backed Keystore Vault</strong> — Plex &amp; Jellyfin auth tokens and optional AI API keys are encrypted at rest with Android Keystore AES-256-GCM (<code>KeystoreSecretVault</code>) and never leaked in logs, URIs, or media metadata.</li>
        <li><strong>Strict Allowlist Backup Rules</strong> — Android Auto Backup and device-transfer rules explicitly allowlist only non-sensitive UI preferences, keeping credentials, Room databases, and caches strictly local to the device.</li>
        <li><strong>Scoped Network Security</strong> — Public services (Plex.tv, YouTube, GitHub, lyrics, and AI endpoints) enforce HTTPS while permitting local-network HTTP only for self-hosted media servers.</li>
        <li><strong>Lean Memory &amp; Clean Migrations</strong> — Runs cleanly without <code>largeHeap</code> via a bounded library index, LeakCanary-free release/debug playback, hardened ProGuard rules, exported Room v13 schemas, and zero destructive migration fallbacks.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Adaptive Playback &amp; Controls</h3>
      <ul>
        <li><strong>Glitch-Free Adaptive Transit Load Control</strong> — Dynamic buffer sizing tuned for tunnels, mobile handoffs, and seamless track-boundary quality transitions.</li>
        <li><strong>Half-Star Ratings &amp; Offline Sync Queue</strong> — Rate tracks directly from Now Playing with automatic offline queueing back to Plex.</li>
        <li><strong>In-App Settings for Widgets &amp; Display</strong> — Configure widgets, tablet layout, offline behavior, and sound packs from a single polished Settings hub.</li>
      </ul>
    </td>
  </tr>
</table>

---

## Built-In Custom Pack Market

ZuneAmp ships with **ZuneAmp Classic**—featuring deep OLED obsidian (`#0B0E15`), luminous Zune magenta (`#FF0084`), coral (`#FF3D47`), warm orange (`#FF6B00`), and cozy nature soundscapes—and includes an integrated **Customization Packs** market directly inside Settings. Refresh the market inside the app to discover, download, update, or switch between additional theme and 3D atmosphere packs on demand.

---

## Architecture & Tech Stack

```text
app/src/main/java/com/example/
├── data/
│   ├── local/        # Room v13 database (exported schemas, tracks, playlists, mutation queue,
│   │   │             # local folders & sonic profiles), KeystoreSecretVault (AES-256-GCM),
│   │   │             # JellyfinAccountStore, SmartLibraryWarmStartCache & per-device AutoEQ
│   │   └── device/   # LocalDeviceLibraryProvider & Android SAF LocalMusicFolderScanner
│   ├── player/       # Media3 ExoPlayer, Android Auto browser, Zune Effect, VinylWarmthAudioProcessor,
│   │   │             # 8-band PEQ, ReplayGain, Bit-Perfect USB DAC, RadioStationEngine,
│   │   │             # PredictiveRadioCacheEngine, OfflineCatalogFilter & Generative Atmospheres
│   │   └── sonic/    # Pure-Kotlin OnDeviceAcousticAnalyzer & OnDeviceSonicDataSource
│   ├── remote/       # Plex API client (with route failover), JellyfinApiClient & JellyfinLibraryProvider,
│   │                 # Open Music Intelligence, YouTube & GitHub updates
│   ├── repository/   # PlaylistSyncRepository (bidirectional Plex sync), library, metadata & update repos
│   ├── storage/      # Tier-aware offline/cache manager, token-free snapshots & Customization Pack market
│   └── sync/         # PlexLibrarySyncWorker, LocalSonicAnalysisWorker & LyricsPrefetchScheduler
├── model/            # Immutable UI models, Jellyfin/Local sources, PredictiveCache & Plex ratings
├── widget/           # ZuneCompactWidgetProvider, ZuneExpandedWidgetProvider & backdrop renderer
├── viewmodel/        # ZuneViewModel, PredictiveCacheController & modular controllers
└── ui/
    ├── animation/    # Plex-to-Z 3D flip intro, kinetic scroll & spring-physics backdrop orb engine
    ├── components/   # HomeQuickplayDeck, TabletNowPlayingSidePane, RotatingVinylRecordArtwork,
    │                 # VinylWarmthSettingsCard, Jellyfin/Local cards, source filter bar & PEQ
    ├── screens/      # Home, Now Playing (Portrait/Dock/Car), Playlists, Library & Settings
    └── theme/        # Material 3 theming + dynamic artwork color extraction
```

| Layer | Technology |
| :--- | :--- |
| **UI & Motion** | Jetpack Compose, Material 3, Adaptive Tablet Split-Pane, Home Screen Widgets & 60 fps Spring Physics |
| **Audio & DSP** | Media3 ExoPlayer, Zune Effect, 64-bit Vinyl Warmth & Crackle, 8-Band PEQ, ReplayGain & Bit-Perfect USB DAC |
| **Intelligence** | On-Device Acoustic Sonic Engine (28-dim fingerprinting), Curated Radio Stations & Predictive Cache |
| **Persistence & Sync** | Room v13 (KSP + Exported Schemas), Warm-Start Cache, Bidirectional Playlist Queue & WorkManager |
| **Security & Privacy** | Android Keystore AES-256-GCM Vault, Strict Backup Allowlists, Scoped TLS & Token-Free Artwork Proxy |
| **Networking & Media** | Plex + Jellyfin + Android SAF Local Music, OkHttp, Coil Compose, Coroutines & StateFlow |
| **Testing** | JUnit 4, Robolectric, Compose UI Test (46 suites covering DSP, Jellyfin, Local, Widgets, Sync & UI) |

---

## Direct APK Installation

Don't want to compile the project yourself? Download the pre-built Android APK directly:

- [**Download `ZuneAmp-v85.0.apk`**](https://github.com/dryEther/ZuneAmp/releases/download/v85.0/ZuneAmp-v85.0.apk) *(Android 7.0+)*

> **Note for upgraders:** `v85.0` is signed with a new release key. If you have `v84.0` or earlier installed, uninstall the previous version once before installing **`ZuneAmp-v85.0.apk`**.

1. Tap the link above on your Android phone, tablet, or DAP to download **`ZuneAmp-v85.0.apk`**.
2. Open the downloaded APK to install it (allow installation from your browser/file manager if prompted).
3. Launch **ZuneAmp**, connect a **Plex** or **Jellyfin** server—or add **On-Device Local Music** folders—and enjoy your library.
4. Stay current automatically — ZuneAmp checks GitHub Releases once a day (and anytime from **Settings → App Updates**) to preview release notes and open new downloads in your browser.

---

## Building from Source

### Prerequisites
- **Android Studio** (Ladybug or newer) with JDK 17+
- **Android SDK 36** (Min SDK 24)

### Build & Run
```bash
# Clone the repository
git clone https://github.com/dryEther/ZuneAmp.git
cd ZuneAmp

# Build a debug APK
./gradlew :app:assembleDebug

# Run local unit & Robolectric UI tests
./gradlew :app:testDebugUnitTest
```

> **Note on Environment Configuration:** Copy `.env.example` to `.env` if you configure optional local environment variables. Never commit `.env` or release keystores—both are excluded in `.gitignore`.

---

<div align="center">
<sub>Crafted with a love for Zune typography, Plex libraries, and lossless sound.</sub>
</div>
