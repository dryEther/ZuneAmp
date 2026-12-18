<div align="center">

![ZuneAmp Hero Banner](docs/assets/readme_hero.svg)

<br/>

[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024--36)-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-FF3D47?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Audio Engine](https://img.shields.io/badge/Media3-ExoPlayer%20%2B%20USB%20DAC-FF6B00?style=for-the-badge&logo=musicbrainz&logoColor=white)](https://developer.android.com/media/media3)
[![Plex](https://img.shields.io/badge/Plex-Native%20Integration-E5A00D?style=for-the-badge&logo=plex&logoColor=black)](https://www.plex.tv)

<br/>

**A Zune HD–inspired audiophile music player for Plex and Plexamp.**  
*Iconic panoramic typography, touch-reactive backdrops, The Zune Effect, 8-band Graphical PEQ, Auto EQ per Device, ReplayGain, Smart Playlists &amp; Sonic Adventure, offline Room metadata &amp; bidirectional Plex playlist sync, Keystore-encrypted privacy, Android Auto, bit-perfect USB DAC audio, glitch-free adaptive streaming, and a built-in custom pack market.*

[![Download APK](https://img.shields.io/badge/Download%20APK-ZuneAmp%20v84.0-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://github.com/dryEther/ZuneAmp/releases/download/v84.0/ZuneAmp-v84.0.apk)

[**Direct APK Download (v84.0)**](https://github.com/dryEther/ZuneAmp/releases/download/v84.0/ZuneAmp-v84.0.apk) &nbsp;•&nbsp; [**All Releases**](https://github.com/dryEther/ZuneAmp/releases) &nbsp;•&nbsp; [**Build from Source**](#-building-from-source) &nbsp;•&nbsp; [**Interactive Showcase**](docs/index.html)

</div>

---

## Philosophy

Remember when music players felt **alive**—when massive Swiss-inspired typography swept off the edge of the screen, full-bleed artist photography breathed behind your queue, and every gesture carried kinetic weight?

**ZuneAmp** revives the timeless visual soul of Zune HD and Zune Desktop and pairs it with a modern, resilient **Plex hi-fi streaming engine** built from the ground up in **Kotlin** and **Jetpack Compose**.

---

## The Zune Effect

> *"You don't know what it does until you turn it off."*

A mathematically designed psychoacoustic enhancement to the audio signature that adapts in real time to each track's sonic balance and your connected output device (headphones/DAC, car or external speakers, or built-in phone speakers)—keeping bass-heavy masters clean and tight while giving leaner recordings subtle warmth and space. Available in two modes (**Zune Effect** and **Zune Effect +**).

Centered directly beneath Play/Pause, **PEQ**, **Zune Effect**, and **Bit-Perfect** form one mutually exclusive audio group across Portrait and Dock Mode: enabling any one automatically turns off the other two.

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
      <h3>Audio Processing, AutoEQ &amp; Bit-Perfect</h3>
      <ul>
        <li><strong>Exclusive 3-Mode Audio Group</strong> — Switch directly beneath Play/Pause between <strong>8-Band Graphical PEQ</strong>, <strong>The Zune Effect</strong>, and <strong>Bit-Perfect</strong>—only one runs at a time.</li>
        <li><strong>Auto EQ per Device &amp; ReplayGain</strong> — Automatically saves and restores 8-Band PEQ, Zune Effect, ReplayGain (Off / Track / Album), and Bit-Perfect profiles per headphone, USB DAC, Bluetooth, car, or speaker output.</li>
        <li><strong>8-Band Graphical PEQ</strong> — Smooth real-time equalizer with anti-clip headroom protection and instant flat reset.</li>
        <li><strong>Bit-Perfect USB DAC Routing</strong> — 1:1 <strong>0.0 dB</strong> unity bypass with Android 14+ USB DAC hardware routing, real-time audio bandwidth readout, and automatic unplug pause.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Smart Discovery, Guest DJs &amp; Adaptive Streaming</h3>
      <ul>
        <li><strong>Smart Playlists, Sonic Adventure &amp; Hybrid Sonic Sage</strong> — Auto-updating mixes with generative artwork, multi-step acoustic bridges between 2–4 anchor tracks, and natural-language prompt mixes (works with optional AI or 100% offline).</li>
        <li><strong>8 Whole-Library Guest DJs</strong> — Stretch, Gemini, Freeze, Twofer, Doppelganger, Groupie, Contempo, and Crate Digger curate across your entire indexed library with language-flow awareness and +30 track auto-refill.</li>
        <li><strong>Glitch-Free Adaptive Streaming</strong> — Starts directly at <strong>Original lossless quality on Wi-Fi</strong> and <strong>192 kbps Opus</strong> on cellular, applying quality shifts cleanly between tracks and upgrading cached cellular tracks back on Wi-Fi.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Offline Room Cache &amp; Plex Playlist Sync</h3>
      <ul>
        <li><strong>Room-Backed Offline Library &amp; Playlists</strong> — Track metadata, playlists, and playlist track order persist in Room v12 as the single source of truth so you can browse and manage music seamlessly offline.</li>
        <li><strong>Bidirectional Plex Playlist Sync</strong> — Create, rename, add, remove, and reorder tracks online or offline; pending edits queue automatically and sync back to Plex as soon as connectivity returns.</li>
        <li><strong>Bounded Retries &amp; Inline Recovery</strong> — Transient sync failures retry up to 5 times with automatic Plex route-failover URL healing, while permanent HTTP 4xx rejections fail fast with inline <strong>Retry</strong> and <strong>Discard</strong> recovery actions.</li>
        <li><strong>Token-Free Offline Snapshots</strong> — Export and restore library metadata and playlists cleanly without ever writing Plex credentials into backup files.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Android Auto, Plex Native &amp; Custom Pack Market</h3>
      <ul>
        <li><strong>Hardened Android Auto Media Browser</strong> — Browse Recently Added, Quick Mixes, Playlists, Artists, and your Play Queue from your car dashboard via a trusted caller allowlist and token-free local artwork proxy.</li>
        <li><strong>Multi-Server Plex &amp; Half-Star Ratings Sync</strong> — PIN auth prioritizing music servers, strict Music library detection, fast Room delta sync, cascading server cleanup, and half-star Plex ratings with an offline sync queue.</li>
        <li><strong>Real-Time Generative Atmospheres</strong> — Non-repeating procedural stereo PCM weather &amp; ambient synthesis synced with visual lightning, rain intensity, and wave crests (bypassed in Bit-Perfect).</li>
        <li><strong>In-App Release Alerts, Custom Pack Market &amp; Wear OS</strong> — Daily GitHub release alerts with changelogs, built-in Customization Packs market, lock screen, and Wear OS controls.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Security, Privacy &amp; Production Resilience</h3>
      <ul>
        <li><strong>Hardware-Backed Keystore Vault</strong> — Plex auth tokens and optional AI API keys are encrypted at rest with Android Keystore AES-256-GCM (<code>KeystoreSecretVault</code>) and never leaked in logs, URIs, or media metadata.</li>
        <li><strong>Strict Allowlist Backup Rules</strong> — Android Auto Backup and device-transfer rules explicitly allowlist only non-sensitive UI preferences, keeping credentials, Room databases, and caches strictly local to the device.</li>
        <li><strong>Scoped Network Security</strong> — Public services (Plex.tv, YouTube, GitHub, lyrics, and AI endpoints) enforce HTTPS while permitting local-network HTTP only for self-hosted Plex servers.</li>
        <li><strong>Bounded Memory &amp; Clean Migrations</strong> — Runs cleanly without <code>largeHeap</code> via a bounded in-memory library index, modular ViewModel controllers, exported Room v12 schemas, and zero destructive migration fallbacks.</li>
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
│   ├── local/        # Room v12 database (exported schemas, tracks, playlists & mutation queue),
│   │                 # KeystoreSecretVault (AES-256-GCM), per-device AutoEQ profiles & rating queue
│   ├── player/       # Media3 ExoPlayer, Android Auto browser (caller allowlist + MediaArtworkProxyProvider),
│   │                 # Zune Effect, 8-band PEQ, ReplayGain, Bit-Perfect USB DAC routing, Smart Playlists,
│   │                 # Sonic Adventure, 8 Guest DJs, Adaptive Quality Engine & Generative Atmospheres
│   ├── remote/       # Plex API client (with route failover), Open Music Intelligence, YouTube, GitHub updates
│   ├── repository/   # PlaylistSyncRepository (bidirectional Plex sync), library, metadata & update repos
│   └── storage/      # Tier-aware offline/cache manager, token-free snapshots & Customization Pack market
├── model/            # Immutable UI models, playlist sync status, per-device audio profiles & Plex ratings
├── viewmodel/        # ZuneViewModel, bounded library index & modular controllers (PlaylistSync, PlexRating,
│                     # DeviceAudioProfile, AppUpdate, PlexLibraryTrackPicker)
└── ui/
    ├── animation/    # Plex-to-Z 3D flip intro & spring-physics backdrop orb engine
    ├── components/   # Audio mode group, PEQ, AutoEQ card, YouTube stage, reorderable queue, wavy bar
    ├── screens/      # Home, Now Playing (Portrait/Dock/Car), Playlists (sync recovery), Library, Settings
    └── theme/        # Material 3 theming + dynamic artwork color extraction
```

| Layer | Technology |
| :--- | :--- |
| **UI & Motion** | Jetpack Compose, Material 3, Custom 60 fps Spring Physics & Canvas Choreography |
| **Audio Playback** | AndroidX Media3 ExoPlayer, Custom AudioProcessors, OkHttp DataSource, Android USB Audio Routing |
| **Persistence & Sync** | Room v12 (KSP + Exported Schemas), Bidirectional Playlist Mutation Queue, Tier-Aware Audio Cache, WorkManager |
| **Security & Privacy** | Android Keystore AES-256-GCM Vault, Strict Backup Allowlists, Scoped TLS & Token-Free MediaBrowser Artwork Proxy |
| **Networking & Media** | OkHttp, Coil Compose, Coroutines & StateFlow |
| **Testing** | JUnit 4, Robolectric, Compose UI Test (9 suites covering DSP, Room sync, security & UI) |

---

## Direct APK Installation

Don't want to compile the project yourself? Download the pre-built Android APK directly:

- [**Download `ZuneAmp-v84.0.apk`**](https://github.com/dryEther/ZuneAmp/releases/download/v84.0/ZuneAmp-v84.0.apk) *(Android 7.0+)*

1. Tap the link above on your Android phone, tablet, or DAP to download **`ZuneAmp-v84.0.apk`**.
2. Open the downloaded APK to install it (allow installation from your browser/file manager if prompted).
3. Launch **ZuneAmp**, sign in with your Plex account, and enjoy your music library.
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
