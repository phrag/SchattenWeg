# Changelog

Each `## <version>` section is used as the top of that release's notes by
`.github/workflows/release.yml` (the tag `v0.2.2` picks up `## 0.2.2`).
Add the section before pushing the tag.

## 0.2.5

- **Optional GPS position.** A new ◎ button in the right-hand controls finds
  you with the phone's GPS and centres the map; "Start route here" uses it as
  the start. Nothing is asked at launch: the location permission is requested
  only when you tap the button, precise location is required (approximate
  can't place you on a street), and outside Berlin it says the app only
  covers Berlin. GPS only — never Wi-Fi/mobile-network location or Google's
  location service — one fix at a time, only while the app is open, never
  saved or logged. "Hide" forgets it.
- Release builds no longer write debug log lines, and no build logs tapped
  coordinates.
- **No more crash when the phone is short of storage.** The first launch unpacks
  about 200 MB of map data; if it doesn't fit, the app now says how much space
  it needs instead of closing, and cleans up the partial copy.
- **A routing failure inside the core no longer closes the app.** Planning,
  the camera layer and search now report the error and keep running.
- **Switching Low → High quickly always shows the High route.** A slower,
  older plan can no longer land last and replace the one you picked.
- **Your start and destination survive Android closing the app in the
  background**, and are re-planned when you come back. Points tapped while the
  map data was still loading are routed as soon as it is ready.
- Map label fonts are unpacked once per install instead of on every launch.
- **3D button.** One tap in the right-hand controls flips between the tilted 3D
  view and the flat bird's-eye view.
- **The map opens on Kottbusser Tor**, where the AI-monitored zone is.
- **GPS fix is more patient.** The one-shot position now waits up to 90 s, so a
  cold start outdoors can still get a fix.
- **Nightly builds survive Geofabrik moving the Berlin extract**, with a
  checksum-verified fallback clipped to Berlin's boundary, and retry the map
  data step instead of skipping a build.

## 0.2.4

- **Camera range is now labelled as an assumption, and two Axis models use their datasheets.** The card says the range is roughly face-recognition distance. Cameras tagged AXIS Q3839-PVE (180° panorama, 35 m) or Q1809-LE (90°, 60 m) use those figures instead of the generic 20–30 m and 60° cone; this changes routes around Kottbusser Tor.
- **AI camera coverage is violet and has its own switch.** The wedges and discs of
  cameras tagged as running AI analysis now match their violet dots, and a new
  "AI camera coverage" layer toggle shows or hides them (on by default). Routing
  is unchanged.
- **The AI-zone card is worded as a police claim, not a fact.** It no longer
  states that facial recognition happens there; it says what the police have
  announced and what is unconfirmed.
- **The camera card shows manufacturer and model** when OpenStreetMap maps them.
- Nightly builds now pull cameras live from OpenStreetMap (Overpass) at build
  time, so the rolling build is at most a day behind the map. Stable builds keep
  the cameras of the bundled extract.

## 0.2.3

- **Camera range is now labelled as an assumption, and two Axis models use their datasheets.** The card says the range is roughly face-recognition distance. Cameras tagged AXIS Q3839-PVE (180° panorama, 35 m) or Q1809-LE (90°, 60 m) use those figures instead of the generic 20–30 m and 60° cone; this changes routes around Kottbusser Tor.
- **AI camera coverage is violet and has its own switch.** The wedges and discs of
  cameras tagged as running AI analysis now match their violet dots, and a new
  "AI camera coverage" layer toggle shows or hides them (on by default). Routing
  is unchanged.
- **AI cameras are marked on the map.** Cameras OpenStreetMap tags as running
  AI analysis (`camera:features`) are drawn in violet, and their card says
  so. This covers the 30 police AI cameras now mapped at Kottbusser Tor and the
  face-detection cameras from the Südkreuz pilot. Routing avoids them exactly
  like any other camera.
- Camera directions written as German compass points (`O`, `NO`, `SO`) are now
  understood, so those cameras are drawn as wedges instead of full circles.
- Fresh OpenStreetMap camera data.
- The **Nightly** build (the rolling `latest` download) is now rebuilt every
  night instead of weekly, so its cameras are at most a day behind
  OpenStreetMap. The README offers Stable and Nightly side by side, each with
  its build date and camera count.

## 0.2.2

- **Much smaller download: about 111 MB, down from 308 MB at 0.2.0.**
  The scored route cache is compressed, the release build is arm64-only,
  the offline map tiles drop layers the style never draws, and the 59 MB
  OpenStreetMap extract is no longer bundled (the pre-built cache is the
  routing data). Updating over an older install deletes the old extract, so
  expect roughly 59 MB less storage.
- The rolling `latest` build is now rebuilt every Monday so its camera data
  stays current, and is signed with the release key.

## 0.2.1

- The keyboard is asked not to suggest or learn from what you search for.
- The compass is now a button in the right-hand controls (tap to face north)
  instead of drawing over the status bar.
- The About panel shows how fresh the camera data is ("Camera data:
  OpenStreetMap, <date>").
- Compressed route cache and arm64-only release build (first size cut).
- Simpler install instructions in the README, with a direct download link.

## 0.2.0

First build signed with the release key (certificate fingerprint in
SECURITY.md).

- Buildings now block camera sight lines, in both the exposure score and the
  coverage drawn on the map; indoor cameras are ignored.
- Routes avoid Berlin's police AI-video zones.
- 3D buildings layer, on by default.
- Every new route starts at High avoidance.
- On-device place search and a pre-built route cache for fast first launch.
