# Wonders of Cardio

An Android app for a Peloton bike (or any Android tablet) that plays your own
walking video of a park or nature trail and ties its playback speed to your
pedaling. Pedal faster and the trail moves faster. Stop and the trail glides to a stop.
Exercise courses add segments with cadence and resistance targets on top.

It's inspired by the "ride through real places" exercise-bike idea. It uses no
names, art, music or other material from any theme park.

- Web app: https://guardianbreacher.github.io/Wonders-of-Cardio/ (install it from the browser as an app)
- `WondersOfCardio.apk`: ready to install (version 0.17.2, debug-signed)
- `web/index.html` (also `wonders-of-cardio-preview.html`): a browser version for trying rides on a computer
- `app/src/main/java/com/pedaltrails/`: source code (plain Java, no extra libraries)
- `build.sh`: builds the APK on Linux without Android Studio
- `build.gradle`, `settings.gradle`, `app/build.gradle`: open the folder in Android Studio instead

---

## Where it runs

There are two versions with the same ride logic:
- **The Android app (APK)**, for the Peloton and other Android devices. It's the only one that can read
  the Peloton's own sensors.
- **The web app** (`web/`), for everything else. Open it in a browser and install it like an app:
  in Chrome or Edge, use the **Install as an app** button or the install icon in the address bar.
  On an iPhone, use Safari's **Share → Add to Home Screen**. Once installed it works offline. YouTube needs the
  web app to be served from a real **https** web address, such as GitHub Pages. Opened as a plain file, YouTube
  shows "Error 153".

| Device | Use | Bluetooth sensors (cadence, heart rate) |
|---|---|---|
| Peloton Bike / Bike+ | APK | Peloton's own sensors, plus Bluetooth |
| Android phone or tablet | APK, or the web app in Chrome | Yes |
| Windows, Mac, Chromebook | Web app in Chrome or Edge | Yes |
| Raspberry Pi / Linux | Web app in Chromium | Only after turning on `chrome://flags/#enable-experimental-web-platform-features` |
| iPhone / iPad | Web app in Safari | No. Safari has no Web Bluetooth, so pedal with the on-screen controls. The third-party Bluefy browser adds Web Bluetooth (untested). |

Web Bluetooth support is from the [Web Bluetooth implementation status](https://github.com/WebBluetoothCG/web-bluetooth/blob/main/implementation-status.md), checked December 2026.

**Heart rate** comes from any standard Bluetooth chest strap, arm band or watch that broadcasts heart rate,
or from a smart bike that passes it along. In the APK, pair it under *Settings → Heart rate monitor*. In the web
app, use the **Heart rate monitor** button. **Resistance** comes from the Peloton or an FTMS smart bike. In the web
app you can also type it in if your bike can't send it.

## 1. Put it on the Peloton (sideloading)

You need a computer, a **USB-C cable that carries data** (not only charging), and
Google's free **Android SDK Platform Tools** (`adb`):
<https://developer.android.com/tools/releases/platform-tools>

1. **Turn on developer mode on the Peloton.** Tap the three-dot menu at the bottom right,
   then **Device Settings → About Tablet** (on some versions **System → About tablet**).
   Tap **Build number** 7 times until it says you're a developer.
2. Go back. Open **Developer options** and turn on **USB debugging**.
3. Plug the cable into the USB-C port on the back of the Peloton screen and into the computer.
   Run:
   ```
   adb devices
   ```
   Tap **Allow** on the Peloton screen (tick "Always allow from this computer").
   Run `adb devices` again; the Peloton should be listed as `device`.
4. Install the app:
   ```
   adb install -r WondersOfCardio.apk
   ```
5. Start it once, so it makes its video folder:
   ```
   adb shell am start -n com.pedaltrails/.MainActivity
   ```
6. Copy your trail video(s) over:
   ```
   adb push nature_trail.mp4 /sdcard/Android/data/com.pedaltrails/files/
   ```
   Tap **Refresh** in the app and the video appears.

**Opening the app later.** Peloton's home screen doesn't list sideloaded apps. You can:
- run the `adb shell am start ...` command above, or
- sideload a simple Android launcher app and choose it when you press the Peloton
  logo/home button (this is how most people do it), then open Wonders of Cardio from there.

**No cable after the first time (optional).** With the cable plugged in, run
`adb tcpip 5555`. Unplug it, find the Peloton's Wi-Fi IP address in its settings, and run
`adb connect <that-ip>:5555`. After that, `adb install` and `adb push` work over Wi-Fi
until the bike restarts.

**Things to know**
- A Peloton software update can remove sideloaded apps or switch developer mode off.
  If that happens, repeat the steps. A factory reset removes everything.
- `adb uninstall com.pedaltrails` also deletes the videos in the app's folder.
  To keep them, put videos in `/sdcard/WondersOfCardio/` instead (the app asks for storage permission to read it).
- Sideloading isn't supported by Peloton. Do it at your own risk.

## 2. Where the cadence comes from

The app picks automatically. You can choose under **Settings → Cadence source**.

| Source | Works on | Notes |
|---|---|---|
| **Peloton bike** | Original Bike and Bike+ | Reads cadence, output and resistance from the bike's own sensors. Peloton doesn't document this. See the warning below. |
| **Bluetooth bike or sensor** | Any tablet | Smart bikes and trainers (FTMS), Echelon and Keiser M3 bikes, power meters (CPS) and cadence sensors (CSC). A ~$25 crank-arm cadence pod works on any bike. **Settings → Find sensors**. See the bike list below. |
| **On-screen buttons** | Anything | Stop / −10 / +10 / Easy / Cruise / Fast buttons. Good for testing at a desk, and the automatic fallback. |

### Treadmills (web app, 0.13)

Pick **Treadmill** under *2. Move*. The video plays at normal speed when you walk at the pace you filmed
(3 mph by default) and speeds up or slows down with the belt. Interval classes and zone rides work too, with
targets in mph.

- **Reality Runner** (a sensor for manual treadmills, [realityrunner.com](https://www.realityrunner.com/)):
  - *Gamepad mode* (recommended): leave the sensor in its gamepad (Xinput) mode and press **Gamepad mode**.
    The stick's forward amount × "Full stick equals" (default 8 mph) gives the belt speed.
  - *USB*: plug in a Reality Runner **V2**, close the Reality Runner desktop app, and press **Reality Runner (USB)**.
    This uses Reality Runner's public Community API (USB serial, vendor 0x1717 / product 0x0202). On Linux your
    user may need to be in the `dialout` group to open the port.
  - Both report a stick value shaped by your Reality Runner speed curve, not true belt speed, so set
    "Full stick equals" to match how fast full stick feels.
- **Bluetooth treadmills** that use the standard FTMS format: press **Bluetooth treadmill** (speed and incline).
- No sensor: drag the **Belt speed** slider under the video.

Runs in Chrome or Edge on Windows and Linux (Web Serial needs Chrome/Edge 89+; Safari can't do USB or Bluetooth).
None of the treadmill paths has been tested with real hardware yet.

### Which Bluetooth bikes work

Most bikes made in the last few years speak a standard Bluetooth format, and those all work. A few brands use
their own format, and some lock it. This is the honest list. **None of these has been tested on a real bike yet.**

| Bike | Works? | What you get |
|---|---|---|
| Any bike or trainer with **Bluetooth FTMS**. Look for "FTMS" or "works with Zwift over Bluetooth" in its specs. Checked: Stages SB20 (Stages support page); Schwinn IC4 / IC8 and Bowflex C6 (connect to Zwift over Bluetooth, per Bowflex and Zwift's forum) | Yes | Cadence, power, usually resistance, sometimes heart rate |
| Bikes that send **standard Bluetooth power or cadence** (CPS / CSC), for example the Concept2 BikeErg (per Concept2's firmware notes) | Yes | Cadence, power if sent |
| **Keiser M3i / M3** (broadcasts, never pairs) | Android app: yes. Browser: only with Chrome's experimental flag (chrome://flags/#enable-experimental-web-platform-features) | Cadence, power, gear, heart rate |
| **Echelon** bikes on firmware from before July 2025 | Yes | Cadence and resistance (Echelon doesn't send power) |
| **Echelon** bikes updated since July 2025 | **No.** Echelon's firmware added an authentication lock for other apps. The app tells you when it sees this. | Use a clip-on cadence sensor |
| **Peloton** on its own tablet | Yes, through the Peloton option above (not Bluetooth; Peloton bikes don't broadcast) | Cadence, output, resistance |
| Peloton or another bike through a **bridge** that re-broadcasts it as FTMS (for example the QZ app) | Yes, as an FTMS bike | Whatever the bridge sends |
| **NordicTrack / ProForm** (iFit) bikes | Not directly. iFit uses its own unpublished format. Use a bridge such as QZ, or a cadence sensor. | |
| Old bikes with no Bluetooth, or with ANT+ only (some Life Fitness / ICG bikes, for example) | Not directly. Add a Bluetooth cadence sensor. | Cadence |

Bike lists come from manufacturer support pages, Zwift's forum and the open-source QZ (qdomyos-zwift) project's compatibility notes. Models not named here may still work: what matters is the format the bike sends.
The Echelon lock is reported by [404 Media (Aug 27, 2025)](https://404media.co/developer-unlocks-newly-enshittified-echelon-exercise-bikes-but-cant-legally-release-his-software/).
The Echelon and Keiser formats come from a single open-source project.

**About the Peloton sensors.** There is no official API. The app uses the same method
as the open-source [Grupetto](https://github.com/doudar/grupetto) project (still
maintained, last updated November 30, 2026). It connects to the bike's internal sensor
service (`com.onepeloton.affernetservice`) and reads the same data Peloton's own app
reads. Grupetto's author says this "relies on undocumented interfaces that are subject
to change with any update." Some websites say sideloaded apps can't read Peloton's
sensors at all. Grupetto shows that they can, at least for now. **This part has not been
tested on a real bike yet.** If it doesn't connect within about 12 seconds, the ride
switches to the on-screen buttons and tells you why.
To check it, open **Settings → Show live sensor readings** and pedal.
The **About this device** section shows your model and Android version, which help if it needs a fix.

## 3. Videos from anywhere

Besides files on the bike, the app plays online videos. Tap **Add an online video** on the home
screen and paste a link, or use **Share** / **Open with → Wonders of Cardio** from another app.

| Link | What happens |
|---|---|
| **archive.org item page**, e.g. `https://archive.org/details/the-skeleton-dance_1929` | The app looks up the item's files and picks one. It uses the original if its bitrate is under 12 Mbps, otherwise archive.org's lighter H.264 copy. For that example, it plays the 31 MB `.ia.mp4` copy, not the 1 GB original. |
| **Plex**: in Plex Web, open the video, then **⋯ → Get Info → View XML**, and copy that page's address (`http://<server>:32400/library/metadata/<id>?X-Plex-Token=...`) | The app asks your Plex server for the media file and streams it directly, without transcoding. The token stays on the bike and is hidden on screen. Treat it like a password. |
| **YouTube**, e.g. `https://www.youtube.com/watch?v=...` | Plays through YouTube's official embedded player, so nothing is downloaded. YouTube sets some limits: speed snaps to YouTube's steps (usually 0.25× to 2×), there's no frame-by-frame, and owners can block embedding. Not tested on a Peloton yet: it needs the tablet's built-in web viewer to be recent enough. |
| **Direct video links**: `.mp4`, `.webm`, `.mkv`, `.m3u8` (HLS) | Played as is. |

Other sites that hide their videos behind their own player (Netflix, Vimeo pages, etc.) won't work.
Streams buffer when the network is slow. The ride shows "Buffering..." while it waits.
A `courses.json` segment's `"video"` can be any of these links too.

## 4. Ride style and display (Settings)

**On-screen display:** *Retro* (the default) shows an orange 90s exercise-video banner with your miles per hour and
calories burned. *Full* uses the same orange look but shows every tile (including calories) and the sliders. *Hidden* shows nothing over the video. Tap the video during a ride to switch.

**Volume:** *Settings → Video volume*, the small **volume slider** on the ride screen (Full display),
or the tablet's own volume buttons.

**Very slow pedaling** (on by default): when you pedal slower than the video can play smoothly
(below 0.25×), the picture steps forward frame by frame in time with your legs. Below *Stop below* (3 rpm)
it coasts to a halt. Frame-exact stepping needs Android 8 or newer. On older tablets the steps jump between
keyframes, so convert videos with `-g 15` (see Filming tips) to keep them small. This isn't available for YouTube videos.

**Ride style:**
- **Outdoor: speed follows pedaling** (default): faster legs make a faster trail, and the trail coasts to a stop when you stop pedaling.
- **Zone: plays only in range** (normal speed): the video plays at normal speed only while your cadence is inside
  the zone. Outside it, the video pauses within about half a second and the screen says
  "Pedal at 60–110 rpm to play" (or "Ease off" if you're too fast).
- **Zone + speed follows**: same gate, but inside the zone the speed still follows your legs.

Set the zone under *Zone: lowest / highest cadence*. During a course or interval workout, each segment's
cadence target is used as the zone instead, so the video only moves while you hit the target.

## 5. Riding

- **Free ride**: ride the whole video at your own pace.
- **Interval workout**: the app splits any video into warm up → cruise → climb → cruise →
  push → cruise → sprint → cool down, with cadence and resistance targets.
- **Web app and Android app (0.11):** pick *Free ride* or *Interval class*, an intensity (**Easy / Medium / Hard**) and a
  **class length**. A long video is split into classes in video time: a 120-minute movie with 20-minute
  classes gives Class 1 (0:00–20:00), Class 2 (20:00–40:00) and so on. Each class's intervals are fitted to its
  length. With **Video mode** (zone ride), a class works like a spin class: the video plays only while you pedal in range.
  The **Coach** tile in the metrics row shows the target (▲ faster, ▼ ease off, ✓ hold) and counts down to the next
  section; it turns green on target and red off it. In the Hidden display you only get a small, short note when you
  drift off target. The **pause** button (next to the scrub bar in the Full display, with the volume button just to its right) stops the video while you
  keep pedaling.
  The **video position** slider (in the panel and the Full display) skips intros or rewinds, and
  *Show in the Full display* lets you hide any metric, ride time included.
- **Exercise courses**: your own playlists (see below).

The screen shows cadence, resistance, output, speed, ride time and trail distance.
The cadence and resistance tiles turn **green** on target, **amber** when you should push
harder, and **blue** when you should ease off. Segments end when you reach their spot in the
video, not after a set time. Riding harder gets you there sooner. At the end you get a summary
with time, distance, average cadence and output, and how much of the time you were on target.

**Tuning (Settings)**
- *Speed link: normal speed at* (default 75 rpm): at this cadence the video plays at the
  speed you filmed it. Lower it to make the trail feel faster.
- *Speed follows*: cadence (default) or power. With power, speed grows with the cube root of watts, the way it does on a real bike.
- *Stop below* (20 rpm), *Top speed* (2×), *Speed-up time* and *Coast-down time*:
  how the trail responds to you.
- *Walking pace when filmed* (3 mph): used to work out trail distance.

## 6. Exercise courses (`courses.json`)

Put a file called `courses.json` (or any `*.course.json`) next to your videos.
The app copies an example, `courses.example.json`, into its folder on first launch.
Segments are measured in **video time**. Leave out `video` to keep using the previous
segment's video. Use several videos for a multi-location tour.

```json
{
  "courses": [
    {
      "name": "Forest Trail Hill Climb",
      "description": "Warm up along the creek, climb to the overlook, spin home.",
      "segments": [
        { "video": "nature_trail.mp4", "start": "0:00", "end": "3:00",
          "label": "Warm up", "cadence": [65, 75], "resistance": [20, 30],
          "cue": "Easy spin. Look around and settle in." },
        { "start": "3:00", "end": "8:00", "label": "Creek path",
          "cadence": [75, 85], "resistance": [30, 40] },
        { "start": "8:00", "end": "12:00", "label": "The climb",
          "cadence": [60, 70], "resistance": [50, 60],
          "cue": "Uphill: add resistance, keep your legs smooth." },
        { "start": "12:00", "end": "end", "label": "Cool down", "cadence": 65 }
      ]
    }
  ]
}
```
- `start` / `end`: seconds (`90`) or `"m:ss"` / `"h:mm:ss"`; `"end"` means the end of the video.
- `cadence` / `resistance`: `[min, max]`, or one number (±5).
- `cue`: a line of coaching text shown when the segment starts.

Then `adb push courses.json /sdcard/Android/data/com.pedaltrails/files/` and tap Refresh.
If a course has a problem, such as a missing video, the home screen lists it.

## 7. Filming tips

- **Hold the phone sideways (landscape)** and use stabilization or a gimbal. Hold it at chest height and walk smoothly.
- **1080p at 30 fps, H.264 / MP4.** On an iPhone, set *Settings → Camera → Formats → Most Compatible*.
  HEVC/H.265 and 4K may stutter or not play on the Peloton's screen.
- Walk at a steady pace and don't stop. Cut out any pauses afterward. Timing a stretch of
  your walk gives the app's "walking pace" setting a real number.
- To convert a video for smoother playback:
  ```
  ffmpeg -i input.mov -c:v libx264 -preset slow -crf 20 -vf scale=-2:1080 -r 30 -g 30 \
         -c:a aac -b:a 128k -movflags +faststart nature_trail.mp4
  ```
  (`-g 30` adds a keyframe every second, which makes jumping to course segments quick.)

## Try it on a computer first

Open **https://guardianbreacher.github.io/Wonders-of-Cardio/** in Chrome or Edge (YouTube links need this
hosted address; opened as a file, YouTube refuses with error 153). You can also open `wonders-of-cardio-preview.html` directly.
Load a video file or paste a link (archive.org,
Plex, .mp4). Then "pedal" with the slider, the preset buttons, or by tapping Space once per pedal stroke.
In Chrome it can also connect to a Bluetooth cadence sensor. The speed and zone settings work like the
Peloton app's. Inside the Claude viewer the same page only plays files from your computer.

## Versions

The project is a git repository, and each release has a tag (`git tag` lists them). Versions follow
[semantic versioning](https://semver.org): before 1.0, the middle number goes up for new features
(0.3.0 → 0.4.0) and the last number for fixes (0.4.0 → 0.4.1). `CHANGELOG.md` lists what changed in each one.
The APK, the preview HTML and the signing keystore are build outputs. They sit next to the repository but aren't committed.

The code lives at https://github.com/guardianbreacher/Wonders-of-Cardio. The full history also ships as
`wonders-of-cardio.bundle`, a single-file git repository. To get a working copy with every
version: `git clone wonders-of-cardio.bundle wonders-of-cardio`, then for example `git checkout v0.3.0`.

## 8. Building from source

**Android Studio:** open this folder and run *Build → Build APK(s)*. (The Gradle files
are standard but weren't run when this version was made; see below.)

**Linux, no Android Studio** (how `WondersOfCardio.apk` was built):
```
sudo apt install android-sdk android-sdk-platform-23 dalvik-exchange default-jdk
./build.sh
```
The code is plain Java with no lambdas and no AndroidX, so it builds with this older toolchain.
`pedaltrails-debug.keystore` signs it. Keep using the same keystore, so that `adb install -r`
can upgrade the app without uninstalling it (which would delete the videos).

## Code map

| File | What it does |
|---|---|
| `RideActivity.java` | Video player, speed control, course flow, on-screen display, summary |
| `SpeedController.java` | Cadence/power → playback speed, with momentum (speed-up/coast-down) |
| `PelotonBikeSource.java` | Peloton's internal sensor service (Bike+ polling and original-Bike callback) |
| `BleSource.java` | Bluetooth FTMS / cycling cadence / cycling power sensors, Echelon and Keiser M3 bikes |
| `ManualSource.java` | On-screen cadence |
| `StreamResolver.java` | archive.org and Plex links → playable stream URLs |
| `Course.java` | Course model, `courses.json` parsing, auto interval workout |
| `Library.java` | Finds videos and course files |
| `MainActivity.java`, `SettingsActivity.java` | Home and settings screens |
