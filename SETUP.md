# CORE Insight Drone — Setup Guide

## Prerequisites

- Android Studio Hedgehog (2023.1.1) or newer
- JDK 17
- Android SDK 34
- DJI Matrice 4E + DJI RC Pro Enterprise controller
- DJI Developer account with MSDK V5 access

---

## 1. DJI SDK Registration

1. Go to [DJI Developer Center](https://developer.dji.com/user/apps)
2. Create a new App:
   - **App Type**: Mobile SDK
   - **Package Name**: `com.coreinsight.drone`
   - **Platform**: Android
3. Copy the generated **App Key**
4. Create `local.properties` from the template:

```bash
cp local.properties.example local.properties
```

5. Set your `DJI_API_KEY` in `local.properties`

The key is referenced in `AndroidManifest.xml` via:
```xml
<meta-data
    android:name="com.dji.sdk.API_KEY"
    android:value="${DJI_API_KEY}" />
```

---

## 2. Build the Project

```bash
./gradlew assembleDebug
```

Or open in Android Studio and sync Gradle.

> **Note**: The DJI MSDK V5 artifacts are fetched from `https://developer.dji.com/maven/`. Ensure you have internet access during the first build.

---

## 3. Supabase Setup

The app connects to the same Supabase project as the web platform. Credentials are already configured in `app/build.gradle.kts`:

```
SUPABASE_URL = https://esphlzrzwmzeozjmyvqm.supabase.co
SUPABASE_ANON_KEY = sb_publishable_zzmHc3HfGDfl6cAvgYbO2Q_575YjS0v
```

### Security: handling secrets

- **Never commit secrets.** `local.properties`, `*.env` and any `*-firebase-adminsdk-*.json` are gitignored.
- The Firebase **service-account JSON contains a private key**. Store it **outside** the repo (e.g. `~/.secrets/`) and point `firebaseServiceCredentialsFile` in `local.properties` to that path.
- The `SUPABASE_ANON_KEY` hardcoded in `app/build.gradle.kts` is the **publishable** anon key (safe for clients; row access is enforced by RLS). Do not place service-role keys in the app.
- If any secret was ever committed to a remote, **rotate it** at the provider.

### Run Migrations

Apply the SQL migrations in `supabase/migrations/` to your Supabase project:

1. **001_turbine_model_flight_config.sql** — Creates the flight config table with 23 seeded turbine models
2. **002_inspection_photo_rls.sql** — RLS policies for drone photo uploads
3. **003_upload_progress_rpc.sql** — RPC functions for progress tracking

Execute them in the Supabase SQL Editor (Dashboard → SQL Editor) in order.

---

## 4. Install on DJI Controller

The app runs on the DJI RC Pro Enterprise which runs Android. Install options:

### Option A: ADB Install
```bash
adb connect <controller_ip>:5555
adb install app/build/outputs/apk/prod/debug/app-prod-debug.apk
```

### Option B: USB Install
Connect the controller via USB-C and:
```bash
adb install app/build/outputs/apk/prod/debug/app-prod-debug.apk
```

### Option C: Release Build
```bash
./gradlew assembleProdRelease   # (flavor local: assembleLocalRelease, ver ENVIRONMENTS.md)
```
Sign with your keystore and distribute via MDM or sideload.

---

## 5. First Launch

1. Ensure the controller is connected to the Matrice 4E
2. Launch "CORE Insight Drone" app
3. Login with your inspector/admin credentials (same as web platform)
4. Select or create a campaign
5. Select a turbine to inspect
6. Configure flight parameters
7. Complete pre-flight checklist
8. Start mission

---

## 6. Architecture Overview

```
com.coreinsight.drone/
├── CoreInsightDroneApp.kt          # Application + Hilt + WorkManager
├── di/                             # Dependency Injection (Hilt modules)
├── domain/
│   ├── model/                      # Entities & enums
│   └── repository/                 # Repository interfaces
├── data/
│   ├── local/                      # Room DB + TokenStorage
│   ├── remote/                     # Retrofit APIs + DTOs
│   └── repository/                 # Repository implementations
├── dji/                            # DJI MSDK V5 integration
├── flightplan/                     # Waypoint generation + KMZ
├── sync/                           # Offline queue + upload manager
└── ui/
    ├── login/                      # Authentication
    ├── campaigns/                  # Campaign list & selection
    ├── mission/                    # Mission dashboard & preflight
    ├── flightconfig/               # Flight plan configuration
    ├── photos/                     # Photo preview
    └── sync/                       # Sync status
```

---

## 7. Key Technical Decisions

| Decision | Rationale |
|----------|-----------|
| Kotlin + MSDK V5 | Official DJI recommendation for Matrice 4 series |
| Room for offline | Zero data loss guarantee — photos persisted before upload |
| WorkManager for sync | Survives app/process death, respects battery/network |
| Encrypted SharedPreferences | JWT tokens secured via Android Keystore |
| Landscape-only UI | Matches DJI controller form factor |
| 56dp touch targets | Operable with work gloves (NFR-004) |

---

## 8. Troubleshooting

| Issue | Solution |
|-------|----------|
| SDK registration fails | Verify DJI_API_KEY and package name match |
| Drone not connecting | Ensure USB accessory mode is enabled on controller |
| Photos not uploading | Check network connectivity and Supabase RLS policies |
| RTK not fixing | Move to open area, wait 30-60s for RTK convergence |
| KMZ upload fails | Verify Matrice 4E firmware supports wayline missions |
