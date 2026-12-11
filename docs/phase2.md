# Phase 2: mapping, curve, side button

Date: 2026-10-22. Order is in [roadmap.md](roadmap.md). The phase 1 process is still `tools/stylusctld.c`. This phase adds configuration.

## What this phase has to show

- Configuration is one json file. The daemon rereads it on `SIGUSR1`. The tablet does not have to be replugged.
- The active area can stretch to fill, fit with a crop, or take a rectangle on the tablet first and then apply either of those.
- Pressure follows a Bézier, with an optional deadzone. Output is still 0–4095.
- `BTN_STYLUS` can be left as-is, or inject a chord. `BTN_TOOL_RUBBER` is still the eraser by default, or it can become a shortcut or `BTN_STYLUS2`.
- In Concepts, stroke extent and pressure follow the json. The side-button shortcut works in an app that understands Ctrl+Z.

The internal `sec_e-pen` is still not grabbed. A rectangle anywhere on the screen is not in this phase. That waits until the settings app can report rotation.

## Process

With no config file, behavior matches phase 1: events pass through, and no IDC is written.

With a config, the virtual device is still `INPUT_PROP_POINTER`. Stretch and fit are applied by the daemon first, so that after the system's one uniform scale the point lands on the wanted screen position, and then the point is handed to inputflinger. The hover cursor stays, and the sources stay `MOUSE | STYLUS`.

An external tablet does not follow screen rotation. `touch.orientationAware` stays off, and the daemon does not write an IDC. Any IDC previously written from the virtual device name is deleted when the virtual device is opened. `Vendor_0531_Product_0104.idc` is not written. Fit and stretch are computed in the tablet's own X and Y. Width and height are the current viewport. inputflinger still applies its original uniform scale, then cancels the viewport rotation. In landscape the tablet's long side faces the screen's long side. In portrait the screen is 12:20, so fit crops the tablet's long side to the same ratio, and that crop's long side equals the tablet's short side. Left and right stay the tablet's left and right. Changing only the curve, the crop, or the buttons does not rebuild the virtual device, so a pen that is down stays down. The virtual device is still rebuilt when config goes from absent to present, or from present to absent.

Screen size and rotation come from the internal viewport in `dumpsys display`. They are not read while the pen is down. They are read again about five seconds after the pen leaves, or when the config is reread. If the pen is still on the tablet after a rotation, the crop edge waits for that update.

`fit` covers the whole screen with the same ratio the system uses. Extra tablet surface is dropped according to `crop`: `left` / `right` / `top` / `bottom` / `center`. `right` and `bottom` drop the high end, matching the system's original crop. `stretch` fills X and Y independently. `mapping.rect` is `[x0, y0, x1, y1]` in the tablet's raw coordinates. That region is taken first, then mapped by `mode`. Points outside the rectangle stick to the edge.

The pressure curve is a cubic Bézier on 0–1. Eight numbers are four control points. The six numbers in the roadmap treat the middle point as both middle control points. The deadzone is also 0–1. Pressure below it becomes 0. The rest goes through the curve. The output is multiplied back across the axis min and max.

For `BTN_STYLUS`, `shortcut` does not forward the side button itself. A separate keyboard named `StylusCtrl keys` is created. On press, modifiers go down before the main key. On release, the order is reversed. For `BTN_TOOL_RUBBER`, `eraser` still prefers the eraser. `stylus2` sends `BTN_STYLUS2` and keeps the tip tool. `shortcut` also does not send the eraser. The HP pen's tail eraser and the stock pen's second side button are still the same bit.

`SIGINT`, `SIGTERM`, and `SIGHUP` still exit and release the grab. Reread uses only `SIGUSR1`.

## Config

`/data/adb/stylusctrl/config.json` is tried first. If it is missing, `/data/local/tmp/stylusctrl.json` is read. `--config` can name another path.

```json
{
  "match": { "vendor": "0531", "product": "0104" },
  "mapping": { "mode": "fit", "crop": "center" },
  "pressure": { "curve": [0.0, 0.0, 0.4, 0.7, 1.0, 1.0], "deadzone": 0.0 },
  "buttons": { "BTN_STYLUS": { "action": "shortcut", "keys": ["CTRL", "Z"] } },
  "tools": { "eraserWins": true }
}
```

Once `match` is set, only that vendor and product are grabbed. The internal pen has no `INPUT_PROP_POINTER` anyway, so it is not selected.

`mapping.mode` can also be `stretch` or `passthrough`. `buttons.BTN_TOOL_RUBBER.action` can be `eraser`, `shortcut`, or `stylus2`. The side-button action `passthrough` leaves the button as-is.

## Build and run

```sh
tools/build.sh
adb push out/stylusctld /data/local/tmp/stylusctld
adb shell /data/local/tmp/stylusctld --check
adb shell /data/local/tmp/stylusctld
```

A process that is already running has to be stopped before this build is started. Stop it with Ctrl-C. After editing the json:

```sh
adb shell kill -USR1 $(pidof stylusctld)
```

`-v` still prints a line when the tool, contact, or side button changes.

## Implementation notes

Added after the 2026-10-22 run. The process was not started with `-v`, so the log has no per-frame tool type or pressure value.

The config was read at startup. `SIGUSR1` was not sent. Fit, center, the sample curve, and the side-button Ctrl+Z were all printed in the process log. The IDC is attached only to the virtual device, and its content is `touch.orientationAware = 1`. The original merged tablet device's ConfigurationFile is still none, and orientation awareness is still off. The power-button node `event12` is still open and was not grabbed.

In landscape, rotation 3, logical resolution 2000×1200, the tablet's lower-left corner landed on the screen's upper-left corner. With orientation awareness on, the daemon also pre-adjusted coordinates for the same rotation. The two steps stacked, and the edge nearest the user did not stay at the bottom of the screen. Phase 1 did not write this IDC. In the `dumpsys` taken after the screen turned off, the virtual pen's touch mapping was already DISABLED and the transform was identity, so that matrix cannot be used to check this corner.

Confirmed afterwards: in both landscape and portrait the active area is a 12:20 piece of the tablet, and its long side equals the tablet's short side (about 5700×9500). That is not fit-and-crop. A landscape screen is 20:12 and the tablet is about 16:10, so almost the whole surface should be used, with about 190 raw units left at each end of the short side. 12:20 should appear only in portrait: the screen itself is 12:20, so not stretching means cropping the tablet's long side. The cause was that IDC rotating the raw axes by 90°, so landscape was computed with the portrait crop. The daemon now does not write that IDC, and it crops in the tablet's own coordinates. On the device the old process still has to be stopped and the new one started before the new mapping takes effect.

The shortcut device is a full alphabetic keyboard (`KeyboardType: 2`, `ALPHAKEY`). The layout is `Generic.kl`. While SpeedyNote was in front, the input-method region appeared as a strip of about 98 px three times, then disappeared. The count does not match the side-button presses exactly, but the extra device is this keyboard, not the tablet's original node.

At 20:24:00 the screen was no longer interactive. InputReader closed the virtual pen (device 23) because the viewport was inactive, and sent DeviceReset to it and to the original merged device. This dumpsys stopped after the screen was off. It does not show the devices opening again.

At 20:22:53 SpeedyNote dropped a batch of inconsistent events. In that same second the kernel shows the internal `sec_e-pen` tip (tool 140) and a palm on the touchscreen, not a frame-by-frame record of the USB pen. The virtual device and the original merged device were both still present.

## Events

2026-10-22. The phase 1 process was stopped and started again. The new process is pid 15100.

Process log:

- Config: fit and crop, centered, side-button shortcut, eraser slot still the eraser, deadzone 0.00. Only `0531:0104` is grabbed. The pressure curve is loaded.
- Shortcut device `StylusCtrl keys`.
- IDC: `/data/system/devices/idc/StylusCtrl_Wacom_Co__Ltd__Wacom_One_pen_tablet_small.idc`.
- Grabbed `/dev/input/event13`, virtual pen `/dev/input/event16`, axes still `x 0-15200`, `y 0-9500`, `pressure 0-4095`.
- Screen `2000x1200`, rotation 3.

The following `dumpsys input` (20:25, screen already off):

- `event16` is `StylusCtrl ...`, external, `DeviceType: POINTER`, sources `KEYBOARD | MOUSE | STYLUS`. Touch mapping `orientationAware` is true. No `ABS_DISTANCE`. Pressure 0–4095, tilt ±90, resolution 57. The keyboard mapping's own `orientationAware` is still false.
- `event15` is `StylusCtrl keys`, `KEYBOARD | ALPHAKEY`, `0531:0001`, no key down at the time.
- The original tablet is still the merged device: `event12` power, `event13` pen, `event14` stick. `event13` axes are stuck at `0,0`, no key down. The virtual pen's axes are stuck at `2336,4979`, pressure 0. Input Reader has no pointer.
- `InputDispatcher` recorded 20 key events for `vendor 1329 / product 1` (`0531:0001`), action 6, which counts both down and up. This keyboard sends only Ctrl and Z. One full Ctrl+Z is 4 events, so 20 events are 5 presses. The source id is `{2}`. The log has no per-key `KEYCODE_Z` line.
- In the same table, `vendor 1329 / product 260` (`0531:0104`) still has paired stylus downs and ups, plus more than ten thousand moves. The table accumulates from boot, so it does not separate the virtual device from the original product id.

In the kernel, Input Booster for `stylusctld` (pid 15100) ran from 20:21:52 to 20:22:43, about a hundred lines. Concepts' `NoteEditorActivity` was still in front during that stretch and was taken away by the swipe-up gesture at 20:22:15. SpeedyNote (`org.speedynote.app`) opened at 20:22:17. Input interaction from 20:22:23 to 20:22:43 was on SpeedyNote. Ctrl+Z took effect in that app.

Acceptance is not fully checked. Changing the json without restarting the process, and whether the pressure numbers followed the curve, cannot be seen in this log.

## Acceptance

- [ ] After the json changes, without replugging the tablet, the stroke extent in Concepts follows
- [ ] After the json changes, pressure follows
- [x] The side-button shortcut works in an app that understands Ctrl+Z
