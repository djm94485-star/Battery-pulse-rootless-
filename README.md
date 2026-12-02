<p align="center"><img src="branding/icon.png" width="128" alt="BatteryPulse icon"></p>

# BatteryPulse (app)

The BatteryPulse KernelSU module as a standalone Android app. Same frosted-glass Monet WebUI, now with its own launcher icon.

- Live charging stats: level, voltage, current, power, temperature, health, cycle count
- Drain / charge graph with touch scrubbing and "which app was on screen"
- Insights and per-app drain list (real app names and icons)
- Overnight drain check: deep-sleep %, %/h and the top kernel wakeup sources
- Records a sample every 15 s in the background (foreground service, restarts after boot)

## Root or no root

The app checks for root when it starts and picks the best mode on its own:

| | With root (KernelSU, Magisk, ...) | Without root |
|---|---|---|
| Battery level, voltage, current, power, temp, health | yes | yes (Android APIs; a few phones hide current) |
| Drain graph and insights | yes | yes |
| Which app drained the battery | yes | yes, after you tap **Allow usage access** once |
| Overnight check: deep sleep %, %/h | yes | yes |
| Overnight check: kernel wakeup sources | yes | no (Android does not allow it) |
| Cycle count / battery health % | when the kernel exposes it | Android 14+ phones that report it |

If you installed the old module, remove it first.

## Get the APK (easiest: GitHub builds it for you)

1. Create a new GitHub repository and upload everything from this zip (keep the folder structure, including `.github/`).
2. Open the **Actions** tab, run **Build APK** (it also runs on every push).
3. When it is green, open the run and download the **BatteryPulse-APK** artifact. Inside: `BatteryPulse-release.apk` and `BatteryPulse-debug.apk`.
4. Optional: push a tag like `v1.4.0` and the APKs are attached to a GitHub Release.

Both APKs are signed with the debug key, so they install directly. Update from the same workflow only; a different signing key needs an uninstall first.

## Build locally

Android Studio (Koala or newer): *Open* this folder, let Gradle sync, *Build > Build APK(s)*.
Command line (JDK 17 + Android SDK installed): `./gradlew assembleRelease`, APK in `app/build/outputs/apk/release/`.

## How it works

| Piece | Job |
|---|---|
| `assets/webroot/index.html` | The original WebUI. A small bridge named `ksu` keeps its code unchanged |
| `ShellSession` | One persistent root shell. Runs the page's commands when root is available |
| `NativeStats` / `NativeSampler` | Rootless mode: same data from BatteryManager, PowerManager and UsageStats, in the same text format |
| `JsBridge` | `ksu.spawn`, `ksu.exec`, `ksu.getPackagesInfo` plus data/script paths and root status |
| `CollectorService` | Foreground service that keeps `collector.sh` (15 s sampler) alive |
| `BootReceiver` | Restarts the recorder after boot or app update |
| `IconHandler` / `CssHandler` | App icons for the drain list, and the phone's Monet colours as CSS variables |

Data lives in the app's private folder (`files/batterypulse/history.csv`); clearing the app's storage resets it.
Min Android 10 (API 29). Monet colours need Android 12+, older phones get the green fallback theme.
