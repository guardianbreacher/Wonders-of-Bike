# Changelog

Versions follow [Semantic Versioning](https://semver.org): while the app is pre-1.0,
the middle number goes up for new features and the last number for fixes.
Each release is a git tag (`v0.3.0`) and matches `versionName` in `app/build.gradle` and `build.sh`;
`versionCode` goes up by one every release so Android accepts the upgrade.

## [0.17.4] - 2026-12-07
### Changed
- Web: the Video mode sample is now *His Girl Friday* (1940, archive.org, CC0) instead of *The General*.
  It plays archive.org's H.264 .mp4 copy, and goes straight to that file if the archive.org lookup is blocked.

## [0.17.3] - 2026-12-07
### Removed
- Web demo: the "Install as an app" button. The browser's own install option still works.

## [0.17.2] - 2026-12-06
### Changed
- New logo from Phil (orange figure in a heart and circle) everywhere: Peloton app icon, web favicon, header,
  Start ride card, panel headings, footer and home-screen icons.

## [0.17.1] - 2026-12-06
### Changed
- Retro display: no pause button on the video any more.
- Full display: the volume button now sits just to the right of the pause button (web and Android).

## [0.17.0] - 2026-12-06
### Changed
- The RetroWDW display is now called **Retro** (web and Android). It is still the default.
- The **Full** display now uses the Retro look: an orange bar with white caps text, with every tile and the sliders.
  Tiles turn green on target and red off it, as before.
- Display choices are now Retro, Full and Hidden. Anyone who had Minimal saved gets Retro.
### Added
- A **Calories** tile in the Full display (web and Android; Android can hide it in Settings).
### Fixed
- Web: 0.16.3 stopped saved settings (sound, workout, classes and others) from loading. Fixed.

## [0.16.3] - 2026-12-06
### Fixed
- Web: every visit now opens in the RetroWDW display. Before, a display picked earlier (for example by tapping the
  video, which switches displays) was remembered and replaced the default.

## [0.16.2] - 2026-12-06
### Added
- Age, weight and sex for calories (web: "You (for calories)" in Workout options; Android: Settings). Defaults are an
  average U.S. man: 199 lb (CDC FastStats, NHANES Aug 2021–Aug 2023) and age 39 (Census: U.S. median age 39.4 in 2025;
  the Census page gives no men-only figure).
### Changed
- Calories: with a heart-rate monitor, the Keytel et al. (2005) formula (heart rate, age, weight, sex). Without one,
  a bike uses the work done (about 1 kcal per kJ) and a treadmill uses the ACSM walking equation with your weight.

## [0.16.1] - 2026-12-06
### Fixed
- Web: the Start ride button's play symbol was drawn by iPhone as a grey emoji box. It is now a plain white triangle.

## [0.16.0] - 2026-12-06
### Changed
- Renamed the app to **Wonders of Cardio** everywhere: app name, web app, APK `WondersOfCardio.apk`, preview
  `wonders-of-cardio-preview.html`, bundle, source zip, project folder, and the web link
  https://guardianbreacher.github.io/Wonders-of-Cardio/ (live once the GitHub project is renamed). The shared video
  folder is now `/sdcard/WondersOfCardio/`; the older `WondersOfExercise`, `WondersOfBike` and `PedalTrails` folders
  are still read. The Android package stays `com.pedaltrails`, so updates install over older versions.
- New logo (Phil's heart-and-figure graphic) everywhere: Android icons, home screen, web tab/install icons, header,
  start screen, panel headings and footer. The original is in `art/`.
### Added
- **RetroWDW** display, now the default (web and Android): a 90s exercise-video style banner along the bottom of the
  video, orange with big white caps: speed in miles per hour and calories burned, plus the target during a class.
  Bike speed is the road speed your watts would give outdoors; calories are estimated (about 1 kcal per kJ of work
  on a bike; the ACSM walking equation for a 75 kg walker on a treadmill). Tap the video to cycle RetroWDW → Full →
  Minimal → Hidden.

## [0.15.3] - 2026-12-06
### Changed
- Web, treadmill: incline now works like resistance. At the same belt speed a steeper incline plays the video faster,
  using the effort-equivalent flat pace from the ACSM walking equation (pace × (1 + 18 × grade)): at 3 mph,
  3% ≈ 1.5×, 5% ≈ 1.9×, 8% ≈ 2.4×.
- Web: Scenic ride's top speed defaults to 3× (was 2×). YouTube itself tops out at 2×.

## [0.15.2] - 2026-12-06
### Added
- Web, treadmill mode: an **Incline** slider (0–15%) under the belt-speed slider. It shows in the Incline tile;
  a Bluetooth treadmill's own incline takes over when connected. Video speed still follows belt speed only.

## [0.15.1] - 2026-12-06
### Changed
- Web: the play/pause and speaker buttons on the video are now round orange buttons with white icons, to match the logo.

## [0.15.0] - 2026-12-06
### Changed
- Web demo recolored to match the logo: orange and white throughout (header, panels, buttons, sliders, install colors).
- The logo is bigger and in more places: header, a start screen over the video, both panel headings and the footer.
### Fixed
- iPhone: Start ride now starts the video. The preset link loads (paused) as soon as the page opens, and the tap
  itself starts playback, which iPhone requires. The start screen stays until the video is actually playing, so a
  blocked start can simply be tapped again, and it shows loading or error messages.

## [0.14.3] - 2026-12-06
### Fixed
- Web: phones could keep showing an older copy of the page. The app now checks for a new version on every visit and
  reloads once when one arrives. The version number shows in the header so you can tell which one you have.
- Web: if a video doesn't start within 15 seconds of pressing Start ride, the button comes back.

## [0.14.2] - 2026-12-06
### Added
- Web: a big **Start ride** button on the video. It loads the sample (or your link), sets the sliders for exactly
  normal speed (80 rpm with the resistance that gives the "normal speed" watts; or the normal-speed rpm in cadence
  mode; or 3 mph on a treadmill) and starts playing, so whoever you share it with only has to move the slider.
### Changed
- Web: defaults are Scenic ride mode and Free ride. Saved settings start fresh once with this version.
- Web: the Full display's volume is now a small, faint speaker icon; tap it for a short slider that hides itself
  after 3 seconds. The "Pedaling: on-screen" label is gone from the video.

## [0.14.1] - 2026-12-06
### Changed
- New logo (Phil's own graphic): Android launcher icon at every size and on the home screen header, web tab icon,
  install icons (including a maskable one and an iPhone home-screen icon) and the page header. The original is in `art/`.

## [0.14.0] - 2026-12-06
### Changed
- Renamed the app to **Wonders of Exercise** everywhere (it now covers bikes and treadmills): app name, web app,
  APK `WondersOfExercise.apk`, preview `wonders-of-exercise-preview.html`, bundle, and the GitHub project and web link
  https://guardianbreacher.github.io/Wonders-of-Exercise/. The shared video folder is now `/sdcard/WondersOfExercise/`;
  the older `/sdcard/WondersOfBike/` and `/sdcard/PedalTrails/` are still read. The Android package stays
  `com.pedaltrails`, so updates install over older versions.
- Coaching is no longer a big pop-up over the video. It is a "Coach" tile in the metrics row (the section, the target
  range with ▲/▼/✓, and what's next), green when you're on target and red when you're not. Cadence and resistance
  tiles use the same green/red. Minimal tints its line the same way. Hidden shows only a small, short note at the
  bottom when you drift off target for a couple of seconds, when a new section starts, and when you're back on target.
- Web demo layout: a short summary, then **1. Workout options** (equipment, exercise style) and **2. Video options**
  (video source with **Scenic ride mode** / **Video mode** side by side above the link and file fields, mode
  settings, display). With no video of your own loaded, each mode loads its sample.
### Added
- Play/pause button on the video (Full: next to the scrub bar; Minimal: bottom-right corner; also under the video in
  the web demo, and the K key). Pausing stops the video while you keep pedaling, and ride time keeps counting.

## [0.13.0] - 2026-12-06
### Added (web app)
- Treadmill mode: video speed follows belt speed (walk at the filmed pace for 1×). Sources: Reality Runner
  in gamepad mode (Gamepad API), Reality Runner V2 over USB (Web Serial, their public Community API),
  Bluetooth FTMS treadmills (speed, incline), or an on-screen belt-speed slider.
- Interval classes, zone rides and the coach work on treadmills, with targets in mph.

## [0.12.0] - 2026-12-06
### Changed
- Video speed now follows **power (watts)** by default, so resistance counts, using road physics
  (rolling resistance plus air drag) like a bike game. Bikes that report watts are used directly; otherwise
  watts are estimated from cadence and resistance (a rough Peloton-like curve, marked "est.").
  "Cadence only" is still available. Very slow pedaling still fades into frame-by-frame.
- Web app: cadence and resistance sliders sit right under the video, with live watts and video speed,
  so phones don't need to scroll. Smaller header on phones.
### Added
- Two samples: a scenic ride (speed follows your effort) and a movie at normal speed
  (The General, 1926, from archive.org; plays at 1× while you pedal in your zone).

## [0.11.0] - 2026-12-06
### Added (Android / Peloton app)
- The 0.10 web features: Easy / Medium / Hard interval classes fitted to the video, class length with a
  "Pick a class" screen and a "Next: Class N" button at the end, the spin-class coach in zone rides,
  a video position bar in the Full display, and Settings → Full display shows (hide ride time or any metric).
- "Interval workout" is now "Interval class".

## [0.10.0] - 2026-12-06
### Added (web app)
- Interval classes with Easy / Medium / Hard intensity, fitted to the length of the video.
- Class length: long videos split into Class 1, Class 2... (video time), or ride the whole video; Free ride is still there.
- Zone rides in a class work like a spin class: an on-screen coach says faster / ease off / hold,
  shows the resistance target and counts down to the next section.
- A video position slider, in the panel and in the Full display, to skip intros or rewind.
- Show or hide each metric in the Full display (ride time included); the strip resizes to fit.
- The sample link is now a scenic YouTube ride.

## [0.9.0] - 2026-12-06
### Added
- A small volume slider in the Full display, in the web app and the Android app (replaces the Vol −/+ buttons).
### Fixed
- Web app: overlay text no longer blocks taps on the display's controls.

## [0.8.0] - 2026-12-06
### Changed
- Web app: the Full display is now a compact strip along the bottom of the video instead of covering most of it.
  On phones the labels shorten (RPM, RES, WATTS, HR...).
### Added
- Web app: a resistance slider under the cadence slider, with a Clear button (used when the bike can't send resistance).

## [0.7.2] - 2026-12-05
### Added
- The web app is live at https://guardianbreacher.github.io/Wonders-of-Bike/ (GitHub Pages).
### Fixed
- Links to the hosted app use the site's real capitalization.

## [0.7.1] - 2026-12-05
### Added
- Web app: the Skeleton Dance sample link is filled in, with a one-tap "Ride the sample" button.
- Web app: a link after `#` in the address opens straight away (e.g. `.../wonders-of-bike/#https://archive.org/details/...`).
### Fixed
- Web app: links were refused on any real web address (the check only allowed local files), which would have
  broken the GitHub Pages site. Now only Claude's previews are treated as blocked, and any other page that
  blocks outside videos is detected and explained instead of failing silently.
- Web app: the help text still named the old pedal-trails-preview.html file.

## [0.7.0] - 2026-12-05
### Added
- Echelon bikes (their own Bluetooth format): cadence and resistance, in the app and the browser.
  Bikes with Echelon's 2025 firmware lock are recognised and the app says it can't read them.
- Keiser M3i / M3 bikes, which broadcast instead of pairing: cadence, power, gear and heart rate.
  The Android app reads them directly; browsers need Chrome's experimental Web Bluetooth flag.
- A "Which Bluetooth bikes work" list in the README.
### Changed
- Bluetooth scanning finds every bike or sensor the app can read, including brand bikes, not only standard ones.
- "Bluetooth sensor" is now "Bluetooth bike or sensor".

## [0.6.0] - 2026-12-05
### Changed
- Renamed the app to **Wonders of Bike** (launcher name, screens, web app, APK file `WondersOfBike.apk`).
  The Android package stays `com.pedaltrails`, so it installs over earlier versions and keeps your settings.
- The shared video folder is now `/sdcard/WondersOfBike/`; the old `/sdcard/PedalTrails/` is still read.
- The web app's YouTube and link messages point to the hosted address,
  https://guardianbreacher.github.io/wonders-of-bike/.
### Fixed
- The APK now reports its real version (earlier builds said 0.1.0 / code 1 because the manifest overrode the build script).

## [0.5.0] - 2026-12-05
### Added
- Heart rate: Bluetooth heart-rate straps and watches (APK and web), or heart rate passed through by FTMS bikes.
  Shown on the display and in the ride summary.
- Resistance on the web display (from FTMS bikes, or typed in), with resistance targets in interval workouts.
- Resistance and heart rate in the Minimal display line.
- The web app is installable (PWA): manifest, icons and an offline cache; an "Install as an app" button.
- Platform guide for Windows, Mac, Raspberry Pi/Linux, Android and iPhone.
### Changed
- YouTube in the web app: our own embed iframe with an explicit referrer policy, and plain-language
  messages for error 153 (no web address, or the browser hides the referrer).

## [0.4.0] - 2026-12-05
### Added
- YouTube links play through YouTube's official embedded player (bike app; preview only when served from localhost).
  Speed snaps to YouTube's rates (usually 0.25×–2×); no frame stepping.
- Frame-by-frame stepping when pedaling very slowly (below 0.25× speed), on by default.
- Volume control: Settings → Video volume, Vol −/+ on the ride screen, tablet volume buttons (bike app);
  volume slider and arrow keys (preview).
### Changed
- "Stop below" now defaults to 3 rpm (was 20) so slow pedaling keeps the trail moving.
- Bluetooth crank sensors keep reporting cadence down to about 8 rpm.

## [0.3.0] - 2026-12-05
### Added
- Ride style chooser: Outdoor ride (speed follows pedaling) or Zone ride (plays only in your rpm range).
- Speed-link slider with a live example of the speed you'll get at each cadence (preview).
- On-screen display modes: Full, Minimal (default, one small line) and Hidden. Tap the video to switch.
### Changed
- Quieter, see-through tiles in the Full display.
### Fixed
- Preview stayed muted after the browser blocked autoplay sound; any tap now turns sound on.

## [0.2.0] - 2026-12-05
### Added
- Online videos: archive.org item pages, Plex "View XML" links, direct .mp4/.webm/.mkv/.m3u8 links.
- Share / Open-with from other apps; saved links on the home screen.
- "Only in my zone" playback modes.
- Browser preview page.

## [0.1.0] - 2026-12-05
### Added
- First release: video speed follows cadence, Peloton sensor reader, Bluetooth FTMS/CSC/CPS fallback,
  on-screen control, interval workouts, courses.json, ride summary.
