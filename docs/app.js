/* ==========================================================================
   ZuneAmp Immersive Web Experience
   - Exact Plex-to-Z 3D Flip + Upper Bar Materialization + Netflix Zoom Intro
   - Live 60fps Audio Spectrum Visualizer & Optional Web Audio Ambient Synth
   - Interactive ZuneAmp Classic <-> DuneAmp Arrakis Skin Switcher
   - Cursor-Reactive Metro 3D Tiles & Interactive Signal Chain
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
    ],
    dune: [
      [224, 90, 27],
      [223, 168, 88],
      [0, 216, 255]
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

    // Respect reduced motion preference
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

      const skin = htmlEl.getAttribute('data-skin') === 'dune' ? 'dune' : 'zune';
      const targetPalette = PALETTES[skin];
      const bgHex = skin === 'dune' ? '11, 8, 6' : '11, 14, 21';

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

      // Obsidian backdrop dissolves smoothly as the Z rushes past the lens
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

      // Kinetic speed trail while Plex arrow slides in from left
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

      // Volumetric ambient glow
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

      // Netflix-style chromatic ribbons flaring outward during zoom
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

      // Emblem scale (lock punch -> exponential Netflix zoom rush)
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

      // Draw flipped lower polygon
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

      // Draw materializing upper bar of Z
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

        // Luminous forging spark at leading left edge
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

      // Metallic vertical 90° flip edge glint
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
     2. Interactive Live Skin Switcher (ZuneAmp Classic <-> DuneAmp Arrakis)
     ------------------------------------------------------------------------ */
  const eyebrowEl = document.getElementById('skin-eyebrow');
  const atmoBtn = document.getElementById('deck-atmo-btn');

  function applySkin(skin) {
    const mode = skin === 'dune' ? 'dune' : 'zune';
    htmlEl.setAttribute('data-skin', mode);

    document.querySelectorAll('.skin-pill-btn').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.setSkin === mode);
    });

    document.querySelectorAll('[data-skin-card]').forEach((card) => {
      const isActive = card.dataset.skinCard === mode;
      card.classList.toggle('active', isActive);
      const applyBtn = card.querySelector('.skin-apply-btn');
      if (applyBtn) {
        applyBtn.textContent = isActive ? 'Applied' : 'Apply Preview';
      }
    });

    if (eyebrowEl) {
      eyebrowEl.textContent =
        mode === 'dune'
          ? 'DUNEAMP: ARRAKIS FIELD DECK • ORNITHOPTER AVIONICS HUD'
          : 'ZUNE METRO ARCHITECTURE • FOR PLEX & PLEXAMP';
    }

    if (atmoBtn) {
      const isOn = atmoBtn.classList.contains('active');
      const label = mode === 'dune' ? '3D: Coriolis Storm' : '3D: Rain on Glass';
      atmoBtn.textContent = isOn ? `${label} • On` : label;
    }
  }

  document.querySelectorAll('[data-set-skin]').forEach((btn) => {
    btn.addEventListener('click', () => applySkin(btn.dataset.setSkin));
  });

  /* ------------------------------------------------------------------------
     3. Interactive ZuneAmp Player Deck + 60fps Canvas Spectrum + Optional Synth
     ------------------------------------------------------------------------ */
  const TRACKS = [
    {
      title: 'midnight telemetry',
      artist: 'sietch acoustic ensemble — obsidian sessions',
      codec: 'FLAC • 24-BIT / 96 KHZ • DIRECT',
      bitrate: '2,840 kbps • 0.0 dB',
      duration: 248,
      bg: 'radial-gradient(circle at 26% 30%, var(--accent-1), transparent 56%), radial-gradient(circle at 80% 72%, var(--accent-3), transparent 54%), linear-gradient(135deg, #101524 0%, #090b12 100%)',
      notes: [130.81, 196.0, 246.94, 293.66] // Cmaj9
    },
    {
      title: 'velvet panorama',
      artist: 'metro skyline — analog transit vol. ii',
      codec: 'FLAC • 24-BIT / 192 KHZ • DIRECT',
      bitrate: '4,612 kbps • 0.0 dB',
      duration: 214,
      bg: 'radial-gradient(circle at 72% 24%, var(--accent-2), transparent 54%), radial-gradient(circle at 22% 78%, var(--accent-1), transparent 52%), linear-gradient(135deg, #171022 0%, #090b12 100%)',
      notes: [146.83, 220.0, 261.63, 329.63] // Dm9
    },
    {
      title: 'sandwalk cadence',
      artist: 'arrakis field foundry — deep desert 3d',
      codec: 'ALAC • 16-BIT / 44.1 KHZ • SEALED',
      bitrate: '1,108 kbps • 0.0 dB',
      duration: 276,
      bg: 'radial-gradient(circle at 30% 75%, var(--accent-3), transparent 56%), radial-gradient(circle at 78% 28%, var(--accent-1), transparent 52%), linear-gradient(135deg, #1a120c 0%, #090b12 100%)',
      notes: [110.0, 164.81, 220.0, 261.63] // Am7
    }
  ];

  const DJ_MODES = ['Sonic Sage', 'Track Radio', 'Artist Mix', 'Deep Cuts'];
  let trackIdx = 0;
  let djIdx = 0;
  let isPlaying = true;
  let currentSec = 84;
  let synthEnabled = false;
  let audioCtx = null;
  let synthNodes = [];
  let masterGain = null;

  const deckTitle = document.getElementById('deck-title');
  const deckArtist = document.getElementById('deck-artist');
  const deckCodec = document.getElementById('deck-codec');
  const deckBitrate = document.getElementById('deck-bitrate-hint');
  const deckElapsed = document.getElementById('deck-elapsed');
  const deckDuration = document.getElementById('deck-duration');
  const deckScrubber = document.getElementById('deck-scrubber');
  const artworkBg = document.getElementById('artwork-bg');
  const playIcon = document.getElementById('play-icon');
  const deckDjBtn = document.getElementById('deck-dj-btn');
  const deckDjLabel = document.getElementById('deck-dj-label');
  const deckAudioBtn = document.getElementById('deck-audio-btn');
  const deckHeartBtn = document.getElementById('deck-heart-btn');

  function fmtTime(sec) {
    const s = Math.max(0, Math.floor(sec));
    const m = Math.floor(s / 60);
    const rem = s % 60;
    return `${m}:${rem < 10 ? '0' : ''}${rem}`;
  }

  function stopAmbientSynth() {
    if (masterGain && audioCtx) {
      masterGain.gain.setTargetAtTime(0.0001, audioCtx.currentTime, 0.15);
    }
    setTimeout(() => {
      synthNodes.forEach((osc) => {
        try { osc.stop(); } catch (_) { /* ignore */ }
      });
      synthNodes = [];
    }, 220);
  }

  function startAmbientSynth() {
    const AudioContextCtor = window.AudioContext || window.webkitAudioContext;
    if (!AudioContextCtor) return;
    if (!audioCtx) audioCtx = new AudioContextCtor();
    if (audioCtx.state === 'suspended') audioCtx.resume();

    stopAmbientSynth();

    const track = TRACKS[trackIdx];
    const filter = audioCtx.createBiquadFilter();
    filter.type = 'lowpass';
    filter.frequency.value = 540;

    masterGain = audioCtx.createGain();
    masterGain.gain.setValueAtTime(0.0001, audioCtx.currentTime);
    masterGain.gain.exponentialRampToValueAtTime(0.055, audioCtx.currentTime + 0.6);

    filter.connect(masterGain);
    masterGain.connect(audioCtx.destination);

    synthNodes = track.notes.map((freq, idx) => {
      const osc = audioCtx.createOscillator();
      osc.type = idx % 2 === 0 ? 'sine' : 'triangle';
      osc.frequency.value = freq;
      osc.detune.value = (idx - 1.5) * 4;
      osc.connect(filter);
      osc.start();
      return osc;
    });
  }

  function loadTrack(idx, resetTime = true) {
    trackIdx = (idx + TRACKS.length) % TRACKS.length;
    const t = TRACKS[trackIdx];
    if (resetTime) currentSec = 0;
    if (deckTitle) deckTitle.textContent = t.title;
    if (deckArtist) deckArtist.textContent = t.artist;
    if (deckCodec) deckCodec.textContent = t.codec;
    if (deckBitrate) deckBitrate.textContent = t.bitrate;
    if (deckDuration) deckDuration.textContent = fmtTime(t.duration);
    if (deckScrubber) {
      deckScrubber.max = String(t.duration);
      deckScrubber.value = String(Math.floor(currentSec));
    }
    if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);
    if (artworkBg) artworkBg.style.background = t.bg;
    if (synthEnabled && isPlaying) startAmbientSynth();
  }

  document.getElementById('deck-prev-btn')?.addEventListener('click', () => loadTrack(trackIdx - 1));
  document.getElementById('deck-next-btn')?.addEventListener('click', () => loadTrack(trackIdx + 1));

  document.getElementById('deck-play-btn')?.addEventListener('click', () => {
    isPlaying = !isPlaying;
    if (playIcon) playIcon.textContent = isPlaying ? '❚❚' : '▶';
    if (synthEnabled) {
      if (isPlaying) startAmbientSynth();
      else stopAmbientSynth();
    }
  });

  if (playIcon) playIcon.textContent = '❚❚';

  deckScrubber?.addEventListener('input', (e) => {
    currentSec = Number(e.target.value);
    if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);
  });

  deckHeartBtn?.addEventListener('click', () => {
    const pressed = deckHeartBtn.getAttribute('aria-pressed') === 'true';
    deckHeartBtn.setAttribute('aria-pressed', String(!pressed));
  });

  deckDjBtn?.addEventListener('click', () => {
    djIdx = (djIdx + 1) % DJ_MODES.length;
    const mode = DJ_MODES[djIdx];
    deckDjBtn.textContent = `DJ: ${mode}`;
    if (deckDjLabel) deckDjLabel.textContent = `${mode.toUpperCase()} DJ`;
  });

  atmoBtn?.addEventListener('click', () => {
    atmoBtn.classList.toggle('active');
    applySkin(htmlEl.getAttribute('data-skin'));
  });

  deckAudioBtn?.addEventListener('click', () => {
    synthEnabled = !synthEnabled;
    deckAudioBtn.classList.toggle('active', synthEnabled);
    deckAudioBtn.textContent = synthEnabled ? 'Synth: On' : 'Synth: Off';
    if (synthEnabled && isPlaying) startAmbientSynth();
    else stopAmbientSynth();
  });

  setInterval(() => {
    if (!isPlaying) return;
    currentSec += 1;
    if (currentSec >= TRACKS[trackIdx].duration) {
      loadTrack(trackIdx + 1);
    } else {
      if (deckScrubber) deckScrubber.value = String(Math.floor(currentSec));
      if (deckElapsed) deckElapsed.textContent = fmtTime(currentSec);
    }
  }, 1000);

  // 60fps Canvas Spectrum Visualizer inside the Zune Player Deck
  const specCanvas = document.getElementById('spectrum-canvas');
  const specCtx = specCanvas ? specCanvas.getContext('2d') : null;
  const BAR_COUNT = 34;
  const barHeights = new Float32Array(BAR_COUNT).fill(0.15);

  function renderSpectrum(time) {
    if (specCanvas && specCtx) {
      const w = specCanvas.width;
      const h = specCanvas.height;
      specCtx.clearRect(0, 0, w, h);

      const skin = htmlEl.getAttribute('data-skin') === 'dune' ? 'dune' : 'zune';
      const pal = PALETTES[skin];
      const padX = 24;
      const usableW = w - padX * 2;
      const gap = 5;
      const barW = (usableW - gap * (BAR_COUNT - 1)) / BAR_COUNT;
      const tSec = time * 0.0024;

      for (let i = 0; i < BAR_COUNT; i++) {
        const norm = i / (BAR_COUNT - 1);
        const envelope = Math.sin(norm * Math.PI);
        const target = isPlaying
          ? (0.14 +
              0.42 * Math.abs(Math.sin(tSec * (1.2 + (i % 5) * 0.25) + i * 0.55)) +
              0.30 * Math.abs(Math.cos(tSec * 1.9 - i * 0.35))) *
            (0.45 + 0.55 * envelope)
          : 0.08 + 0.04 * envelope;

        barHeights[i] += (target - barHeights[i]) * 0.16;

        const bh = Math.max(8, barHeights[i] * (h * 0.62));
        const x = padX + i * (barW + gap);
        const y = h - bh - 18;

        const c = norm < 0.5
          ? lerpRgb(pal[0], pal[1], norm * 2, 0.92)
          : lerpRgb(pal[1], pal[2], (norm - 0.5) * 2, 0.92);

        specCtx.fillStyle = c;
        specCtx.beginPath();
        specCtx.roundRect(x, y, barW, bh, 3);
        specCtx.fill();

        // Subtle glass reflection below baseline
        specCtx.fillStyle = c.replace('0.92)', '0.20)');
        specCtx.fillRect(x, h - 15, barW, Math.min(12, bh * 0.22));
      }
    }
    requestAnimationFrame(renderSpectrum);
  }
  requestAnimationFrame(renderSpectrum);

  /* ------------------------------------------------------------------------
     4. Interactive Signal Chain Toggle
     ------------------------------------------------------------------------ */
  const SIGNAL_MODES = {
    bitperfect: {
      srcTitle: 'Plex Media Server',
      srcSub: 'FLAC 24-bit / 96 kHz Direct',
      netTitle: '1:1 Direct Stream',
      netSub: 'Zero Transcoding • OkHttp',
      dspTitle: '0.0 dB Unity Bypass',
      dspSub: 'Crossfade & Atmosphere Off',
      outTitle: 'USB Audio Class DAC',
      outSub: 'Android 14+ Bit-Perfect Mixer',
      gain: '0.0 dB LOCKED',
      resampler: 'BYPASSED',
      guard: 'AUTO-PAUSE ARMED',
      binaural: 'MUTED (PURE)',
      dacPill: 'USB DAC LOCKED'
    },
    adaptive: {
      srcTitle: 'Plex Media Server',
      srcSub: 'Auto Lossless ↔ 5G+ Adaptive',
      netTitle: 'Adaptive Transit Engine',
      netSub: 'Auto-Recovers to FLAC on 5G+',
      dspTitle: '3D Binaural + Crossfade',
      dspSub: '44.1 kHz Ambient Layer Mix',
      outTitle: 'Bluetooth / Speakers',
      outSub: 'Gapless ExoPlayer AudioSink',
      gain: 'DYNAMIC NORMALIZED',
      resampler: 'ADAPTIVE 48 KHZ',
      guard: 'SEAMLESS HANDOFF',
      binaural: 'ACTIVE (3D LAYER)',
      dacPill: 'ADAPTIVE 5G+'
    }
  };

  document.querySelectorAll('[data-signal-mode]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const key = btn.dataset.signalMode;
      const cfg = SIGNAL_MODES[key];
      if (!cfg) return;

      document.querySelectorAll('[data-signal-mode]').forEach((b) => {
        b.classList.toggle('active', b === btn);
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
      const dacPill = document.getElementById('deck-dac-pill');
      if (dacPill) dacPill.textContent = cfg.dacPill;
    });
  });

  /* ------------------------------------------------------------------------
     5. Cursor-Reactive 3D Metro Tile Tilt & Radial Spotlight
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
     6. Zune Panoramic Pivot Scroll Spy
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

  // Launch the signature Plex-to-Z Netflix zoom intro on initial load
  playLaunchIntro();
})();
