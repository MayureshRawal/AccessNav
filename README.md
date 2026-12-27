<div align="center">

# 🛵 AccessNav

**A rider-focused navigation, ride intelligence and Suzuki Ride Connect companion app — continued from Zuki Nav and actively developed for the Suzuki Access 125 ABS Ride Connect.**

[![Latest Release](https://img.shields.io/github/v/release/MayureshRawal/AccessNav?label=Latest%20APK&color=2D6BFF&style=for-the-badge)](https://github.com/MayureshRawal/AccessNav/releases/latest)
[![Build Status](https://img.shields.io/github/actions/workflow/status/MayureshRawal/AccessNav/build.yml?label=Build&style=for-the-badge)](https://github.com/MayureshRawal/AccessNav/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-4ADE9A?style=for-the-badge)](LICENSE)

*An independent community/personal project. Not affiliated with or endorsed by Suzuki, Google or Mappls. Ride safely and never operate your phone while moving.*

</div>

---

## 🌱 Project history

AccessNav continues the work and ideas of **Zuki Nav**. It has since grown into a broader two-wheeler companion, with new navigation, route intelligence, fuel tracking, ride records, dashboard integration and rider convenience features added along the way.

The project is still actively being developed. Features are improved as they are tested on real rides, and experimental work is kept separate until it is reliable enough to ship.

## ✨ What AccessNav offers

### 🧭 Navigation and route intelligence

- **Google Maps turn guidance on the Ride Connect console:** receives navigation guidance and forwards supported turn arrows, distance and trip information to the compatible Suzuki display.
- **In-app route search and navigation:** search for destinations, inspect route choices and start navigation from AccessNav.
- **Route alternatives:** compare distance, time, estimated fuel use, cost and predicted arrival bars in the route picker. Map markers identify where alternatives diverge.
- **Route preview:** inspect a selected route before riding. When Google Maps navigation starts, AccessNav can offer a route picker on return to the app while Google Maps continues turn guidance.
- **Map provider:** choose Google Maps, MapLibre or Offline map from Maps › Layers or Settings › Maps & Offline Downloads. The 3D button controls flyovers for the selected online provider.
- **Downloaded coverage:** Offline map mode uses downloaded OpenStreetMap road geometry or saved satellite images and fits the camera around valid coverage. Older street raster downloads are excluded and can be replaced using Download street map. The active route and rider position remain visible.
- **Map Vehicles:** simulated cars and bikes follow visible mapped roads during browsing and navigation, with or without 3D flyovers. Green streets show a few fast vehicles, yellow streets move more slowly, and red queues include cars, bikes, buses and trucks. With Traffic on, browsing samples up to two visible road directions per minute through the Google Routes API. Google supplies the browse traffic lines. Vehicles follow mapped roads in confirmed directions. Verified traffic readings adjust their speed and spacing, while unsampled roads with known directions get a sparse baseline animation. Active routes use their own live traffic intervals.
- **Bike-restricted road awareness:** identifies mapped motorcycle restrictions such as selected expressways, sea links and restricted flyovers using OpenStreetMap data. Coverage may be incomplete; always follow actual road signs.
- **Navigation guidance and rerouting:** designed to support turn guidance and route updates while riding. Map rendering and route behaviour continue to receive testing and improvements.

### 🛵 Suzuki Ride Connect dashboard integration

- Connects to supported Suzuki Ride Connect Bluetooth LE instrument clusters.
- Displays supported navigation guidance on the scooter's console.
- Supports supported incoming-call and WhatsApp notification alerts.
- Includes dashboard testing and connection troubleshooting tools.
- Wake-on-ignition support is designed to reduce unnecessary background activity while parked.

### ⛽ Fuel and mileage intelligence

- Tracks the scooter's fuel-bar readings alongside odometer information.
- Learns approximate distance per fuel bar from recorded riding data.
- Estimates distance to reserve from learned mileage, confirmed fuel-bar changes and the odometer. Uncertain readings get a smaller allowance, especially on the last bar.
- The route preview shows a five-bar gauge with pulsing bars for predicted fuel consumption. Refuelling advice uses the same reserve budget.
- Tracks refuelling and fuel-related corrections, including an **“I didn't refuel”** correction for mistaken fuel updates.
- Includes fuel-estimate controls so riders can choose whether to use the estimate.

Fuel range and mileage are estimates, not instrument-certified measurements. Actual results vary with traffic, riding style, load and vehicle condition.

### 📓 Ride diary and trip information

- Records ride distance, duration, route and ride-related statistics.
- Uses trip and odometer information where available from the connected scooter.
- Keeps ride records and related information locally on the device.
- Supports trip sharing and route-poster exports where available in the app.
- Includes saved parking information and walking directions back where location data is available.
- With route recording enabled, **RoadSense** uses phone motion and GPS to count likely impacts. Trip details show severity, location, speed and per-ride statistics. Detection depends on GPS quality and a firmly mounted phone.
- Trip history indicates when a ride has only saved endpoints or no recorded GPS path.

### ⭐ Personal search conveniences

- Local search history, with a compact recent-search list.
- Saved favourite destinations.
- Quick access to frequently used routes and places.
- Exact multi-word destination names rank ahead of closer partial matches. Morbe Dam in Raigad has a local entry sourced from [OpenStreetMap](https://www.openstreetmap.org/?mlat=18.9108577&mlon=73.2621651#map=16/18.9108577/73.2621651).
- While parked, Figure-8 compass calibration vibrates once when the sensor settles at usable accuracy. Calibration prompts are suppressed during rides and navigation.

### Emergency assistance

- The Ride tab opens a bottom sheet with 112, 108 and ICICI Lombard assistance. Tap a row to open the phone dialler. Optional roadside contacts and notes stay on the device.
- Copy a current location link and open insurance pages already saved in Bike Papers.
- The red map button finds garages, hospitals, toilets, restaurants, pharmacies and petrol pumps. Searches start at 5 km and expand by 5 km up to 30 km. Opening the sheet keeps the current route in place.

### Launch Studio and app updates

- Launch Studio uses the same layout as the launch screen for wallpaper, text and button sizing.
- AccessNav can check GitHub for a signed update at startup and prompt to install it. After installation Android may reopen AccessNav directly or offer an update notification to reopen it.

### 🔔 Rider alerts and privacy

- Notification filtering is designed to ignore SMS/OTP and unrelated notification content.
- Optional call and WhatsApp alert features help riders stay informed without handling the phone.
- No advertising or analytics SDKs are intentionally included.
- Ride history, favourites and fuel records are stored locally unless a feature explicitly requires an external service.

---

## 🚧 Work in progress

AccessNav is an ongoing project, not a finished product. Current development areas include:

- **Map reliability:** improving in-app map rendering and route display, including investigating cases where route guidance is available but the map view appears blank.
- **RoadSense calibration:** refine how the local jerk detector handles different phone mounts, surfaces and speeds.
- **Navigation quality:** continued improvements to route presentation, route selection, guidance and map behaviour.
- **Voice guidance:** natural-sounding voice and pronunciation improvements are being evaluated; experimental approaches are not considered production-ready.
- **Ride and fuel intelligence:** ongoing refinement based on real-world use and feedback.

Experimental features may be developed on separate branches or draft pull requests. Their presence in the repository does not mean they are included in the latest APK.

---

## 🔐 Privacy and security

- **No SMS permission:** the app does not request Android SMS-reading permissions.
- **Notification filtering:** notification handling uses package filtering so unrelated notifications are not intended to be processed as ride alerts.
- **Local-first records:** trip history, saved places and fuel information are designed to remain on the phone.
- **No mandatory account:** core navigation and ride features do not require an AccessNav cloud account.
- **No automatic RoadSense sharing:** RoadSense readings stay in local trip history.
- **Private release signing:** release builds use the project's configured signing process. Keep signing credentials private.

Review Android permissions and the current source code for the exact behaviour of each release. Location, Bluetooth and notification access are used only for features that need them.

---

## 🏍️ Suzuki Ride Connect model compatibility

Compatibility is described in three separate levels so protocol research is not mistaken for working app support.

### Configured in AccessNav

The current app model registry (`ClusterModels`) contains these four non-TFT Access cluster identifiers:

| BLE name prefix | App model label | Configured behaviour |
|---|---|---|
| `SBS4…` | Access 125 ABS | B-family checksum and status layout; Access-specific icon adjustments |
| `SAS21…` | Access 125 | A-family checksum and status layout; Access-specific icon adjustments |
| `SAS01…` | Access 125 | A-family checksum and status layout |
| `SAS02…` | Access 125 | A-family checksum and status layout |

The primary development and real-world testing target is the Indian **Suzuki Access 125 ABS with non-TFT Ride Connect console**. Being present in the model registry means the identifier and protocol settings are configured in code; it does not by itself prove that every variant has been physically tested.

### Protocol-researched, not configured as supported app models

The protocol notes document additional Suzuki Ride Connect identifiers and frame behaviour. These are research/documentation entries, not a claim that AccessNav currently detects, configures or fully supports these models:

| Model family | Documented BLE identifiers |
|---|---|
| Access TFT / e-ACCESS | `CS0…`, `CE…` |
| Burgman Street / EX / TFT | `AS11`, `AS12`, `BS11`, `BS12`, `BS31`, `BS32`, `BS51`, `CS1…` |
| Avenis | `BS21`, `BS22` |
| V-Strom SX | `BM01` |
| Gixxer / Gixxer SF | `BM11` |
| Gixxer 250 / SF 250 / FFV | `BM21`, `BM22` |

### Hardware verification

The protocol research includes documented dashboard observations for the **Gixxer SF 250** cluster. That is not the same as AccessNav app integration being configured or tested on that motorcycle. The Access 125 ABS non-TFT cluster remains the primary app target.

For implementation details and the research basis, see [Suzuki Ride Connect protocol notes](docs/PROTOCOL.md). Model compatibility can vary by cluster hardware and firmware; do not assume an unconfigured model will connect or display every feature.

---

## 🚀 Getting started

1. Download the latest available APK from [**GitHub Releases**](https://github.com/MayureshRawal/AccessNav/releases/latest).
2. Check the release notes for changes and known limitations.
3. Follow the in-app setup instructions and grant only the permissions needed for the features you use.
4. For Ride Connect integration, ensure the scooter is switched on and follow the app's Bluetooth scanning and connection flow.
5. Test navigation and dashboard behaviour while stationary before riding.

**Safety:** mount the phone securely, set your destination before moving, and never interact with the screen while riding.

---

## 🧰 Development and builds

AccessNav is an Android/Kotlin project. GitHub Actions is used to build and test the application and, for configured release workflows, publish APK artifacts/releases.

For contributors:

```bash
git clone https://github.com/MayureshRawal/AccessNav.git
cd AccessNav
```

Open the project in Android Studio, review the current Gradle configuration and build instructions, and run the available unit tests before submitting changes.

The project uses a continuous development workflow. Changes should be tested before being merged into `master`; experimental work should remain in its own branch until it is ready.

- [Latest releases](https://github.com/MayureshRawal/AccessNav/releases)
- [Build workflow](https://github.com/MayureshRawal/AccessNav/actions/workflows/build.yml)
- [Open issues](https://github.com/MayureshRawal/AccessNav/issues)
- [Pull requests](https://github.com/MayureshRawal/AccessNav/pulls)
- [Suzuki Ride Connect protocol notes](docs/PROTOCOL.md)

---

## 🙏 Credits and license

- AccessNav continues the Zuki Nav project lineage and adds further features and development for Suzuki two-wheeler riders.
- The documented Suzuki Ride Connect BLE protocol is described in [docs/PROTOCOL.md](docs/PROTOCOL.md).
- Google Maps notification arrow matching follows ideas and work from [KTM-Nav-GEN3](https://github.com/Pavanayi1/KTM-Nav-GEN3).
- Released under the [MIT License](LICENSE).

---

**AccessNav is actively evolving.** Feature availability can differ between releases, and development notes in this README may describe work that is still being tested rather than included in the latest APK.
