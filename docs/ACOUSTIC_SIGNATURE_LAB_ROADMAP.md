# ZuneAmp Acoustic Signature Lab — Future Roadmap

> **Status:** Planned / Deferred for a future release  
> **Companion Engine:** Stacks directly with ZuneAmp's existing **8-Band Graphical PEQ** and **The Zune Effect** (Open-Air Psychoacoustic DSP).

---

## Vision

Most listeners own multiple headphones, IEMs, and portable USB DACs—each with its own acoustic quirks—and every listener's ear canal anatomy and personal taste differs from a one-size-fits-all reference curve.

The **Acoustic Signature Lab** is designed to solve both halves of the personal audio equation:

1. **Understand Your Gear:** Visualize how specific headphones, earphones/IEMs, and USB DACs measure against scientifically backed **Harman OE 2018** (over-ear) and **Harman IE 2019** (in-ear) target curves.
2. **Understand Your Ears:** Run a fast, live-music blind A/B calibration wizard to discover your **Personal Sweet Spot Target Curve** (your individual bass, midrange, treble, and spatial preference delta off Harman).
3. **Bridge Gear to Ears Mathematically:** Automatically compute an optimal **8-band inverse PEQ compensation curve** (`Gear Signature → Personal Target`) and stack it safely with **The Zune Effect** using ZuneAmp's automatic anti-clipping headroom.

---

## Core Pillars

### 1. Curated Gear Sound Signature Library (Offline-First)

A searchable, zero-latency catalog organized into three hardware categories:

- **Over-Ear Headphones (mapped to Harman OE 2018)**
  - Reference open-back, planar, studio monitor, and flagship wireless ANC models (e.g., Sennheiser HD 600 / HD 650 / HD 800S, HiFiMAN Sundara, Beyerdynamic DT 1990 Pro, Audio-Technica ATH-M50x, Sony WH-1000XM5, Apple AirPods Max, Focal Bathys).
- **In-Ear Monitors & Earphones (mapped to Harman IE 2019)**
  - Reference IEMs, planar IEMs, and flagship TWS earbuds (e.g., Moondrop Blessing 3, Truthear Hexa, Sennheiser IE 600, 7Hz Timeless, Shure SE215, Apple AirPods Pro 2, Sony WF-1000XM5).
- **USB DACs & Portable Amplifiers**
  - Architectural and synergy reference cards (e.g., Apple USB-C Dongle, FiiO KA13 / BTR15, Qudelix-5K, Chord Mojo 2, iFi hip-dac 3, AudioQuest DragonFly Cobalt) documenting topology (Delta-Sigma Reference vs. R2R / Discrete), output impedance guidance, and headphone synergy notes.

Each headphone/IEM profile stores:
- 10 canonical frequency response anchors relative to its Harman standard (`32 Hz` to `16 kHz`)
- Plain-English acoustic classification tag (*Warm Neutral*, *Harman-Aligned*, *V-Shaped*, *Analytical Bright*, *Mid-Forward*)
- Concise bass / midrange / treble / soundstage character notes

### 2. Visual Harman Target Comparator Canvas

- **Dual-Curve Interactive Plot** (20 Hz – 20 kHz logarithmic, -12 to +12 dB):
  - **Dashed Reference Curve:** Harman OE 2018, Harman IE 2019, or the listener's calibrated **Personal Sweet Spot Target**.
  - **Solid Gear Signature Curve:** Native measured deviation with shaded positive/negative fills highlighting warmth surplus, vocal dips, or treble peaks.
- **One-Tap Target Calibration:**
  - `Match Harman` or `Match My Sweet Spot` runs an on-device mathematical solver that converts the deviation curve into an 8-band `ParametricEqConfig` (Low Shelf + 6 Peaking Bands + High Shelf) with automatic anti-clipping preamp compensation.

### 3. Personal "Sweet Spot" Preference Profiler (Live Music A/B Wizard)

Rather than assuming everyone loves stock Harman 100%, a 4-step live listening test plays the user's **currently playing track** while switching real-time mathematical tilts via ZuneAmp's live DSP pipeline:

1. **Sub-Bass Weight:** Tight Reference (`-2.0 dB`) vs. Balanced Harman (`0.0 dB`) vs. Tactile Sub-Bass (`+3.0 dB`)
2. **Vocal & Instrument Presence:** Relaxed Warm (`-1.5 dB`) vs. Natural (`0.0 dB`) vs. Forward Intimate (`+2.0 dB`)
3. **Treble Air & Sparkle:** Velvet Smooth (`-2.0 dB`) vs. Crisp Neutral (`0.0 dB`) vs. Open-Air Shimmer (`+2.0 dB`)
4. **Spatial Stage Feel:** Pure Stereo vs. **The Zune Effect** live A/B comparison

**Output:**
- Generates a named **Acoustic Persona** (e.g., *Open-Air Detail Seeker*, *Warm Audiophile*, *Tactile Harman*) and persists the user's `PersonalSoundPreference` deltas locally.
- Whenever the user selects a new headphone or IEM in the library, ZuneAmp blends `Gear Inverse Correction + Personal Sweet Spot Delta` into a single, personalized 8-band PEQ curve.

---

## Planned Data & Signal Flow

```
Selected Gear Profile (10-pt FR anchors)
        │
        ├── Compare vs. Harman OE 2018 / IE 2019
        │   (+ Optional Personal Sweet Spot Delta)
        ▼
On-Device 8-Band Inverse PEQ Solver
        │
        ▼
ParametricEqAudioProcessor (64-bit Biquads + Auto Anti-Clip Preamp)
        │
        ▼
ZuneEffectAudioProcessor (Optional 1-Tap Open-Air Spatial DSP + Soft-Knee Limiter)
        │
        ▼
DefaultAudioSink ──► Headphones / IEMs / USB DAC
(Both processors perform bit-exact passthrough when Bit-Perfect Mode is active)
```

---

## Suggested Persistence Schema (When Implemented)

- `activeGearProfileId: String?` — Last selected headphone/IEM/DAC profile ID.
- `personalSoundPreference: PersonalSoundPreference` — Persisted in `PlaybackSettingsStorage`:
  - `calibrated: Boolean`
  - `bassDeltaDb: Float` (`-3f..+4f`)
  - `midPresenceDeltaDb: Float` (`-2f..+3f`)
  - `trebleAirDeltaDb: Float` (`-3f..+3f`)
  - `prefersZuneEffect: Boolean`
- Optional future expansion: Import custom AutoEQ / squig.link `.txt` parametric EQ files directly into the 8-band Graphical PEQ.
