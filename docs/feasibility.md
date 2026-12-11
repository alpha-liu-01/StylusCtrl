# Android drawing-tablet control panel: what exists, whether it can be done, and how

Investigation date: 2026-10-22. The subject is a system-level control panel for a drawing tablet or pen display plugged into Android: area mapping, a pressure curve, and side buttons. The direction is the same as OpenTabletDriver, Wacom Center (desktop), and KDE Plasma Drawing Tablet.

Using the Android tablet itself as a computer's drawing tablet (InkBridge, LinTab, GfxTablet, AndroidTabletServer) is the opposite direction. Those are named only under "Existing projects". They are not a plan.

## Conclusion

Android has no open-source control panel of this kind, and the official system has no matching setting. Plug-and-play already exists. What can be configured stops at inputflinger's hard-coded fit-and-crop and linear pressure.

Doing it on this already-rooted tablet is feasible, and it does not require changing LineageOS. Functionally it can reach the system-wide effect of a desktop driver: every app, hover, tilt, pressure, and the side button go through one path. The method is a resident daemon in a Magisk module: grab the real evdev, apply the mapping and the curve, and hand it back to the system through `/dev/uinput`.

Vector (the LSPosed successor on this machine) cannot reach the same integration. It can only change events that the Java layer has already produced. It does not cover native input, and it does not cover the system cursor.

Pulling `/run/media/alpha/YMTC/lineage-23.2/` and changing the `gta4xlswifi` device tree does not reach this path. The mapping code is in `frameworks/native/services/inputflinger`, shared by every device. That code is not in the device tree, and the current source tree does not contain this machine's device tree either.

## What was measured on this machine

`adb` serial `R52X800YGRN`. `getprop`:

| Item | Value |
| --- | --- |
| Model | SM-P620 |
| Product name | Galaxy Tab S6 Lite 2024 (Wi-Fi) |
| Lineage codename | `gta4xlswifi` (official device, maintainer Linux4) |
| System | `23.2-20260829-NIGHTLY-gta4xlswifi`, Android 16, SDK 36 |
| SoC | Exynos 1280 (`s5e8825`) |
| Screen | Physical 1200×2000, physical density 240, override density 280 |

The "w620" said out loud matches SM-P620. It does not match any `w620` codename. The official device-tree repo is `LineageOS/android_device_samsung_gta4xlswifi`. The kernel repo is `LineageOS/android_kernel_samsung_gta4xls` (5.10).

Root and the injection framework:

- Magisk 30.7 (versionCode 30700). `adb root` works (`userdebug`)
- Zygisk Next 1.5.0
- Vector v2.2 (`zygisk_vector`, JingMatrix, versionCode 3080). The module directory is `/data/adb/modules/zygisk_vector`. Data is in `/data/adb/lspd`
- `org.lsposed.manager` is not installed. Vector is the successor of LSPosed, not a separate framework that is also called Matrix

The kernel config (`/proc/config.gz`) already contains the switches the plan below uses. All of them are built into the kernel, not modules:

- `CONFIG_HID_GENERIC=y`
- `CONFIG_HID_WACOM=y` (only USB vendor `056a`)
- `CONFIG_HIDRAW=y`
- `CONFIG_INPUT_UINPUT=y`
- `CONFIG_UHID=y`

`/dev/uinput` exists. Owner `uhid:uhid`. SELinux type `uhid_device`. `/sys/bus/hid/drivers/` has `wacom`, `hid-generic`, and `uclogic` at the same time.

The built-in pen and the touchscreen are below. The external tablet's nodes are in the next section.

- Node: `/dev/input/event10`, name `sec_e-pen`
- Coordinates: `ABS_X` 0–13536, `ABS_Y` 0–22560 (about 11.28 units per pixel against 1200×2000, proportional to the screen)
- Pressure: `ABS_PRESSURE` 0–4095
- Height: `ABS_DISTANCE` 0–255
- Tilt: `ABS_TILT_X/Y` −63–63
- Keys: `BTN_TOOL_PEN`, `BTN_TOOL_RUBBER`, `BTN_TOUCH`, `BTN_STYLUS`
- Config: `/vendor/usr/idc/sec_e-pen.idc` is two lines, `touch.deviceType = touchScreen`, `touch.orientationAware = 1`
- No `INPUT_PROP_DIRECT`. When the screen is off, inputflinger marks this device `DISABLED`, because the associated viewport's `isActive` is 0. After the screen is on, the IDC takes the touchscreen DIRECT mapping

`sec_touchscreen` (`event9`) has `INPUT_PROP_DIRECT`. It reports finger multitouch, not pen pressure. `hall_wacom` is only the Hall switch for pen storage.

### CTC4110WL is plugged in

The second investigation used wireless adb `10.0.0.116:37067`. The tablet is plugged into the tablet's USB port, in Android mode, not PC mode.

| Item | Value |
| --- | --- |
| USB | `0531:0104`, bus `usb2/2-1`, interface driver `usbhid` |
| HID driver | `hid-generic`. `hid-wacom` is not bound to this device |
| Serial | `4DH01F1000849` (evdev `Uniq`, the same on all three nodes) |
| Active area | 152.00 mm × 95.00 mm (`ABS` resolution = 100 units/mm) |

`hid-generic` splits one report descriptor into three evdev nodes. inputflinger merges them into **one** input device because `Uniq` is the same. The name lands on the System Control node. `ConfigurationFile` is `<none>`. There is no IDC.

| Node | Name | Contents | Grab? |
| --- | --- | --- | --- |
| `event13` | `Wacom Co.,Ltd. Wacom One pen tablet small` | Pen. `INPUT_PROP_POINTER` | Yes. This is coordinates, pressure, tilt, tip, eraser, and the side button |
| `event12` | `... System Control` | `KEY_SLEEP` (142), `KEY_WAKEUP` (143) | No. This is the tablet power button. Leave it for the system |
| `event14` | Same name, no pointer property | `BTN_0` + `ABS_MISC`, collected as stick `GENERIC_1` | Not in the first version. It is leftover from hid-generic misreading a vendor report |

Capabilities of `event13`:

| Axis / key | Range | Meaning |
| --- | --- | --- |
| `ABS_X` | 0–15200, resolution 100 | 152 mm |
| `ABS_Y` | 0–9500, resolution 100 | 95 mm |
| `ABS_PRESSURE` | 0–4095 | 4096 levels |
| `ABS_TILT_X` / `ABS_TILT_Y` | −90–90, resolution 57 | Angle. On the app side this becomes `AXIS_TILT` 0–π/2 and `AXIS_ORIENTATION` −π–π |
| `ABS_MISC` | 0–1 | A tool-present style flag, not height |
| `BTN_TOOL_PEN` (0x140) | | Pen is in range |
| `BTN_TOOL_RUBBER` (0x141) | | Eraser tool. The stock pen's second side button goes here. See below |
| `BTN_TOUCH` (0x14a) | | Tip contact |
| `BTN_STYLUS` (0x14b) | | First side button. `Generic.kl` maps it to `STYLUS_BUTTON_PRIMARY` |

There is no `ABS_DISTANCE`. Hover is "in range, tip not down". Height is only present or absent. The Digitizer collection in the report descriptor (Report ID `0x06`) has Tip Switch, one Barrel Switch, Eraser, Invert, and In Range. The standard collection has no Secondary Barrel Switch (`0x0D005A`). The vendor collection (Report ID `0x1F`, Usage Page `0xFF0D`) has a bit that looks like a second side button, but hid-generic collected it into that useless stick node. It did not become `BTN_STYLUS2`.

Android has a second side button. Scan code 332 in `Generic.kl` is `STYLUS_BUTTON_SECONDARY`, which is `BTN_STYLUS2`. In Android mode `0531:0104` this tablet does not send the stock pen's second button as that code. In the 18:48–18:49 record, the stock CTC4110WL pen (two side buttons, no tail eraser) has one key as `BTN_STYLUS`. The other key changes the tool to `BTN_TOOL_RUBBER`. Tilt stays in the same pose as the tip. The pen is not being flipped over. The system then treats it as the eraser. The Wacom driver on a PC sees two keys whose actions can be changed. Eraser is only the second key's default action. Here that default is written into the Android-mode HID report. By the time it reaches userspace it is already a tool type, not a key.

The daemon can treat the eraser tool bit as a logical second button in this tablet's profile. The default action is still the eraser. It can also become a shortcut or `BTN_STYLUS2`. The HP pen's tail eraser uses the same bit, so a binding on the "eraser slot" applies to both pens, unless a later version can split them by pen serial.

`Generic.kl` can only replace one scan code with one key code. It cannot become Ctrl+Z. Undo still has to be a chord injected by the daemon.

inputflinger's classification of this merged device:

- Sources: `KEYBOARD | MOUSE | STYLUS | JOYSTICK`
- `Touch Input Mapper` mode `POINTER`, `DeviceType: POINTER`, `OrientationAware: false`
- Pressure calibration `physical`. `PressureScale` prints as `0.000`, because dumpsys uses three decimal places and `1/4095 ≈ 0.000244`. The `AXIS_PRESSURE` maximum the app sees is 1.0. The curve is a straight line
- The screen was landscape at the time: viewport `orientation=3` (270°), logical frame 2000×1200, natural orientation 1200×2000
- Transform scale `0.1316 = 2000/15201` (the denominator is `max-min+1`). X fills 2000 exactly. The computed Y range is 0–1249.9. The screen is only 1200, so **in landscape about 4% of the high end of Y (about 3.8 mm) is off the screen**
- Portrait with the same algorithm: `fixedScale = max(1200/15200, 2000/9500) = 2000/9500`. Usable X is only about 5700/15200, which is **about 37% of the tablet width, and the rest is cut from the high end of the coordinate**. That is "portrait uses only a region on the left, and it cannot be changed"

The affine matrix is the identity. There is no user-configured translation, scale, or crop window.

The report descriptor is 491 bytes. Standard pen data is in Digitizer / Stylus / Report ID `0x06`. After that there is a run of Feature Reports (ID `0x02`, `0x14`, `0xCB`, `0x37`, `0x38`, `0x39`), mostly for switching PC/Android mode. The current mode is already `0104`. The first version does not write these features.

The daemon can therefore be defined as: `EVIOCGRAB` only the node that has `INPUT_PROP_POINTER` and `ABS_PRESSURE` (this time `event13`). `event12` stays with the system as the power button. The virtual device does not have to fake `ABS_DISTANCE`. The first side button forwards `BTN_STYLUS`. Before the second side button is forwarded, read `BTN_TOOL_RUBBER` and, according to the profile, send the eraser or another key.

## 1. Existing open-source work

There is no finished product that "controls a system-level drawing tablet on Android". The three desktop features (mapping, pressure curve, side buttons) are scattered on Android, and the curve and the side buttons are missing.

### Projects that go the other way

These projects turn an Android pen into a drawing tablet for a computer:

| Project | What it does |
| --- | --- |
| [OpenTabletDriver](https://github.com/OpenTabletDriver/OpenTabletDriver) | A userspace driver for Windows / Linux / macOS. The config format and plugins are for the desktop. There is no Android daemon. The support list includes CTC-4110WL |
| [AndroidTabletServer](https://github.com/dbalatoni13/AndroidTabletServer) | Exposes an Android pen to OpenTabletDriver on a computer over USB/IP. Pressure and two pen buttons. No tilt |
| [InkBridge](https://github.com/dagaza/InkBridge), [LinTab](https://github.com/dev-fcastro/LinTab), [GfxTablet](https://github.com/wech71/GfxTablet) | Android captures `MotionEvent`. The computer creates a `uinput` virtual tablet. The curve and the mapping are on the computer |

OpenTabletDriver's mapping, curve, and button model are worth copying. Its process cannot be moved onto Android and run: it depends on exclusive hidraw/USB, a desktop compositor, and the .NET runtime.

### The right direction, but not a product

[wacom-on-android](https://github.com/noxbitx/wacom-on-android) (NoxProductions, GPL-3.0) is the closest code so far. On a rooted Android it reads an Intuos with libusb and injects hover, pressure, and pen buttons back through `/dev/uinput`. The author verified CTL-480 on a Galaxy Tab S2 running LineageOS 21.

It proves that "root + uinput can make a drawing app see a pen with pressure". It cannot itself be used as a control panel:

- Python, run in the foreground in Termux. When the process stops, it is gone
- Screen size and pressure parameters are hard-coded in the source (`PRESSURE_EASING`, `PRESSURE_OFFSET`)
- No mapping UI, no hotplug, no curve editor
- It bypasses the HID driver the kernel can already use, and parses one tablet's protocol itself
- Side buttons are written as Ctrl+Z / Ctrl+Y, not as configurable bindings

### Covers gestures, not a drawing tablet

[FocusPen Pro X](https://github.com/HMQYHM/FocusPenProX) is a Vector/LSPosed module. Its subject is the pinch gesture and laser pointer of the Xiaomi Focus Pen Pro. It runs inside `system_server`. It does not handle a USB drawing tablet, a pressure curve, or an active area.

### What vendors actually ship on Android

Wacom Center (`com.wacom.momijiprefs`) serves only the CTC4110WL / CTC6110WL, and only on Android 8–13. It does one thing: crop a piece of the tablet to the screen's aspect ratio, so it is not stretched. The active area can be chosen from left, center, and right. There is no pressure curve and no side button. Wacom's note is that from Android 14 the system itself does the no-stretch mapping, and this app should be uninstalled on Android 14 and later.

[Wacom's Android support page](https://support.wacom.com/hc/en-us/articles/1500006263521-How-do-I-change-the-mapping-Active-area-on-the-Wacom-Intuos-when-using-an-Android-tablet) says the active area cannot be changed. In portrait, often only a region on the left of the tablet is used. Landscape uses more. That matches the inputflinger algorithm below.

[7P Drawing tablets' Android notes](https://docs.thesevenpens.com/drawtab/guides/operating-systems/android/using-drawtabs-with-android) mark driver-level pressure curves, display switching, on-tablet buttons, and on-screen shortcuts as unsupported on Android. Pen buttons are at most recognized by a single drawing app.

The related change that can be found in LineageOS is `touch.pressure.scale` in a device IDC (for example OnePlus erhai changing a pen pressure range from 0–4 to 0–65536). That is a linear coefficient for one built-in pen. It is not a control panel.

## 2. How the system handles a pen now

The path after USB plug-in is fixed. The CTC4110WL and a traditional Wacom are not the same kernel driver.

```
USB HID
  ├─ vendor 056a  → hid-wacom     → /dev/input/event*
  └─ vendor 0531  → hid-generic   → /dev/input/event*     (CTC4110WL)
        ↓
EventHub classification (TOUCH / CURSOR / EXTERNAL_STYLUS / KEYBOARD)
        ↓
TouchInputMapper
  ├─ DIRECT   touchscreen, X and Y each scaled to the screen, stretch allowed
  └─ POINTER  drawing tablet, X and Y share one scale, extra tablet surface is cropped
        ↓
Pressure: pressure = raw / raw_max          (linear, no curve)
Tilt: ABS_TILT_* → AXIS_TILT / AXIS_ORIENTATION
Pen button: BTN_STYLUS → stylus button on MotionEvent, not a keyboard key
        ↓
The MotionEvent the app sees. Pressure has already been normalized to about 0–1
```

The source is `frameworks/native/services/inputflinger` in this machine's Lineage 23.2 tree (the same branch as the 2026-08-29 nightly).

### The CTC4110WL does not enter hid-wacom

[linux-wacom Device IDs](https://github.com/linuxwacom/input-wacom/wiki/Device-IDs):

| USB ID | Model | Mode |
| --- | --- | --- |
| `0531:0100` | CTC4110WL | PC |
| `0531:0104` | CTC4110WL | Android |
| `0531:0102` / `0531:0105` | CTC6110WL | PC / Android |

`hid-wacom` binds only vendor `056a`. The CTC4110WL plugged in this time was parsed by `hid-generic` into standard tablet axes. The PID is Android mode `0104`. Plug-and-play comes from generic HID, not from Wacom's proprietary driver. PC mode `0100` did not appear this time.

Intuos, Cintiq, and other `056a` devices enter `hid-wacom`. The `uclogic` driver is also present, so Huion / XP-Pen and similar devices have a chance to become evdev directly. Both paths end at `/dev/input/event*`. Userspace does not have to rewrite the USB protocol first.

### Mapping is a hard-coded fit-and-crop

In `TouchInputMapper::computeInputTransforms()`, the POINTER-mode comment states the design: a tablet and a screen usually have different aspect ratios, so X and Y use one scale, the whole screen can be reached, and strokes are not distorted. The implementation is:

```text
xScale = displayWidth / tabletWidth
yScale = displayHeight / tabletHeight
fixedScale = max(xScale, yScale)
```

The axis with the larger scale pushes the tablet's other axis off the screen. The origin is raw coordinate 0, so what is cropped is the right edge or the bottom edge. The user cannot change it to centered, and cannot change it to "map the whole tablet into the screen and leave the sides of the screen empty". DIRECT mode uses `xScale` and `yScale` separately, and the stroke is stretched to the screen's aspect ratio.

Device type is inferred from `INPUT_PROP_DIRECT` / `INPUT_PROP_POINTER`. An IDC's `touch.deviceType` can be changed to `touchScreen`, `pointer`, or `touchNavigation`. That is only a choice between "stretch to fill" and "fit and crop one side". It cannot produce a rectangle.

What Android 14 fixed is the stretch that used to come from scaling X and Y independently. Wacom therefore announced that Wacom Center is no longer needed from Android 14. After the fix, the mapping is still not adjustable. "It can draw, but the mapping cannot be changed" matches this code.

### Pressure has only one linear coefficient

The default:

```text
pressureScale = 1 / ABS_PRESSURE.max
output = rawPressure * pressureScale
```

An IDC can set `touch.pressure.calibration` (`none` / `physical` / `amplitude`) and `touch.pressure.scale`. `scale` is a constant. Raising the coefficient makes light pressure hit 1 sooner. The feel becomes "soft", but there is no control point in the middle and no deadzone. The coefficient is read once when the device is configured. Changing the file requires the device to be recognized again.

A desktop driver's curve (OpenTabletDriver's Bézier, the two segments of `xsetwacom PressureCurve`) happens before normalization. Android finishes normalization and then hands the event to the app. When each drawing app has its own curve, the same pen feels different in different apps. An app with no curve can only use this straight line.

### Pen buttons do not reach the keyboard mapping

`BTN_STYLUS` / `BTN_STYLUS2` / `BTN_STYLUS3` are collected as the stylus button on `MotionEvent`. A `.kl` key layout only translates key scan codes. Most drawing apps do not read the stylus button, so the side button looks like it does nothing. To get undo, the pen button has to become Ctrl+Z before it enters inputflinger, or the app has to do it on its own.

`ExternalStylusInputMapper` is a different kind of device: pressure or pen buttons only, no `ABS_X/Y`, used to merge pressure into a touchscreen. `sec_e-pen` has its own coordinates and does not take this path. The CTC4110WL does not take it either.

### Extension points the system already has, and why they are not enough

| Mechanism | What it can do | What it cannot do |
| --- | --- | --- |
| `/vendor/usr/idc`, `/system/usr/idc` | Device type, a linear pressure coefficient, orientation awareness | A curve, an arbitrary rectangle, a change at runtime |
| `/system/usr/keylayout` | ExpressKeys, real keyboard scan codes | A pen button such as `BTN_STYLUS` |
| `IInputFilter` (`@hide`) | `AccessibilityManagerService` looks at an event before dispatch, and can drop it and inject another | The whole system has one filter, and it competes with accessibility. The event is already screen coordinates and linear pressure |
| inputflinger's Rust `InputFilter` | Accessibility bounce / slow / sticky keys | No registration interface for a third party |

`IInputFilter.filterInputEvent()` can drop an event before dispatch. The only caller is an accessibility service. A Vector module can hook `WindowManagerService.setInputFilter()` and wrap it, but it will overwrite a service such as TalkBack, and what it changes is coordinates that have already been mapped.

## 3. Feasibility

Feasible. The requirement is root, and this machine already has it.

The reason: the kernel has already decoded the tablet into evdev, `/dev/uinput` is usable, and inputflinger treats a virtual device that reports pen axes as a drawing tablet. What is missing is the transform in the middle. On Linux that layer is the userspace part of OpenTabletDriver or xf86-input-wacom. It does not need a new kernel driver.

What does not need to change:

- Kernel HID parsing (`056a` uses wacom, `0531` uses hid-generic)
- Drawing apps. They keep reading `AXIS_PRESSURE`, `AXIS_TILT`, `AXIS_ORIENTATION`, `AXIS_DISTANCE`, and `TOOL_TYPE_ERASER`
- Panel calibration of the built-in S Pen. The `sec_e-pen` axes are already proportional to 1200×2000

What has to be written is userspace mapping, the curve, and buttons, plus a settings UI.

What cannot be done without the tablet's firmware protocol documentation:

- LEDs on on-tablet ExpressKeys, and firmware macros for buttons on the pen body. Those require HID feature reports. The first version binds them as evdev keys
- A system-wide effect without root. An ordinary app cannot enter the `uhid` group, cannot get `EVIOCGRAB`, and does not have `INJECT_EVENTS`. An app can only change its own `onTouchEvent`

Latency: reading evdev and writing uinput in the same process, with no Python and no binder in between, is usually sub-millisecond. The Termux + Python path of wacom-on-android is only good enough to verify. It is not good enough to be the driver.

### Suggested runtime structure

```text
USB tablet
  → kernel evdev (the original device)
  → daemon EVIOCGRAB, so the original device no longer delivers events to inputflinger
  → crop / rotation / pressure curve / pen-button rewrite
  → /dev/uinput virtual tablet (+ an optional virtual keyboard)
  → the existing TouchInputMapper
  → every app

Settings app (ordinary APK)
  → write /data/adb/stylusctrl/config.json
  → tell the daemon to reload
```

The daemon is C or Rust. Magisk's `service.sh` starts it as root. It listens to netlink uevent or inotify on `/dev/input`.

Devices are identified by VID/PID plus the evdev name. The first batch:

- `056a:*`, kernel driver `wacom`
- `0531:0100`, `0531:0104`, `0531:0102`, `0531:0105`, CTC4110WL / CTC6110WL
- Later, add Huion, XP-Pen, and UGEE from `getevent -p`. Prefer evdev when `uclogic` can do it. Do not prefer rewriting USB

`EVIOCGRAB` is there so the original device and the virtual device do not each send a set of coordinates. Grab on Linux is exclusive: the fd inputflinger already has open receives no new events while the grab is held, and the device node stays. The daemon has to keep holding that fd. On hotplug the grab has to be early. A few points can be missed at the moment of plug-in.

Suggestions for the virtual device:

- Keep `BTN_TOOL_PEN`, `BTN_TOOL_RUBBER`, `BTN_TOUCH`, `ABS_PRESSURE`, and `ABS_TILT_X/Y`. The CTC4110WL has no `ABS_DISTANCE`. Hover is "pen present, no contact". The virtual device should not invent a height axis
- After pressure becomes a curve inside the daemon, it is still written out on a fixed range (for example 0–4095), so inputflinger only does its one linear normalization
- Two coordinate strategies:
  - Only change "which region of the tablet is active, which side is cropped, and whether to stretch": change the virtual device's `ABS_X/Y` min and max, or clamp before writing the event out. `touch.orientationAware = 1`. Rotation stays with inputflinger
  - Map onto a rectangle on the screen (like the desktop "map to a region of the display"): the daemon outputs values that are already in screen coordinates, the virtual device uses DIRECT, and it follows rotation itself. The settings app registers a `DisplayListener` and tells the daemon the rotation
- Both pen-button modes are needed. "Leave it as the stylus button" is for apps that recognize that button. "Send a shortcut" injects with a second uinput keyboard, for example Ctrl+Z. `Generic.kl` already knows these keys
- The IDC is placed with a Magisk overlay at `/system/usr/idc/Vendor_<vid>_Product_<pid>.idc`, so the virtual device is fixed to the wanted `touch.deviceType`. Values that change at runtime do not go in the IDC

The settings app writes the config with libsu. It does not need to be a system app, and it does not need Vector. The UI at least includes: the current device and axis range, the active area (fill / fit-and-crop / centered crop / custom rectangle), the pressure curve and deadzone, pen-button bindings, rotation, and a test canvas that can read `AXIS_PRESSURE`.

The built-in `sec_e-pen` can be an optional profile, using the same curve. The grab targets only the `event` node named `sec_e-pen`. Do not touch `sec_touchscreen`, or fingers are eaten too.

SELinux: the daemon runs in Magisk's su domain. `adb root` can already see `uhid_device`. Add `sepolicy.rule` in the module, allowing this domain to open `uhid_device` and `input_device`. When the first tablet is plugged in, use `dmesg` and `logcat` to confirm there is no avc denial.

### The CTC4110WL capture is done

The 2026-10-22 wireless-adb results are written above under "CTC4110WL is plugged in". Decisions that bear on the implementation:

- The mode is `0531:0104`, the driver is `hid-generic`, and the pen is on the node that has `INPUT_PROP_POINTER`
- The grab target is chosen by capability, not by the number `event13`. The number changes with plug order
- The merged device has no IDC. `OrientationAware` is false. Rotation is still filled in by inputflinger with the viewport rotation. This landscape matrix is `ROT_270` plus the uniform scale `0.1316`
- Side-button scan code 331 is already mapped to `STYLUS_BUTTON_PRIMARY`. Changing the `.kl` does not produce a shortcut with modifiers

## 4. Distribution: ROM, device tree, Vector

The three have different levels of integration. Functional integration (every app receives the new coordinates and the new pressure) and settings integration (it appears in system Settings) have to be looked at separately.

### Changing the Lineage device tree

The current source tree `/run/media/alpha/YMTC/lineage-23.2/` has `frameworks/native/services/inputflinger` and can be used as a reading copy. `device/samsung` is not in this tree, and `.repo/project.list` has no `gta4xlswifi`. Even if [android_device_samsung_gta4xlswifi](https://github.com/LineageOS/android_device_samsung_gta4xlswifi) is synced, it only has this tablet's partitions, init, vendor blob references, and kernel config. Drawing-tablet mapping is not there.

What the device tree can change is an IDC of the kind already on the device, for example `sec_e-pen.idc`. That does not solve the curve or a rectangle.

A full `lunch lineage_gta4xlswifi-userdebug` build for this item means re-merging `frameworks/native` on every official nightly. The user is on the 2026-08-29 nightly. The official 2026-10-17 package is already on the download page. Replacing official updates with a self-built ROM buys behavior that a Magisk overlay can already cover.

### Changing inputflinger, as a Lineage feature

This is the "become a system standard" path, and it is the largest amount of work. The changes land in:

- `TouchInputMapper`: read the active area and the pressure curve at runtime, instead of only the linear coefficient in the IDC
- The settings app: Lineage Settings or `LineageParts`
- Config stored in system settings, still in effect after plug, unplug, and rotation

Done this way, there is no grab and no second virtual device. Rotation, multiple displays, and accessibility stay in the original pipeline. It is independent of the device, so it should not be written into `gta4xlswifi`. The right way to ship it is a Lineage-wide patch, not a private ROM for this tablet.

Taking this path before there is a working daemon puts the review cycle ahead of the feature itself. The daemon's config file (area, curve control points, buttons) can become inputflinger's config format later.

### Vector / LSPosed

The injection framework on this machine is Vector, not the old LSPosed Manager. It can hook Java processes forked by Zygote, including `system_server` inside the selected scope.

It cannot reach the daemon's level of integration, because coordinates and pressure are already computed inside `libinputflinger`. The `MotionEvent` in the app process is only the result:

- Hooking `ViewRootImpl` / `dispatchTouchEvent` only covers apps that go through the View tree. `ANativeActivity`, some games, and drawing engines that read `AInputQueue` directly do not receive this change
- One `MotionEvent` contains historical samples. Changing only the current point makes the curve break during a fast stroke
- The POINTER-mode cursor is drawn by the native `PointerChoreographer`. Changing coordinates inside the app splits the cursor from the tip
- Pressure has no stable public setter. The event has to be torn down and rebuilt with `MotionEvent.obtain`. That internal structure on Android 16 is already different from the previous versions, and a nightly update can force another change
- The module has to be checked for every app before it looks "system-wide". Miss one drawing app and that app keeps the old feel
- Hooking `setInputFilter` can see system-wide events, but that slot belongs to an accessibility service, and the two will unload each other

Vector is suitable for an extra capability later: when some app does not understand a shortcut and only understands its own menu, send "undo" to that app alone; or add an entry in system Settings that jumps to this app. The first version does not have to depend on it.

### The three side by side

|  | Magisk daemon | Vector module | A ROM that changes inputflinger |
| --- | --- | --- | --- |
| Coordinates and pressure for every app | Yes. The event is changed before it enters inputflinger | Only Java dispatch | Yes |
| Hover, tilt, eraser | Yes. Axes are forwarded as-is | Depends on whether the matching `MotionEvent` can be changed | Yes |
| Side button to a shortcut | Yes. A second uinput keyboard | A fake key only inside a process that can be hooked | Yes |
| Following official nightly updates | The module stays. The kernel interface is stable | Hooks Java internals. Retest after an update | Every update has to be compiled locally |
| Someone else, without root | Cannot install | Cannot install | Can only flash a full image |
| Relation to this device tree | None | None | The change is `frameworks/native`. The device tree only picks the build target |
| Coexistence with accessibility | They coexist. Accessibility sees the events after the change | The `IInputFilter` approach takes the slot | They coexist |

## 5. Suggested order of work

The implementation order follows [roadmap.md](roadmap.md). Below is the step record from the end of the investigation.

1. The CTC4110WL `lsusb`, `getevent -p`, and `dumpsys input` were captured on 2026-10-22. See "CTC4110WL is plugged in". hid-generic does produce pen axes.
2. The read-only probe is `tools/penprobe.py`. It does not grab, so the pen can still draw. Side-button and eraser results for the same pen on the internal screen and on the CTC4110WL are in the next section. `tools/pengrab.c` is a two-second exclusive read, used to confirm that after the grab the app does not receive the original pen.
3. A minimal uinput loop: coordinates unchanged, pressure unchanged. Confirm in an existing drawing app that hover and 4096-level pressure are still there. Related apps already installed on this machine include Concepts (`com.steadfastinnovation.android.projectpapyrus`).
4. Add the crop and one Bézier. Config starts as json.
5. Then the settings APK and the Magisk package (`service.sh`, `sepolicy.rule`, IDC overlay).
6. After the curve and the area are stable on this tablet, consider whether the same config should be pushed into inputflinger. That is upstreaming. It is not how the first version is distributed.

The built-in S Pen can be a second profile, used to debug the curve when no external tablet is plugged in. Do not treat it as a protocol sample for the CTC4110WL. Their evdev nodes are not the same kind of device.

## 6. Probe: the HP ZBook x2 G4 pen

The probe did not use a Samsung stock S Pen. It used the HP ZBook x2 G4 pen. It is a batteryless Wacom EMR pen: 4096 pressure levels, one side button, a physical tail eraser, and it can hover and tilt. HP's specification is this one side button. It works on both the SM-P620 internal screen and the CTC4110WL because both surfaces are EMR, not because Android recognizes HP.

`tools/penprobe.py` does not grab the device. 18:35–18:36 is the internal screen. 18:37 is the tablet. The four strokes on the tablet are: tip writing, tip with the side button held, eraser, and eraser with the side button held. The power-button node and the node misread as a stick had no events.

`getevent -l` prints `0x140` as `BTN_DIGI`. That code is `BTN_TOOL_PEN`. The eraser is `BTN_TOOL_RUBBER`. The side button is `BTN_STYLUS`. There is no `BTN_STYLUS2`. The pressure peaks are this hand's force, not the hardware maximum.

| State | Internal `sec_e-pen` | CTC4110WL |
| --- | --- | --- |
| Tip hover | Pressure 0, height up to 69 | Pressure 0, no height axis |
| Tip contact | Pressure up to 3591 / 4095, height 0 | Pressure up to 1997 / 4095 |
| Side button held, tip hover | `BTN_STYLUS`, tool still the pen | Same |
| Side button held, tip contact | Pressure up to 2449, tool still the pen | Pressure up to 1548, tool still the pen |
| Eraser-end hover | Height up to 80, `BTN_TOOL_RUBBER` replaces `BTN_DIGI` | No height axis, tool is the eraser |
| Eraser-end contact | Pressure up to 3201 | Pressure up to 4041 |
| Side button held, then the eraser | The whole stretch is `side=up` | The whole stretch is `side=up`, including the stroke at 18:37:51 |

The fourth stroke was done. Neither side's events have `BTN_STYLUS` at the same time as the eraser. The side button appears only while the tip end is inside sensing range. In the descriptor, Barrel Switch and Eraser are in the same pen report, so Android did not split them apart and drop one. This pen does not send the side-button bit while the eraser coil is working. The daemon cannot use "eraser plus side button" as a second eraser function, unless the pen is one that still reports barrel inside the eraser packet.

The side button on the tip end and the eraser are separate. The side button can be held during hover and during contact. It does not switch the tool to the eraser. Tilt is present on both sides. Numbers in the raw log that are close to 2³² are negative.

The differences:

- The internal screen has `ABS_DISTANCE` (0–255). It is 0 during contact, and it can reach the tens during hover. The CTC4110WL does not have this axis. Hover is only "pen in range, `BTN_TOUCH` up, pressure 0".
- When the internal screen uses the eraser, `BTN_TOOL_RUBBER` replaces `BTN_DIGI`. When the tablet's eraser is in contact, both keys are down at once. The daemon has to prefer the eraser when forwarding, or the app treats the eraser end as the tip.
- The internal tilt axes are −63–63. The tablet's are −90–90. During this tip contact, X was about +23 to +46.
