# HyperLine TUNE 1.1.0

Android (Kotlin + Jetpack Compose) OBD-II diagnostic and tuning-analysis app for an
**Audi A5 Coupe 8T, 2008, 1.8 TFSI 170 hp, 6-speed manual** (ECU label from your files: Bosch MEDC17, 8T0907115A, CABD).
Free and open-source components only. Not yet tested on a real car.

## Build the APK on your phone (no app installs, free)
1. On the phone, open github.com in the browser (menu → "Desktop site") and create a free account.
2. **+ → New repository**: name `hyperline-tune`, Public, tick "Add a README", Create.
3. **Add file → Upload files**: pick `HyperLineTUNE.zip` (do NOT unzip it) → **Commit changes**.
4. **Add file → Create new file**, name: `.github/workflows/build.yml` (typing the slashes creates the folders). Paste the text below and commit.
5. **Actions** tab → **Build APK from zip** → **Run workflow** (if asked, tap "I understand my workflows, go ahead and enable them"). Wait ~5-8 min for the green check.
6. Open the finished run → **Artifacts → HyperLineTUNE-apk** (downloads a zip).
7. My Files → Downloads → tap the zip → Extract → tap the `.apk` → allow "Install unknown apps" for My Files → Install.

If the run turns red, open it, copy the error from the failed step and send it to the developer.

```yaml
name: Build APK from zip
on: workflow_dispatch
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - run: unzip -q HyperLineTUNE.zip
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17
      - uses: android-actions/setup-android@v3
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: "8.7"
      - run: gradle assembleDebug --no-daemon --stacktrace
        working-directory: HyperLineTUNE
      - uses: actions/upload-artifact@v4
        with:
          name: HyperLineTUNE-apk
          path: HyperLineTUNE/app/build/outputs/apk/debug/*.apk
```
(Uploading the unzipped project instead? The workflow in `.github/workflows/build-apk.yml` inside the zip builds it directly.)

## First run on the car
1. Plug in the ELM327, ignition ON (engine off first). Open the app → CONNECT BLUETOOTH → allow permission → pair (PIN 1234 / 0000) → tap the adapter.
2. **ANALYSIS → ECU REPORT**: creates a text file with the raw answers of your ECU and shares it. Send it to the developer. It decides which values (requested boost, etc.) can be read at all.
3. Check the dashboard: anything unsupported shows **N/A**.

## What is new in 1.1.0
- **Pull analysis** (ANALYSIS screen): finds full-throttle pulls in live or saved logs, shows peak boost, boost per 500 rpm and the shortfall against **your own target boost curve** (TARGET BOOST CURVE: enter rpm / bar from your map software; the app never invents targets).
- **ECU report**: raw adapter/ECU answers for support work.
- **Readiness monitors** in DIAGNOSTICS (ready / not ready, standard OBD-II).
- Vehicle profile shows your ECU label.

## What is real and what is N/A
Only standard OBD-II Mode 01/02/03/04/06/07/09/0A requests are used, and values only if the ECU advertises them.
- Boost (gauge) = MAP − barometric pressure (calculated; N/A if either PID is missing).
- Requested boost: only via standard PID 0x70 if the ECU reports it, otherwise N/A.
- Knock retard and injector duty: no standard PID; VAG-specific protocols are not implemented until verified. Always N/A.
- No horsepower or "safe boost" estimates are made.
- Pull analysis needs a throttle-position and RPM reading.
