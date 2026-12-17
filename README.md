# DriveGuard – Real-Time Driver Hazard & Traffic Signal Detection

DriveGuard (`com.github.trunone.drive_guard`) is an Android application written in Kotlin designed for real-time driver assistance, hazard detection, and intelligent traffic signal monitoring.

## Key Features

- **Dual-Source Video Feed**: Standard device camera feeds via CameraX as well as live RTSP video streams (with bounded watchdog/retry handling and a single error report when the stream stays unavailable).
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

The application requires two TensorFlow Lite (LiteRT) model files:

- **`yolov8n_traffic_detector.tflite`**: Stage 1 object detector. Input `[1, H, W, 3]` (FLOAT32 or UINT8, RGB). Output `[1, 4+C, N]` or `[1, N, 4+C]` (raw YOLOv8: `cx, cy, w, h` in input pixels followed by `C` class scores), `[1, N, 6]` (already NMS-filtered `x1, y1, x2, y2, score, classId`), or legacy `[1, N, 5]` (`cx, cy, w, h, score`, treated as a single `traffic light` class).
- **`traffic_state_classifier.tflite`**: Stage 2 classifier. Input `[1, H, W, 3]` (FLOAT32 or UINT8, RGB). Output: 5 float32 scores in the order `[Red, Amber, Green, Left Arrow Green, Right Arrow Green]` (probabilities or logits).

Optional **`labels.txt`**: one class name per line in model class-id order. If absent, an 8-class list in COCO order is assumed: `person, bicycle, car, motorcycle, bus, truck, traffic light, stop sign`. Common synonyms (`traffic_light`, `pedestrian`, `cyclist`, `stopsign`, …) are normalized automatically.

### Model Import

- **In-App Import (Runtime)**: If a model is missing or invalid, a banner with **"Import Model (.tflite)"** appears at the top of the HUD (the same button is in the Settings panel). Pick a `.tflite` file; the app detects detector vs. classifier by file name (`*classifier*` / `*state*` → Stage 2, otherwise Stage 1), validates the TFLite input/output contract and only then replaces the stored model. Invalid files are rejected with a message and never overwrite a working model. A `labels.txt` file can be imported via the same picker.
- **Build-Time Assets**: Place the model files (and optionally `labels.txt`) into `app/src/main/assets/` before compiling.

### Getting Started

1. Open the project in Android Studio (JDK 17 required) or run `./gradlew assembleDebug` (Gradle 8.9 wrapper, Android Gradle Plugin 8.7.3).
2. Build and install on an Android device running Android 8.0 (API 26) or higher.
3. Grant Camera, Location (precise for GPS speed) and Notification permissions when prompted.

## Architecture Highlights

- **`com.github.trunone.drive_guard`**: Base package containing `MainActivity` HUD integration, `HazardDetector` (label mapping), `HazardAnalyzer`, `AlertManager`, `OverlayView`, `RtspCameraManager`, `RtspUtils`, `SpeedProvider`.
- **`vision/`**: `StageOneDetector`, `YoloOutputParser` (pure, unit-tested output parser/NMS), `StageTwoClassifier`, `TemporalSmoothingDispatcher`, `TrafficLightVisionPipeline`, `TfliteModelLoader` (loading + model validation).
- **`sensor/` & `ui/`**: `GForceSensorManager`, Jetpack Compose HUD dashboards (`GForceMeterCard`, `TrafficLightDashboard`, `TrafficLightViewModel`), bounding box overlay.
- **`mqtt/` & `data/`**: `MqttBrokerManager` (TLS, single exponential-backoff reconnect loop, bounded-concurrency ingestion), `iVriPayloadParser`, Room database (`AppDatabase`, `TrafficLightDao`, entities) and repository.
- **`service/`**: Foreground `LocationTrackingService` for GPS updates and region-boundary evaluations. Region tiles (`nl/vri/tile_<lat>_<lng>`) drive the MQTT topic filter `<tile>/+/#`; adjust `RegionBoundaryEvaluator` / `updateRegionSubscription` if your iVRI feed uses a different topic hierarchy.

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

The unit test suite covers the YOLO output parser (all supported layouts, NMS, label normalization), Stage-2 soft-max/state mapping, hazard analysis & HSV fallback, temporal smoothing, G-Force math and calibration reference, alert cooldowns, iVRI parsing/intersection persistence, Room queries, ViewModel/vision flow, RTSP URL parsing/timeouts and the vision toggle.

## Disclaimer

DriveGuard is a research and prototyping platform. Monocular distance estimates and vision classifications are subject to environmental conditions (glare, weather, night conditions). It is not a certified automotive safety system. Always stay attentive while driving.
