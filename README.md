# DriveGuard – Real-Time Driver Hazard & Traffic Signal Detection

DriveGuard (`com.github.trunone.drive_guard`) is an Android application written in Kotlin designed for real-time driver assistance, hazard detection, and intelligent traffic signal monitoring. It combines **keyless open data** (NDW, OpenStreetMap, RDW, Open-Meteo, PDOK, OSRM) with optional on-device camera vision and iVRI MQTT traffic signals in a clean, map-first driver HUD. Camera & Vision is opt-in and off by default.

## Key Features

- **Clean Compose HUD** (dark palette, monochrome icons, cyan accent) layered over a map or camera stage:
  - **Top bar**: compact speed readout + posted speed-limit sign (resolved from NDW A1 signs and temporary speed limits), weather chip, map/camera stage switch and Settings (red dot when Camera & Vision is on with missing models).
  - **Alert banner**: slim tappable pill for combined vision hazards and open-data proximity alerts (speed camera, accident, jam, roadworks, closure, obstruction, temporary limit, overspeed, road weather) with spoken TTS alerts.
  - **Map stage (default)**: pan/pinch-zoom OSM tile map with user arrow, route polyline and destination pin, coloured markers for every loaded source, a single compact map-control pill (zoom in/out, recenter) and a small attribution chip.
  - **Camera & Vision (opt-in, off by default)**: the camera, preview and vision pipeline only start when the user enables Camera & Vision; the `CAMERA` permission is requested lazily at that moment (denying it keeps the feature off and returns to the map). Enabling switches to the camera stage; disabling hides the preview/overlay and returns to the map; the choice is remembered. A camera-mode empty-state card offers "Enable Camera & Vision" / "Use the map instead".
  - **Fixed 6-tab bottom navigation** (no horizontal scrolling) with an expandable sheet whose header shows the active tab, a summary and a live status line (`Updated 18:33 · Light: — · G 0.00g`):
    - **Now** – weather card + hourly forecast + road-weather risk, current limit & its sources, active alerts, nearest traffic events, per-source status/attribution.
    - **Traffic** – category counts, NDW events (accidents, jams with queue length, obstructions, roadworks, closures, temporary speed limits, hard-shoulder running, detours), active matrix signs, biggest NDW travel-time delays.
    - **Cameras** – OSM fixed speed cameras and average-speed enforcement sections with distances.
    - **Park & EV** – current RDW parking zone (name, usage, regulation), nearest RDW parking garages/locations, OSM EV charging stations.
    - **Route** – PDOK place search, OSRM route calculation (distance, duration, ETA, turn-by-turn steps), route drawn on the map.
    - **Drive** – iVRI/vision traffic-light dashboard and G-Force meter, with a hint and Enable shortcut when Camera & Vision is off.
  - **Settings overlay**: grouped cards — Camera & Vision switch (off by default) with device camera / RTSP source switch and URL input shown only while enabled, AI model status & import, hazard/cooldown sliders, G-Force controls, per-source open-data toggles, "Refresh all data", attribution/licenses.
- **Open Data Layer** (all keyless, loaded in the background with per-source status and configurable refresh intervals):
  - **NDW Open Data Portaal** – DATEX II v3 `actueel_beeld` (incidents, jams, obstructions, roadworks, closures, temp limits, hard shoulder), `tijdelijke_verkeersmaatregelen_maximum_snelheden`, `tijdelijke_verkeersmaatregelen_afsluitingen`, `Matrixsignaalinformatie` (latest state per matrix sign) and `reistijden_meetgegevens` / `traveltime` (top travel-time delays, streamed SAX parsing of the 56–60 MB XML).
  - **NDW Wegkenmerken** – A1 speed-limit traffic signs around the driver (bounding box query).
  - **OpenStreetMap / Overpass** – fixed speed cameras, average-speed/zone enforcement relations and EV charging stations (with power/capacity), plus OSM raster map tiles (cached in memory & on disk).
  - **RDW Open Data Parkeren (CC0)** – parking garages/locations with coordinates, and paid-parking zone polygons (WKT) joined with area names, usage purposes and regulations (cached for 7 days).
  - **Open-Meteo** – current weather, hourly precipitation probability/temperature and road-weather risk hints (ice, fog, heavy rain, gusts, thunderstorms).
  - **PDOK Locatieserver + OSRM** – Dutch place search and open route planning.
  - Alerts are proximity-aware and rate-limited per type (e.g. speed camera 120 s, accident 180 s, overspeed 30 s); nearest 8 km cameras/2.2 km EV chargers are refreshed on movement or every 5 minutes.
- **Dual-Source Video Feed** (active only while Camera & Vision is enabled): Device camera via CameraX as well as RTSP streams (with bounded watchdog/retry handling and a single error report when the stream stays unavailable).
- **Two-Stage Traffic Light Vision Pipeline** (wired into the live camera/RTSP analysis loop):
  - **Stage 1 Object Detection**: `yolov8n_traffic_detector.tflite` (LiteRT/TFLite) detects traffic lights, vehicles (car, truck, bus, motorcycle), pedestrians, cyclists, and stop signs. Raw YOLOv8 heads (`[1, 4+C, N]` / `[1, N, 4+C]`), NMS exports (`[1, N, 6]`) and legacy single-class `[1, N, 5]` outputs are supported, including non-maximum suppression and class-label mapping. FLOAT32 and UINT8 inputs are supported.
  - **Stage 2 State Classification**: `traffic_state_classifier.tflite` crops each prioritized traffic light and classifies its state (Red, Amber, Green, Left/Right Green Arrow, Unknown) with soft-max normalization, followed by 3-frame temporal smoothing (`TemporalSmoothingDispatcher`) and a `SharedFlow` consumed by the Compose dashboard.
- **Driver Hazard Analysis**: Uses the model's real class labels to pinpoint vehicles, pedestrians, cyclists and stop signs in the ego lane using pinhole monocular distance estimation, safe headway/time-to-collision (TTC) calculations, and configurable thresholds. When the Stage-2 model is unavailable, a lightweight HSV fallback classifier is used.
- **V2X & MQTT iVRI Ingestion**: Connects over TLS (`ssl://broker.hivemq.com:8883`) via MQTT (`org.eclipse.paho`), parses iVRI payloads (colors, countdown, emergency-vehicle override and, when present, intersection coordinates), and persists both intersections and signal states in Room (`AppDatabase`). Cached states older than 10 minutes are purged periodically.
- **G-Force Monitoring**: Real-time G-force sensor tracking (`GForceSensorManager`) with peak recording and display-orientation-aware calibration (`CALIB` captures the current screen-top direction, so landscape mounts work), rendered with Jetpack Compose (`GForceMeterCard`).
- **Interactive Compose HUD & Dashboard**: Real-time traffic signal status UI (`TrafficLightDashboard`, combining iVRI data and vision results) and spoken alert feedback with per-severity cooldowns (`AlertManager`).
- **Background Location Service**: Foreground `LocationTrackingService` using the platform `LocationManager` (GPS + network, no Google Play Services required) with a visible notification and a **Stop** action. Swiping the app away from recents stops the service.

## Setup & Assets

### Required Model Files

The Camera & Vision pipeline uses two TensorFlow Lite (LiteRT) model files (only needed when you enable Camera & Vision):

- **`yolov8n_traffic_detector.tflite`**: Stage 1 object detector. Input `[1, H, W, 3]` (FLOAT32 or UINT8, RGB). Output `[1, 4+C, N]` or `[1, N, 4+C]` (raw YOLOv8: `cx, cy, w, h` in input pixels followed by `C` class scores), `[1, N, 6]` (already NMS-filtered `x1, y1, x2, y2, score, classId`), or legacy `[1, N, 5]` (`cx, cy, w, h, score`, treated as a single `traffic light` class).
- **`traffic_state_classifier.tflite`**: Stage 2 classifier. Input `[1, H, W, 3]` (FLOAT32 or UINT8, RGB). Output: 5 float32 scores in the order `[Red, Amber, Green, Left Arrow Green, Right Arrow Green]` (probabilities or logits).

Optional **`labels.txt`**: one class name per line in model class-id order. If absent, an 8-class list in COCO order is assumed: `person, bicycle, car, motorcycle, bus, truck, traffic light, stop sign`. Common synonyms (`traffic_light`, `pedestrian`, `cyclist`, `stopsign`, …) are normalized automatically.

### Model Import

- **In-App Import (Runtime)**: If a model is missing or invalid while Camera & Vision is enabled, a card with **"Import model (.tflite)"** appears in the Now tab (the same button is in Settings → AI models). Pick a `.tflite` file; the app detects detector vs. classifier by file name (`*classifier*` / `*state*` → Stage 2, otherwise Stage 1), validates the TFLite input/output contract and only then replaces the stored model. Invalid files are rejected with a message and never overwrite a working model. A `labels.txt` file can be imported via the same picker.
- **Build-Time Assets**: Place the model files (and optionally `labels.txt`) into `app/src/main/assets/` before compiling.

### Getting Started

1. Open the project in Android Studio (JDK 17 required) or run `./gradlew assembleDebug` (Gradle 8.9 wrapper, Android Gradle Plugin 8.7.3).
2. Build and install on an Android device running Android 8.0 (API 26) or higher.
3. Grant Location (precise for GPS speed) and Notification permissions when prompted. Camera permission is not requested at startup: Camera & Vision is off by default and the app opens on the open-data map; the Camera permission prompt appears only when you choose to enable Camera & Vision.

## Architecture Highlights

- **`com.github.trunone.drive_guard`**: Base package containing `MainActivity` (camera/RTSP/models/alerts glue + HUD state) , `HazardDetector` (label mapping), `HazardAnalyzer`, `AlertManager`, `OverlayView`, `RtspCameraManager`, `RtspUtils`, `SpeedProvider`.
- **`opendata/`**: `OpenDataController` (refresh loops, movement triggers, routing, destination search), `OpenDataModels`, `OpenDataHttp` (gzip-aware HTTPS + form POST), `DatexParser` (streaming SAX DATEX II), `NdwMatrixSignsClient`, `NdwTravelTimeClient`, `NdwTrafficSignsClient`, `OverpassClient`, `RdwParkingClient` (+ `RdwParkingZoneIndex` WKT point-in-polygon), `OpenMeteoClient`, `PdokGeocoder`, `OsrmClient`, `SpeedLimitResolver`, `OpenDataAlertEngine`, `GeoUtils`.
- **`vision/`**: `StageOneDetector`, `YoloOutputParser` (pure, unit-tested output parser/NMS), `StageTwoClassifier`, `TemporalSmoothingDispatcher`, `TrafficLightVisionPipeline`, `TfliteModelLoader` (loading + model validation).
- **`sensor/` & `ui/`**: `GForceSensorManager`; `ui/hud/` (new Compose HUD: `DriveGuardHud`, panels, settings, theme), `ui/map/OsmMapView` (Web Mercator raster tile map with gestures, markers, route, tile cache), `GForceMeterCard`, `TrafficLightDashboard`, `TrafficLightViewModel`, bounding box overlay.
- **`mqtt/` & `data/`**: `MqttBrokerManager` (TLS, single exponential-backoff reconnect loop, bounded-concurrency ingestion), `iVriPayloadParser`, Room database (`AppDatabase`, `TrafficLightDao`, entities) and repository.
- **`service/`**: Foreground `LocationTrackingService` for GPS updates and region-boundary evaluations. Region tiles (`nl/vri/tile_<lat>_<lng>`) drive the MQTT topic filter `<tile>/+/#`; adjust `RegionBoundaryEvaluator` / `updateRegionSubscription` if your iVRI feed uses a different topic hierarchy.

## Open data sources & licences

| Source | Used for | Licence / attribution |
|---|---|---|
| [NDW Open Data Portaal](https://opendata.ndw.nu/) | `actueel_beeld`, temp speed limits, temp closures, `Matrixsignaalinformatie`, `reistijden_meetgegevens` / `traveltime` | Open data – check NDW conditions per dataset |
| [NDW Wegkenmerken](https://wegkenmerken.ndw.nu/) | A1 speed-limit traffic signs (bbox query) | Open data |
| [OpenStreetMap](https://www.openstreetmap.org/) (Overpass + tiles) | Speed cameras, average-speed checks, EV chargers, map tiles | © OpenStreetMap contributors, ODbL |
| [RDW Open Data Parkeren](https://opendata.rdw.nl/) | Parking garages/locations, parking zones, usage & regulations | CC0 |
| [Open-Meteo](https://open-meteo.com/) | Current weather, hourly forecast, road-weather risk | CC BY 4.0 |
| [PDOK Locatieserver](https://api.pdok.nl/) | Place/address search | Open data |
| [OSRM demo server](https://project-osrm.org/) | Route distance/duration/geometry/steps | Public demo (usage limits; configurable base URL) |

All sources are requested on demand from the device without API keys; the OSM tile endpoint requires a valid User-Agent (`DriveGuard/0.1 ...`) and tile caching is enabled.

### Example iVRI payloads

```json
{
  "intersection_id": "VRI_HAAG_01",
  "lane_id": "LANE_02",
  "color": "RED",
  "countdown_seconds": 18,
  "emergency_vehicle": false,
  "latitude": 52.07865,
  "longitude": 4.31005
}
```

Numeric fields may be numbers or numeric strings. When `latitude`/`longitude` (or `lat`/`lon`/`lng`, top-level or inside `location`) are present, the intersection is stored so the HUD can show the nearest signal state.

## Testing & Build

Run unit tests via Gradle:

```bash
./gradlew testDebugUnitTest
```

Build the debug APK:

```bash
./gradlew assembleDebug
```

The unit test suite (91 tests) covers the YOLO output parser (all supported layouts, NMS, label normalization), Stage-2 soft-max/state mapping, hazard analysis & HSV fallback, temporal smoothing, G-Force math and calibration reference, alert cooldowns, iVRI parsing/intersection persistence, Room queries, ViewModel/vision flow, RTSP URL parsing/timeouts, Camera & Vision being off by default with toggle behaviour and all open-data parsers (DATEX II, matrix signs, travel times, Wegkenmerken signs, Overpass cameras/EV, RDW garages & zone WKT, Open-Meteo weather/road risk, PDOK, OSRM, speed-limit resolution, alert engine).

## License

MIT License — see [LICENSE](LICENSE). © 2026 Jason Wu.

## Disclaimer

DriveGuard is a research and prototyping platform. Monocular distance estimates and vision classifications are subject to environmental conditions (glare, weather, night conditions). It is not a certified automotive safety system. Always stay attentive while driving.
