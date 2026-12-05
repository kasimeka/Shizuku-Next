<div align="center">

<img src="docs/logo.png" width="132" alt="kirizuku">

# kirizuku

kirizuku is a lean Shizuku manager for Android 11 and later, built from
[Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next). Apps that use Shizuku work with it unchanged.

[![stars](https://img.shields.io/github/stars/kasimeka/kirizuku?style=for-the-badge)](https://github.com/kasimeka/kirizuku/stargazers)
[![release](https://img.shields.io/github/v/release/kasimeka/kirizuku?style=for-the-badge&label=release)](https://github.com/kasimeka/kirizuku/releases/latest)
[![issues](https://img.shields.io/github/issues/kasimeka/kirizuku?style=for-the-badge)](https://github.com/kasimeka/kirizuku/issues)

</div>

## What it is

Shizuku lets apps call Android's system services with the privileges of the ADB shell, without root. kirizuku is a
Shizuku manager: it starts the Shizuku server through the phone's own debugging services, keeps it running, and
decides which apps may use it. It keeps the `moe.shizuku.privileged.api` package name and speaks the Shizuku protocol,
so apps built against any version of the Shizuku API find it and work with it as they are.

It starts the server over ADB only and never runs it as root. The app is in English only.

## Why use it

**It starts without Wi-Fi or USB debugging, and it stays out of sight.** The Loopback start method brings Shizuku up
on the phone alone and keeps it running when Wi-Fi goes away, with USB debugging switched off the whole time. That
makes it the stealthiest way to run Shizuku. Wireless debugging and USB starts leave a debugging switch on that apps can
see, and the "start without Wi-Fi" option of other managers turns USB debugging on for every start. Apps that refuse to
run while debugging is on don't notice Loopback; it has been tested with CIB Pay, which checks for exactly that. The
[Loopback](#loopback) section below explains how it works.

**It tells you before you break it.** The debugging switches on the home screen follow the system settings as they
change. When turning one off would stop Shizuku or close the ADB TCP port, the app warns you first, and a setting that
would stop the running server says so instead of failing quietly.

**It hides itself well.** Hiding turns off Developer options, USB debugging, wireless debugging and other signals
before a listed app starts, and turns them back on when you leave it. It reacts to app launches as they happen instead
of polling, keeps everything hidden through overlays such as biometric prompts, and only ever restores what it hid.

**It is built to be robust.** The parts that decide how Shizuku starts and stays up are written as explicit state
machines with unit tests, not as flags spread across the app. A single model of the phone's ADB situation, made of the
two debugging switches, the TCP port and the running server, answers every "what happens if" question the app asks,
from the warnings on the home screen to the checks that hiding makes. Each start method's connection setup, including
Loopback's search for ADB, is a set of named states with the moves between them spelled out, so a start in an unusual
situation lands in a known state instead of a guess. Every build has to pass strict linting that treats warnings as
errors.

**Its API is rewritten.** [kirizuku-api](https://github.com/kasimeka/kirizuku-api) is a Kotlin rewrite of the Shizuku
API, client, provider and server. It is compatible on the wire with apps built against upstream Shizuku, user services
such as Material Files' access to `Android/data` work, and `newProcess` is part of the public API.

**kish replaces rish.** kish is a shell with Shizuku's privileges that works in any terminal app. It returns real exit
codes, `kish CMD` runs a single command the way sudo does, and `kish` on its own opens an interactive shell. Its
loader, `kish.dex`, is only a few kilobytes and finds kirizuku by itself.

**It is small.** It ships no unused libraries. The icons it uses are plain vector drawables, and it handles
certificates and HTTP with what Android already provides.

## Loopback

Android's wireless debugging only serves connections while the phone is on a Wi-Fi network, and USB debugging is the
setting most apps look at when they check whether debugging is on. Loopback works around both.

When you start it, kirizuku asks Android for wireless debugging. Android starts ADB for that request before it checks
for Wi-Fi, so ADB comes up even when there is no network, and kirizuku connects to it on the phone itself. USB
debugging stays off throughout.

Once Shizuku is running, losing Wi-Fi doesn't stop it. Android only watches Wi-Fi for wireless debugging that it is
actually serving, so it leaves alone the ADB that Loopback brought up.

If Shizuku has to start again without Wi-Fi, kirizuku finds ADB on its TCP port and reconnects by itself. If the
wireless debugging setting reads as on while ADB has stopped, kirizuku switches the setting off and on again to
recover. When Wi-Fi is on, Loopback starts the same way wireless debugging does.

## Requirements

kirizuku needs Android 11 or later. To start Shizuku without a computer, the phone needs wireless debugging, which
every Android 11 phone has; starting over USB debugging from a computer works as well.

## Install

Download the APK from the [releases page](https://github.com/kasimeka/kirizuku/releases).

> kirizuku is signed with a different key from Shizuku, thedjchi's fork and Shizuku-Next, so it can't be installed over
> them. Export your settings, uninstall the old manager, and then install kirizuku. A server that the old manager
> started keeps running until it is stopped or the phone reboots.

## Build

The Nix dev shell provides the pinned toolchain:

```sh
git clone --recurse-submodules https://github.com/kasimeka/kirizuku.git
cd kirizuku
nix develop -c gradle :manager:assembleRelease
```

`scripts/check.sh` runs every check that a change has to pass: formatting, shellcheck, detekt, Android lint, the unit
tests and the release build.

## Credits

kirizuku builds on the work of many people. [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) is the original
Shizuku, with its server and API. [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku) is the fork that
Shizuku-Next builds on, and its wiki is a useful guide. [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next)
is the base that kirizuku was forked from. [Shevery](https://github.com/HmnDev-Tech/shevery) and
[Nightzuku](https://github.com/kerneldroid/Nightzuku) created the ADB module API, the WebUI bridge and the module
catalog. Thanks also go to [ShizuWall](https://github.com/AhmetCanArslan/ShizuWall),
[KernelSU-Next](https://github.com/KernelSU-Next/KernelSU-Next), [MMRL](https://github.com/MMRLApp/MMRL), and everyone
who has contributed upstream.

## License

kirizuku is licensed under the [GNU General Public License v3.0](LICENSE). Code inherited from Shizuku and Shizuku-Next
keeps its Apache License 2.0 notices, which are listed in [NOTICE](NOTICE).
