/* ==========================================================================
   ZuneAmp Immersive Web Experience
   - Exact Plex-to-Z 3D Flip + Upper Bar Materialization + Netflix Zoom Intro
   - Interactive Now Playing Replica:
     * 60fps Damped Spring-Physics Touch-Reactive Floating Backdrop Orbs + Ripples
     * Dedicated Lyrics & Artist Bio Sub-Tabs
     * Original Quality Badge on Backdrop Stage
     * Centered Exclusive 3-Mode Audio Group ([PEQ] [Zune Effect] [Bit-Perfect])
     * Edge-Swipe Drawers (Sound & Atmosphere, Play Queue, Guest DJ)
   - Synchronized Zune Effect Showcase & 3-Mode Signal Chain
   ========================================================================== */

(() => {
  'use strict';

  const htmlEl = document.documentElement;
  const appShell = document.getElementById('app-shell');

  /* ------------------------------------------------------------------------
     1. Exact Plex-to-Z 3D Flip & Netflix Zoom-In Launch Intro (HTML5 Canvas)
     ------------------------------------------------------------------------ */
  const introOverlay = document.getElementById('intro-overlay');
  const introCanvas = document.getElementById('intro-canvas');
  const introCtx = introCanvas ? introCanvas.getContext('2d') : null;
  let introAnimFrame = null;

  const PLEX_START = [
    { x: 0.26, y: 0.14 },
    { x: 0.48, y: 0.14 },
    { x: 0.76, y: 0.50 },
    { x: 0.76, y: 0.50 },
    { x: 0.48, y: 0.86 },
    { x: 0.26, y: 0.86 },
    { x: 0.54, y: 0.50 }
  ];

  const LOWER_Z_UNMIRRORED = [
    { x: 0.18, y: 0.305 },
    { x: 0.40, y: 0.305 },
    { x: 0.82, y: 0.695 },
    { x: 0.82, y: 0.840 },
    { x: 0.18, y: 0.840 },
    { x: 0.18, y: 0.695 },
    { x: 0.60, y: 0.695 }
  ];

  const PALETTES = {
    plex: [
      [255, 198, 58],
      [229, 160, 13],
      [201, 122, 0]
    ],
    zune: [
      [255, 0, 132],
      [255, 61, 71],
      [255, 107, 0]
    ]
  };

  function clamp(v, min, max) {
    return Math.min(max, Math.max(min, v));
  }

  function smoothStep(edge0, edge1, x) {
    const t = clamp((x - edge0) / (edge1 - edge0), 0, 1);
    return t * t * (3 - 2 * t);
  }

  function easeOutCubic(t) {
    const inv = 1 - clamp(t, 0, 1);
    return 1 - inv * inv * inv;
  }

  function easeInCubic(t) {
    const x = clamp(t, 0, 1);
    return x * x * x;
  }

  function lerpRgb(c1, c2, t, alpha = 1) {
    const r = Math.round(c1[0] + (c2[0] - c1[0]) * t);
    const g = Math.round(c1[1] + (c2[1] - c1[1]) * t);
    const b = Math.round(c1[2] + (c2[2] - c1[2]) * t);
    return `rgba(${r}, ${g}, ${b}, ${alpha})`;
  }

  function computeIntroFrame(t) {
    const flipT = smoothStep(0.0, 0.88, t);
    const theta = flipT * Math.PI;
    const cosT = Math.cos(theta);
    const sinT = Math.sin(theta);
    const flipEdgeFlash = clamp(1 - Math.abs(cosT) / 0.24, 0, 1);
    const shapeT = smoothStep(0.12, 0.90, t);
    const depth = 2.6;

    const lowerPolygon = PLEX_START.map((startPt, i) => {
      const endPt = LOWER_Z_UNMIRRORED[i];
      const bx = startPt.x + (endPt.x - startPt.x) * shapeT;
      const by = startPt.y + (endPt.y - startPt.y) * shapeT;
      const dx = bx - 0.5;
      const dy = by - 0.5;
      const x3d = dx * cosT;
      const z3d = dx * sinT;
      const persp = depth / (depth - z3d);
      return {
        x: 0.5 + x3d * persp,
        y: 0.5 + dy * persp
      };
    });

    const upperRaw = clamp((t - 0.45) / 0.55, 0, 1);
    const upperReveal = easeOutCubic(upperRaw);
    let upperBar = null;

    if (upperReveal > 0.005) {
      const shoulder = lowerPolygon[0];
      const rightX = shoulder.x;
      const bottomY = shoulder.y + 0.002;
      const thickness = 0.145 * (0.45 + 0.55 * smoothStep(0, 0.45, upperReveal));
      const topY = Math.max(0.16, shoulder.y - thickness);
      const leftX = rightX + (0.18 - rightX) * upperReveal;
      upperBar = { leftX, rightX, topY, bottomY };
    }

    return {
      lowerPolygon,
      upperBar,
      upperReveal,
      flipEdgeFlash,
      colorProgress: smoothStep(0.18, 0.88, t)
    };
  }

  function finishIntro() {
    if (introAnimFrame) {
      cancelAnimationFrame(introAnimFrame);
      introAnimFrame = null;
    }
    if (introOverlay) {
      introOverlay.classList.add('hidden');
    }
    if (appShell) {
      appShell.style.transform = 'scale(1)';
    }
  }

  function playLaunchIntro() {
    if (!introOverlay || !introCanvas || !introCtx) return;

    if (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      finishIntro();
      return;
    }

    if (introAnimFrame) cancelAnimationFrame(introAnimFrame);
    introOverlay.classList.remove('hidden');

    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const resize = () => {
      introCanvas.width = Math.floor(window.innerWidth * dpr);
      introCanvas.height = Math.floor(window.innerHeight * dpr);
      introCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
    };
    resize();

    const startTime = performance.now();
    const SLIDE_END = 360;
    const HOLD_END = 430;
    const TRANSFORM_END = 1090;
    const LOCK_END = 1140;
    const ZOOM_END = 1660;

    function tick(now) {
      const elapsed = now - startTime;
      const w = window.innerWidth;
      const h = window.innerHeight;
      const minDim = Math.min(w, h);
      const baseLogoSize = clamp(minDim * 0.38, 140, 320);
      const cx = w / 2;
      const cy = h / 2;

      const targetPalette = PALETTES.zune;
      const bgHex = '11, 14, 21';

      const slide = easeOutCubic(clamp(elapsed / SLIDE_END, 0, 1));
      const transformT = clamp((elapsed - HOLD_END) / (TRANSFORM_END - HOLD_END), 0, 1);
      const transformEased = smoothStep(0, 1, transformT);
      const glint = clamp((elapsed - (HOLD_END + 460)) / 240, 0, 1);
      const zoomRaw = clamp((elapsed - LOCK_END) / (ZOOM_END - LOCK_END), 0, 1);
      const z = easeInCubic(zoomRaw);

      if (appShell) {
        const shellScale = 0.93 + 0.07 * z;
        appShell.style.transform = `scale(${shellScale.toFixed(4)})`;
      }

      introCtx.clearRect(0, 0, w, h);

      const backdropAlpha = 1 - clamp((z - 0.14) / 0.68, 0, 1);
      introCtx.fillStyle = `rgba(${bgHex}, ${backdropAlpha})`;
      introCtx.fillRect(0, 0, w, h);

      const entryAlpha = clamp(slide / 0.22, 0, 1);
      const logoAlpha = entryAlpha * (1 - clamp((z - 0.56) / 0.44, 0, 1));
      const frame = computeIntroFrame(transformEased);
      const cT = frame.colorProgress;

      const topC = lerpRgb(PALETTES.plex[0], targetPalette[0], cT);
      const midC = lerpRgb(PALETTES.plex[1], targetPalette[1], cT);
      const botC = lerpRgb(PALETTES.plex[2], targetPalette[2], cT);

      const slideOffsetX = -(1 - slide) * (w * 0.55 + baseLogoSize * 0.6);
      const ex = cx + slideOffsetX;
      const ey = cy;

      introCtx.save();
      introCtx.globalAlpha = logoAlpha;

      if (slide < 0.96) {
        const trailAlpha = (1 - slide) * 0.42 * entryAlpha;
        const trailW = baseLogoSize * (1.25 * (1 - slide) + 0.25);
        const trailH = baseLogoSize * 0.56;
        const grad = introCtx.createLinearGradient(ex - trailW, ey, ex, ey);
        grad.addColorStop(0, 'rgba(229, 160, 13, 0)');
        grad.addColorStop(0.55, `rgba(229, 160, 13, ${trailAlpha * 0.45})`);
        grad.addColorStop(1, `rgba(255, 198, 58, ${trailAlpha})`);
        introCtx.globalCompositeOperation = 'lighter';
        introCtx.fillStyle = grad;
        introCtx.fillRect(ex - trailW, ey - trailH / 2, trailW, trailH);
        introCtx.globalCompositeOperation = 'source-over';
      }

      const glowRadius = baseLogoSize * (0.95 + 0.35 * cT + frame.flipEdgeFlash * 0.3 + z * 2.3);
      const glowAlpha = (0.24 + 0.16 * cT + frame.flipEdgeFlash * 0.18) * Math.max(0, 1 - z * 0.7);
      if (glowAlpha > 0.01) {
        const rg = introCtx.createRadialGradient(ex, ey, 0, ex, ey, glowRadius);
        rg.addColorStop(0, lerpRgb(PALETTES.plex[1], targetPalette[1], cT, glowAlpha));
        rg.addColorStop(0.5, lerpRgb(PALETTES.plex[0], targetPalette[0], cT, glowAlpha * 0.42));
        rg.addColorStop(1, 'rgba(0,0,0,0)');
        introCtx.fillStyle = rg;
        introCtx.beginPath();
        introCtx.arc(ex, ey, glowRadius, 0, Math.PI * 2);
        introCtx.fill();
      }

      if (z > 0.03) {
        const ribbonFade = Math.sin(z * Math.PI) * 0.72;
        const colors = [
          targetPalette[0],
          targetPalette[1],
          PALETTES.plex[0],
          targetPalette[2],
          targetPalette[0]
        ];
        const spread = baseLogoSize * (0.34 + z * 2.8);
        const rHeight = h * (0.5 + z * 0.95);
        const rWidth = baseLogoSize * 0.08 * (1 + z * 2.4);

        introCtx.save();
        introCtx.translate(cx, cy);
        introCtx.rotate((24 * Math.PI) / 180);
        introCtx.globalCompositeOperation = 'lighter';
        colors.forEach((rgb, idx) => {
          const norm = (idx / (colors.length - 1)) * 2 - 1;
          const rx = norm * spread;
          const rg = introCtx.createLinearGradient(0, -rHeight / 2, 0, rHeight / 2);
          rg.addColorStop(0, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},0)`);
          rg.addColorStop(0.5, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},${ribbonFade * 0.85})`);
          rg.addColorStop(1, `rgba(${rgb[0]},${rgb[1]},${rgb[2]},0)`);
          introCtx.fillStyle = rg;
          introCtx.fillRect(rx - rWidth / 2, -rHeight / 2, rWidth, rHeight);
        });
        introCtx.restore();
      }

      const lockPunch = 1 + 0.05 * Math.max(0, Math.sin(glint * Math.PI));
      const zoomScale = 1 + z * z * z * 26 + z * 0.9;
      const totalScale = lockPunch * zoomScale;

      introCtx.save();
      introCtx.translate(ex, ey);
      introCtx.scale(totalScale, totalScale);

      const left = -baseLogoSize / 2;
      const top = -baseLogoSize / 2;
      const fillGrad = introCtx.createLinearGradient(
        left + baseLogoSize * 0.18,
        top + baseLogoSize * 0.16,
        left + baseLogoSize * 0.82,
        top + baseLogoSize * 0.84
      );
      fillGrad.addColorStop(0, topC);
      fillGrad.addColorStop(0.5, midC);
      fillGrad.addColorStop(1, botC);

      introCtx.beginPath();
      frame.lowerPolygon.forEach((pt, idx) => {
        const px = left + pt.x * baseLogoSize;
        const py = top + pt.y * baseLogoSize;
        if (idx === 0) introCtx.moveTo(px, py);
        else introCtx.lineTo(px, py);
      });
      introCtx.closePath();
      introCtx.fillStyle = fillGrad;
      introCtx.fill();

      if (frame.upperBar) {
        const u = frame.upperBar;
        const barAlpha = clamp(frame.upperReveal * 1.45, 0, 1);
        introCtx.save();
        introCtx.globalAlpha = logoAlpha * barAlpha;
        introCtx.fillStyle = fillGrad;
        introCtx.fillRect(
          left + u.leftX * baseLogoSize,
          top + u.topY * baseLogoSize,
          (u.rightX - u.leftX) * baseLogoSize,
          (u.bottomY - u.topY) * baseLogoSize
        );
        introCtx.restore();

        if (frame.upperReveal > 0.02 && frame.upperReveal < 0.96) {
          const sparkAlpha = Math.sin(frame.upperReveal * Math.PI) * 0.85;
          const sx = left + u.leftX * baseLogoSize;
          const sy = top + ((u.topY + u.bottomY) / 2) * baseLogoSize;
          const sr = baseLogoSize * 0.16;
          const sg = introCtx.createRadialGradient(sx, sy, 0, sx, sy, sr);
          sg.addColorStop(0, `rgba(255,255,255,${sparkAlpha})`);
          sg.addColorStop(0.45, lerpRgb(PALETTES.plex[0], targetPalette[0], cT, sparkAlpha * 0.7));
          sg.addColorStop(1, 'rgba(0,0,0,0)');
          introCtx.save();
          introCtx.globalCompositeOperation = 'lighter';
          introCtx.fillStyle = sg;
          introCtx.beginPath();
          introCtx.arc(sx, sy, sr, 0, Math.PI * 2);
          introCtx.fill();
          introCtx.restore();
        }
      }

      if (frame.flipEdgeFlash > 0.02) {
        const fh = baseLogoSize * 0.78;
        const fw = baseLogoSize * (0.045 + 0.055 * frame.flipEdgeFlash);
        const fg = introCtx.createLinearGradient(0, -fh / 2, 0, fh / 2);
        fg.addColorStop(0, 'rgba(255,255,255,0)');
        fg.addColorStop(0.5, `rgba(255,255,255,${frame.flipEdgeFlash * 0.82})`);
        fg.addColorStop(1, 'rgba(255,255,255,0)');
        introCtx.save();
        introCtx.globalCompositeOperation = 'lighter';
        introCtx.fillStyle = fg;
        introCtx.fillRect(-fw / 2, -fh / 2, fw, fh);
        introCtx.restore();
      }

      introCtx.restore();
      introCtx.restore();

      if (elapsed < ZOOM_END) {
        introAnimFrame = requestAnimationFrame(tick);
      } else {
        finishIntro();
      }
    }

    introAnimFrame = requestAnimationFrame(tick);
  }

  if (introOverlay) {
    introOverlay.addEventListener('click', finishIntro);
    introOverlay.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' || e.key === ' ' || e.key === 'Escape') finishIntro();
    });
  }

  const replayBtn = document.getElementById('replay-intro-btn');
  if (replayBtn) {
    replayBtn.addEventListener('click', () => {
      window.scrollTo({ top: 0, behavior: 'instant' });
      playLaunchIntro();
    });
  }

  /* ------------------------------------------------------------------------
     2. Authentic 1:1 Interactive NowPlayingScreen Controller
     ------------------------------------------------------------------------ */
  const TRACKS = [
    {
      title: 'Midnight Telemetry',
      artist: 'metro acoustic ensemble',
      album: 'Obsidian Sessions',
      year: 2025,
      monogram: 'M',
      badge: '24-BIT FLAC',
      bandwidth: '2840 KBPS (2.84 MBPS)',
      bitDepth: '24-BIT PCM • 96 KHZ',
      duration: 248,
      orbs: ['rgba(236, 0, 140, 0.62)', 'rgba(255, 85, 0, 0.50)', 'rgba(0, 199, 255, 0.36)'],
      coverGrad: 'linear-gradient(135deg, #ec008c 0%, #ff5500 100%)',
      bio: 'Formed in Seattle’s late-night mastering rooms, Metro Acoustic Ensemble blends warm acoustic percussion, analog tape harmonics, and spatial vocal arrangements crafted for uninterrupted album listening.',
      tags: ['Ambient Electronic', 'Studio Sessions', '24-bit Master'],
      lyrics: [
        { t: 0, text: 'Warm analog static wakes the room' },
        { t: 36, text: 'Lowercase light across the midnight glass' },
        { t: 74, text: 'Signals drift through obsidian skies tonight' },
        { t: 112, text: 'Every pulse in 24-bit light' },
        { t: 154, text: 'Hold the horizon while the needle climbs' },
        { t: 196, text: 'Zero distortion where the silence shines' }
      ]
    },
    {
      title: 'Velvet Panorama',
      artist: 'metro skyline',
      album: 'Analog Transit Vol. II',
      year: 2024,
      monogram: 'V',
      badge: '24-BIT FLAC',
      bandwidth: '4612 KBPS (4.61 MBPS)',
      bitDepth: '24-BIT PCM • 192 KHZ',
      duration: 214,
      orbs: ['rgba(0, 199, 255, 0.55)', 'rgba(236, 0, 140, 0.52)', 'rgba(229, 160, 13, 0.34)'],
      coverGrad: 'linear-gradient(135deg, #00c7ff 0%, #ec008c 100%)',
      bio: 'Metro Skyline pairs nocturnal brass swells with modular synth arpeggios inspired by Pacific Northwest rail lines and classic Swiss-grid hardware audio players.',
      tags: ['Downtempo', 'Hi-Res 192 kHz', 'Analog Synth'],
      lyrics: [
        { t: 0, text: 'Neon rain reflects along the rail' },
        { t: 34, text: 'Panoramic chords sweep edge to edge' },
        { t: 70, text: 'Wide open skyline in velvet gold' },
        { t: 108, text: 'No compression in the night we hold' },
        { t: 148, text: 'Drifting steady over crimson wire' },
        { t: 182, text: 'Echoes rising higher and higher' }
      ]
    },
    {
      title: 'Neon Horizon',
      artist: 'seattle sound foundry',
      album: 'Late Night Sessions',
      year: 2025,
      monogram: 'N',
      badge: '16-BIT FLAC',
      bandwidth: '1411 KBPS (1.41 MBPS)',
      bitDepth: '16-BIT PCM • 44.1 KHZ',
      duration: 276,
      orbs: ['rgba(255, 107, 0, 0.58)', 'rgba(229, 160, 13, 0.48)', 'rgba(236, 0, 140, 0.36)'],
      coverGrad: 'linear-gradient(135deg, #ff6b00 0%, #e5a00d 100%)',
      bio: 'A collective of live session instrumentalists and mastering engineers recording direct-to-stereo room performances designed to showcase depth, decay, and natural air.',
      tags: ['Nu-Jazz', 'Live Room Stereo', 'Lossless FLAC'],
      lyrics: [
        { t: 0, text: 'Raindrops tapping on the studio pane' },
        { t: 44, text: 'Amber VU meters gently breathing slow' },
        { t: 88, text: 'Every harmony suspended in the glow' },
        { t: 134, text: 'From Seattle twilight to the open road' },
        { t: 180, text: 'Lossless rhythm carries us home' },
        { t: 228, text: 'Fade into the velvet afterglow' }
      ]
    }
  ];

  const DJ_MODES = [
    { name: 'SONIC SAGE', sub: 'Deep acoustic affinity & seamless harmonic flow' },
    { name: 'TRACK RADIO', sub: 'Sonically similar tracks spun from your Plex library' },
    { name: 'ARTIST MIX', sub: 'Curated rotation across related studio artists' },
    { name: 'OFF', sub: 'Play your queue exactly as arranged' }
  ];
  const REPEAT_MODES = ['OFF', 'ALL', 'ONE'];

  let trackIdx = 0;
  let djIdx = 0;
  let repeatIdx = 0;
  let shuffleOn = true;
  let activeAtmosphere = 'None';
  let isOfflineCached = false;
  let isPlaying = true;
  let currentSec = 84;
  let npMode = 'backdrop'; // 'backdrop' | 'cover' | 'lyrics'
  let lyricsSubtab = 'lyrics'; // 'lyrics' | 'bio'
  let progressStyle = 'pitch'; // 'simple' | 'wavy' | 'pitch'
  let isScrubbing = false;

  // Strictly mutually exclusive audio processing state:
  // Only ONE of peqEnabled, zuneEffectLevel > 0, or bitPerfectEnabled can be true!
  let peqEnabled = false;
  let zuneEffectLevel = 2; // 0 = Off, 1 = Zune Effect, 2 = Zune Effect +
  let bitPerfectEnabled = false;

  const npPhone = document.getElementById('zune-device');
  const npSubtitleBadge = document.getElementById('np-subtitle-badge');
  const npTuneBtn = document.getElementById('np-tune-btn');
  const npQueueBtn = document.getElementById('np-queue-btn');
  const npDjBtn = document.getElementById('np-dj-btn');
  const npDjDot = document.getElementById('np-dj-dot');
  const npBpHud = document.getElementById('np-bp-hud');
  const npBpBandwidth = document.getElementById('np-bp-bandwidth');
  const npBpDepth = document.getElementById('np-bp-depth');
  const npBackdropQualityText = document.getElementById('np-backdrop-quality-text');
  const npAlbumThumb = document.getElementById('np-album-thumb');
  const npThumbMonogram = document.getElementById('np-thumb-monogram');
  const npAlbumChipTitle = document.getElementById('np-album-chip-title');
  const npCoverArtInner = document.getElementById('np-cover-art-inner');
  const npCoverMonogram = document.getElementById('np-cover-monogram');
  const npCoverCaption = document.getElementById('np-cover-caption');
  const npTeleCurrent = document.getElementById('np-tele-current');
  const npTeleNext = document.getElementById('np-tele-next');
  const npLyricBarFill = document.getElementById('np-lyric-bar-fill');
  const npLyricsList = document.getElementById('np-lyrics-list');
  const npLyricsSignal = document.getElementById('np-lyrics-signal');
  const npBioArtist = document.getElementById('np-bio-artist');
  const npBioBody = document.getElementById('np-bio-body');
  const npBioTags = document.getElementById('np-bio-tags');

  const deckArtist = document.getElementById('deck-artist');
  const deckTitle = document.getElementById('deck-title');
  const npAlbumName = document.getElementById('np-album-name');
  const npAlbumYear = document.getElementById('np-album-year');
  const npFormatPill = document.getElementById('np-format-pill');
  const npFormatLabel = document.getElementById('np-format-label');

  const deckElapsed = document.getElementById('deck-elapsed');
  const deckDuration = document.getElementById('deck-duration');
  const playSvgPause = document.getElementById('play-svg-pause');
  const playSvgPlay = document.getElementById('play-svg-play');
  const npShuffleBtn = document.getElementById('np-shuffle-btn');
  const npShuffleLabel = document.getElementById('np-shuffle-label');
  const npRepeatBtn = document.getElementById('np-repeat-btn');
  const npRepeatLabel = document.getElementById('np-repeat-label');
  const deckHeartBtn = document.getElementById('deck-heart-btn');
  const npOfflineBtn = document.getElementById('np-offline-btn');
  const npTrackCounter = document.getElementById('np-track-counter');

  // Centered 3-icon exclusive audio group controls
  const npAudioGroup = document.getElementById('np-audio-dsp-group');
  const npPeqBtn = document.getElementById('np-peq-btn');
  const npZuneFxBtn = document.getElementById('np-zune-fx-btn');
  const npZunePlusBadge = document.getElementById('np-zune-plus-badge');
  const npBitPerfectBtn = document.getElementById('np-bitperfect-btn');
  const npDrawerModeLabel = document.getElementById('np-drawer-mode-label');

  // Slide-up drawers
  const npQueueDrawer = document.getElementById('np-queue-drawer');
  const npSoundDrawer = document.getElementById('np-sound-drawer');
  const npDjDrawer = document.getElementById('np-dj-drawer');
  const npQueueItems = document.getElementById('np-queue-items');
  const npQueueSub = document.getElementById('np-queue-sub');
  const npDjOptions = document.getElementById('np-dj-options');

  // Zune Effect showcase section elements
  const zeCard = document.getElementById('ze-showcase-card');
  const zeEmblemPlus = document.getElementById('ze-emblem-plus');
  const zeStateCaption = document.getElementById('ze-state-caption');
  const zeStateSub = document.getElementById('ze-state-sub');

  const npOrb1 = document.getElementById('np-orb-1');
  const npOrb2 = document.getElementById('np-orb-2');
  const npOrb3 = document.getElementById('np-orb-3');
  const npTouchHalo = document.getElementById('np-touch-halo');
  const npRippleCanvas = document.getElementById('np-ripple-canvas');
  const npRippleCtx = npRippleCanvas ? npRippleCanvas.getContext('2d') : null;

  function fmtTime(sec) {
    const s = Math.max(0, Math.floor(sec));
    const m = Math.floor(s / 60);
    const rem = s % 60;
    return `${m}:${rem < 10 ? '0' : ''}${rem}`;
  }

  function activeAudioModeLabel() {
    if (bitPerfectEnabled) return 'Bit-Perfect';
    if (zuneEffectLevel === 2) return 'Zune Effect +';
    if (zuneEffectLevel === 1) return 'Zune Effect';
    if (peqEnabled) return '8-Band PEQ';
    return 'Direct (Flat)';
  }

  function setAudioMode({ peq = false, zune = 0, bitPerfect = false }) {
    if (bitPerfect) {
      bitPerfectEnabled = true;
      peqEnabled = false;
      zuneEffectLevel = 0;
    } else if (zune > 0) {
      zuneEffectLevel = clamp(zune, 0, 2);
      peqEnabled = false;
      bitPerfectEnabled = false;
    } else if (peq) {
      peqEnabled = true;
      zuneEffectLevel = 0;
      bitPerfectEnabled = false;
    } else {
      peqEnabled = false;
      zuneEffectLevel = 0;
      bitPerfectEnabled = false;
    }
    syncAllAudioModeUI();
  }

  function syncAllAudioModeUI() {
    // 1. Phone 3-button exclusive group
    const groupState = bitPerfectEnabled
      ? 'bitperfect'
      : zuneEffectLevel === 2
        ? 'zune2'
        : zuneEffectLevel === 1
          ? 'zune1'
          : peqEnabled
            ? 'peq'
            : 'off';

    if (npAudioGroup) npAudioGroup.setAttribute('data-active-mode', groupState);

    if (npPeqBtn) {
      npPeqBtn.classList.toggle('is-peq-active', peqEnabled);
      npPeqBtn.setAttribute('aria-pressed', String(peqEnabled));
    }
    if (npZuneFxBtn) {
      npZuneFxBtn.classList.toggle('is-zune-on', zuneEffectLevel === 1);
      npZuneFxBtn.classList.toggle('is-zune-plus', zuneEffectLevel === 2);
      npZuneFxBtn.setAttribute('aria-pressed', String(zuneEffectLevel > 0));
    }
    if (npZunePlusBadge) {
      npZunePlusBadge.hidden = zuneEffectLevel !== 2;
    }
    if (npBitPerfectBtn) {
      npBitPerfectBtn.classList.toggle('is-bp-active', bitPerfectEnabled);
      npBitPerfectBtn.setAttribute('aria-pressed', String(bitPerfectEnabled));
    }
    if (npDrawerModeLabel) {
      npDrawerModeLabel.textContent = activeAudioModeLabel();
    }

    // 2. Zune Effect Showcase Section
    if (zeCard) zeCard.setAttribute('data-ze-level', String(zuneEffectLevel));
    if (zeEmblemPlus) zeEmblemPlus.hidden = zuneEffectLevel !== 2;
    if (zeStateCaption && zeStateSub) {
      if (zuneEffectLevel === 2) {
        zeStateCaption.textContent = 'ZUNE EFFECT + ENGAGED';
        zeStateSub.textContent = 'PEQ & Bit-Perfect automatically stepped aside';
      } else if (zuneEffectLevel === 1) {
        zeStateCaption.textContent = 'ZUNE EFFECT ENGAGED';
        zeStateSub.textContent = 'Natural psychoacoustic presence active';
      } else if (bitPerfectEnabled) {
        zeStateCaption.textContent = 'ZUNE EFFECT OFF';
        zeStateSub.textContent = 'Bit-Perfect 0.0 dB bypass is currently active';
      } else if (peqEnabled) {
        zeStateCaption.textContent = 'ZUNE EFFECT OFF';
        zeStateSub.textContent = '8-Band Graphical PEQ is currently active';
      } else {
        zeStateCaption.textContent = 'ZUNE EFFECT OFF';
        zeStateSub.textContent = 'Tap Zune Effect or Zune Effect + to feel the difference';
      }
    }
    document.querySelectorAll('[data-ze-set]').forEach((pill) => {
      pill.classList.toggle('active', Number(pill.dataset.zeSet) === zuneEffectLevel);
    });

    // 3. Signal Chain Section
    if (bitPerfectEnabled) syncSignalSection('bitperfect');
    else if (peqEnabled) syncSignalSection('peq');
    else syncSignalSection('zune');

    // 4. Phone header & backdrop HUD
    updateSubtitleAndBadges();
  }

  function updateSubtitleAndBadges() {
    const dj = DJ_MODES[djIdx].name;
    const rep = REPEAT_MODES[repeatIdx];
    const parts = [];
    if (isOfflineCached) parts.push('OFFLINE');
    if (bitPerfectEnabled) {
      parts.push('BIT-PERFECT', 'USB DAC');
    } else if (zuneEffectLevel === 2) {
      parts.push('ZUNE EFFECT +', 'DIRECT PLAY');
    } else if (zuneEffectLevel === 1) {
      parts.push('ZUNE EFFECT', 'DIRECT PLAY');
    } else if (peqEnabled) {
      parts.push('8-BAND PEQ', 'DIRECT PLAY');
    } else {
      parts.push('DIRECT PLAY');
    }
    if (shuffleOn) parts.push('SHUFFLE');
    if (rep === 'ALL') parts.push('REPEAT ALL');
    if (rep === 'ONE') parts.push('REPEAT 1');
    if (dj !== 'OFF') parts.push(dj);
    if (!bitPerfectEnabled && activeAtmosphere !== 'None') {
      parts.push(activeAtmosphere.toUpperCase());
    }

    if (npSubtitleBadge) {
      npSubtitleBadge.textContent = parts.join(' • ');
      npSubtitleBadge.classList.toggle('is-cyan', bitPerfectEnabled || zuneEffectLevel > 0);
    }

    if (npBpHud) {
      npBpHud.hidden = !bitPerfectEnabled;
    }

    if (npDjBtn && npDjDot) {
      const djActive = dj !== 'OFF';
      npDjBtn.classList.toggle('is-dj-active', djActive);
      npDjDot.hidden = !djActive;
    }

    if (npFormatPill && npFormatLabel) {
      npFormatPill.classList.toggle('is-offline', isOfflineCached);
      npFormatLabel.textContent = isOfflineCached
        ? 'OFFLINE • ORIG'
        : bitPerfectEnabled
          ? 'BIT-PERFECT FLAC'
          : 'ORIGINAL • FLAC';
    }

    if (npQueueSub) {
      const djTag = dj !== 'OFF' ? ` • ${dj}` : '';
      npQueueSub.textContent = `${TRACKS.length} tracks${djTag} • 2 buffered ahead`;
    }
  }

  // Exclusive audio button handlers
  npPeqBtn?.addEventListener('click', () => {
    setAudioMode({ peq: !peqEnabled });
  });

  npZuneFxBtn?.addEventListener('click', () => {
    const nextLevel = zuneEffectLevel === 0 ? 1 : zuneEffectLevel === 1 ? 2 : 0;
    setAudioMode({ zune: nextLevel });
  });

  npBitPerfectBtn?.addEventListener('click', () => {
    setAudioMode({ bitPerfect: !bitPerfectEnabled });
  });

  document.querySelectorAll('[data-ze-set]').forEach((pill) => {
    pill.addEventListener('click', () => {
      const lvl = Number(pill.dataset.zeSet);
      setAudioMode({ zune: lvl });
    });
  });

  // Experience Mode Switcher (Backdrop / Album Art / Lyrics & Bio)
  function setNpMode(mode) {
    npMode = mode;
    if (npPhone) npPhone.setAttribute('data-np-mode', mode);
    document.querySelectorAll('[data-np-tab]').forEach((tab) => {
      const active = tab.dataset.npTab === mode;
      tab.classList.toggle('active', active);
      tab.setAttribute('aria-selected', String(active));
    });
    document.getElementById('np-panel-backdrop')?.classList.toggle('active', mode === 'backdrop');
    document.getElementById('np-panel-cover')?.classList.toggle('active', mode === 'cover');
    document.getElementById('np-panel-lyrics')?.classList.toggle('active', mode === 'lyrics');
  }

  document.querySelectorAll('[data-np-tab]').forEach((tab) => {
    tab.addEventListener('click', () => setNpMode(tab.dataset.npTab));
  });

  // Dedicated Lyrics / Artist Bio Sub-Tab Switcher
  function setLyricsSubtab(subtab) {
    lyricsSubtab = subtab;
    document.querySelectorAll('[data-lyrics-subtab]').forEach((btn) => {
      const active = btn.dataset.lyricsSubtab === subtab;
      btn.classList.toggle('active', active);
      btn.setAttribute('aria-selected', String(active));
    });
    document.getElementById('np-subpanel-lyrics')?.classList.toggle('active', subtab === 'lyrics');
    document.getElementById('np-subpanel-bio')?.classList.toggle('active', subtab === 'bio');
  }

  document.querySelectorAll('[data-lyrics-subtab]').forEach((btn) => {
    btn.addEventListener('click', () => setLyricsSubtab(btn.dataset.lyricsSubtab));
  });

  document.getElementById('np-album-chip')?.addEventListener('click', () => setNpMode('cover'));
  document.getElementById('np-lyric-teleprompter')?.addEventListener('click', () => {
    setNpMode('lyrics');
    setLyricsSubtab('lyrics');
  });

  // Unified Drawer Manager (Play Queue, Sound & Atmosphere, Guest DJ)
  const ALL_DRAWERS = [
    { el: npQueueDrawer, btn: npQueueBtn },
    { el: npSoundDrawer, btn: npTuneBtn },
    { el: npDjDrawer, btn: npDjBtn }
  ];

  function openDrawer(targetDrawer) {
    ALL_DRAWERS.forEach(({ el, btn }) => {
      if (!el) return;
      const shouldOpen = el === targetDrawer && !el.classList.contains('open');
      el.classList.toggle('open', shouldOpen);
      el.setAttribute('aria-hidden', String(!shouldOpen));
      if (btn && btn !== npDjBtn) btn.classList.toggle('is-pink', shouldOpen);
    });
  }

  function closeAllDrawers() {
    ALL_DRAWERS.forEach(({ el, btn }) => {
      if (!el) return;
      el.classList.remove('open');
      el.setAttribute('aria-hidden', 'true');
      if (btn && btn !== npDjBtn) btn.classList.remove('is-pink');
    });
  }

  npQueueBtn?.addEventListener('click', () => openDrawer(npQueueDrawer));
  npTuneBtn?.addEventListener('click', () => openDrawer(npSoundDrawer));
  npDjBtn?.addEventListener('click', () => openDrawer(npDjDrawer));
  document.getElementById('np-queue-close-btn')?.addEventListener('click', closeAllDrawers);
  document.getElementById('np-sound-close-btn')?.addEventListener('click', closeAllDrawers);
  document.getElementById('np-dj-close-btn')?.addEventListener('click', closeAllDrawers);

  // Sound & Atmosphere pills inside drawer
  document.querySelectorAll('.np-atmo-pill').forEach((pill) => {
    pill.addEventListener('click', () => {
      activeAtmosphere = pill.dataset.atmo;
      document.querySelectorAll('.np-atmo-pill').forEach((p) => {
        p.classList.toggle('active', p === pill);
      });
      updateSubtitleAndBadges();
    });
  });

  function renderDjDrawer() {
    if (!npDjOptions) return;
    npDjOptions.innerHTML = '';
    DJ_MODES.forEach((mode, idx) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `np-queue-item${idx === djIdx ? ' current' : ''}`;
      btn.innerHTML = `
        <span>
          <span class="np-queue-item-title">${mode.name}</span>
          <span class="np-queue-item-artist">${mode.sub}</span>
        </span>
        <span class="np-queue-item-badge">${idx === djIdx ? 'ACTIVE' : ''}</span>
      `;
      btn.addEventListener('click', () => {
        djIdx = idx;
        renderDjDrawer();
        updateSubtitleAndBadges();
        closeAllDrawers();
      });
      npDjOptions.appendChild(btn);
    });
  }

  function renderQueueList() {
    if (!npQueueItems) return;
    npQueueItems.innerHTML = '';
    TRACKS.forEach((tr, idx) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `np-queue-item${idx === trackIdx ? ' current' : ''}`;
      btn.innerHTML = `
        <span>
          <span class="np-queue-item-title">${tr.title}</span>
          <span class="np-queue-item-artist">${tr.artist} • ${tr.album}</span>
        </span>
        <span class="np-queue-item-badge">${idx === trackIdx ? 'NOW' : tr.badge}</span>
      `;
      btn.addEventListener('click', () => {
        loadTrack(idx, true);
        closeAllDrawers();
      });
      npQueueItems.appendChild(btn);
    });
  }

  // Edge-Swipe Gestures on the Phone Replica (Bottom-Left Sound, Bottom-Mid Queue, Bottom-Right DJ; Swipe-Down Close)
  if (npPhone) {
    let gestureStartX = 0;
    let gestureStartY = 0;
    let gestureActive = false;

    npPhone.addEventListener('pointerdown', (e) => {
      if (e.target.closest('canvas')) return;
      const rect = npPhone.getBoundingClientRect();
      gestureStartX = e.clientX - rect.left;
      gestureStartY = e.clientY - rect.top;
      gestureActive = true;
      spawnBackdropRipple(gestureStartX, gestureStartY);
    });

    npPhone.addEventListener('pointerup', (e) => {
      if (!gestureActive) return;
      gestureActive = false;
      const rect = npPhone.getBoundingClientRect();
      const endY = e.clientY - rect.top;
      const dy = endY - gestureStartY;
      const anyOpen = ALL_DRAWERS.some(({ el }) => el && el.classList.contains('open'));

      // Swipe down on any open drawer closes it
      if (anyOpen && dy > 44) {
        closeAllDrawers();
        return;
      }

      // Swipe up from bottom zone opens the matching panel
      if (!anyOpen && dy < -48 && gestureStartY > rect.height * 0.62) {
        const xRatio = gestureStartX / Math.max(1, rect.width);
        if (xRatio < 0.34) openDrawer(npSoundDrawer);
        else if (xRatio < 0.67) openDrawer(npQueueDrawer);
        else openDrawer(npDjDrawer);
      }
    });
  }

  /* ------------------------------------------------------------------------
     2B. 60fps Damped Spring-Physics Touch-Reactive Floating Backdrop Orbs
     ------------------------------------------------------------------------ */
  const orbPhysics = [
    { el: npOrb1, x: 0, y: 0, vx: 0, vy: 0, pull: 0.28, stiffness: 0.045, damping: 0.84, phase: 0.0, ampX: 24, ampY: 18 },
    { el: npOrb2, x: 0, y: 0, vx: 0, vy: 0, pull: -0.24, stiffness: 0.038, damping: 0.86, phase: 2.1, ampX: 26, ampY: 20 },
    { el: npOrb3, x: 0, y: 0, vx: 0, vy: 0, pull: 0.34, stiffness: 0.052, damping: 0.82, phase: 4.2, ampX: 18, ampY: 22 }
  ];
  let pointerInPhone = false;
  let pointerNormX = 0;
  let pointerNormY = 0;
  const ripples = [];

  function spawnBackdropRipple(x, y) {
    ripples.push({ x, y, r: 10, maxR: 155, alpha: 0.45 });
  }

  if (npPhone) {
    npPhone.addEventListener('pointermove', (e) => {
      const rect = npPhone.getBoundingClientRect();
      const px = e.clientX - rect.left;
      const py = e.clientY - rect.top;
      pointerInPhone = true;
      pointerNormX = clamp((px / rect.width) * 2 - 1, -1, 1);
      pointerNormY = clamp((py / rect.height) * 2 - 1, -1, 1);
      if (npTouchHalo) {
        npTouchHalo.classList.add('active');
        npTouchHalo.style.transform = `translate(${px - 95}px, ${py - 95}px) scale(1)`;
      }
    });

    npPhone.addEventListener('pointerleave', () => {
      pointerInPhone = false;
      if (npTouchHalo) npTouchHalo.classList.remove('active');
    });
  }

  function stepBackdropOrbs(now) {
    const t = now * 0.00055;
    orbPhysics.forEach((o) => {
      if (!o.el) return;
      const idleX = Math.sin(t + o.phase) * o.ampX;
      const idleY = Math.cos(t * 0.85 + o.phase) * o.ampY;
      const targetX = idleX + (pointerInPhone ? pointerNormX * 86 * o.pull : 0);
      const targetY = idleY + (pointerInPhone ? pointerNormY * 96 * o.pull : 0);

      o.vx = (o.vx + (targetX - o.x) * o.stiffness) * o.damping;
      o.vy = (o.vy + (targetY - o.y) * o.stiffness) * o.damping;
      o.x += o.vx;
      o.y += o.vy;

      const scale = 1 + (pointerInPhone ? 0.06 : 0) + 0.04 * Math.sin(t * 1.4 + o.phase);
      o.el.style.transform = `translate3d(${o.x.toFixed(2)}px, ${o.y.toFixed(2)}px, 0) scale(${scale.toFixed(3)})`;
    });

    if (npRippleCanvas && npRippleCtx) {
      npRippleCtx.clearRect(0, 0, npRippleCanvas.width, npRippleCanvas.height);
      for (let i = ripples.length - 1; i >= 0; i--) {
        const rp = ripples[i];
        rp.r += 3.2;
        rp.alpha *= 0.945;
        if (rp.alpha < 0.015 || rp.r > rp.maxR) {
          ripples.splice(i, 1);
          continue;
        }
        npRippleCtx.strokeStyle = `rgba(0, 229, 255, ${rp.alpha.toFixed(3)})`;
        npRippleCtx.lineWidth = 1.6;
        npRippleCtx.beginPath();
        npRippleCtx.arc(rp.x, rp.y, rp.r, 0, Math.PI * 2);
        npRippleCtx.stroke();
      }
    }
    requestAnimationFrame(stepBackdropOrbs);
  }
  requestAnimationFrame(stepBackdropOrbs);

  /* ------------------------------------------------------------------------
     2C. Synced Lyrics, Artist Bio, Progress Canvas & Track Loader
     ------------------------------------------------------------------------ */
  function updateSyncedLyrics() {
    const t = TRACKS[trackIdx];
    const lines = t.lyrics;
    let activeIdx = 0;
    for (let i = 0; i < lines.length; i++) {
      if (currentSec >= lines[i].t) activeIdx = i;
    }

    const cur = lines[activeIdx];
    const nxt = lines[activeIdx + 1];
    const lineStart = cur.t;
    const lineEnd = nxt ? nxt.t : t.duration;
    const lineProg = clamp((currentSec - lineStart) / Math.max(1, lineEnd - lineStart), 0.05, 1);

    if (npTeleCurrent) npTeleCurrent.textContent = cur.text;
    if (npTeleNext) npTeleNext.textContent = nxt ? nxt.text : '• • •';
    if (npLyricBarFill) npLyricBarFill.style.width = `${(lineProg * 100).toFixed(1)}%`;

    if (npLyricsList) {
      npLyricsList.querySelectorAll('.np-lyric-row').forEach((row, idx) => {
        row.classList.toggle('active', idx === activeIdx);
      });
    }
  }

  function buildLyricsViewer() {
    if (!npLyricsList) return;
    const t = TRACKS[trackIdx];
    npLyricsList.innerHTML = '';
    t.lyrics.forEach((line) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'np-lyric-row';
      btn.textContent = line.text;
      btn.addEventListener('click', () => {
        currentSec = line.t;
        if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);
        updateSyncedLyrics();
      });
      npLyricsList.appendChild(btn);
    });
    updateSyncedLyrics();
  }

  function buildTrackPitchSamples(idx, count = 58) {
    const arr = [];
    for (let i = 0; i < count; i++) {
      const n = i / (count - 1);
      const seed = (idx + 1) * 1.7 + i * 0.43;
      const amp = clamp(
        0.22 +
          0.46 * Math.abs(Math.sin(seed * 1.15)) +
          0.26 * Math.abs(Math.cos(seed * 2.1 + idx)),
        0.16,
        0.98
      );
      const pitch = clamp(0.15 + 0.8 * Math.abs(Math.sin(seed * 0.72 + n * 3.1)), 0, 1);
      arr.push({ amp, pitch });
    }
    return arr;
  }

  let pitchSamples = buildTrackPitchSamples(0);

  function loadTrack(idx, resetTime = true) {
    trackIdx = (idx + TRACKS.length) % TRACKS.length;
    const t = TRACKS[trackIdx];
    if (resetTime) currentSec = 0;

    if (deckArtist) deckArtist.textContent = t.artist;
    if (deckTitle) deckTitle.textContent = t.title;
    if (npAlbumName) npAlbumName.textContent = t.album;
    if (npAlbumYear) npAlbumYear.textContent = `  •  ${t.year}`;
    if (npAlbumChipTitle) npAlbumChipTitle.textContent = t.album;
    if (npThumbMonogram) npThumbMonogram.textContent = t.monogram;
    if (npCoverMonogram) npCoverMonogram.textContent = t.monogram;
    if (npCoverCaption) npCoverCaption.textContent = t.album.toUpperCase();
    if (npAlbumThumb) npAlbumThumb.style.background = t.coverGrad;
    if (npCoverArtInner) npCoverArtInner.style.background = t.coverGrad;
    if (npBpBandwidth) npBpBandwidth.textContent = t.bandwidth;
    if (npBpDepth) npBpDepth.textContent = t.bitDepth;
    if (npLyricsSignal) npLyricsSignal.textContent = t.bitDepth;
    if (npBackdropQualityText) npBackdropQualityText.textContent = t.badge;
    if (npTrackCounter) npTrackCounter.textContent = `Track ${trackIdx + 1} of ${TRACKS.length}`;
    if (deckDuration) deckDuration.textContent = fmtTime(t.duration);
    if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);

    if (npBioArtist) npBioArtist.textContent = t.artist;
    if (npBioBody) npBioBody.textContent = t.bio;
    if (npBioTags) {
      npBioTags.innerHTML = t.tags.map((tag) => `<span>${tag}</span>`).join('');
    }

    if (npOrb1) npOrb1.style.background = `radial-gradient(circle, ${t.orbs[0]}, transparent 72%)`;
    if (npOrb2) npOrb2.style.background = `radial-gradient(circle, ${t.orbs[1]}, transparent 72%)`;
    if (npOrb3) npOrb3.style.background = `radial-gradient(circle, ${t.orbs[2]}, transparent 72%)`;

    pitchSamples = buildTrackPitchSamples(trackIdx);
    buildLyricsViewer();
    renderQueueList();
    renderDjDrawer();
    updateSubtitleAndBadges();
  }

  document.getElementById('deck-prev-btn')?.addEventListener('click', () => loadTrack(trackIdx - 1));
  document.getElementById('deck-next-btn')?.addEventListener('click', () => loadTrack(trackIdx + 1));

  const deckPlayBtn = document.getElementById('deck-play-btn');
  function syncPlayButton() {
    if (deckPlayBtn) {
      deckPlayBtn.setAttribute('data-playing', String(isPlaying));
      deckPlayBtn.setAttribute('aria-label', isPlaying ? 'Pause' : 'Play');
    }
    if (playSvgPause) playSvgPause.classList.toggle('is-hidden', !isPlaying);
    if (playSvgPlay) playSvgPlay.classList.toggle('is-hidden', isPlaying);
  }
  syncPlayButton();

  deckPlayBtn?.addEventListener('click', () => {
    isPlaying = !isPlaying;
    syncPlayButton();
  });

  npShuffleBtn?.addEventListener('click', () => {
    shuffleOn = !shuffleOn;
    npShuffleBtn.classList.toggle('active', shuffleOn);
    npShuffleBtn.setAttribute('aria-pressed', String(shuffleOn));
    if (npShuffleLabel) {
      npShuffleLabel.textContent = shuffleOn ? 'SHUFFLE' : 'OFF';
      npShuffleLabel.classList.toggle('active', shuffleOn);
    }
    updateSubtitleAndBadges();
  });

  npRepeatBtn?.addEventListener('click', () => {
    repeatIdx = (repeatIdx + 1) % REPEAT_MODES.length;
    const mode = REPEAT_MODES[repeatIdx];
    const active = mode !== 'OFF';
    npRepeatBtn.classList.toggle('active', active);
    if (npRepeatLabel) {
      npRepeatLabel.textContent = mode;
      npRepeatLabel.classList.toggle('active', active);
    }
    updateSubtitleAndBadges();
  });

  deckHeartBtn?.addEventListener('click', () => {
    const liked = deckHeartBtn.getAttribute('aria-pressed') === 'true';
    deckHeartBtn.setAttribute('aria-pressed', String(!liked));
    deckHeartBtn.classList.toggle('active-pink', !liked);
  });

  npOfflineBtn?.addEventListener('click', () => {
    isOfflineCached = !isOfflineCached;
    npOfflineBtn.setAttribute('aria-pressed', String(isOfflineCached));
    npOfflineBtn.classList.toggle('active-green', isOfflineCached);
    updateSubtitleAndBadges();
  });

  const npAddPlaylistBtn = document.getElementById('np-add-playlist-btn');
  npAddPlaylistBtn?.addEventListener('click', () => {
    const added = npAddPlaylistBtn.getAttribute('aria-pressed') === 'true';
    npAddPlaylistBtn.setAttribute('aria-pressed', String(!added));
    npAddPlaylistBtn.classList.toggle('active-green', !added);
    npAddPlaylistBtn.classList.toggle('active-cyan', added);
    npAddPlaylistBtn.title = !added ? 'Added to Playlist' : 'Add to Playlist';
  });

  document.getElementById('np-collapse-btn')?.addEventListener('click', () => {
    const anyOpen = ALL_DRAWERS.some(({ el }) => el && el.classList.contains('open'));
    if (anyOpen) {
      closeAllDrawers();
    } else if (npMode !== 'backdrop') {
      setNpMode('backdrop');
    } else {
      document.getElementById('zune-effect')?.scrollIntoView({ behavior: 'smooth' });
    }
  });

  document.querySelectorAll('[data-progress-style]').forEach((chip) => {
    chip.addEventListener('click', () => {
      progressStyle = chip.dataset.progressStyle;
      document.querySelectorAll('[data-progress-style]').forEach((c) => {
        c.classList.toggle('active', c === chip);
      });
    });
  });

  // Playback 1Hz timer
  setInterval(() => {
    if (!isPlaying || isScrubbing) return;
    currentSec += 1;
    if (currentSec >= TRACKS[trackIdx].duration) {
      if (REPEAT_MODES[repeatIdx] === 'ONE') {
        currentSec = 0;
      } else {
        loadTrack(trackIdx + 1, true);
      }
    }
    if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);
    updateSyncedLyrics();
  }, 1000);

  // Interactive ZuneSmoothProgressBar Canvas (SIMPLE / WAVY / PITCH)
  const progCanvas = document.getElementById('np-progress-canvas');
  const progCtx = progCanvas ? progCanvas.getContext('2d') : null;

  function seekFromPointer(e) {
    if (!progCanvas) return;
    const rect = progCanvas.getBoundingClientRect();
    const pad = 10;
    const frac = clamp((e.clientX - rect.left - pad) / Math.max(1, rect.width - pad * 2), 0, 1);
    currentSec = frac * TRACKS[trackIdx].duration;
    if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);
    updateSyncedLyrics();
  }

  if (progCanvas) {
    progCanvas.addEventListener('pointerdown', (e) => {
      isScrubbing = true;
      progCanvas.setPointerCapture(e.pointerId);
      seekFromPointer(e);
    });
    progCanvas.addEventListener('pointermove', (e) => {
      if (isScrubbing) seekFromPointer(e);
    });
    const endScrub = () => { isScrubbing = false; };
    progCanvas.addEventListener('pointerup', endScrub);
    progCanvas.addEventListener('pointercancel', endScrub);
  }

  function pitchToColor(ratio, alpha = 1) {
    if (ratio < 0.35) return lerpRgb([236, 0, 140], [255, 85, 0], ratio / 0.35, alpha);
    if (ratio < 0.72) return lerpRgb([255, 85, 0], [229, 160, 13], (ratio - 0.35) / 0.37, alpha);
    return lerpRgb([229, 160, 13], [0, 199, 255], (ratio - 0.72) / 0.28, alpha);
  }

  function fillRoundedRect(ctx, x, y, w, h, r) {
    const rad = Math.min(r, w / 2, h / 2);
    ctx.beginPath();
    ctx.moveTo(x + rad, y);
    ctx.arcTo(x + w, y, x + w, y + h, rad);
    ctx.arcTo(x + w, y + h, x, y + h, rad);
    ctx.arcTo(x, y + h, x, y, rad);
    ctx.arcTo(x, y, x + w, y, rad);
    ctx.closePath();
    ctx.fill();
  }

  function renderProgressCanvas(now) {
    if (progCanvas && progCtx) {
      const w = progCanvas.width;
      const h = progCanvas.height;
      const padX = 10;
      const trackW = w - padX * 2;
      const midY = h / 2;
      const frac = clamp(currentSec / Math.max(1, TRACKS[trackIdx].duration), 0, 1);
      const playX = padX + trackW * frac;

      progCtx.clearRect(0, 0, w, h);

      const activeGrad = progCtx.createLinearGradient(padX, 0, w - padX, 0);
      activeGrad.addColorStop(0, '#ec008c');
      activeGrad.addColorStop(0.55, '#ff5500');
      activeGrad.addColorStop(1, '#e5a00d');

      if (progressStyle === 'simple') {
        progCtx.lineCap = 'round';
        progCtx.strokeStyle = '#2b2636';
        progCtx.lineWidth = 4;
        progCtx.beginPath();
        progCtx.moveTo(padX, midY);
        progCtx.lineTo(w - padX, midY);
        progCtx.stroke();

        if (playX > padX + 1) {
          progCtx.strokeStyle = activeGrad;
          progCtx.lineWidth = 9;
          progCtx.globalAlpha = 0.25;
          progCtx.beginPath();
          progCtx.moveTo(padX, midY);
          progCtx.lineTo(playX, midY);
          progCtx.stroke();

          progCtx.globalAlpha = 1;
          progCtx.lineWidth = 4;
          progCtx.beginPath();
          progCtx.moveTo(padX, midY);
          progCtx.lineTo(playX, midY);
          progCtx.stroke();
        }

        progCtx.fillStyle = '#ffffff';
        progCtx.beginPath();
        progCtx.arc(playX, midY, isScrubbing ? 7.5 : 6, 0, Math.PI * 2);
        progCtx.fill();
      } else if (progressStyle === 'wavy') {
        const phase = isPlaying ? now * 0.004 : 0;
        const amp = isPlaying ? 5.0 : 0.8;
        const waveLen = 26;

        progCtx.lineCap = 'round';
        progCtx.strokeStyle = '#2b2636';
        progCtx.lineWidth = 3;
        progCtx.beginPath();
        progCtx.moveTo(Math.min(w - padX, playX + 7), midY);
        progCtx.lineTo(w - padX, midY);
        progCtx.stroke();

        const waveEnd = Math.max(padX, playX - 6);
        if (waveEnd > padX + 2) {
          progCtx.strokeStyle = activeGrad;
          progCtx.lineWidth = 3.5;
          progCtx.beginPath();
          for (let x = padX; x <= waveEnd; x += 2.5) {
            const taper = Math.min(1, (x - padX) / 10, (waveEnd - x) / 10);
            const y = midY + Math.sin(((x - padX) / waveLen) * Math.PI * 2 - phase) * amp * Math.max(0, taper);
            if (x === padX) progCtx.moveTo(x, y);
            else progCtx.lineTo(x, y);
          }
          progCtx.stroke();
        }

        progCtx.fillStyle = '#ffffff';
        fillRoundedRect(progCtx, playX - 2.2, midY - 9, 4.4, 18, 2.2);
      } else {
        const count = pitchSamples.length;
        const slot = trackW / count;
        const barW = Math.max(2, slot * 0.62);
        const maxUp = h * 0.46;
        const maxDown = h * 0.26;
        const pulse = isPlaying ? now * 0.0045 : 0;

        for (let i = 0; i < count; i++) {
          const sample = pitchSamples[i];
          const bx = padX + i * slot + (slot - barW) / 2;
          const played = bx <= playX;
          const liveMod = played && isPlaying ? 0.90 + 0.14 * Math.sin(pulse + i * 0.5) : 1;
          const upH = Math.max(3, sample.amp * maxUp * liveMod);
          const dnH = Math.max(2, sample.amp * maxDown * liveMod);

          progCtx.fillStyle = played ? pitchToColor(sample.pitch, 0.95) : 'rgba(43, 38, 54, 0.78)';
          fillRoundedRect(progCtx, bx, midY - 1 - upH, barW, upH, barW / 2);

          progCtx.fillStyle = played ? pitchToColor(sample.pitch, 0.42) : 'rgba(43, 38, 54, 0.36)';
          fillRoundedRect(progCtx, bx, midY + 1.5, barW, dnH, barW / 2);
        }

        progCtx.fillStyle = '#ffffff';
        fillRoundedRect(progCtx, playX - 1.5, 4, 3, h - 8, 1.5);
      }
    }
    requestAnimationFrame(renderProgressCanvas);
  }
  requestAnimationFrame(renderProgressCanvas);

  /* ------------------------------------------------------------------------
     3. Interactive 3-Mode Exclusive Signal Chain (Synced with Now Playing)
     ------------------------------------------------------------------------ */
  const SIGNAL_MODES = {
    peq: {
      srcTitle: 'Plex Media Server',
      srcSub: 'Original Wi-Fi • 192k Cellular Start',
      netTitle: 'Glitch-Free Adaptive',
      netSub: 'Track-Boundary Quality Switching',
      dspTitle: '8-Band Graphical PEQ',
      dspSub: 'Custom Curve + Auto Anti-Clip',
      outTitle: 'ExoPlayer AudioSink',
      outSub: 'Gapless Output + 3D Atmosphere',
      gain: '8-BAND PEQ ACTIVE',
      resampler: 'ZUNE FX & BIT-PERFECT OFF',
      guard: 'WI-FI ORIGINAL • ZERO GLITCH',
      binaural: 'AVAILABLE'
    },
    zune: {
      srcTitle: 'Plex Media Server',
      srcSub: 'Original Lossless on Wi-Fi',
      netTitle: 'Glitch-Free Adaptive',
      netSub: 'Auto Cache Upgrade on Wi-Fi',
      dspTitle: 'The Zune Effect +',
      dspSub: 'Proprietary Psychoacoustic Signature',
      outTitle: 'ExoPlayer AudioSink',
      outSub: 'Headphones • IEMs • Speakers',
      gain: 'ZUNE EFFECT +',
      resampler: 'PEQ & BIT-PERFECT OFF',
      guard: 'WI-FI ORIGINAL • ZERO GLITCH',
      binaural: 'AVAILABLE'
    },
    bitperfect: {
      srcTitle: 'Plex Media Server',
      srcSub: 'FLAC 24-bit / 96 kHz Direct',
      netTitle: '1:1 Direct Stream',
      netSub: 'Zero Transcoding • OkHttp',
      dspTitle: '0.0 dB Unity Bypass',
      dspSub: 'PEQ, Zune Effect & Atmosphere Off',
      outTitle: 'USB Audio Class DAC',
      outSub: 'Android 14+ Bit-Perfect Mixer',
      gain: 'BIT-PERFECT 0.0 dB',
      resampler: 'PEQ & ZUNE EFFECT OFF',
      guard: 'UNPLUG AUTO-PAUSE ARMED',
      binaural: 'MUTED (PURE)'
    }
  };

  function syncSignalSection(key) {
    const cfg = SIGNAL_MODES[key];
    if (!cfg) return;
    document.querySelectorAll('[data-signal-mode]').forEach((b) => {
      b.classList.toggle('active', b.dataset.signalMode === key);
    });
    document.getElementById('pipe-src-title').textContent = cfg.srcTitle;
    document.getElementById('pipe-src-sub').textContent = cfg.srcSub;
    document.getElementById('pipe-net-title').textContent = cfg.netTitle;
    document.getElementById('pipe-net-sub').textContent = cfg.netSub;
    document.getElementById('pipe-dsp-title').textContent = cfg.dspTitle;
    document.getElementById('pipe-dsp-sub').textContent = cfg.dspSub;
    document.getElementById('pipe-out-title').textContent = cfg.outTitle;
    document.getElementById('pipe-out-sub').textContent = cfg.outSub;
    document.getElementById('readout-gain').textContent = cfg.gain;
    document.getElementById('readout-resampler').textContent = cfg.resampler;
    document.getElementById('readout-guard').textContent = cfg.guard;
    document.getElementById('readout-binaural').textContent = cfg.binaural;
  }

  document.querySelectorAll('[data-signal-mode]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const key = btn.dataset.signalMode;
      if (key === 'bitperfect') setAudioMode({ bitPerfect: true });
      else if (key === 'peq') setAudioMode({ peq: true });
      else setAudioMode({ zune: zuneEffectLevel > 0 ? zuneEffectLevel : 2 });
    });
  });

  // Initialize default track & exclusive audio mode state cleanly
  loadTrack(0, false);
  syncAllAudioModeUI();

  /* ------------------------------------------------------------------------
     4. Cursor-Reactive 3D Metro Tile Tilt & Radial Spotlight
     ------------------------------------------------------------------------ */
  document.querySelectorAll('[data-tilt]').forEach((tile) => {
    tile.addEventListener('pointermove', (e) => {
      const rect = tile.getBoundingClientRect();
      const x = e.clientX - rect.left;
      const y = e.clientY - rect.top;
      const rx = ((y / rect.height) - 0.5) * -6;
      const ry = ((x / rect.width) - 0.5) * 6;
      tile.style.setProperty('--mx', `${x}px`);
      tile.style.setProperty('--my', `${y}px`);
      tile.style.transform = `perspective(900px) rotateX(${rx.toFixed(2)}deg) rotateY(${ry.toFixed(2)}deg) translateY(-2px)`;
    });

    tile.addEventListener('pointerleave', () => {
      tile.style.transform = 'perspective(900px) rotateX(0deg) rotateY(0deg) translateY(0px)';
    });
  });

  /* ------------------------------------------------------------------------
     5. Zune Panoramic Pivot Scroll Spy
     ------------------------------------------------------------------------ */
  const pivotLinks = Array.from(document.querySelectorAll('.pivot-item'));
  const sections = pivotLinks
    .map((link) => document.getElementById(link.dataset.section))
    .filter(Boolean);

  if ('IntersectionObserver' in window) {
    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            const id = entry.target.id;
            pivotLinks.forEach((link) => {
              link.classList.toggle('active', link.dataset.section === id);
            });
          }
        });
      },
      { rootMargin: '-28% 0px -56% 0px', threshold: 0.05 }
    );
    sections.forEach((sec) => observer.observe(sec));
  }

  /* ------------------------------------------------------------------------
     6. Android Device Detection for Direct APK Download
     ------------------------------------------------------------------------ */
  const ua = navigator.userAgent || '';
  const platform = (navigator.userAgentData && navigator.userAgentData.platform) || '';
  const isAndroid = /Android/i.test(ua) || /Android/i.test(platform);

  if (isAndroid) {
    htmlEl.classList.add('is-android');
    const heroApkLabel = document.getElementById('hero-apk-label');
    if (heroApkLabel) {
      heroApkLabel.textContent = 'download ZuneAmp-v74.0.apk for this device';
    }
    const androidPill = document.getElementById('android-detected-pill');
    if (androidPill) {
      androidPill.hidden = false;
    }
  }

  // Launch the signature Plex-to-Z Netflix zoom intro on initial load
  playLaunchIntro();
})();
