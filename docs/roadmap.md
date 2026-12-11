# Implementation roadmap

Date: 2026-10-22. The investigation is in [feasibility.md](feasibility.md). The passive probe is done. Code can follow this order.

The first version runs as a resident daemon in a Magisk module, plus an ordinary settings app. Changing the Lineage device tree and changing inputflinger both wait until that daemon works.

## What the probe already answered

These do not need another capture:

- The tablet is SM-P620 / `gta4xlswifi`, LineageOS 23.2, Android 16. Magisk 30.7, Zygisk Next, and Vector are all present. The kernel has `hid-generic`, `hid-wacom`, and `uinput`.
- CTC4110WL attaches as `0531:0104` through `hid-generic`. The active area is 152.00 × 95.00 mm, pressure is 0–4095, tilt is ±90°. The pen is on the node that has `INPUT_PROP_POINTER` and `ABS_PRESSURE`. The other two nodes are the power button and a useless stick axis. They emit nothing while the pen is in use.
- The system mapping is a hard-coded fit-and-crop. In landscape at the time it cut about 4% off the short side. In portrait the same formula leaves about 37% of the tablet width. Pressure is `raw / 4095`.
- The test pen is the HP ZBook x2 G4 EMR pen: one side button, a tail eraser, 4096 pressure levels. It works on the internal screen and on the tablet.
- All four strokes on the tablet were recorded. Tip, tip with the side button held, and eraser can be told apart in evdev. When the eraser is used while the side button is held, the side-button bit does not appear together with the eraser. That is how the pen reports. It is not a missing sample.
- The tablet has no `ABS_DISTANCE`. The internal screen does. On the tablet, eraser contact holds `BTN_TOOL_PEN` and `BTN_TOOL_RUBBER` at the same time. Forwarding prefers the eraser.

`tools/stylusctld.c` is the phase 1 process, recorded in [phase1.md](phase1.md). `tools/pengrab.c` is no longer run on its own.

## What the first version does

On this P620, with the CTC4110WL plugged in and this HP pen:

- Every app sees the same active area and pressure curve.
- The user can switch among "stretch to fill", "fit, and choose which side is cropped", and "a rectangle on the tablet".
- The side button can stay the stylus button, or become one shortcut.
- The tail eraser stays the eraser.
- After the module is removed or the daemon is stopped, the system's original plug-and-play is still there.
- Official nightlies can still be flashed. The module stays with Magisk.

The internal `sec_e-pen` has its own pressure and shortcuts. It does not get area mapping. It is not an acceptance target for the first version.

## Phases

Each phase has to be demonstrable on this machine before the next one starts.

### 1. Grab the real device and pass events through

Implementation and acceptance are in [phase1.md](phase1.md).

Write a local daemon, in C or Rust. Find the node by capability: `INPUT_PROP_POINTER` plus `ABS_PRESSURE`. Do not hard-code `event13`.

`EVIOCGRAB` grabs only the pen node. Leave the `KEY_SLEEP` / `KEY_WAKEUP` node. Leave the stick node alone for now.

The virtual device copies the pen's axes and keys with uinput: `ABS_X/Y`, `ABS_PRESSURE` 0–4095, `ABS_TILT_X/Y`, `BTN_TOOL_PEN`, `BTN_TOOL_RUBBER`, `BTN_TOUCH`, `BTN_STYLUS`. Do not invent `ABS_DISTANCE`. When the eraser and the tip are both down, send only the eraser.

Coordinates and pressure pass through in this phase. The curve and the crop wait.

Acceptance:

- In Concepts (`com.steadfastinnovation.android.projectpapyrus`), hover works, drawing works, pressure is still there, flipping the pen is the eraser, and the tip-end side button is still the stylus button.
- While grabbed, drawing apps no longer follow the original node. After the grab is released, the current system mapping comes back.
- Do not test the tablet power button. USB is enough to draw. That button is for Bluetooth mode. The first version does not do Bluetooth, but it still does not grab the `KEY_SLEEP` / `KEY_WAKEUP` node.
- After the daemon exits, no virtual device remains.

`tools/pengrab.c` can be folded into this process. The host clang has no aarch64 linker. The first engineering job is to get the binary running on the device, not to probe again.

### 2. Mapping, curve, side button

Implementation and acceptance are in [phase2.md](phase2.md).

Config starts as one json file. The daemon rereads it on a signal. There is no settings UI yet.

Three active areas:

| Mode | Behavior |
| --- | --- |
| Stretch to fill | X and Y each fill the screen |
| Fit and crop | One scale. Extra tablet surface can sit left, right, top, bottom, or center |
| Rectangle on the tablet | Use one region of the tablet, then map it with one of the two modes above |

An external tablet does not follow screen rotation. `touch.orientationAware` stays off. The daemon stretches or fits in the tablet's own coordinates, using the current screen width and height. The target rectangle on the screen is stored as fractions of the current orientation, not tied to one pixel width and height.

Pressure is a Bézier. `deadzone` is the low end. Below it, output stays at the start of the curve. `ceiling` is the high end. Above it, output sits at the end of the curve. Output is still 0–4095, so the system still does its one linear normalization.

The side button is bound to the bits this tablet actually sends, not to how many physical buttons the pen has:

- `BTN_STYLUS` is the first side button. It can be left as-is, or inject a chord, for example Ctrl+Z.
- On `0531:0104`, `BTN_TOOL_RUBBER` is both "eraser" and the stock pen's second side button. The profile treats it as a logical second button. The default action is the eraser tool. It can also become a shortcut or `BTN_STYLUS2`. The HP pen's tail eraser uses the same bit, so this binding applies to both pens.
- Do not expect `BTN_STYLUS2` in Android mode. The standard HID report has no such usage, and the bit in the vendor report is not collected as a key by hid-generic.

Releasing a shortcut releases both the modifiers and the main key. While the eraser coil is working, this HP pen does not also send the first side button. The config does not make an "eraser plus side button" action.

Acceptance: after the json changes, without replugging the tablet, stroke extent and pressure in Concepts follow. The side-button shortcut works in an app that understands Ctrl+Z.

### 3. Install it and it works

Implementation and acceptance are in [phase3.md](phase3.md).

Magisk module:

- `service.sh` starts the daemon, at boot and again after the daemon crashes.
- `sepolicy.rule` lets it open `input_device` and `uhid_device`.
- The module does not ship an IDC. The virtual device stays a pointer, and `touch.orientationAware` stays off. Values that change at runtime stay in the json.

The settings app is an ordinary APK. It uses libsu to write `/data/adb/stylusctrl/config.json` and to notify the daemon. The UI is Material 3: the tablet rectangle and the screen rectangle drag against each other, the pressure curve is dragged by its points, a side button can be several keys, and the test canvas is its own page. The internal screen has its own page, almost empty in this version. The test canvas has to read `AXIS_PRESSURE`, tool type, and the side button.

Hotplug listens to uevent or `/dev/input`. When the node number changes, grab again by VID/PID and capability. The first device profile is `0531:0104`.

Acceptance: after reboot, plugging the tablet in is enough to draw. After one small Lineage update the module is still there and behavior is unchanged. After the module is removed, the tablet returns to the system's original mapping.

### 4. Close it out on this P620

Walk the first version's four paths with the HP pen: tip, side-button shortcut, eraser, and a changed pressure curve plus a custom tablet area. Once in landscape and once in portrait, and confirm the fit-and-crop edge matches the edge chosen in the json.

If the internal profile is on, check only the curve and the side button. Do not ask the tablet to match the internal pen's height axis.

This phase has no new feature. Items that do not pass go back to phase 2 or 3.

### 5. Later

Add a profile when someone plugs in another tablet. `056a` uses the existing `hid-wacom` node. Huion / XP-Pen look first at the evdev `uclogic` already provides. Do not rewrite USB first. The mapping formula itself is not tied to 15200×9500. The limits are in [phase3.md](phase3.md).

Putting the settings into system Settings, and feeding the same json into inputflinger, both wait until phase 4's behavior is stable. That is a Lineage-wide patch, not a change in the `gta4xlswifi` device tree. Vector is only for a later per-app menu action. It is not in the first version.

## Config file

The daemon and a later inputflinger use the same shape:

```json
{
  "match": { "vendor": "0531", "product": "0104" },
  "mapping": { "mode": "fit", "crop": "center" },
  "pressure": { "curve": [0.0, 0.0, 0.4, 0.7, 1.0, 1.0], "deadzone": 0.0 },
  "buttons": { "BTN_STYLUS": { "action": "shortcut", "keys": ["CTRL", "Z"] } },
  "tools": { "eraserWins": true }
}
```

`fit` is fit-and-crop. `crop` values `left` / `right` / `top` / `bottom` mean which side the active area sits against. The other axis stays centered. `stretch` fills the screen. `rect` is one rectangle in tablet coordinates. `screen` is four fractions from 0 to 1, the target rectangle in the current screen orientation. Omitted, it is the whole screen. `rotation` is the tablet's own orientation, one of 0, 90, 180, 270, applied together with the crop and the rectangle. Omitted, it is 0. The curve is four points of a cubic Bézier, eight numbers. Input and output are both 0–1, then multiplied by this pen's own pressure span (`max - min`), not a hard-coded 4095. The old six numbers are still accepted. The middle control point is used twice. An omitted `ceiling` is 1. Which assumptions hold only for this tablet is in the investigation section of [phase3.md](phase3.md).

## Out of the first version

- An install path that does not need root.
- Bluetooth, and the tablet power button as a switch in Bluetooth mode. USB plug-in is enough. This test covered only USB Android mode. The process does not grab the power-button node.
- Faking a height axis for the CTC4110WL.
- On-tablet lights, ExpressKey firmware macros, HID feature reports.
- A separate "side button plus eraser" action.
- Maintaining a full Lineage build for this feature.
- Turning this tablet into a computer's drawing tablet.
