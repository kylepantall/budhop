# BudHop

Galaxy Buds controls in the Mac menu bar, built so the buds can move to your
phone and stay there.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/menu-dark.png"><img src="docs/screenshots/menu.png" width="360" alt="The quick panel under the menu-bar icon"></picture>
</p>

BudHop is an independent fork of [Budsy](https://github.com/vedatkilic/budsy)
by Vedat Kılıç (MIT). It is a separate app with its own name and bundle
identifier, and is not maintained or supported by the Budsy author.

> Unofficial. Not affiliated with or endorsed by Samsung. "Galaxy Buds" is a
> trademark of Samsung Electronics.

## What is different from Budsy

| Area | Budsy 1.6.2 | BudHop |
|---|---|---|
| Buds leave for the phone | The Mac dials them again within seconds and takes them back | The Mac leaves them alone |
| Buds away or in the case | The Mac pages them about a fifth of the time | Nothing is sent |
| Buds link to the Mac by themselves | Control channel attaches | Same, detected from the audio device list instead of by dialling |
| "To phone", then the buds come back to the Mac | Still shown as "Audio on phone" | The hand-off ends and the controls return |
| After the Mac wakes | The Mac dials the buds | The Mac waits for the buds to link, or for you to click Connect |

Everything else (noise control, equalizer, touch controls, find my earbuds,
firmware updates) is Budsy's.

## Moving the buds

| You want | Do this |
|---|---|
| Buds on the phone | Play something on the phone, or pick the buds there. BudHop's "To phone" also drops the Mac's link at once |
| Buds on the Mac | Click **Connect** / **Connect on Mac** in BudHop, or pick the buds in the macOS Bluetooth or Sound menu |

### Auto switch with a Samsung phone

With BudHop connected, playing something moves the buds: press play on the
phone and they go to the phone, press play on the Mac and they come back. The
phone needs no app.

On the phone, in the buds' settings under **Manage connections**:

1. Turn on **Seamless earbud connection**.
2. Turn on **Auto switch Buds** (this needs a Samsung account).

Then connect the phone and the Mac to the buds at the same time once, so
BudHop can learn which account to match. BudHop sets the buds' auto switch
flag on every connection. Alert sounds and command line tools on the Mac never
move the buds.

Once that is done, playing something on the Mac also connects the buds to it
if they are not linked, for example after the case, when they may join the
phone alone. This happens even if you meant to use the Mac's speakers.

When the phone takes the buds while the Mac is playing, for a call or for
music, BudHop pauses the Mac. It plays again if the buds come back within
30 minutes.

The messages on the buds' auto switch channel were worked out by
[BudsSwitch](https://github.com/furkanisikay/BudsSwitch).

## Build

Needs macOS 14 or later on Apple silicon, with Xcode or the Command Line Tools.

```bash
./build.sh
```

```bash
open BudHop.app
```

Quit Budsy first if it is running: the buds have one control channel, and
Budsy will keep dialling them.

`build.sh` signs with a code signing certificate named `BudHop Signing` (or the
name in `BUDHOP_SIGN_ID`) if your keychain has one, so macOS keeps Bluetooth
access across rebuilds. Without it the build is ad-hoc signed, and macOS asks
again after each rebuild.

## Test

```bash
swift test
```

## License

MIT, see [LICENSE](LICENSE). Original work © Vedat Kılıç.
