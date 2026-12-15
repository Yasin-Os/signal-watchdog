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
- **Rooted edition (v1.1.0):** root detection (`su -c id`), root-first
  airplane cycling, and root-only network mode forcing (see below).
  Root is optional — without it, the Shizuku path works as before.

## Root features (v1.1.0)

- **Root status line** in the app: "Root: ready ✓" or "Root: not
  available". Tap it to re-check (this triggers the Magisk/KernelSU grant
  prompt).
- **Airplane cycling priority:** root (`su`) first — via
  `cmd connectivity airplane-mode enable/disable`, falling back to the
  settings+broadcast pair — then Shizuku, then a tap-to-toggle
  notification. The event log records which path and exit codes were used.
- **Network mode (root)** buttons: Auto (LTE/3G/2G), LTE only, 3G only,
  2G only. Sets `preferred_network_mode` (and per-SIM variants) via `su`,
  then cycles airplane mode to apply. Honest trade-offs: 2G/3G-only
  improves reach in weak areas but kills data speed; LTE-only can drop
  calls where VoLTE is weak. If root is unavailable, tapping a button just
  shows a message — nothing breaks.
- **Band lock is NOT included**, deliberately: MediaTek AT-command band
  locking is device-specific and risky (wrong commands can leave the modem
  in a bad state), so it is left out. And as noted above, none of this
  increases real signal strength — it only controls which network/tower
  the phone attaches to.

## Shizuku (needed for automatic toggling without root)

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
[v1.1.0 release](../../releases/tag/v1.1.0) (v1.0.0 remains available).

© Yasin Adnan
