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
- **start config & diagnostics:**
  - truth-table `StartConfigPolicy` so mutually exclusive wireless / usb / tcp / start-without-wifi toggles can't put the app in a broken state
  - clear stop warnings on home when toggling off the last active adb transport, plus explicit portable-hotspot conflict warnings when starting without wi-fi
  - diagnostics block now includes the device's current local ip
- **ui polish:**
  - fixed clipped rounded corners on amoled card borders in modules / catalog screens
  - removed upstream donation / crowdin links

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
