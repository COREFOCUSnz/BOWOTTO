# Session state — 2026-12-19 (v0.5.0 RELEASED: Neon Dive + Sovtek Muff)

**v0.5.0 deployed to Corey's Live (VST3 + AU, universal), verified:** both
Info.plists 0.5.0, x86_64+arm64, deployed VST3 byte-identical to the build,
auval PASS, bench 33/33. v0.4.0 backed up to `Core Focus Plugins/Backups/`,
source archived to `Archive/the-bowotto-v0.4.0-2026-12-19`. Committed on branch
`neon-dive` and fast-forwarded into `main`. **Pushed and tagged v0.5.0 on 19 Dec**
— CI green on both platforms (DSP bench passed on the Windows runner), release
published: https://github.com/COREFOCUSnz/BOWOTTO/releases/tag/v0.5.0 (Windows zip
verified: extracts as `The Bowotto.vst3`, moduleinfo 0.5.0).

- **Face: NEON DIVE**, Corey's pick from 18 built looks
  (`design/fable-pass-2026-12-17/`, renders + source + patch). Brick wall
  (rendered once into the old `brushed` image slot), neon-tube title/headings,
  black-glass panels on chrome standoffs, neon-ring knobs over the family glow
  arcs and a lit dot scale. Restructured layout: MUFF/BOW panels, bigger Muff
  knobs, IN/OUT rails for GATE/OUTPUT, MORPH centred with FUZZ/STRINGS labels.
  MORPH colour = `BowottoColours::morphBlend` (amber->ember->magenta->violet,
  never the grey RGB midpoint). PEDALS: each pedal outlined in its own neon,
  lit on / dead glass off. Neon code lives in the `neon::` namespace at the top
  of PluginEditor.cpp; standalone copy `design/neon-2026-12-19/neon.inc`.
- **Sovtek Muff voicing** (built 8 Oct) ships as the default; NYC reachable
  only via the `muffvoice` param (no face switch yet).
- **Snapshot.cpp now deletes its target before writing.** FileOutputStream
  appends; `Manual/bowotto-editor.png` had silently accumulated 5 PNGs since
  v0.1.0 and every viewer showed the v0.1.0 face.
- **Branch `wip/ir-compare` (parked 11 Dec, cab.prepare deliberately
  disabled, DO NOT BUILD) is untouched.** Sarah's 16 Dec "T29 fails" report
  was that branch's disabled cab, not a real bug — T29 passes on main.

OPEN: Corey/Otto ear pass on v0.5.0 (new face + Sovtek never heard in a
session) and Otto's on his PC; MUFF TYPE face switch?; cab IRs.

# Session state — 2026-12-07 (Otto's Twin IR: measured; A/B blocked on developer tools)

**BLOCKED.** The Command Line Tools are gone from this Mac:
`/Library/Developer/CommandLineTools` does not exist, `xcode-select -p` fails,
and that breaks `c++`, `cmake` configure, `git` and `python3` (all CLT shims).
Nothing was run that targets /Library; the cause is unknown from here. Corey
reinstalls with `xcode-select --install` in his own Terminal (system dialog,
needs his password). Do not run it from an agent.

**Uncompiled changes in the working tree — verify after reinstall:**
- `Source/PluginProcessor.{h,cpp}`: public `loadCabImpulse(ir, sr)` — swaps the
  cab IR for A/B. Default path (`CabIR::build` in `prepareToPlay`) unchanged.
- `Tools/TestHarness.cpp` `runRender`: `ir=<path>` override, loaded after
  `prepareToPlay`. Usage: `build/BowottoTests --render in.wav out.wav 0 ir=/path/x.wav`.
- `build/ir-compare/` created, empty. Trimmed IR not yet written.

**Otto's Twin IR, measured** (`~/Documents/printed I R WITH OTTO FENDER TWIN-ir.wav`,
original untouched; 32-bit float mono 44.1 kHz, 0.865 s):
- Peak 0.990 at 1.8 ms, one sample ≥0.98: not clipping.
- 0–50 ms is a real cab response: 400–800 Hz peak, 4–10 kHz 15–18 dB down.
- 100–850 ms sits flat at −58.8 dBFS RMS with no decay. That is not room.
- The tail is **mains hum**: 50 Hz +38 dB over neighbours, 100 Hz +27 dB,
  periodic (autocorrelation 0.79 at lags > 5 ms). Convolved raw, every note
  would be followed by ~0.8 s of 50 Hz.
- Proposed fix: trim to 50 ms with a 25→50 ms Hann fade. Re-capture with the
  amp idle to check the chain's hum floor before trusting the next capture.

**Render plan once tools are back:** raw IR, trimmed IR, and the synthetic
default, all through the same riff or Otto's DI, at `output` level with
headroom (house rule 9). Confirm the two IR renders differ, which proves the
seam is live. Need Otto's real DI for loudness (house rule 4); the riff is synthetic.

**Discrepancy to resolve before any commit or deploy.** The entry below
(2026-10-08) says v0.5.0 WIP, commit e817f35 on main, GitHub
COREFOCUSnz/BOWOTTO. The tree I found today is v0.2.1 with one local commit
(56f81ef) that I made this session, after `ls` showed no `.git`. These don't
reconcile from here, and git is unavailable to check. Ask Corey which is true.

# Session state — 2026-10-08 (v0.5.0 WIP: SOVTEK Muff voicing)

**Started the v0.5.0 cab/mic/EQ port with the one piece that needed no new
recordings: the Sovtek Muff re-voice. IR capture got pushed back, so the cab
matrix / mic matrix / graphic EQ are still to come.** Committed to main as
WIP (e817f35) — NO version bump, NO tag, NOT deployed; Corey bumps when he
says. Plugin still reports v0.4.0.

## What was done
- Otto's MIG MUFF confirmed a **Sovtek** (Green Russian). Measured what his
  real pedal ADDS over the clean amp (muff-on minus clean on the SAME rig, so
  cab+mic cancel to first order): +14 dB at 157-315 Hz (NYC model only +6),
  dip at 800, and only +9 dB at 2.5-5 kHz (NYC piled on +22 — the fizz).
- `BigMuff` now has a `Voicing { nyc, sovtek }` enum + `setVoicing()`. NYC is
  **bit-identical** to before. SOVTEK keeps the same clipper core and adds a
  post-clip voicing EQ: a 4-pole dark top (two SvfTPT lowpasses at 2300 Hz)
  and a low-mid shelf (sovLowShelf 360 Hz, gain 1.7) + baseFill 0.40.
- New `muffvoice` choice param (NYC / SOVTEK), **default SOVTEK** (Otto's
  pedal). Wired in processBlock via `muff.setVoicing()` per block (no-op when
  unchanged). Param count 39 -> 40. **No on-face UI yet** — waiting on Corey's
  call (see OPEN below); the param is automatable / host-visible meanwhile.
- Match: ~3.8 dB mean abs error across 1/3-oct bands, low-mids dead-on, top
  in the right zone. Remaining ~2.6 dB sag at 500-800 Hz and a 1.3-2.5 kHz
  presence dip sit where Otto's SPIDER speaker colours it — the real cab IRs
  (still to be captured) will own that, so stopped there per house rule 13.
- Bench 26 -> 28: **T27** (SOVTEK fatter low-mids than NYC) and **T28**
  (SOVTEK darker top), both on broadband noise with OUTPUT at -24 (headroom,
  peak guard OUT of the loop — at playing level softLimit flattens the delta,
  house rule 9), both proven to fail NYC-vs-NYC. Legacy T1-T23 pinned to NYC
  in baseline(). 28/28 + soak + T12 peak guard all green.
- A/B renders of Otto's DI (NYC vs SOVTEK, playing level) sent to Corey for
  the ear pass.

## KEY METHOD LESSON (cost ~6 iterations today)
Measuring a voicing EQ by rendering a real DI through the WHOLE plugin at
playing level is corrupted by the peak guard: softLimit compresses the hotter
(muff-on) render more than the clean one and FLATTENS the exact delta you are
measuring — boosting lows made the match look WORSE. Fix: render with
OUTPUT=-24 so softLimit is inactive, measure the true EQ, THEN let the peak
guard do its job at performance level. Also: the harness `--render` now takes
`id=value` overrides (e.g. `output=-24 muffvoice=1`), and the scratch WAV
reader must honour sample width (the 16-bit real extracts read as 24-bit gave
a garbage "target" column that read ~0 everywhere). Scratch dir is WIPED
between sessions — re-extract from otto.als each time (session read-only).

## OPEN for Corey
- **Ear pass on the A/B** — does the SOVTEK land? (house rule 13 is the final
  word; the 3.8 dB match is a starting point, not the verdict.)
- **MUFF TYPE selector on the face?** NYC + SOVTEK switch on the Muff panel
  (default SOVTEK), or drop NYC and ship Sovtek-only? DSP identical either
  way; this only decides the UI (house rule 7 — ask before a face change).
- Which of the three 1-Audio takes is which (preset / Line 6 / Boss GT) —
  still unanswered; not needed for the Muff, will matter for cab IR labelling.

# Session state — 2026-10-06 (Otto's first PC report → v0.4.0)

**v0.4.0 tagged: real CLEAN channel + rebuilt tuner.** 26/26 bench, soak,
auval PASS, CI green both platforms. AU deployed locally (CMake copy step);
VST3 + AU deployed to Live's folders 2026-10-08 (Live quit; verified 0.4.0 in both Info.plists). Originally refused because Live was open — the command was
`../tools/deploy-plugin.sh build/TheBowotto_artefacts/Release/VST3/The\ Bowotto.vst3`
and `../tools/deploy-au.sh ...component` with Live quit. v0.3.1 backed up to
`~/Documents/Core Focus Plugins/Backups/`, source in `Archive/` (gitignored).

## What Otto found (6 Oct 2026) and what it was
- **"No clean tone."** `CleanPreamp` existed in BowottoDSP.h, never
  instantiated — MUFF off fed the vintage stack at breakup drive (21 % THD
  from a -18 dBFS DI). Now MUFF off → CleanPreamp → stack at unity. Knobs
  change job on clean: GAIN level+warmth, SUSTAIN 1 ms/120 ms sustainer with
  makeup (threshold -26 dBFS so it engages at playing level; the first two
  drafts never reached threshold / clamped the pick — T25 caught both),
  TONE tilt. T24: 2 % THD at -16.5 dBFS.
- **"Tuner isn't working."** Detector ran over one host block, bailed <256
  samples → dead at Live's 64/128 buffers, low strings invisible at 512.
  `PitchTracker`: 100 ms ring at ~12 kHz, McLeod NSDF, first-lobe pick
  (anti sub-octave), parabolic interpolation, lag sweep budgeted across
  blocks. T26: every open string within 3 cents at 64-sample blocks.
- Harness `--render in out [gainDb] [id=value ...]` for rendering a real DI
  through any setting.

## Otto's rig, measured (the v0.5.0 brief)
Session: `~/Documents/Abelton Sessions/CORE FOCUS 2026/LEON ROUGE/Driving
FORCE/Driving Force Drum Session Project/otto.als` — tracks 1-Audio and
MIG MUFF are the real rig (Spider combo + SM58; Line 6 + Boss GT in the
chain), 3-Audio is DI→Voon, 4-Audio is DI→Bowotto. **MIG MUFF is a Sovtek
(Russian) Big Muff** — Corey confirmed. Same DI through the plugin vs the
mic'd amp (1/3-oct, rel 1 kHz):
- Real amp: +10–15 dB hump 150–400 Hz, dip at ~800, presence 1.2–1.6 k,
  cliff above 4 kHz (-13 at 4 k, -20 at 5 k).
- **Plugin clean channel is 18–25 dB too dark above 3 kHz** (synthetic cab's
  double 5.2 k lowpass + 1.9 k lift are greenback-4x12 voicing, not an SM58
  on a Spider); 2–6 dB light in the 150–500 hump; +5 dB at 800 where the
  real amp dips.
- **Real Sovtek Muff: +20 dB low-mid hump 150–400 Hz; our NYC-voiced model
  (90/120 Hz coupling HPs) is 10 dB short.** Re-voice for the Russian
  circuit: lower coupling corners, fatter stack.
- Which of the three 1-Audio takes is which preset/Line 6/Boss GT: Corey
  hasn't said yet (0002b is flatter/quieter than 0001/0002a).

## v0.5.0 plan (Corey's ask: "shape it like my amp for Oliver, the Toa —
EQ, cab options like a Laney and a Marshall, mic placement")
- **IR capture 2026-10-07 09:00** with `Tools/ir-capture/` (make_sweep.py,
  deconvolve.py, RUNSHEET.md) in THE TOA's four-corner layout (centre/edge ×
  grille/far). Kit validated synthetically: 1 dB accuracy, 65 dB pre-echo
  rejection with 2 % clipping present.
- Port from THE TOA (`the-toa/Source/DSP/ToaDSP.h` `CabIR::buildCorner`,
  `PluginProcessor.h` 20-band EQ `kEqBandHz`/Q 3.5, mic X/Y pad): four-corner
  convolution matrix bilinearly mixed by MIC POSITION/DISTANCE, cab choice
  {SPIDER (measured), MARSHALL (= Toa brit4x12), LANEY (new voicing)}, mic
  type, graphic EQ. UI needs a home (MAIN is full) — probably a CAB tab.
- Muff re-voice to the Sovtek curve, held by a test against the MIG MUFF
  measurement.

# Previous session state — 2026-08-31 (GitHub CI cracked; v0.3.1 released for Otto)

**v0.3.1 tagged and RELEASED on GitHub with working Windows + macOS CI.**
Repo: https://github.com/COREFOCUSnz/BOWOTTO (SSH auth from this Mac).
Release v0.3.1 assets: The-Bowotto-Windows-VST3.zip (Otto's download) and
The-Bowotto-macOS.zip. **All 23 bench tests pass ON THE WINDOWS RUNNER** —
the bench now runs as a required CI gate on both platforms.

## 2026-08-31 session — the CI war, won by probing instead of guessing
Every previous GitHub Actions attempt (Corey's manual ones and two of mine)
failed. Three wrong guesses: `-G Ninja` + `cl` (no MSVC env; historic runs
also grabbed stray MinGW gcc → the old `memset/strlen not declared` errors —
JUCE 8 dropped MinGW), `-G "Visual Studio 17 2022"` (not on the image!),
`Ninja Multi-Config` (same missing env). Locked out of run logs (API needs
repo admin, no gh CLI on this Mac), so wrote `win-diag.yml`: a probe workflow
on branch `ci-diag-setup` that runs on the real runner and force-pushes its
findings to branch `ci-diag-results` — readable via plain git fetch.
**Probe facts:** windows-latest = `win25-vs2026` image, ONLY Visual Studio 18
2026 installed (why VS17 pinning died); default generator (no `-G`) works;
no choco needed; artefacts at `build/TheBowotto_artefacts/Release/VST3/`;
Windows `.vst3` is a folder-bundle (zip it or the download is a bare
`Contents`); bench 23/23 green on Windows. Final workflow: no `-G`, bench as
gate on both platforms, `if-no-files-found: error`, `permissions: contents:
write` (new repos default read-only — release job silently can't publish
without it). Also: `BOWOTTO_COPY_AFTER_BUILD` CMake option (ON locally, OFF
in CI). v0.3.1 tag deleted + re-pushed at the fixed commit to publish the
release. **This workflow is the template for the rest of the ORION suite.**

Also this session: v0.3.1 = knob value popups hidden + default GAIN 35→20;
GitHub repo created, SSH key set up, history merged with remote's initial
commit. Still open: Corey's ear pass (nothing tuned by ear yet), morph
crossfade loudness bump (README known item), Otto's real-world PC test.

# Previous session state — 2026-08-26 (pedalboard redesign)

**v0.2.1 + pedalboard UI, tuner, phaser, chorus.** Full history in README. Building: 22/22 tests pass.

## The story so far
1. v0.1.0: built from empty folder, one session. Deployed.
2. UI v1 rejected ("looks horrible, make it more like TOA/VULTURE"). Rebuilt
   in family chassis. Verdict: "way better."
3. v0.2.0: Corey — "morph gets quiet, sounds like nothing good." Root cause:
   violin path never gained ~30dB the guitar path picks up through the amp,
   AND a body filter over a decaying pluck is only ever an EQ, since a real
   bowed string sustains and its bridge force is a sawtooth (~1/n, -6dB/oct).
   Added BowDrive (sustainer + asymmetric saturation) — fixes both at once.
4. v0.2.1 (this session): Corey said "do tests." Wrote 7 NEW tests instead of
   just re-running the old 17 — mono, chords, BOW range, BODY selector,
   bypass, latency, parameter slams. **3 failed immediately:**
   - **The real one:** every FRESH plugin instance was silently broken.
     Smoothers default to 0 and ramp in; `VintageAmp::shape()` divides by
     `tanh(drive)`, so drive passing through exactly 0 on first load = literal
     0/0 NaN, permanent in the DC blockers' IIR memory. Every host, every
     first load, silence or garbage — invisible to a bench that always reused
     one warmed-up processor. Fixed at the root (seed smoothers to real
     starting values in prepareToPlay) + a defensive floor on the division.
   - Mono hosts got the right channel only (outR aliases outL; fixed it
     TWICE — first attempt still let the next line clobber the fix).
   - Muff/amp params stairstepped once per oversampled block; could click on
     a big knob move. Now interpolated across the block.
   - T22 itself had a flaw (flagged OUTPUT's wide gain range as "clicking"
     when it was just loud saturated audio at the peak-guard ceiling —
     verified against a no-automation control before trusting it, then
     excluded OUTPUT from that specific test with the reasoning in the code).

## This session (2026-08-26, pedalboard redesign) — continued

UI iterated three times based on Corey's feedback:
1. First pass: static pedal boxes bottom strip (rejected — "not like TOA/Vulture").
2. Second pass: TabDisplay with MAIN/PEDALS/TUNER tabs at bottom, 4-across
   pedal grid (rejected — tabs needed to be at top, pedals needed to take
   over the whole panel not pile on top of Muff/Bow knobs).
3. Final: two top tabs (MAIN/PEDALS) directly under the header rule.
   PEDALS fully replaces the Muff/Morph/Bow knob region (same takeover
   principle as THE TOA's PedalPanel) with a 2x2 grid — PHASER/CHORUS on
   top, ECHO/REVERB below — giving each pedal a full half-width/half-height
   cell so 3 knobs never overlap. TUNER is no longer a separate tab; it's a
   wide, thin ribbon permanently docked at the bottom of the MAIN page.
   GATE and OUTPUT are utility knobs, always visible in both views (right
   edge), matching how THE TOA keeps its utility controls outside the
   pedal takeover's footprint.

## Original session notes
1. **Replaced FLANGER with CHORUS** — simpler voices-in-unison shimmer, matches
   the user's request ("phaser and a chorus"). Updated all parameter names,
   attachments, test harness. T9c now tests chorus audibility and depth effect.
2. **Added TUNER** — non-destructive frequency detection via autocorrelation.
   Displays fundamental Hz and cents offset from equal temperament. Runs on
   gated mono signal, stores result in uiTunerHz / uiTunerCents for editor display.
3. **Reorganized editor UI as a pedalboard:**
   - PHASER (amber) and CHORUS (violet) pedals on a middle strip
   - ECHO and REVERB grouped below them
   - Section headings for each: PHASER, CHORUS, ECHO, REVERB
   - Window size: 980×520 (was 980×560; slightly compressed for layout)
   - All new controls initialize, attach, and position correctly
4. **Updated SPEC.md** to reflect new signal chain: MORPH → PHASER → CHORUS →
   ECHO → REVERB (removed FLANGER, TREMOLO still present but not in user request).
5. **All 22 tests pass**, including new T9c chorus test (audible 3.1 dB, depth
   effective 3.0 dB). Build clean, no regressions.

## Status
- 22/22 bench, soak clean, all targets build. Phaser, chorus, tuner ready.
- Editor pedalboard layout complete, all controls wired and positioned.
- **NOT YET DEPLOYED** — waiting for Corey to ear-pass the new pedals and tuner
  before shipping a new version bump.

## Next
- **EAR PASS with pedalboard + tuner** — Corey needs to load the plugin,
  test phaser/chorus/tuner in a real session with Otto's material, and give
  the go/no-go before v0.3.0 bumps.
- Factory presets (designed from Otto's beta jams; needs a real session pick).
- Measured cabinet IR (method known, no capture session yet).
- Still in scope but deferred: ORION PACK completion (AAX for Pro Tools,
  Windows builds on real hardware).

---

## Side project (not the plugin): `game/`

Corey asked for a browser Team Fortress Classic / 2Fort tribute to host on
Firebase later. It lives entirely in `game/` (plain JS + WebGL, no deps, no
build), with its own README, tests (`cd game && npm test`), and
`firebase.json`. It does not touch the plugin sources, CMake, version or the
plugin README. Branch `claude/team-fortress-classic-game-l8qs5f`, PR #1
**merged to `main`** 2026-09-12 (Corey: "merge it").

Built across sessions: bots with difficulty levels, TF2/Tron skin sets,
mobile touch controls, a Blender/procedural asset pipeline (incl. a generated
Demoman model), a spawn-room video/image screen, a weapon-feel pass (recoil,
hit numbers, spatial audio, footsteps), and **online play** — friends can now
share one match instead of separate bot games. Room codes over Firebase
Realtime Database + anonymous auth, host elected locally (lowest uid
present, no handoff), remote players pose-driven/smoothed rather than
simulated, damage always stays authoritative on the target's own client.
Bots and sentries are off in an online room for now (v1 limitation, not yet
a priority).

## 2026-09-12/13: first real deploy — live, online play working

**The game is live: https://team-fort-4925a.web.app** (Hosting deployed via
the `Deploy game` GitHub Actions workflow, not from this sandbox — it has no
outbound path to Firebase/Google at all, confirmed by a flat 403 on every
attempt). The workflow needs a `FIREBASE_SERVICE_ACCOUNT_2FORT` repo secret
(Corey created it via the Firebase console + GitHub secrets UI — neither
step can be done from here). `game/publish.sh` remains the from-your-own-
machine path; the workflow now also does everything `publish.sh`'s "online
play" step does (create the web app, write `firebase-config.js`, deploy
`database.rules.json`) non-interactively via `GOOGLE_APPLICATION_CREDENTIALS`
instead of an interactive `firebase login` — see `.github/workflows/deploy-game.yml`.

Corey did the two one-time console clicks (enable Realtime Database, enable
Anonymous auth) by hand, as expected — no way around either from a script.

**This surfaced two real bugs that no test had caught**, because this was
genuinely the first time any of this code ran against a real Firebase
project:
1. `auth/admin-restricted-operation` on first connect — the Anonymous
   toggle had been flipped but not actually saved; re-saving it fixed it.
2. `Firebase.Database.set failed: value argument contains undefined` on the
   very first `publishSelf()` — `p.hasFlag` isn't a real `sim.js` field
   (the real state is `p.flag`) and `p.disguiseCls` is only set once a Spy
   has actually disguised, so both are `undefined` on essentially every
   ordinary player. Same bug, second shape in `relayDamage`: fall/burn/
   infection/caltrop damage() calls never pass `dir`/`knock`. Fixed in
   `js/net.js` (default to `null`/`!!p.flag`/`0` instead of forwarding
   `undefined`); added a regression test using a player shaped like the
   *real* `sim.js` Player rather than the old `fakePlayer()` fixture, which
   had accidentally papered over exactly these two fields by setting them
   explicitly. The fake backend's `set()` now rejects nested `undefined`
   the way real Firebase does, so this class of bug is catchable again.

**Corey confirmed room creation now works** after that fix redeployed. Two
real-browser two-player sync (does a remote player actually appear and move
for someone else) is still unverified — that's the next thing to check if
online play gets used for real.

All existing benches (map/sim/difficulty/vfx/audio/net/multiplayer) pass
clean; `net.test.js` needs no server, `multiplayer.test.js` needs
`python3 -m http.server 8099` running first (it does not start one itself).
`test/browser.test.js` and `test/mobile.test.js` fail on a pre-existing,
unrelated `file://` fetch of `screens.json` (fine when served over http,
which is how the game is actually played); `test/feel.test.js` has a
pre-existing flaky wall-clock-timing assertion on the hit-confirmation merge
window. Both verified present on the pre-multiplayer baseline too — not
regressions from the online-play work.

## Same session, continued: Tab bug + bots in online rooms

Corey, live-testing the deploy: holding Tab (scoreboard) for 2+ seconds
"goes nuts". Root cause never reproduced directly (headless Chromium here
doesn't replicate real browsers' pointer-lock quirks), but a real, documented
one explains it exactly: some browsers release Pointer Lock the instant Tab
is held, even with `preventDefault()` — an accessibility guarantee Tab can
never be fully trapped — and `pointerlockchange` reacted to ANY lock loss by
yanking the main menu open mid-match, with WASD still held (no keyup ever
arrives once focus moves) and mouse-look dead. Fixed: if `keys.Tab` is still
down when lock is lost, don't open the menu — silently re-lock on release
instead (`js/game.js`, `relockOnTabRelease`).

**Bots can now join an online room.** Whoever the room currently considers
host simulates every bot (same `BotBrain`/difficulty as single-player) and
publishes their poses over a new `rooms/{code}/bots` node (`net.js`
`publishBots`/`onBotsUpdate`, `database.rules.json`), the same way it
publishes its own pose; everyone else only ever renders them, exactly like a
real remote player (`onlineBotPlayers` map, reusing `applyRemoteState`/
`smoothRemotePlayers`). Damage against a bot has no client of its own to be
authoritative, so it relays to whoever hosts it via a new `relayBotDamage`
(pushed to `hits/{hostUid}` tagged `targetBotId`) instead of the per-uid
`relayDamage`. Host status changing mid-room (the previous host leaves, or a
lower-uid player joins) now re-runs the same sync a settings change would —
previously nothing did, so a newly-promoted host would never have started
filling/publishing bots, and a demoted one would leave its last-published
bots stale in the room forever. Controlled entirely through the existing
Settings panel (Fill teams with bots / Team size / Difficulty) — no new UI —
gated so only the host's toggle does anything; a non-host sees a hint saying
so instead of a control that silently does nothing.

Found and fixed one real regression risk on the way in, not by inspection —
by running the actual multiplayer bench and reading its failures: game.js
had no mechanism at all for host status changing while already connected
(`syncBots()` was only ever called from discrete UI events), so a promoted
host would sit there never filling bots and a demoted one would leave stale
bots behind forever. `test/multiplayer.test.js` gained a dedicated test that
a host ignores its own `publishBots()` echoed back over `onValue` (a real
Firebase quirk the old `onRemoteJoin`/self-uid-skip pattern already handled
for players but bots needed its own guard for) — confirmed it fails cleanly
(14 "bots" instead of 7, a full duplicate set) with that guard removed.

All benches re-verified green after this (map/sim/difficulty/net/
multiplayer/browser/mobile/vfx/audio/feel).

## Same session, continued: sentries in online rooms

Corey: pressing E to build a turret while online did nothing. Sentries were
the deliberately-deferred v1 limitation from the original online-play build.

Turned out simpler than bots to network: a sentry has exactly one natural,
unambiguous owner (whoever built it) — no host election needed at all. Its
owner's own client fully simulates it (same targeting/firing code as
single-player) and publishes it over a new per-uid `rooms/{code}/sentries/
{uid}` node, the same way it already publishes its own pose (`net.js`
`publishSentry`/new `sentries` subscription, keyed exactly like players/
hits/shots — `database.rules.json` reuses the same self-uid-only write
rule). Everyone else only ever renders it: pushed into the same
`game.sentries` array the renderer already iterates uniformly, tagged
`isRemote`, so it draws for free with zero renderer changes. `updateSentries()`
skips `isRemote` entries so nobody but the owner ever runs its AI. Damage
against someone else's sentry relays to its owner (new `relaySentryDamage`,
tagged `targetSentry` on the existing per-uid `hits` channel) instead of
being applied locally — the exact same pattern bots needed for damage, minus
the host indirection. v1-limits repair/upgrade (spanner) to the owner's own
client, since anyone else doing it would just be guessing at health they
aren't actually tracking.

Removed the `!net` gate on the E key entirely — building online now just
works.

Caught a real gap the same way as the bots duplication bug: wrote a test
asserting a *remote* sentry's own `scanT` (its internal AI clock) never
moves locally, since a naive "does it independently damage me" check can
pass by accident depending on unlucky line-of-sight/range in the test
fixture — confirmed it fails cleanly (scanT drifts off 0 immediately) with
the `isRemote` skip in `updateSentries()` removed, catching exactly the
double-simulation bug a range/LOS-dependent assertion could have missed.
Added full `test/net.test.js` coverage of the real `NetRoom` sentry methods
too (publish/relay/leave/disconnect-cleanup) — `test/multiplayer.test.js`
only exercises a hand-written stub, so the actual `net.js` code needed its
own direct tests, same lesson as the bots channel.

All benches re-verified green after this too.

## Same session, continued: real bugs from actual play (Tab, resupply camping)

Corey and his girlfriend played live on separate devices and found two real
bugs.

**Tab kicked you out of the game after ~2 seconds.** Root cause: Tab is a
browser accessibility guarantee (cycles focus) that `preventDefault()` cannot
reliably suppress while pointer lock is active — some browsers intentionally
let it win and drop pointer lock, which reads as "the game exits." Not
fixable by trying harder to trap Tab; rebound the scoreboard key off Tab
entirely, onto Backquote.

**Spawn-room resupply armor could be camped.** Standing on the spawn
resupply bag refilled health/armor every 2 seconds — short enough that
camping it made a player nearly unkillable ("that's kind of cheating").
Bumped `p.resupT = this.time + 2` to `+ 20` in `sim.js`'s `updateItems()`,
matching real TFC's cabinet cooldown. `test/sim.test.js` got a regression
test — and the test itself had a bug worth noting: it first waited only 1
simulated second before checking the cooldown held, which is *less* than
both the old (2s) and new (20s) values, so it would have passed either way.
Fixed to wait 5s (comfortably past the old bug, still short of the real
cooldown), confirmed it now actually fails against the old `+ 2` before
restoring the fix — the lesson from T12 applied to game code: a test that
can't fail isn't testing anything.

All benches re-verified green (one pre-existing `vfx.test.js` launcher
pixel-diff flake reproduced identically on the unmodified baseline via
`git stash` — not a regression, left alone).

## Same session, continued: map-selection infrastructure

Corey asked for 10 new maps (5 based on real TFC maps, 5 original with
"wild names"). The game had zero map-selection infrastructure — it was
hardwired to exactly one map (2fort) — so that had to be built first.
Flagged the scope to Corey up front: this is closer to 10 level-design
passes than a content add, building infra first and landing maps
incrementally rather than disappearing for one giant drop.

Added `js/maps.js`: a registry (`MAPS` id -> `{id, name, desc, build}`,
`MAP_ORDER`, `DEFAULT_MAP_ID`). `Game()` (`sim.js`) now takes an optional
`mapId` and resolves it through the registry instead of calling
`map2fort.js`'s `buildMap()` directly. A new "Map" main-menu entry lists
every registered map and switches by reloading the page (a map change is a
whole new `World`/waypoint graph — not something worth hot-swapping into a
running match) — locked out while connected online, since map choice isn't
synced between players yet (v1 limitation, surfaced as an in-menu hint).

The interesting part is `test/map.test.js`: kept the original 2fort-specific
hardcoded route checks (exact node names, specific sightlines) but added a
map-agnostic pass that loops every id in `MAP_ORDER`, builds it, and checks
mesh sanity, full waypoint-graph connectivity, and — using a new
`nearestNode()`/Dijkstra `pathById()` plus the existing physics-based
`walk()` simulator — that each team can actually walk spawn -> enemy flag ->
home capture zone. It's driven only by `data.spawns[team]` /
`data.flags[team].home` / `data.caps[team].pos`, never a hardcoded node
name, so **every future map added to `MAP_ORDER` gets full
walkability/reachability testing for free**, zero test-file changes needed.
This was built deliberately before any new map content, so each of the 10
upcoming maps gets verified the same way.

Verified: full `npm test` + `test:browser` (new map-menu regression test:
lists every registered map, currently-loaded map is a real registered id)
+ `test:net` + `test:multiplayer` + `test:vfx` + `test:feel` + `test:audio`
all green; `test:mobile` had one flaky "left stick" distance assertion that
passed clean on immediate re-run (same flake shape as the vfx one above,
not a regression). Committed and deployed via the "Deploy game" Actions
workflow. Only one map (2fort) is registered so far — this was the
infrastructure pass; the 10 new maps (5 TFC-inspired, 5 original "wild"
names) come next, landed incrementally.

## Same session, continued: Warpath (map 1 of 10) — and a real browser-only bug

First new map: Warpath, an open no-man's-land trench-war bunker map (no
water, no basement, unlike 2Fort). Extracted `js/mapkit.js`
(`mirrorBox`/`mirrorPt`/`finalizeGraph`/`newMapData`) out of `map2fort.js`
first, once a second map made the duplication real; re-verified `map2fort.js`
behavior-identical against it before building on top.

Caught a real, serious bug this way: **in the browser, a plain `<script>`
tag has no per-file module scope** (unlike Node's `require()`, which
`test/map.test.js` runs under and so never saw this). Every map file's
browser-path export was doing `Object.assign(window, {buildMap, ...})` —
so with two map files loaded, whichever `<script>` tag ran LAST silently
won `window.buildMap`, and `js/maps.js`'s registry (which reads
`map2fort.buildMap` / `mapwarpath.buildMap` — both literally `window` in
the browser) ended up with **both** `'2fort'` and `'warpath'` pointing at
Warpath's build function. `test/browser.test.js`'s screens-in-spawn-room
check caught it immediately (2Fort has screens, "Warpath-pretending-to-be-
2Fort" doesn't). Fixed by giving every map after `map2fort.js` its own
`MAP_<ID>` global (`root.MAP_WARPATH = {buildMap}`) instead of the bare
name — **this is now the required pattern for every future map file**,
documented in `js/maps.js`'s header comment. `map2fort.js` itself keeps its
original bare-global export unchanged, since `sim.js`/`bots.js`/`game.js`
already depend on reading `BLUE`/`RED`/`TEAM_NAMES` that way.

The other real lesson was gameplay, not code: Warpath's first open-field
layout produced **~0 captures in 10 five-minute bot soaks** (2Fort gets
9/10). Root cause — both teams' front doors/halls/flag rooms sit on the
map's x=0 centreline, and the first version's single midfield gap was ALSO
at x=0, so the two lined up into one dead-straight, uninterrupted sniping
lane door-to-door across the whole map. No amount of "add more cover
blocks" fixed it; what worked was moving the crossing gaps off-centre (so
crossing always costs a few metres of lateral exposure) and giving the flag
room a second entrance (a flag room with only one way in is effectively
unattackable by 5 bots at once, same lesson 2Fort's 3 flag-room entrances
already encode). Ended at 4/10 five-minute soaks scoring locally, 2/6 on
`test/sim.test.js`'s lighter regression sweep — same bar 2Fort itself
has to clear (`Math.ceil(seeds/3)`), just thinner margin. Generalized
`test/sim.test.js`'s bot-soak capturability check to run against every
OTHER registered map too (fewer seeds, to keep the suite fast) specifically
so this class of bug — a map that LOOKS fine (mesh builds, nodes are
standable, a scripted walk succeeds) but that real bot play essentially
never captures on — gets caught automatically for every future map, not
just re-discovered by hand each time.

Template for the remaining 9 maps, learned the hard way here: prefer
indoor/corridor-heavy layouts (like 2Fort) over big open fields — sightline
control is what makes a map capturable against bots, and enclosed
buildings give you that for free where open ground needs deliberate,
iterated work to earn it. Every flag room needs 2+ entrances. Any
map-spanning chokepoint must NOT sit on the same axis as both team's front
doors. Run the bot-soak check early during authoring, not just at the end.

Full regression suite (`npm test`, `test:browser`, `test:net`,
`test:multiplayer`, `test:mobile`) green. Committed and deployed.

## Same session, continued: the remaining 9 maps, and the finished set of 10

Built the rest of the requested maps: `js/mapwell.js`, `js/maprock2.js`,
`js/mapcasbah.js`, `js/mapbadlands.js` (5 TFC-inspired maps total with
Warpath — real TFC names, reskinned) and `js/mapthunderdome.js`,
`js/mapghosttown.js`, `js/mapfrostbite.js`, `js/mapneonsprawl.js`,
`js/mapscrapyard.js` (5 original "wild"-named maps: a gladiatorial arena,
an abandoned frontier town, a frozen keep, a cyberpunk sprawl, a rusted
junkyard). 10 new maps total, plus the original 2Fort — 11 in the
in-game Map menu.

**Well caught a second real bug, worse than the sightline one:** its
first "three corridors" were only doors in the flagroom's wall plus
matching gaps in the hub's wall — nothing filled the space BETWEEN the
three lanes, so the whole 17.5 m stretch was one continuous open field
with waypoint names implying three separate tunnels. Explains why it
took real tuning to get capturing: added actual dividing walls between
lanes, then (once real walls made each lane an uninterrupted shooting
gallery) a cover block at two points down each one. Landed at 4/10 local
soak seeds, 2/6 on the regression bar.

Once Well's skeleton was genuinely proven (real walls, real cover, a
divided flag room, a divided hub), Rock2 and Casbah **reused it with
Well's exact internal proportions**, changing only materials/theme —
both landed on the identical capture numbers with zero tuning, which is
the actual confirmation the skeleton generalizes rather than being a
one-off fluke. Badlands and all 5 wild maps followed the same pattern:
same geometry, different palette (Thunderdome added a few extra
decorative ceiling lights and measurably nudged its own capture rate —
2/10 instead of 4/10 — a reminder that under a fixed PRNG seed per
`test/sim.test.js`'s own note, even small unrelated geometry changes
shift which trajectory a match takes; the rest kept zero extra geometry
and landed exactly on 4/10 / 2/6).

**The reusable skeleton**, if a future map needs one: a mirrored fort
per team (spawn -> hallway -> a flag room with 2 pillars breaking up its
width, `flag`/`flagroom_a`/`flagroom_c` node names required by
`bots.js`'s engineer AI) opening through a divided wall into three
parallel lanes (walls BETWEEN lanes, not just doors that happen to
line up — the Well lesson), each lane broken by a cover block at two
points so it's never an uninterrupted shot, converging on a shared
central hub (also internally divided by pillars, never one open room
over ~8 m) linked by a single `hub_mid` node. `js/maps.js` documents the
one browser-only gotcha: every map after `map2fort.js` needs its own
`root.MAP_<ID>` global, never the bare `buildMap` name a plain
`<script>` tag would collide on.

Every map verified individually: `test/map.test.js`'s generic pass
(mesh builds, every node standable, full graph connectivity, a
physics-simulated walk of the whole spawn -> enemy flag -> home capture
loop for both teams) plus a bot-soak capturability check
(`test/sim.test.js`, generalized earlier to run against every
non-default map). Full regression suite green after every single map,
not just at the end. All 10 committed and deployed via the "Deploy game"
Actions workflow, one at a time, as promised at the start of this
map-building arc rather than as one giant drop.

This closes out Corey's original request in full: map-selection
infrastructure, 5 TFC-inspired maps, 5 original wild-named maps.

## Same session, continued: a real deploy bug, and two new game modes

**First, a real mistake caught by the user, not by me.** Corey said "let's
go play it" then "there is no map option" — every "Deploy game" trigger
this whole session had been firing the workflow's `workflow_dispatch`
without an explicit `inputs.channel`, so it silently used the workflow's
own default (`preview`), not `live`. Every single deploy all session —
the Tab/resupply fix, all 10 maps — had actually been going to a
throwaway `preview-N` Firebase Hosting channel, never to
`team-fort-4925a.web.app`. The live site had been running old code the
entire time. Fixed by re-triggering with `inputs: {channel: 'live'}`
explicitly and confirming via the job logs ("Deploying to production
site" / "Production deploy succeeded" / `team-fort-4925a.web.app`) —
this is now the required form for every future deploy of this workflow,
not just `workflow_id` + `ref`.

**Then, two new game modes**, added alongside the existing CTF:
`js/modes.js` (a registry mirroring `js/maps.js`) plus a Mode menu next
to the Map menu. Researched the architecture first (`Game`'s update
loop, round/score/win-condition machinery, how deep the 2-team
assumption runs) before writing anything — confirmed a true individual
free-for-all would be a large rewrite (mirrored map geometry, team-
indexed everything), so asked Corey directly and he confirmed
team-based elimination ("last team standing") over FFA.

- **Team Deathmatch**: no flag; `Game.kill()` now adds to `this.score`
  as a running kill tally when `mode === 'tdm'`. Real 10-minute clock
  (`roundLength` defaults to 600s for this mode only). The actual point
  of "10 minutes then map change" — the game auto-advances to a
  different random map on its own once the round ends, by reusing the
  exact `settings.mapId` + `location.reload()` mechanism the Map menu
  already used, rather than building in-place world-rebuild support.
- **Elimination**: one life per class. `CLASS_ORDER` (already existed in
  `defs.js`, 9 classes) drives a fixed rotation — `Player.spawn()`
  auto-advances to the next unused class on every life after the first,
  `Game.kill()` tracks used classes and sets a new `p.eliminated` flag
  once all nine are spent (excluded from the update loop's auto-respawn
  check, so they stay down). `Game.checkEliminationWin()` ends the round
  once a whole team has no non-eliminated player left.
- **bots.js**: the CTF-only goal-selection block (chase/defend/escort
  the flag) is skipped entirely outside CTF; TDM/elimination bots roam
  the map's own defense/sniper-spot nodes, pushing toward the enemy flag
  room node half the time. Caught a real bug this way, the session's
  running theme: Warpath's defense/sniper nodes are all inside its own
  base, so both sides just patrolled in place — 0 kills in a 3-minute
  soak. Fixed generally rather than just patched for Warpath, since
  every map already guarantees an enemy `'flag'` node exists (bots.js's
  CTF logic already requires it) — so it's a fix for every current and
  future map, not a one-off.

New `test/modes.test.js`: TDM's kill-tally scoring with an explicit
sum-matches-kills assertion (not just "no crash"), elimination's full
class-rotation → all-nine-spent → eliminated → team-win chain with
real assertions, and a bot-soak sanity sweep across every registered map
for both modes — this last one is what caught the Warpath bug. Added to
`npm test`. `test/browser.test.js` got a mode-menu regression test
mirroring the map-menu one, plus a manual in-browser smoke pass (forced
deaths through the dead/eliminated overlay and the end screen) confirmed
zero console errors on either new mode. Full regression suite green
(two known-flaky tests — the vfx launcher pixel-diff, feel's same-tick
damage-number merge — both reproduced their established flake pattern:
failed once, passed clean on immediate re-run, unrelated to this
change). Committed, and this time actually deployed to the live channel.
