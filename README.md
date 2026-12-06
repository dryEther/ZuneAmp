<div align="center">

![ZuneAmp Hero Banner](docs/assets/readme_hero.svg)

<br/>

[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024--36)-FF0084?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Language](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-FF3D47?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Audio Engine](https://img.shields.io/badge/Media3-ExoPlayer%20%2B%20USB%20DAC-FF6B00?style=for-the-badge&logo=musicbrainz&logoColor=white)](https://developer.android.com/media/media3)
[![Plex](https://img.shields.io/badge/Plex-Native%20Integration-E5A00D?style=for-the-badge&logo=plex&logoColor=black)](https://www.plex.tv)

<br/>

**A Zune HD–inspired audiophile music player for Plex and Plexamp.**  
*Iconic panoramic typography, dynamic artist backdrops, bit-perfect USB DAC audio, 3D binaural atmospheres, and on-demand visual skins.*

[**Explore the Interactive Zune Showcase Webpage →**](docs/index.html) &nbsp;•&nbsp; [**Host Free on GitHub Pages**](#-host-the-animated-webpage-free-on-github-pages) &nbsp;•&nbsp; [**Build Locally**](#-building-from-source)

</div>

---

## Philosophy

Remember when music players felt **alive**—when massive Swiss-inspired typography swept off the edge of the screen, full-bleed artist photography breathed behind your queue, and every gesture carried kinetic weight?

**ZuneAmp** revives the timeless visual soul of Zune HD and Zune Desktop and pairs it with a modern, resilient **Plex hi-fi streaming engine** built from the ground up in **Kotlin** and **Jetpack Compose**.

---

## Highlights & Features

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>Panoramic Zune Interface</h3>
      <ul>
        <li><strong>Iconic Pivot Browsing</strong> — Kinetic lowercase display headers, horizontal panoramic pivots across Artists, Albums, Songs, Playlists, and Recently Added.</li>
        <li><strong>Cinematic Launch Intro</strong> — The golden Plex chevron slides in, flips in 3D into the lower Z while shifting to Zune colors, materializes the upper bar, and Netflix-zooms straight into your player.</li>
        <li><strong>Dynamic Artist Backdrops</strong> — Artwork-extracted color palettes and atmospheric full-bleed imagery adapt seamlessly to every track.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Bit-Perfect &amp; USB DAC Signal Chain</h3>
      <ul>
        <li><strong>1:1 Lossless Direct Streaming</strong> — Force bit-perfect direct source playback from your Plex server with <strong>0.0 dB unity gain</strong> digital bypass.</li>
        <li><strong>External USB DAC Hardware Support</strong> — Automatic USB Audio Class DAC detection, hardware routing, Android 14+ bit-perfect mixer requests, and auto-pause on DAC unplug.</li>
        <li><strong>Intelligent Adaptive Streaming</strong> — Automatically adapts between Wi-Fi and cellular (5G/LTE) and recovers back up to lossless quality when bandwidth rebounds.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Resilient Plex &amp; Sonic DJ Playback</h3>
      <ul>
        <li><strong>Native Plex Linking</strong> — Link directly to your Plex account and switch effortlessly between multiple servers and music libraries.</li>
        <li><strong>Quick Delta Sync</strong> — Incremental Room-backed library synchronization keeps even massive collections fast and responsive.</li>
        <li><strong>Sonic DJ Modes &amp; Gapless Queues</strong> — Resilient track pre-fetching, accurate server-side timeline seeking, and uninterrupted queue progression.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>Atmospheres, Skins &amp; Everywhere Control</h3>
      <ul>
        <li><strong>3D Binaural Atmosphere Engine</strong> — Blend procedural ambient soundscapes gently underneath your music (automatically bypassed in Bit-Perfect mode).</li>
        <li><strong>On-Demand Customization Packs</strong> — Ships with <strong>ZuneAmp Classic</strong> built in, with downloadable packs like <strong>DuneAmp: Arrakis Field Deck</strong> and linked 3D Arrakis atmospheres.</li>
        <li><strong>Lock Screen &amp; Wear OS Control</strong> — Full MediaSession integration with Notification Player, lock screen metadata, and watch Heart / Shuffle / Repeat remote actions.</li>
      </ul>
    </td>
  </tr>
</table>

---

## Customization Packs

ZuneAmp includes a compact **Customization Packs** system right inside Settings:

| Pack | Aesthetic | Linked Atmospheres | Distribution |
| :--- | :--- | :--- | :--- |
| **ZuneAmp Classic** | Deep OLED Obsidian (`#0B0E15`) • Zune Magenta (`#FF0084`) • Coral (`#FF3D47`) • Warm Orange (`#FF6B00`) | Nature & Cozy Soundscapes | Built-in default |
| **DuneAmp: Arrakis Field Deck** | Sietch Basalt (`#0B0806`) • Spice Mélange (`#E05A1B`) • Sandstone (`#DFA858`) • Water of Life Poison Blue (`#00D8FF`) | Coriolis Storm, Sietch Cavern, Thumper & Shai-Hulud, Ornithopter Cockpit | On-demand download |

---

## Architecture & Tech Stack

```text
app/src/main/java/com/example/
├── data/
│   ├── local/        # Room database, DAOs & fast delta-sync library cache
│   ├── player/       # Media3 ExoPlayer engine, Bit-Perfect USB DAC routing,
│   │                 # Adaptive Transit LoadControl, 3D Binaural Atmosphere Engine
│   ├── remote/       # Plex API client, PIN auth, lyrics & artwork fetching
│   └── storage/      # Sealed offline track cache & Customization Pack manager
├── model/            # Immutable UI models, DJ modes, skins & audio telemetry
└── ui/
    ├── animation/    # Plex-to-Z 3D flip & Netflix zoom-in launch choreography
    ├── components/   # Zune panoramic pivots, mini-player, telemetry consoles
    ├── screens/      # Home, Now Playing, Artists, Albums, Songs, Playlists, Settings
    └── theme/        # Material 3 theming + dynamic artwork color extraction
```

| Layer | Technology |
| :--- | :--- |
| **UI & Motion** | Jetpack Compose, Material 3, Custom Canvas 3D & Particle Choreography |
| **Audio Playback** | AndroidX Media3 ExoPlayer, OkHttp DataSource, Android AudioManager USB Routing |
| **Persistence** | Room (KSP), WorkManager background cache & sync workers |
| **Networking & Media** | OkHttp, Coil Compose, Coroutines & StateFlow |
| **Testing** | JUnit 4, Robolectric, Compose UI Test |

---

## Building from Source

### Prerequisites
- **Android Studio** (Ladybug or newer) with JDK 17+
- **Android SDK 36** (Min SDK 24)

### Build & Run
```bash
# Clone your repository
git clone https://github.com/<your-username>/<your-repo>.git
cd <your-repo>

# Build a debug APK
./gradlew :app:assembleDebug

# Run local unit & Robolectric UI tests
./gradlew :app:testDebugUnitTest
```

> **Note on Environment Configuration:** Copy `.env.example` to `.env` if you configure optional local environment variables. Never commit `.env` or release keystores—both are excluded in `.gitignore`.

---

## 🌐 Host the Animated Webpage Free on GitHub Pages

This repository already includes a **full Zune-inspired interactive animated showcase website** inside the [`docs/`](docs/index.html) folder — featuring the live Plex-to-Z Netflix launch intro, panoramic Zune pivot navigation, an interactive skin switcher (**ZuneAmp Classic** ↔ **DuneAmp: Arrakis Field Deck**), a live audio spectrum visualizer, and an interactive Bit-Perfect USB DAC signal chain diagram.

You can host it **100% free with zero build tools or servers** directly from GitHub in **3 steps**:

1. **Push this repository to GitHub** and set its visibility to **Public** (Settings → General → Danger Zone → Change repository visibility).
2. Open your repository on GitHub and go to **Settings → Pages**.
3. Under **Build and deployment → Source**, choose **Deploy from a branch**, select branch **`main`** and folder **`/docs`**, and click **Save**.

Within ~60 seconds, GitHub will publish your live animated website at:
```text
https://<your-username>.github.io/<your-repo>/
```

*(Tip: Once live, you can paste that URL into your repository's **About** sidebar on GitHub and update the Showcase link at the top of this README!)*

---

<div align="center">
<sub>Crafted with a love for Zune typography, Plex libraries, and lossless sound.</sub>
</div>
