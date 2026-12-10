<div align="center">

![ZuneAmp Hero Banner](docs/assets/readme_hero.svg)

<br/>

[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024--36)-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-FF3D47?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Audio Engine](https://img.shields.io/badge/Media3-ExoPlayer%20%2B%20USB%20DAC-FF6B00?style=for-the-badge&logo=musicbrainz&logoColor=white)](https://developer.android.com/media/media3)
[![Plex](https://img.shields.io/badge/Plex-Native%20Integration-E5A00D?style=for-the-badge&logo=plex&logoColor=black)](https://www.plex.tv)

<br/>

**A Zune HD–inspired audiophile music player for Plex and Plexamp.**  
*Iconic panoramic typography, touch-reactive spring-physics backdrops, The Zune Effect, 8-band Graphical PEQ, bit-perfect USB DAC audio, glitch-free adaptive streaming, and a built-in custom pack market.*

[![Download APK](https://img.shields.io/badge/Download%20APK-ZuneAmp%20v62.0-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://github.com/dryEther/ZuneAmp/releases/download/v62.0/ZuneAmp-v62.0.apk)

[**Direct APK Download (v62.0)**](https://github.com/dryEther/ZuneAmp/releases/download/v62.0/ZuneAmp-v62.0.apk) &nbsp;•&nbsp; [**All Releases**](https://github.com/dryEther/ZuneAmp/releases) &nbsp;•&nbsp; [**Build from Source**](#-building-from-source) &nbsp;•&nbsp; [**Interactive Showcase**](docs/index.html)

</div>

---

## Philosophy

Remember when music players felt **alive**—when massive Swiss-inspired typography swept off the edge of the screen, full-bleed artist photography breathed behind your queue, and every gesture carried kinetic weight?

**ZuneAmp** revives the timeless visual soul of Zune HD and Zune Desktop and pairs it with a modern, resilient **Plex hi-fi streaming engine** built from the ground up in **Kotlin** and **Jetpack Compose**.

---

## ✨ Signature Feature: The Zune Effect

> ### *"You don't know what it does until you turn it off."*
> **Zune Effect &amp; Zune Effect +** — *Mathematically crafted psychoacoustic elevation.*

Some audio engines hand you a wall of sliders and ask you to chase magic. **The Zune Effect** takes the opposite philosophy: a proprietary, mathematically designed psychoacoustic enhancement to the audio signature that quietly transforms how your music breathes, opens, and lands—delivering an unmistakable **"Wow"** sensation without ever sounding artificial.

- **Two Refined Modes (`Zune Effect` &amp; `Zune Effect +`)** — One tap cycles cleanly from **Off** → **Zune Effect** → **Zune Effect +** (indicated by a crisp `+` emblem) directly from the center of the Now Playing controls.
- **Zero Guesswork, Pure Presence** — No tuning menus, no clutter, no exposed mechanics—just press it, listen for thirty seconds, and try turning it off.
- **Precision 3-Way Audio Cluster** — Anchored directly beneath Play/Pause, **PEQ**, **Zune Effect**, and **Bit-Perfect** operate as a single mutually exclusive instrument group: turn on any one and the other two step aside automatically so your signal path stays uncompromised.

---

## Highlights & Features

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>Panoramic &amp; Tactile Now Playing</h3>
      <ul>
        <li><strong>Touch-Reactive Spring-Physics Backdrops</strong> — Artwork-extracted floating color orbs glide with 60 fps damped spring physics, luminous touch halos, expanding ripples, and depth parallax.</li>
        <li><strong>Edge-Swipe Panel Gestures</strong> — Swipe down from the top to minimize Now Playing; swipe up from bottom-left for <strong>Sound &amp; Atmosphere</strong>, bottom-center for <strong>Play Queue</strong>, or bottom-right for <strong>Guest DJ</strong>—and swipe down on any panel to dismiss.</li>
        <li><strong>Dedicated Lyrics &amp; Artist Bio Sub-Tabs</strong> — Switch smoothly between live time-synced lyrics and full artist biographies, while original audio quality telemetry lives cleanly on the Backdrop stage.</li>
        <li><strong>Cinematic Launch Intro &amp; Pivot Browsing</strong> — Kinetic lowercase display headers, horizontal panoramic pivots, and the signature Plex-to-Z 3D launch choreography.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Exclusive Audio Engine &amp; Bit-Perfect Signal Chain</h3>
      <ul>
        <li><strong>Centered 3-Mode Audio Group</strong> — <strong>PEQ</strong>, <strong>Zune Effect</strong> (centered directly beneath Play/Pause), and <strong>Bit-Perfect</strong> form a unified one-at-a-time processing cluster across both Portrait and Dock Mode.</li>
        <li><strong>8-Band Graphical Parametric EQ</strong> — Interactive real-time frequency response sculpting with curated presets and automatic anti-clip headroom.</li>
        <li><strong>1:1 Bit-Perfect &amp; USB DAC Routing</strong> — Direct source streaming with <strong>0.0 dB unity gain</strong> bypass, automatic USB Audio Class DAC detection, Android 14+ bit-perfect mixer requests, and auto-pause on DAC unplug.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Glitch-Free Intelligent Adaptive Streaming</h3>
      <ul>
        <li><strong>Instant Optimal Start</strong> — Starts directly at <strong>Original lossless quality on Wi-Fi</strong> and a crisp <strong>192 kbps Opus</strong> default on cellular—no slow low-bitrate ramp-up.</li>
        <li><strong>Zero Mid-Song Glitches</strong> — Continuously measures real-time buffer-fill velocity and applies quality adjustments cleanly <strong>between tracks</strong> (stepping down mid-track only if playback would otherwise stall).</li>
        <li><strong>Smart Wi-Fi Cache Upgrades</strong> — Returning to Wi-Fi automatically streams Original studio quality and upgrades previously cached lower-bitrate cellular tracks in the background.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Plex Native, Atmospheres &amp; Custom Pack Market</h3>
      <ul>
        <li><strong>Multi-Server Plex &amp; Quick Delta Sync</strong> — PIN authentication, effortless switching across servers/libraries, and incremental Room-backed delta sync for massive collections.</li>
        <li><strong>3D Binaural Atmosphere Engine</strong> — Blend procedural ambient soundscapes gently underneath your music (automatically bypassed in Bit-Perfect mode).</li>
        <li><strong>Built-In Custom Pack Market &amp; Wear OS</strong> — Ships with <strong>ZuneAmp Classic</strong> plus an in-app Customization Packs market, alongside full lock screen, notification player, and Wear OS remote actions.</li>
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
│   │                 # Bit-Perfect USB DAC routing, Glitch-Free Adaptive Quality Engine,
│   │                 # 3D Binaural Atmosphere Engine
│   ├── remote/       # Plex API client, PIN auth, synced lyrics, artist bio & artwork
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

- [**Download `ZuneAmp-v62.0.apk`**](https://github.com/dryEther/ZuneAmp/releases/download/v62.0/ZuneAmp-v62.0.apk) *(Android 7.0+)*

1. Tap the link above on your Android phone, tablet, or DAP to download **`ZuneAmp-v62.0.apk`**.
2. Open the downloaded APK to install it (allow installation from your browser/file manager if prompted).
3. Launch **ZuneAmp**, sign in with your Plex account, and enjoy your music library.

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
<sub>Crafted with a love for Zune typography, Plex libraries, and sound you feel before you understand.</sub>
</div>
