<div align="center">

![ZuneAmp Hero Banner](docs/assets/readme_hero.svg)

<br/>

[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024--36)-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-FF3D47?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Audio Engine](https://img.shields.io/badge/Media3-ExoPlayer%20%2B%20USB%20DAC-FF6B00?style=for-the-badge&logo=musicbrainz&logoColor=white)](https://developer.android.com/media/media3)
[![Plex](https://img.shields.io/badge/Plex-Native%20Integration-E5A00D?style=for-the-badge&logo=plex&logoColor=black)](https://www.plex.tv)

<br/>

**A Zune HD–inspired audiophile music player for Plex and Plexamp.**  
*Iconic panoramic typography, touch-reactive backdrops, bit-perfect USB DAC audio, 8-band Graphical PEQ, The Zune Effect, glitch-free adaptive streaming, and a built-in custom pack market.*

[![Download APK](https://img.shields.io/badge/Download%20APK-ZuneAmp%20v74.0-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://github.com/dryEther/ZuneAmp/releases/download/v74.0/ZuneAmp-v74.0.apk)

[**Direct APK Download (v74.0)**](https://github.com/dryEther/ZuneAmp/releases/download/v74.0/ZuneAmp-v74.0.apk) &nbsp;•&nbsp; [**All Releases**](https://github.com/dryEther/ZuneAmp/releases) &nbsp;•&nbsp; [**Build from Source**](#-building-from-source) &nbsp;•&nbsp; [**Interactive Showcase**](docs/index.html)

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
        <li><strong>Edge-Swipe Panel Gestures</strong> — Swipe down from the top to minimize Now Playing; swipe up from bottom-left for <strong>Sound &amp; Atmosphere</strong>, bottom-center for <strong>Play Queue</strong>, or bottom-right for <strong>Guest DJ</strong>—and swipe down on any panel to dismiss.</li>
        <li><strong>Lyrics &amp; Artist Bio Sub-Tabs</strong> — Switch cleanly between live time-synced lyrics and artist biographies, with original audio quality displayed neatly on the Backdrop stage.</li>
        <li><strong>Cinematic Launch Intro &amp; Pivot Browsing</strong> — Kinetic lowercase display headers, horizontal panoramic pivots, and the Plex-to-Z 3D launch animation.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Audio Processing &amp; Bit-Perfect Signal Chain</h3>
      <ul>
        <li><strong>Exclusive 3-Mode Audio Group</strong> — Switch directly beneath Play/Pause between <strong>8-Band Graphical PEQ</strong>, <strong>The Zune Effect</strong>, and <strong>Bit-Perfect</strong>—only one runs at a time.</li>
        <li><strong>8-Band Graphical PEQ</strong> — Smooth real-time equalizer with anti-clip headroom protection and instant flat reset.</li>
        <li><strong>Bit-Perfect USB DAC Routing</strong> — 1:1 <strong>0.0 dB</strong> unity bypass with Android 14+ USB DAC hardware routing, real-time audio bandwidth readout, and automatic unplug pause.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Glitch-Free Adaptive Streaming</h3>
      <ul>
        <li><strong>Smart Quality Start</strong> — Starts directly at <strong>Original lossless quality on Wi-Fi</strong> and <strong>192 kbps Opus</strong> on mobile data without slow low-bitrate ramp-up.</li>
        <li><strong>Zero Mid-Song Glitches</strong> — Tracks real-time buffer velocity and applies bitrate changes cleanly <strong>between tracks</strong> (stepping down mid-track only if playback would otherwise stall).</li>
        <li><strong>Automatic Wi-Fi Cache Upgrades</strong> — Returning to Wi-Fi streams Original quality and replaces previously cached lower-bitrate cellular tracks automatically.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Plex Native, Updates &amp; Custom Pack Market</h3>
      <ul>
        <li><strong>Multi-Server Plex &amp; Smart Music Detection</strong> — PIN authentication that prioritizes music-bearing servers, strictly detects Music libraries (skipping Movies/TV Shows), clearly reports empty libraries, and syncs incrementally via Room delta sync.</li>
        <li><strong>In-App Release Update Alerts</strong> — Automatically checks GitHub Releases daily (or on demand in Settings) with a subtle Home banner, full release changelog sheet, and trusted browser download link.</li>
        <li><strong>3D Binaural Atmosphere Engine</strong> — Blend procedural ambient soundscapes gently underneath your music (automatically bypassed in Bit-Perfect mode).</li>
        <li><strong>Built-In Custom Pack Market &amp; Wear OS</strong> — Ships with <strong>ZuneAmp Classic</strong> plus an in-app Customization Packs market, alongside lock screen, notification player, and Wear OS remote actions.</li>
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
│   ├── local/        # Room database, DAOs & fast delta-sync library cache
│   ├── player/       # Media3 ExoPlayer engine, Zune Effect, 8-band PEQ,
│   │                 # Bit-Perfect USB DAC routing, Adaptive Quality Engine,
│   │                 # 3D Binaural Atmosphere Engine
│   ├── remote/       # Plex API client, PIN auth, GitHub release update client, lyrics & artwork
│   ├── repository/   # App update repository, music library & offline metadata repositories
│   └── storage/      # Tier-aware offline/cache manager & Customization Pack market
├── model/            # Immutable UI models, 3-way exclusive audio settings, DJ modes & skins
└── ui/
    ├── animation/    # Plex-to-Z 3D flip intro & spring-physics backdrop orb engine
    ├── components/   # Panoramic pivots, audio mode group, graphical PEQ, telemetry consoles
    ├── screens/      # Home, Now Playing (Portrait/Dock/Car), Artists, Albums, Songs, Settings
    └── theme/        # Material 3 theming + dynamic artwork color extraction
```

| Layer | Technology |
| :--- | :--- |
| **UI & Motion** | Jetpack Compose, Material 3, Custom 60 fps Spring Physics & Canvas Choreography |
| **Audio Playback** | AndroidX Media3 ExoPlayer, Custom AudioProcessors, OkHttp DataSource, Android USB Audio Routing |
| **Persistence** | Room (KSP), Tier-Aware Audio Cache, WorkManager background sync workers |
| **Networking & Media** | OkHttp, Coil Compose, Coroutines & StateFlow |
| **Testing** | JUnit 4, Robolectric, Compose UI Test |

---

## Direct APK Installation

Don't want to compile the project yourself? Download the pre-built Android APK directly:

- [**Download `ZuneAmp-v74.0.apk`**](https://github.com/dryEther/ZuneAmp/releases/download/v74.0/ZuneAmp-v74.0.apk) *(Android 7.0+)*

1. Tap the link above on your Android phone, tablet, or DAP to download **`ZuneAmp-v74.0.apk`**.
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
