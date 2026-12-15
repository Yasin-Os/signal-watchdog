# Signal Watchdog

A small Android app that watches your mobile signal strength. If the signal
stays very weak for a sustained period, it cycles airplane mode (on for ~4
seconds, then off) so the phone re-registers on the strongest available
tower instead of clinging to a weak one.

**Honest note:** this cannot increase real signal strength or range — no app
can. Antenna, distance to the tower, and obstacles decide that. What it does
is fix the common case where the phone stays attached to a distant/weak cell
even though a stronger one is available.

## Features

- Live signal in dBm with quality word (Excellent/Good/Fair/Weak), operator
  name, and network type (4G/5G/3G/2G)
- Adjustable weak threshold (-130 to -90 dBm, default -115)
- Sustained-weak time choice: 1 / 2 / 5 minutes (default 2)
- At most one airplane cycle every 10 minutes
- Foreground service with a persistent notification showing current dBm
- Event log with timestamps
- "Cycle airplane mode now (test)" button
- No root required

## Shizuku (needed for automatic toggling)

Android does not let a normal app toggle airplane mode. This app uses
[Shizuku](https://shizuku.rikka.app/) to run the shell commands with shell
privileges — no root needed.

1. Install Shizuku from Google Play or its website.
2. Open Shizuku and start it via **wireless debugging**:
   - Enable Developer options and **Wireless debugging** in phone Settings.
   - In Shizuku, tap "Start via Wireless debugging" and follow the pairing
     steps (pairing code from Settings → Wireless debugging → Pair device).
   - Note: Shizuku stops after every reboot; start it again the same way.
3. Open Signal Watchdog and tap the yellow Shizuku status line to grant
   permission. It should turn into "Shizuku: ready ✓".

If Shizuku is not running or permission is denied, the app instead posts a
high-priority notification — tap it to open the connectivity panel and toggle
airplane mode yourself.

## Usage

1. Install the APK and grant the requested permissions (Location for cell
   info, Phone state for network type, Notifications for status).
2. Make sure Shizuku is running and permission is granted (see above).
3. Tap **Cycle airplane mode now (test)** once to verify the airplane icon
   toggles on and off by itself.
4. Tap **Start Watchdog**. On HiOS/TECNO, also set the app's battery usage to
   **Unrestricted** (Settings → Battery → App battery management) so the
   system does not kill the service.

## Build

Kotlin + plain Android Views, minSdk 31, targetSdk 35. Built with GitHub
Actions (Gradle 8.7, AGP 8.5.2, JDK 17); the APK is attached to the
[v1.0.0 release](../../releases/tag/v1.0.0).

© Yasin Adnan
