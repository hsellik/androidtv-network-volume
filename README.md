# Android TV Network Volume

<img src="docs/badge.png" alt="The level badge on the TV screen" width="230">

Use the TV remote's volume keys to set your receiver's volume over the home network, and see the
receiver's real level on the TV screen.

> **Made to be adapted, not just installed.** TV and receiver setups differ: other TV brands,
> other receivers with other network APIs, other sound routing. This repository is a working,
> documented base for an AI coding agent (or you) to build the version for your own living room.
> Point the agent at this README, tell it your TV and receiver, and let it adapt the receiver
> client and the setup steps.

Built for a Sony Bravia (Google TV 12) with a Yamaha RX-V685. The TV side should work on other
Android TVs, only the Bravia is tested; the receiver side speaks the Yamaha MusicCast API.

## The idea

Normally the TV sends each volume press to the receiver over the HDMI cable (HDMI-CEC). That path
is slow: the receiver moves half a dB per press, reacts late, and the TV draws its own volume bar
from the receiver's delayed reports, so the number on screen lags and jumps.

This app switches the TV's HDMI-CEC volume control **off**. That one change removes the TV's laggy
volume bar entirely, because the TV no longer has a receiver to report on. The volume keys then only
move the TV's internal counter. The app watches that counter and sets the receiver over the network
instead: the receiver reacts in milliseconds, every press is a full 1 dB, and the only number on
screen is the receiver's own, confirmed by the receiver itself.

## How it works

```
  Remote VOL+/−
       │
       ▼
  TV volume counter          (HDMI-CEC volume control is off: the TV sends nothing to the
       │                      receiver and draws no volume bar of its own)
       │ counter changed
       ▼
  Network Volume app ──── set level ────▶  Receiver
       ▲                                        │
       │◀──────── level confirmed ──────────────┘   ~30 ms later
       │
       ▼
  Badge on screen: the receiver's real level
```

- Apps on Google TV cannot see volume key presses, but they are told when the TV's volume counter
  (0..100) changes. With HDMI-CEC volume control off, that counter is all a press moves.
- The app keeps a simple rule: TV counter = receiver level in 0.5 dB units, halved and rounded up,
  kept between 2 and 98 because the TV stops reporting at 0 and 100. Each counter step makes the
  app set the receiver to a new absolute level; the TV's own counter rewrites land on the same
  value and are ignored.
- The receiver confirms every change over the network within milliseconds. A delayed read-back
  catches anything missed.

## Setup

1. Enable USB debugging on the TV and connect from a computer: `adb connect <TV-IP>:5555`
2. Switch off the TV's HDMI-CEC volume control. This is a hidden Android TV setting; it stays off
   after reboots and after uninstalling the app:
   ```sh
   adb shell cmd hdmi_control cec_setting set volume_control_enabled 0
   ```
3. Install the app and switch it on in the TV's accessibility settings:
   ```sh
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   adb shell settings put secure enabled_accessibility_services com.hendrig.networkvolume/.NetworkVolumeAccessibilityService
   adb shell settings put secure accessibility_enabled 1
   ```
   Or open the app and use "Open accessibility settings".
4. Open the app on the TV and enter the receiver's IP address.
5. Logs: `adb logcat -s NetworkVolume`.

To give the TV remote back to HDMI-CEC (for example for a soundbar), run step 2 with `1` instead of `0`.

After reinstalling the app, switch it off and on again in accessibility settings (or run the two
`settings put` commands above), otherwise the TV keeps running the old copy.

## Using it

- Volume keys: 1 dB per press. Holding repeats about 10 times a second.
- Mute key: mutes the TV output and the receiver.
- The level badge appears bottom-left when you press a volume key. If the receiver is in standby it
  shows "Off" bottom-right instead.
- If the TV is set to its own speakers, the app stays out of the way and the volume keys work as normal.
