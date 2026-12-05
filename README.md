<div align="center">

<img src="docs/logo.png" width="132" alt="kirizuku">

# kirizuku

a lean shizuku manager for android 11 and up, built from [shizuku-next](https://github.com/rushiranpise/Shizuku-Next).
apps that use shizuku work with it unchanged.

[![stars](https://img.shields.io/github/stars/kasimeka/kirizuku?style=for-the-badge)](https://github.com/kasimeka/kirizuku/stargazers)
[![release](https://img.shields.io/github/v/release/kasimeka/kirizuku?style=for-the-badge&label=release)](https://github.com/kasimeka/kirizuku/releases/latest)
[![issues](https://img.shields.io/github/issues/kasimeka/kirizuku?style=for-the-badge)](https://github.com/kasimeka/kirizuku/issues)

</div>

## what it is

shizuku lets apps call android's system services with the privileges of the adb shell, without root. kirizuku is a
shizuku manager: it starts the shizuku server through the phone's own debugging services, keeps it running, and decides
which apps may use it. it keeps the `moe.shizuku.privileged.api` package name and speaks the shizuku protocol, so apps
built against any shizuku api find it and work with it as they are.

it starts over adb only, never as root, and it is english only.

## why use it

**it starts without wi-fi or usb debugging, and stays out of sight.** the loopback start method brings shizuku up on
the phone alone and keeps it up when wi-fi goes away, with usb debugging switched off the whole time. that makes it
the stealthiest way to run shizuku: wireless debugging and usb starts leave a debugging switch on that apps can see,
and the "start without wi-fi" option of other managers turns usb debugging on for every start. apps that refuse to
run while debugging is on don't notice loopback; it is tested with cib pay, which does. [how loopback works](#loopback)
is below.

**it tells you before you break it.** the debugging switches on the home screen follow the system settings live. turning
one off warns you first when that would stop shizuku or close the adb tcp port, and settings that would stop the
running server say so instead of failing quietly.

**it hides itself well.** hiding turns developer options, usb debugging, wireless debugging and other signals off
before a listed app starts, and back on when you leave it. it reacts to app launches as they happen rather than
polling, keeps things hidden through overlays such as biometric prompts, and only ever restores what it hid.

**its api is rewritten.** [kirizuku-api](https://github.com/kasimeka/kirizuku-api) is a kotlin rewrite of the shizuku
api, client, provider and server. it is compatible on the wire with apps built against upstream shizuku, user services
such as material files' `Android/data` access work, and `newProcess` is public api.

**kish replaces rish.** kish is a shell with shizuku's privileges for any terminal app. it returns real exit codes,
`kish CMD` runs one command the way sudo does, and plain `kish` opens an interactive shell. its loader, `kish.dex`, is
a few kilobytes and finds kirizuku by itself.

**it is built to be robust.** the parts that decide how shizuku starts and stays up are written as explicit state
machines with unit tests, not as flags spread across the app. one model of the phone's adb situation (the two
debugging switches, the tcp port and the running server) answers every "what happens if" question the app asks, from
the home screen's warnings to hiding's checks. each start method's connection setup, loopback's search for adb
included, is a set of named states with the moves between them spelled out, so a start in an odd situation lands in a
known state instead of a guess. strict linting with warnings as errors gates every build.

**it is small.** it ships no unused libraries: the icons it uses are plain vector drawables, and certificates and http
use what android already provides.

## loopback

android's wireless debugging only serves connections while the phone is on a wi-fi network, and usb debugging is the
setting most apps look for when they check whether debugging is on. loopback works around both.

when you start it, kirizuku asks android for wireless debugging. android starts adb for that request before it checks
for wi-fi, so adb comes up even when there is no network, and kirizuku connects to it on the phone itself. usb
debugging stays off throughout.

once shizuku is running, losing wi-fi doesn't stop it. android only watches wi-fi for wireless debugging it is actually
serving, so it leaves alone the adb that loopback brought up.

if shizuku has to start again with no wi-fi, kirizuku finds adb on its tcp port and reconnects by itself. if the
setting reads on while adb has stopped, it switches the setting off and on again to recover. with wi-fi on, loopback
starts the same way wireless debugging does.

## requirements

- android 11 or later
- wireless debugging, for starting without a computer; usb debugging and a computer work too

## install

download the apk from [releases](https://github.com/kasimeka/kirizuku/releases).

> kirizuku is signed with a different key from shizuku, thedjchi's fork and shizuku-next, so it can't install over
> them. export your settings, uninstall the old manager, then install kirizuku. a server the old manager started keeps
> running until it is stopped or the phone reboots.

## build

the nix dev shell has the pinned toolchain:

```sh
git clone --recurse-submodules https://github.com/kasimeka/kirizuku.git
cd kirizuku
nix develop -c gradle :manager:assembleRelease
```

`scripts/check.sh` runs every check a change has to pass: formatting, shellcheck, detekt, android lint, the unit tests
and the release build.

## credits

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku): the original shizuku, its server and its api
- [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku): the fork shizuku-next builds on, and its wiki
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next): the base kirizuku was forked from
- [Shevery](https://github.com/HmnDev-Tech/shevery) and [Nightzuku](https://github.com/kerneldroid/Nightzuku): the adb
  module api, the webui bridge and the catalog
- [ShizuWall](https://github.com/AhmetCanArslan/ShizuWall), [KernelSU-Next](https://github.com/KernelSU-Next/KernelSU-Next),
  [MMRL](https://github.com/MMRLApp/MMRL), and everyone who contributed upstream

## license

[GNU General Public License v3.0](LICENSE). code inherited from shizuku and shizuku-next keeps its apache license 2.0
notices; see [NOTICE](NOTICE).
