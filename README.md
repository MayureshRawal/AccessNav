<div align="center">

# 🛵 SuperAccess

**SuperAccess — minimalist Google Maps turn-by-turn cockpit, ride diary, and smart fuel tracking for Suzuki Access 125 ABS Ride Connect, hardened for privacy.**

[![Latest Release](https://img.shields.io/github/v/release/MayureshRawal/AccessNav?label=Latest%20APK&color=2D6BFF&style=for-the-badge)](https://github.com/MayureshRawal/AccessNav/releases/latest)
[![Build Status](https://img.shields.io/github/actions/workflow/status/MayureshRawal/AccessNav/build.yml?label=Build&style=for-the-badge)](https://github.com/MayureshRawal/AccessNav/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-4ADE9A?style=for-the-badge)](LICENSE)

*Personal, privacy-first app ([AccessNav](https://github.com/MayureshRawal/AccessNav)) tailored for **Suzuki Access 125 ABS (non-TFT) Ride Connect**.*  
*Unofficial and not affiliated with Suzuki. Don't use your phone while riding.*

</div>

---

## ✨ What This App Does (In Plain English)

Instead of forcing you to use Suzuki's Mappls app, **SuperAccess** connects directly to your scooter's digital console over Bluetooth LE and sends **real Google Maps directions** straight to your dashboard — while keeping your personal data strictly on your phone.

| Feature | What it means for your ride |
|---|---|
| 🗺️ **Google Maps on Your Dash** | Use the normal Google Maps app you already know. Your scooter's LCD shows the next turn arrow, distance to the turn, total distance left, and ETA — with live traffic and automatic re-routing. |
| 🚫 **Bike-Restricted Road Warnings** | Flags expressways, sea links and no-motorcycle flyovers on your route (from OpenStreetMap; routes from Google's two-wheeler mode are trusted and not re-checked). Route cards and the map show a "bike not allowed" sign, and navigation warns you by voice and banner 600 m before so you can avoid a fine. Map data can be incomplete, so always obey road signs. |
| 🛡️ **SMS & OTP Hard-Blocked** | Bank SMS, OTP codes, and messaging apps (except WhatsApp) are **ignored in code before the notification text is even read**. Your OTPs never touch the app. |
| 📞 **Calls & WhatsApp Alerts** | See who is calling or messaging on WhatsApp without pulling out your phone. Optionally auto-decline unknown callers or send a *"Riding, will call back"* WhatsApp reply. |
| 📓 **Automatic Ride Diary** | Records every trip using your scooter's own Trip A / ODO meter, speeds, riding vs. stopped time, GPS route map, and **parked spot** (with walking directions back). Quick chai breaks don't split a ride in two. |
| ⛽ **Fuel Range That Learns** | Reads your scooter's 6 fuel bars + ODO and learns how many km each bar actually lasts for your riding style, plus tracks refills and mileage (`km/L` & ₹/km). |
| 🔋 **Zero-Drain Wake On Ignition** | Using Android's **Wake On Ignition**, the app goes completely to sleep when parked and wakes up automatically when you turn your scooter key on. |
| 📤 **Shareable Route Posters** | Export any trip or monthly recap as a clean route map card (transparent over a ride photo, dark, or light) for WhatsApp or Instagram. |
| 🔒 **Your Own Private Updates** | Checks **only** `MayureshRawal/AccessNav` on GitHub for new releases, signed exclusively with your private release key (`release.jks`). |

---

## 🔐 Privacy & Security Guarantees

This build was specifically hardened so you never have to worry about who sees your notifications, OTPs, or rides:

- **Zero SMS / OTP Access:** No `READ_SMS` or `RECEIVE_SMS` permissions exist. Inside [MapsNavListener.kt](app/src/main/java/com/mayureshraval/accessnav/nav/MapsNavListener.kt), a strict package allowlist drops all SMS/MMS, banking, and unrelated notifications **before** reading any notification `extras` or message text.
- **No Analytics, No Ads, No Cloud Account:** Zero third-party tracking SDKs (`app/build.gradle.kts` uses pure Kotlin + Android SDK only). All trips, routes, fuel logs, service reminders, and backups stay on your phone.
- **No Original Author Servers or Links:** Updates point exclusively to `MayureshRawal/AccessNav` (passed at build time via `BuildConfig.UPDATE_REPO`).
- **Private Signing Key + Separate App ID:** Built with package ID `com.mayureshraval.accessnav` and signed by your own private keystore in GitHub Secrets, so no third-party APK can ever overwrite your app.
- **Parking Area Labels Only:** Only Android's built-in `Geocoder` is kept enabled so your parked scooter spot and trip start/end points show readable neighborhood names (e.g., *Andheri*, *Bandra*).

---

## 📱 App Screenshots

<details>
<summary><b>Tap to view app & dashboard screenshots</b></summary>
<br>

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/screens/ride.webp" width="190" alt="Ride"><br><sub><b>Live Ride</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/trips.webp" width="190" alt="Trips"><br><sub><b>Ride Diary</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/trip.webp" width="190" alt="A Trip"><br><sub><b>Trip Map & Stops</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/share.webp" width="190" alt="Share Image"><br><sub><b>Share Poster</b></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top"><img src="docs/screens/fuel.webp" width="190" alt="Fuel"><br><sub><b>Fuel & Mileage</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/thermals.webp" width="190" alt="Thermals"><br><sub><b>Engine Temp</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/service.webp" width="190" alt="Service"><br><sub><b>Service & Docs</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/dash.webp" width="190" alt="Dash"><br><sub><b>Dash Settings</b></sub></td>
  </tr>
  <tr>
    <td align="center" valign="top"><img src="docs/screens/calls.webp" width="190" alt="Calls"><br><sub><b>Call Screening</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/messages.webp" width="190" alt="Messages"><br><sub><b>WhatsApp Alerts</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/appearance.webp" width="190" alt="Appearance"><br><sub><b>Themes</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/backup.webp" width="190" alt="Backup"><br><sub><b>Local Zip Backup</b></sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/screens/real-message.webp" width="380" alt="Alert on dash"><br><sub><b>Alerts shown right on the dash</b></sub></td>
    <td align="center" valign="top"><img src="docs/screens/real-widget.webp" width="380" alt="Home screen widget"><br><sub><b>Range, fuel bars & ODO widget</b></sub></td>
  </tr>
</table>

</details>

---

## 🏍️ Supported Suzuki Models (India)

Works with Indian **Suzuki Ride Connect** Bluetooth clusters (detected automatically from the cluster's 12-character BLE name):

| Scooter / Bike | BLE Name Code | Notes |
|---|---|---|
| **Suzuki Access (non-TFT)** | `SAS01`, `SAS02`, `SAS21`, `SBS4…` | Primary target (`5.0 L` tank / `1.0 L` reserve defaults) |
| **Access TFT / e-ACCESS** | `CS0…`, `CE…` | Family C protocol support |
| **Burgman Street / EX / TFT** | `AS11`, `AS12`, `BS11`, `BS12`, `BS31`, `BS32`, `BS51`, `CS1…` | Scooter protocols |
| **Avenis** | `BS21`, `BS22` | Scooter protocols |
| **Gixxer / SF / 250 / V-Strom SX** | `BM01`, `BM11`, `BM21`, `BM22` | Motorcycle protocols |

---

## 🚀 Getting Started (3 Simple Steps)

1. **Download & Install** the latest signed APK from [**Releases**](https://github.com/MayureshRawal/AccessNav/releases/latest).
2. **Prepare Your Phone:**
   - **Uninstall Suzuki Ride Connect** (the cluster only allows one app at a time).
   - Open your phone's **Bluetooth settings** and make sure your scooter is **NOT paired/bonded** there — the app connects directly via Bluetooth LE.
3. **Complete In-App Setup:**
   - Grant **Nearby Devices**, **Notification Access**, **Location (All the time)** for parked spot & route recording, and optionally **Contacts** for caller names.
   - Turn on **Wake On Ignition** (Android 12+) so nothing runs in the background while parked.
   - Switch your scooter ignition **ON**, pick your Access from the scan list, start a Google Maps route, and ride!

> 💡 **First-ride tip for Access (non-TFT):** Go to **Settings → Troubleshooting → Dash Test → Cycle All** once while connected to see every turn arrow your LCD supports.

---

## 🛠️ How Updates & Builds Work

You don't need Android Studio installed on your PC — GitHub Actions compiles, unit-tests, signs, and publishes every release automatically:

```bash
# After making any code changes:
git add -A
git commit -m "Describe your change"
git push origin master

# Publish a new signed APK release:
git tag v1.0.2
git push origin v1.0.2
```

Inside the app on your phone, tap **Settings → Updates → Check For Updates** to download and install new releases directly from `MayureshRawal/AccessNav`.

---

## 🙏 Credits & License

- Built for **Mayuresh Access ABS RC** ([MayureshRawal/AccessNav](https://github.com/MayureshRawal/AccessNav)), including the documented Suzuki Ride Connect BLE protocol ([docs/PROTOCOL.md](docs/PROTOCOL.md)).
- Google Maps notification arrow matching follows [KTM-Nav-GEN3](https://github.com/Pavanayi1/KTM-Nav-GEN3).
- Released under the **[MIT License](LICENSE)**.
