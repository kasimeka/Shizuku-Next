<div align="center">

<img src="docs/logo.png" width="132" alt="kirizuku">

# kirizuku

a stripped-down hard fork of [shizuku-next](https://github.com/rushiranpise/Shizuku-Next) — keeps the `moe.shizuku.privileged.api` package name and shizuku api, drops the bloat, and fixes the rough edges.

[![stars](https://img.shields.io/github/stars/kasimeka/kirizuku?style=for-the-badge)](https://github.com/kasimeka/kirizuku/stargazers)
[![release](https://img.shields.io/github/v/release/kasimeka/kirizuku?style=for-the-badge&label=release)](https://github.com/kasimeka/kirizuku/releases/latest)
[![issues](https://img.shields.io/github/issues/kasimeka/kirizuku?style=for-the-badge)](https://github.com/kasimeka/kirizuku/issues)

</div>

## why this fork exists

shizuku-next is great feature-wise, but shipping 37k+ classes of unused dependencies makes release builds crawl (especially on-device in termux) and a few hiding / adb-state edge cases needed real fixes.

### what changed here

- **way leaner deps & faster r8:**
  - dropped `material-icons-extended` and `material-icons-core` — vendored only the 152 icons the app actually uses as plain android `<vector>` xml drawables
  - dropped `org.bouncycastle` (−7,234 classes) — replaced with a small pure-jdk x.509 v3 cert builder + android's built-in `BKS` keystore
  - dropped `okhttp` + `okio` (−424 classes) — replaced with a small `HttpURLConnection` helper
  - pruned dead `preference`, `recyclerview`, `appiconloader`, and `ui-tooling-preview` deps
  - tuned `gradle.properties` + `-dontoptimize` (keeps full shrinking, obfuscation, and resource shrinking) so release builds minify in ~1 min on-device instead of 6+ min
- **hiding & anti-detection fixes:**
  - hybrid event-driven pre-launch hiding via `IActivityController` (zero idle polling when attached, hides adb/dev options before the target app's `onCreate` runs)
  - fixed `putBack()` blindly turning developer options back on when it never hid them
  - holds hiding across non-activity overlays (like biometric prompts) and allows selecting system apps in hiding lists
  - only keeps the adb transport(s) actually needed by the active start method
- **shizuku api rewritten:** [kirizuku-api](https://github.com/kasimeka/kirizuku-api) is a kotlin rewrite of the shizuku api, client, provider and server, wire compatible with apps built against upstream shizuku
  - user services work again (material files' `Android/data` access timed out)
  - `newProcess` is public api again, so adb modules, the terminal and every shell read stop reporting "shizuku is not running"
- **kish replaces rish:** real exit codes, `kish CMD` runs a command the way sudo does, plain `kish` opens a coloured shell, and a 3 kb `kish.dex` loader finds kirizuku by itself
- **adb only:** root and system (uid 1000) start methods removed, along with libsu and every root-only feature; the server is only ever started over adb
- **android 11 and up:** wireless debugging is how it starts without a computer, and it exists from android 11; every pre-11 code path is gone
- **loopback start method:** starts and stays up with usb debugging off and no wi-fi; see [loopback](#loopback-vs-start-without-wi-fi)
- **adb state read live, not remembered:**
  - the home debugging buttons follow the settings as they change, whoever changes them
  - turning a debugging switch off warns first when it would stop shizuku or close the adb tcp port, and says how shizuku is running right now
  - one model of the phone's adb world (`AdbEnvironment`) answers those warnings, the settings that would cut the running server, and hiding's session check
- **start config & diagnostics:**
  - `StartConfigPolicy` decides which settings a start method can use; settings no longer grey out or switch off because of the chosen method, each one names the methods it doesn't work with, and only a setting that would stop the running server greys out
  - "adb without developer options" never turns usb debugging on behind your back (it restarted adbd and killed the server it had just started)
  - default classic adb port is 54321
  - diagnostics block now includes the device's current local ip
- **ui polish:**
  - fixed clipped rounded corners on amoled card borders in modules / catalog screens
  - english only: translations, crowdin and the language picker are gone, as are the upstream donation links and the contributors wall

## loopback vs "start without wi-fi"

shizuku-next's "start without wi-fi" was an experimental toggle next to the start method. on a phone it:

- switched usb debugging on before every start, which banking and payment apps that check for usb debugging flag, and turning it back off afterwards stopped the server
- couldn't come back by itself after wi-fi dropped: the restart waited up to 130 s for a wireless debugging port that android never advertises without wi-fi, so you had to stop and start it by hand
- was two settings (the toggle and the method) that could disagree about how a start should work

loopback is a start method of its own, built on how android 15 actually behaves (`AdbService` starts adbd for the wireless debugging setting before `AdbDebuggingManager` decides whether to serve it):

- **usb debugging stays off.** tested with a banking app that checks for it: shizuku works, the app doesn't flag it
- **wi-fi turning off doesn't stop it.** once up, adbd is held by a wireless debugging setting android refused to serve, and android only watches wi-fi for wireless debugging it serves
- **when it does have to restart without wi-fi, it reconnects by itself** on the classic port adbd keeps listening on, still with usb debugging off. it watches the port while it asks for wireless debugging, stops asking before connecting (the asking keeps android's adb service too busy to approve the connection), and unsticks the state where the setting reads on but adbd stopped. that search is an explicit state machine (`LoopbackPortSearch`) with unit tests
- **with wi-fi on, it starts like wireless debugging,** flipping a setting left stuck at 1 so android actually serves it

## install

grab an apk from [releases](https://github.com/kasimeka/kirizuku/releases).

> **heads up:** different signing key than official shizuku / thedjchi / shizuku-next. export your settings, uninstall the old app first, then install kirizuku (any running server from the old install stays up until stopped or rebooted).

## build

```sh
git clone --recurse-submodules https://github.com/kasimeka/kirizuku.git
cd kirizuku
./gradlew :manager:assembleRelease
```

debug build:

```sh
./gradlew :manager:assembleDebug
```

unit tests:

```sh
./gradlew :manager:testDebugUnitTest
```

## credits

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — original shizuku, server, and api
- [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku) — upstream fork & wiki
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) — base this hard fork branched from
- [Shevery](https://github.com/HmnDev-Tech/shevery) & [Nightzuku](https://github.com/kerneldroid/Nightzuku) — adb module api, webui bridge, and catalog
- [ShizuWall](https://github.com/AhmetCanArslan/ShizuWall), [KernelSU-Next](https://github.com/KernelSU-Next/KernelSU-Next), [MMRL](https://github.com/MMRLApp/MMRL), and all upstream contributors

## license

[GNU General Public License v3.0](LICENSE). Code inherited from Shizuku and Shizuku-Next keeps its Apache License 2.0 notices; see [NOTICE](NOTICE).
