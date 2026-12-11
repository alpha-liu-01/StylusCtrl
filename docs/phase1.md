# Phase 1: grab the real device and pass events through

Date: 2026-10-22. Order is in [roadmap.md](roadmap.md). This phase does not change coordinates or the pressure curve.

## What this phase has to show

- The daemon finds the pen node by capability. It does not hard-code an event number.
- `EVIOCGRAB` grabs only the pen node. The power-button and stick nodes stay.
- uinput sends axes and keys through unchanged. When the eraser and the tip are both down, only the eraser is sent.
- In Concepts, hover works, drawing works, pressure is still there, flipping the pen is the eraser, and the tip-end side button is still the stylus button.
- While the grab is held, drawing apps no longer follow the original node. After the process exits, the system's original mapping comes back and the virtual device is gone.
- Do not press the tablet power button. USB is enough. That button is for Bluetooth mode, and the first version does not do Bluetooth. The process still does not grab it, so `KEY_SLEEP` is not eaten.

## Process

`tools/stylusctld.c` builds to `out/stylusctld`. It is a static musl binary. The host clang has no aarch64 linker, so the build uses `aarch64-linux-musl-gcc` from [musl.cc](https://musl.cc/aarch64-linux-musl-cross.tgz).

It scans `/dev/input/event*`. A chosen node must have `INPUT_PROP_POINTER`, `ABS_X`, `ABS_Y`, and `ABS_PRESSURE`, and must not have `INPUT_PROP_DIRECT`. Names that start with `StylusCtrl` are skipped, so the daemon does not grab a virtual device it created. The internal `sec_e-pen` has properties 0 and is not selected. The power-button node has no pressure. The stick node has no pointer property. Neither is grabbed.

The virtual device is named `StylusCtrl` plus the original node's name. The bus is marked USB. Vendor and product are copied from the original node, so inputflinger treats it as an external pointer. It carries `INPUT_PROP_POINTER`. The mapping mode is POINTER, and `orientationAware` stays off. uniq is not set, so the three nodes that share the tablet's Uniq are not merged into one device. Axis min, max, fuzz, flat, and resolution are copied. `ABS_DISTANCE` is not invented. The only keys are `BTN_TOOL_PEN`, `BTN_TOOL_RUBBER`, `BTN_TOUCH`, and `BTN_STYLUS`.

Coordinates and pressure are forwarded unchanged. At the end of a frame, if the eraser is down, the tip tool sent for that frame is up. After the eraser comes up, if the tip tool is still physically down, the tip tool is sent again. The side button is still forwarded in the eraser frame.

Unplugging the tablet releases the grab and removes the virtual device, then the daemon waits for the next plug-in. `SIGINT`, `SIGTERM`, and `SIGHUP` release it the same way. After the virtual device fd closes, the kernel removes the device.

`--check` grabs nothing. It builds a virtual device with the CTC4110WL axes, checks the sysfs name, USB vendor id, pointer property, axes, and keys, then removes it and confirms the node is gone.

## Build and run

The toolchain is not in the repo. `tools/build.sh` tries `STYLUSCTRL_CC`, then `aarch64-linux-musl-gcc` on `PATH`, then `~/.cache/stylusctrl/aarch64-linux-musl-cross/`.

```sh
tools/build.sh
adb push out/stylusctld /data/local/tmp/stylusctld
adb shell /data/local/tmp/stylusctld --check
adb shell /data/local/tmp/stylusctld
```

On this userdebug build, `adb root` first. The shell is then `u:r:su:s0` and in the `uhid` group, so it can open `/dev/uinput`.

Stop the process with Ctrl-C. `-v` prints a line when the tool, contact, or side button changes.

## Implementation notes

Added after the 2026-10-22 run.

The grab covers only the pen evdev. inputflinger still merges the power button, pen, and stick into one device, because the three nodes share `Uniq`. The pen node was grabbed while it was "hovering", so the reader never sees the leave, and the last frame of that merged device stays. The virtual device is a different device. The cursor starts following it only after a hover event. After the pen leaves the surface, the old frame is still there. Next time, that frame has to be invalidated after the grab, or the node has to be grabbed as soon as it appears, before the system records a hover.

The gap after plug-in is mostly the tablet itself. In the kernel it first appears as PC mode `0531:0100`, disconnects itself after about 0.4 seconds, then comes back about 2.6 seconds later as Android mode `0531:0104`. The daemon scans once a second and missed that `0100`. After the `0104` nodes appear, the system receives hover first, and only then does the daemon grab.

This process was not started with `-v`, so the log has no per-frame tool type for the USB pen. The internal screen uses `sec_e-pen` and does not go through this process.

Turning the screen off does not drop the grab and does not re-enumerate the USB tablet. During this sleep the kernel did not enter suspend: `xhci-hcd-exynos` stayed in the pending wakeup sources, and the USB host did not sleep. So this run does not show that the grab survives deep sleep or USB autosuspend. On screen off, inputflinger cleared the stuck hover frame on the original merged device. On evdev, `BTN_DIGI` was still down, because the leave event was eaten by the grab. Concepts' `NoteEditorActivity` drops a batch of "inconsistent" events at the start of a stroke. That is tied to the original node and the virtual device each keeping a pointer.

## Events

2026-10-22. The daemon stayed up in `adb shell`. Two pens were tried on the internal screen and on the tablet. The tablet was unplugged once in the middle.

Process log:

- Grabbed `/dev/input/event13`, name `Wacom Co.,Ltd. Wacom One pen tablet small`, virtual device `/dev/input/event15`, axes `x 0-15200`, `y 0-9500`, `pressure 0-4095`.
- On unplug the reader returned `No such device`. The process released `event13` and waited.
- Grabbed again. The node was still `event13`. The new virtual device was still `event15`.

The following `dumpsys input`:

- `event15` is its own `StylusCtrl ...` device, `DeviceType: POINTER`, external, `orientationAware` off, no `ABS_DISTANCE`. Pressure 0–4095, tilt ±90, resolution 57. Screen mapping scale `0.1316`, the same as the system mapping from the investigation. Sources are `KEYBOARD | MOUSE | STYLUS`.
- The original tablet is still one merged device, nodes `event12` (power), `event13` (pen), `event14` (stick). Power and stick are still open. The pen path's last frame is stuck at raw `4447,1485`, tool `STYLUS`, `isHovering=1`. That frame is about 0.7 seconds after the `0104` nodes appeared. The virtual device had no hovering pointer at that time.
- `InputDispatcher` recorded paired downs and ups for `vendor 1329 / product 260` (`0531:0104`), plus more than ten thousand moves.

Kernel time of the unplug was about 3802 seconds. The USB host controller was torn down and came back around 3815 seconds. `0531:0100` enumerated at 3815.75 and disconnected at 3816.18. The three `0531:0104` input nodes appeared at 3818.85.

The internal `sec_e-pen` is still a `DIRECT` touchscreen. Kernel `sec_input` logged 8 tip contacts in this stretch, all tool `140` (`BTN_TOOL_PEN`). No `141`. The USB pen's eraser and side button were not recorded frame by frame.

The same process later slept through another cycle. At 19:26:24 the press was the tablet's own power button: the `s2mpu13` PMIC reported scan code 116 (`KEY_POWER`) down and up, and `WindowManager` recorded `powerPress`. Asleep at 19:26:25, still woken by that key at 19:38:18, 11 minutes 53 seconds in between. The tablet's `KEY_SLEEP` / `KEY_WAKEUP` did not appear.

The daemon logged nothing new in that interval. It was still pid 9698, with no second "disconnect". The paths and descriptors of `event13` and `event15` did not change. The kernel log had no USB disconnect and no `Freezing user space`. `PM: Pending Wakeup Sources` contained `xhci-hcd-exynos.3.auto` the whole time.

After wake:

- At 19:38:20 Concepts (`com.steadfastinnovation.android.projectpapyrus`) returned to the foreground. `NoteEditorActivity` was still the same input channel. At 19:38:24 it started receiving strokes and dropped a batch of inconsistent events. The same drop happened at 19:26:01 before sleep.
- After 19:38:24 the internal screen had tip contact, tool `140`. From 19:38:27 to 19:38:28 there was one full eraser stroke, down and up both `141`. At 19:38:34 `141` went down again.
- At 19:38:37 Input Booster was still counting on `stylusctld`'s evdev. The virtual device's last frame was kernel time 5049.8 seconds, about 19:38:39, coordinates already `5552,7806`, pressure 0, no hovering pointer. The original merged device's Input Reader state was cleared to no pointer. `event13`'s key state was still `BTN_DIGI`, coordinates still `4447,1485`.

Acceptance is not fully checked. The tablet power button is not tested: USB mode does not need it powered on, and that button belongs to Bluetooth. The process has not exited, so the virtual device has not been seen fully removed.

## Acceptance

- [ ] In Concepts, hover works, drawing works, pressure is still there, flipping the pen is the eraser, and the tip-end side button is still the stylus button
- [ ] While grabbed, drawing apps no longer follow the original node
- [ ] After release, the system's original mapping comes back
- [x] Tablet power button: not tested. USB plug-in is enough. The power button belongs to Bluetooth mode. The node stays ungrabbed
- [ ] After the process exits, no virtual device remains
