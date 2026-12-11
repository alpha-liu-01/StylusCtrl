# Phase 3: install it and it works

Date: 2026-10-22. Order is in [roadmap.md](roadmap.md). Mapping, the curve, and the side button are still the phase 2 json. This phase puts the process in a Magisk module and grabs again when a node appears.

## What this phase has to show

- After reboot, plugging the tablet in is enough to draw. Another `adb shell` is not required.
- After the daemon crashes, the loop in the module starts it again.
- Hotplug does not hard-code an event number. When a node appears or disappears, grab again by VID/PID and capability. The first profile is still `0531:0104`.
- After one small Lineage update the module is still there and behavior is unchanged.
- After the module is removed and the device reboots, the tablet returns to the system's original mapping.
- The module does not ship an IDC. The virtual device stays a pointer, and `touch.orientationAware` stays off.

The settings app is an ordinary APK, package `app.stylusctrl`, source in `app/`. It uses libsu to write `/data/adb/stylusctrl/config.json`, then sends `SIGUSR1` to the daemon. The UI is under "Settings UI" below.

## Module

Source is in `magisk/stylusctrl/`. The packed zip is `out/stylusctrl.zip`.

- `module.prop`: id `stylusctrl`.
- `service.sh`: in late_start it loops on `stylusctld` in the module directory. If the process exits, it waits two seconds and starts again. stdout and stderr append to `/data/adb/stylusctrl/stylusctld.log`. Magisk install sets ordinary files to `0644`. The script sets the binary to `0755` before each start. If the module directory cannot change permissions, it copies to `/data/adb/stylusctrl/stylusctld` and executes that.
- If there is no `config.json`, `config.json.default` is copied over. An existing file is not overwritten. The default matches the roadmap example: fit, center, the sample curve, side button Ctrl+Z.
- `sepolicy.rule`: lets the `magisk` domain open `input_device` and `uhid_device`. `adb root` is still `su` and does not depend on these lines.
- No IDC is shipped, and orientation awareness is not written to `/system/usr/idc` or `/data/system/devices/idc`.

The daemon reads `/data/adb/stylusctrl/config.json` first, then `/data/local/tmp/stylusctrl.json`. After the module is installed it uses the first path.

After the module is removed, `service.sh` does not run on the next boot. When the process exits it closes uinput, and the kernel removes the virtual device. There is no IDC to clear.

## Hotplug

`tools/stylusctld.c` watches `/dev/input` with inotify for create, delete, and move. Any event triggers another scan. An external pen is still chosen by `INPUT_PROP_POINTER` plus `ABS_PRESSURE`. Nodes whose names start with `StylusCtrl` are skipped. `match` in the config still filters an external pen's vendor and product.

An internal pen whose name is exactly `sec_e-pen` is handled separately. It is grabbed only when `internal.enabled` is true and a config has already been read. It does not require `INPUT_PROP_POINTER`, and it does not go through `match`. The virtual device carries `INPUT_PROP_DIRECT`. Coordinates pass through. The pressure curve and the side button still follow the config. Turning the switch off and rereading the config releases this pen.

If inotify cannot be opened, the old one-second poll remains. Screen size is not read while the pen is down. A disappearing node still takes the old `POLLHUP` path: release the grab and remove the matching virtual device.

The log contains one line, `watching /dev/input`.

## Build and install

```sh
tools/pack-module.sh
```

It runs `tools/build.sh` first, then packs the binary and the module files into `out/stylusctrl.zip`.

Before installing, stop the `stylusctld` that is running in `adb shell`. Two processes will fight over the same pen node. Flash this zip with Magisk, then reboot. Do not stack it on the adb process that is already running.

```sh
tools/build-apk.sh
adb install -r out/stylusctrl.apk
```

`tools/build-apk.sh` writes `sdk.dir` into `local.properties`, builds the debug package, and copies it to `out/stylusctrl.apk`. The first open asks Magisk for root. Without the module, save still writes `/data/adb/stylusctrl/config.json`. The daemon is not running, so it takes effect after the module is flashed and the device reboots.

The SDK used to build the APK on the host is `~/Android/Sdk`, and `ANDROID_HOME` points there. The platform is `android-36`. The build tools are `36.1.0`. Command-line tools are in `cmdline-tools/latest`. Java is the system's OpenJDK 17. libsu is `com.github.topjohnwu.libsu:core:5.2.2` from JitPack.

## Settings UI

On the evening of 2026-10-22, the first UI could change mapping and have it take effect immediately. The trial had these problems, and they were changed together with the UI:

1. After the tablet was plugged in, the system treated it as a keyboard. The soft keyboard no longer appeared, so numbers could not be typed. The shortcut virtual device had registered a full alphabet, and `KeyboardType` became an alphabetic keyboard. The daemon now registers only the keys this config actually uses. In the settings UI, mapping and the curve are dragged. They are no longer typed as numbers.
2. The shortcut UI used to be one modifier plus one main key. The daemon could already press up to eight keys at once. The UI now adds keys up to that limit. Besides letters and digits, space, enter, Tab, Esc, the arrow keys, backspace, and delete can be added.
3. The test canvas broke a stroke as soon as it was drawn, because the canvas sat inside a page that scrolled, and the system took the later moves as scrolling. System settings do not need to change. The test is its own page and does not compete with scrolling. One stroke is split into many short segments by pressure, so the whole stroke is not cancelled.
4. Fit-and-center on the UI was, the first time, a region on the left of the tablet, with the right cropped off. Changing to something else and back made it correct. When the screen is off, the viewport in `dumpsys display` is `isActive=false`, and the size falls back to the portrait natural width and height. If the daemon treats that size as the current screen, landscape fit is computed as portrait, and the pen's active area sticks to the left of the tablet. An inactive viewport no longer overwrites a size that has already been read. About a second after the pen is down, the active screen is read again.

The UI was rebuilt in Material 3. Navigation is on the left:

- Mapping: tablet on the left, screen on the right, four corners joined by lines. Presets are stretch to fill, fit and center, left, right, top, and bottom. After dragging a corner, an edge, or the whole region, it becomes two rectangles stretched against each other and is written to `mapping.rect` and `mapping.screen`.
- Pressure: a cubic curve that can be dragged. The horizontal position of the leftmost point is the low deadzone `deadzone`. The rightmost point is the high deadzone `ceiling`. Above the high end, output sits at the end of the curve. Replaced on 2026-12-11: the end points are now pinned to the two edges and the curve may leave 0..1. See [pressure-curve.md](pressure-curve.md).
- Buttons: the first side button and the eraser slot. A shortcut is a row of chips, at most eight.
- Test: a full-page canvas.
- Internal: this page stays empty. Only the existing switch remains. When it is on, `sec_e-pen` is grabbed and coordinates still pass through. Area mapping is not added to the internal pen.
- Device: root, the process, and axis ranges.

`crop` values `left` / `right` / `top` / `bottom` now mean "the active area sits against this side". Those four words used to mean "crop that side off". The default `center` is unchanged.

The mapping page redraws with the current window width and height. The app declares that it handles rotation itself, so on rotation the window size is read in `onConfigurationChanged`. It does not wait for the next config read. Tablet orientation is `mapping.rotation`, 0, 90, 180, or 270. Tablet coordinates are rotated first, then the crop and the rectangle are applied. The pressure page has a reset, back to the sample curve, low end 0, high end 1.

Once the shortcut device no longer reports a full alphabet, the system does not treat it as a hardware keyboard. A process that is already running has to be replaced with the binary in `out/stylusctrl.zip` before it has this, and before it accepts `mapping.screen` and `pressure.ceiling`.

## Implementation notes

After flashing `out/stylusctrl.zip` and rebooting on 2026-10-22. The module is present and enabled. `service.sh` has been running from boot under `busybox sh`, domain `u:r:magisk:s0`. The daemon itself did not start.

`stylusctld` was installed as `-rw-r--r--`, context `u:object_r:system_file:s0`. Magisk's `set_perm_recursive` uses `0644` for ordinary files in the module. Only directories such as `system/bin` are `0755`. `service.sh` is interpreted by the shell, so the supervisor loop is still there. Executing the binary directly is Permission denied. In about seven minutes after boot this line was written 211 times, once every two seconds. `dmesg` has no avc against this binary. `/data/system/devices/idc` is empty.

During that time `getevent` had no `StylusCtrl` device. The tablet was still the original three nodes. The side button went through the system's own pen button, so it was no longer Ctrl+Z. The json was not changed: `/data/adb/stylusctrl/config.json` and the module's default file both still have the side button as `CTRL`+`Z`. `/data/local/tmp/stylusctrl.json` is still that file. The daemon never started, so it was not used.

At 21:16, after the installed binary was changed to `0755`, the same `service.sh` (pid 1023) started `stylusctld` (pid 4706), without another reboot. The log then was: fit and center, side-button shortcut, eraser slot is the eraser, only `0531:0104`, watching `/dev/input`, grabbed `event13`, virtual pen `event16`, screen `2000x1200` rotation 3. The screen was Asleep at this dumpsys. The virtual pen's touch mapping was DISABLED and the transform was identity, the same as the phase 2 screen-off case, so it cannot be used to check stroke extent.

`service.sh` in the repo now sets the executable bit, and `out/stylusctrl.zip` was repacked from that copy. The copy that had been flashed did not have this line. The binary on this machine is already `0755`, so the current script can execute it on the next boot. Flashing the patched zip again also fixes the mode before start.

After the executable bit was added, the machine was rebooted once more. After boot, drawing worked without another `adb shell`, and the side button was still Ctrl+Z. The module was then removed. This P620 has no A/B partitions. A small Lineage update requires rooting again, so that is not done this time.

## Events

2026-10-22 21:16, about 7 minutes after boot. adb is `10.0.0.116:36211`. Load is about 14.

The module directory `/data/adb/modules/stylusctrl` has no `disable` or `remove`. `pidof stylusctld` was empty at first. The supervisor is pid 1023.

The start of `/data/adb/stylusctrl/stylusctld.log` is all:

`/data/adb/modules/stylusctrl/service.sh: line 11: /data/adb/modules/stylusctrl/stylusctld: Permission denied`

The config file is 296 bytes. The side-button action is `shortcut`, keys `CTRL` and `Z`.

Process log after the executable bit was added:

- Config: fit and crop, centered, side-button shortcut, eraser slot is the eraser, deadzone 0.00. Only `0531:0104` is grabbed. The pressure curve is loaded.
- Shortcut device `StylusCtrl keys`. Watching `/dev/input`.
- Grabbed `/dev/input/event13`, virtual pen `/dev/input/event16`, axes `x 0-15200`, `y 0-9500`, `pressure 0-4095`.
- Screen `2000x1200`, rotation 3.

The following `dumpsys input` (screen Asleep, `Display not interactive: {0}`):

- `event16` is `StylusCtrl ...`, external, `DeviceType: POINTER`, `orientationAware` off, no IDC, no `ABS_DISTANCE`. Sources `KEYBOARD | MOUSE | STYLUS`. Kernel axes stuck at `8008,4513`, pressure 0. Input Reader has no pointer.
- `event15` is `StylusCtrl keys`, `KEYBOARD | ALPHAKEY`, `0531:0001`, `KeyboardType: 2`, no key down. The dispatcher has no key count for `product 1`. There was no Ctrl+Z this time.
- The original tablet is still the merged device: `event12` power, `event13` pen, `event14` stick. `event13` axes are also `8008,4513`, the same point as the virtual pen. ConfigurationFile is none. `sec_e-pen` is still there and was not grabbed.

In acceptance, works-after-reboot and module-removed are checked. The small Lineage update is not done this time.

There is no module now. At 21:29 it was checked again on `10.0.0.116:40955`: `stylusctld` is not in the process list, `getevent` has only the tablet's original three nodes, and there is no `StylusCtrl`.

The same day at 21:41, the first settings app was built and installed. `tools/build.sh` passed. `out/stylusctrl.apk` is about 5.6 MB. `adb install -r` succeeded. `am start` launched `app.stylusctrl/.MainActivity`. libsu's `RootServerMain` appeared in the process, with no crash. The lock screen was in front at the time, and the screen then turned off again. Magisk authorization and a save from the UI were not confirmed on screen.

That UI was then replaced. See "Settings UI". The new `out/stylusctrl.zip` is v0.4.0. It contains the screen rectangle, the high deadzone, and registration of only the shortcut keys that are actually used.

## Investigation: internal pen, disconnect, and other tablets

2026-10-22 22:53. adb is `10.0.0.116:36321`. The external tablet is not plugged in: `getevent` has no Wacom node. `StylusCtrl keys` is still there, so the daemon has not exited. `sec_e-pen` is still the system's own `event10`. The internal switch was off at the time.

### The internal pen only needs shortcuts and pressure

Capabilities read from the internal node this time:

- `ABS_X` 0–13536, `ABS_Y` 0–22560, proportional to the 1200×2000 screen.
- `ABS_PRESSURE` 0–4095.
- `ABS_DISTANCE` 0–255. The external tablet does not have this axis.
- `ABS_TILT_X/Y` −63–63.
- Keys: `BTN_TOOL_PEN`, `BTN_TOOL_RUBBER`, `BTN_TOUCH`, `BTN_STYLUS`. No `BTN_STYLUS2`. Also `KEY_HOMEPAGE` (`0x00ac`) and `0x00fd`. `0x00fd` has no name in this host's input headers.
- Switches: `SW_PEN_INSERTED`, `SW_MACHINE_COVER`. No `INPUT_PROP_DIRECT`, and no `INPUT_PROP_POINTER`. The IDC is still `touch.deviceType = touchScreen` and `touch.orientationAware = 1`.

When `internal.enabled` is true, the daemon already grabs this name. The virtual device carries `INPUT_PROP_DIRECT`, `map_point` is skipped, and the pressure curve and side button use the same json as the external pen. So the computation path "no mapping on the internal pen, only the curve and shortcuts" exists. It has not been checked on a lit screen.

What is missing is a separate config, and a grab that does not also eat the dock and the cover.

- External and internal currently share one curve and one set of side buttons. The internal page needs its own curve and shortcuts, stored separately in the json, for example `internal.pressure` and `internal.buttons`. Mapping fields stay for the external pen only.
- `EVIOCGRAB` grabs the whole node. What is forwarded now is only pen coordinates, pressure, tilt, and `BTN_TOUCH` / `BTN_TOOL_RUBBER` / `BTN_STYLUS`. `ABS_DISTANCE`, `KEY_HOMEPAGE`, `0x00fd`, `SW_PEN_INSERTED`, and `SW_MACHINE_COVER` enter the daemon and are not sent out. Dock detection, the cover, and this `KEY_HOMEPAGE` stop. The virtual device has to write these out again at their original values. Coordinates and pressure still go through the curve. Do not map them.
- The virtual device must not write `sec_e-pen.idc`. `INPUT_PROP_DIRECT` already makes inputflinger treat it as a touchscreen. `orientationAware` defaults to on for a touchscreen, which matches a pen stuck to the panel.

The side button can be a shortcut because the internal pen also reports `BTN_STYLUS`. The curve can be done because pressure is first changed to another value inside 0–4095, and the system then normalizes by this device's own `max`. Neither needs a screen rectangle.

### Hide mapping when the tablet is unplugged, and refresh when another one is plugged in

The daemon already listens to `/dev/input`. Unplugging and replugging the same `0531:0104` releases the old node and grabs the new one. The settings app reads `getevent` once when it opens, and not a second time.

After unplug, the UI still uses the last axes, or the hard-coded 15200×9500, and the mapping page is still there. "External pen" should mean: has `ABS_X/Y/PRESSURE`, has `INPUT_PROP_POINTER`, is not `StylusCtrl`, and is not `sec_e-pen`. When there are none, hide the mapping page in navigation. Pressure and buttons stay. They are for the next plug-in, and for the internal pen.

When the tablet is swapped, refresh the name, vendor, product, and axis range, so the rectangle's coordinates follow the new `max`. If the old rectangle covered the previous tablet's full range, change it to the new tablet's full range. If it was a partial region, scale it by the ratio of the two spans. Do not lay 15200 onto another tablet's axes as-is. While `match` is still `0531:0104`, the daemon will not grab another product. Besides refreshing the information, let the user change `match` to the tablet in front of them. Do not change it quietly in the background.

The UI also hard-coded that the name must contain `Wacom` when it recognizes a device. Even if a Huion has already been grabbed by the daemon, its axis range does not enter the mapping diagram. Change this to the same rule the daemon uses.

### How much of the mapping is hard-coded

Runtime geometry does not put 15200×9500 or 2000×1200 into the formula. `map_point` uses this pen's `EVIOCGABS` min and max, and the current internal screen's logical width and height from `dumpsys`. Pressure output is multiplied by this pen's `pmax - pmin`. The virtual device's axis range and resolution are copied from the original node. Tilt rotation swaps and changes the sign of signed tilt. The range is still the set the hardware reports.

The real boundary is the encoding, not this Wacom's size. The external virtual device is `INPUT_PROP_POINTER`, and there is no IDC that turns `orientationAware` on. The daemon divides the target pixel by `max(screen width / raw width, screen height / raw height)` and writes it back onto the raw axis. That cancels inputflinger's fit for a pointer device, origin at 0, extra side cropped off. On another tablet or another pointer drawing tablet, the mapping holds as long as the system still uses this POINTER algorithm.

The formula does not apply in the cases below. Those need a different path, not a different constant:

- The device itself is `INPUT_PROP_DIRECT`, or an IDC marks it `touchScreen`. Coordinates are already on the screen, and this pre-compensation is wrong. The internal pen takes this path, so it explicitly does not map.
- Someone sets the virtual device's `touch.orientationAware` to 1. The axes are rotated again by screen orientation, and landscape collapses back to that 12:20 region.
- Multiple displays, or an external display. Only the first active `type=INTERNAL` is read.
- A non-rectangular surface, or firmware that has already rotated but still reports `ABS` min and max on the unrotated axes. Only an axis-aligned rectangle after rotation 0/90/180/270 is handled.
- Side buttons that are not `BTN_STYLUS` and `BTN_TOOL_RUBBER`. ExpressKeys, `BTN_0` on another evdev, and a real `BTN_STYLUS2` have no place in this json. `056a` `hid-wacom` and Huion / XP-Pen have to be looked at first, to see where their evdev puts the pen buttons, and then a profile is added. The mapping formula does not change.
- Two external pens plugged in at once. The process grabs at most four, but there is one json, so they share one rectangle and one curve.

15200, 9500, and `0531:0104` appear in the UI defaults, the json shipped with the module, and the host tests. Those are this tablet's example, not inputs to the mapping function. The UI draws the preview with these numbers before axes are read. An old config with no `mapping.span` treats the previous tablet as 15200×9500 when converting.

## Internal curve, and plug and unplug

Above the pressure page and the buttons page, the user can choose "external tablet" or "internal pen". The two curves and the two side-button sets are stored separately in the json: external is still the original `pressure` / `buttons`, internal is `internal.pressure` / `internal.buttons` / `internal.tools`. When an old config has no internal section, the UI first copies the external one, and it becomes independent only after save. Mapping is still only for the external pen. The internal page only keeps the grab switch.

The daemon uses the internal copy only when it sees `internal.pressure` or `internal.buttons`. Otherwise the internal pen still uses the external curve and shortcuts. When grabbing `sec_e-pen`, the virtual device adds `ABS_DISTANCE`, `KEY_HOMEPAGE`, `0x00fd`, `SW_PEN_INSERTED`, and `SW_MACHINE_COVER`. They are sent at their original values and do not take part in mapping. The shortcut keyboard is the union of the keys actually used in both configs.

While the settings app is open it reads input devices about every 1.5 seconds. On this machine `getevent -p` prints axes in hex. The UI treats `0000`, `0001`, and `0018` as X, Y, and pressure. An external pen has all three axes, has `INPUT_PROP_POINTER`, has no `INPUT_PROP_DIRECT`, and is not named `StylusCtrl` or `sec_e-pen`. When there are none, mapping is hidden in navigation, and if mapping is the current page it switches to pressure. After plug-in it is shown, and the diagram is updated from the axis maxima in `getevent`. `mapping.span` records which axis range the rectangle was edited against. A full-span rectangle becomes the new tablet's full span. A partial rectangle is scaled by the ratio of the two axis ranges. When `match` differs from the vendor and product in front of the user, the UI says "change to this one". It is written only after save is pressed again.

This version is `0.4.2`. The separate internal curve, the dock switch, and distance forwarding are in the daemon. They take effect only after `out/stylusctrl.zip` is flashed and the device reboots. If only the apk is updated, the UI can edit them separately, the old process ignores the internal section, and the internal pen still uses the external curve and shortcuts.

## Function keys, and the eraser slot repeating

After 2026-10-22 23:30, adb is `10.0.0.116:39585`. The external tablet was not plugged in. `StylusCtrl sec_e-pen` was present, with `INPUT_PROP_DIRECT`, and the internal grab was on. `StylusCtrl keys` had only three keys: `0x001d` (left Ctrl), `0x0021` (F), `0x002c` (space). The pen was not moving. `getevent` waited half a minute and saw no new events. `adb shell su` still cannot read the daemon log.

### Shortcuts have no F1–F12

What is missing is the list, not recognition by the system. This machine's `/system/usr/keylayout/Generic.kl` maps Linux scan codes to Android function keys:

| Scan code | Key |
| --- | --- |
| 59–68 | F1–F10 |
| 87 | F11 |
| 88 | F12 |

What the app reads in `onKeyDown` is `KEYCODE_F1` through `KEYCODE_F12`. The daemon's `key_code()` and the settings UI's choice list both stop at letters, digits, space, enter, Tab, Esc, arrows, backspace, and delete. The name `F1` is rejected today. Adding them is these 12 scan codes, and only the keys this config actually uses are still registered. With only function keys and no letters, the virtual keyboard does not become an alphabetic keyboard, and the soft keyboard is not hidden because of it.

### Can system functions take the same path

What can is whatever `Generic.kl` already maps and a physical keyboard can trigger. The daemon still writes scan codes to `StylusCtrl keys`. It does not open a new Android API. On this tablet's `Generic.kl`, the ones closest to a pen shortcut are:

- Back `158` (`KEY_BACK`), Home `172` (`KEY_HOMEPAGE`), recents `120` (`RECENT_APPS`). `580` also maps to `APP_SWITCH`.
- Menu `127` / `139`.
- Copy `133`, cut `137`, paste `135`.
- Volume up, volume down, and mute `115` / `114` / `113`, brightness `224` / `225`.
- Play/pause `164`, previous `165`, next `163`.
- Power `116`, sleep `142`, wake `143`. Whether power and sleep are actually executed when injected this way was not tried this time.

Scan codes commented out in `Generic.kl` do not become keys. Undo `131` and redo `182` are like that. An app would not receive them, so undo still has to be Ctrl+Z. It cannot be changed to `KEY_UNDO`.

Screenshot is not an ordinary scan code in this file. There is only a fallback for HID usage `0x0c0065`. A lone `KEY_SYSRQ` (`99`, name `SYSRQ`) was not verified as a screenshot this time.

The notification shade, quick settings, split screen, and the lock screen have no matching scan code. Doing those means another accessibility service in the settings app, using global actions, not another key. If the pen's ExpressKeys land on another evdev, this keyboard path cannot reach them either.

`0x00ac` on the internal node is `KEY_HOMEPAGE`, and it is already forwarded as-is while grabbed. `0x00fd` has no entry in `Generic.kl` (the area around 253 is empty). Forwarding it does not become an F key or a system action.

### A custom action on the eraser slot repeats

The daemon does not resend the shortcut on every frame. When `BTN_TOOL_RUBBER` goes from 0 to 1, the whole chord is pressed and held. When it goes back to 0, the chord is released. `StylusCtrl keys` has no `EV_REP`. The kernel does not auto-repeat this virtual keyboard.

The repeat comes from the window's own repeat after a key is held. Android starts repeating an `ACTION_DOWN` already delivered to the focused window after about 400 milliseconds, then every few tens of milliseconds. That matches "repeats while held, stops on release".

The eraser slot is easy to hit because this signal is not a tap key:

- A pen with a tail eraser (this HP pen) flips over, and as soon as the eraser end enters sensing range, `BTN_TOOL_RUBBER` is down. It stays down for the whole hover, without touching the screen. The shortcut is then held for several seconds, and the repeat timer will run.
- As an eraser tool it does not inject a keyboard. It only keeps the tool type, so there is no key to repeat, and the stroke is normal.
- The first side button is `BTN_STYLUS`. The code also presses and holds, then releases. A tap is usually shorter than the repeat timeout, so it looks like once. Holding longer than about half a second is expected to repeat the same way as the eraser slot. That long press was not done separately this time.

It appears only when the internal grab is on, because without grabbing `sec_e-pen` the internal eraser end is just the system's eraser tool and does not become a keyboard. Once grabbed, the internal eraser shortcut and the tablet's shortcut are both written into the same `StylusCtrl keys`, and both are held down. Whether the tablet is plugged in does not change this path. When the external tablet is not plugged in, only the internal path holds that chord.

The pen was still this time. The repeating burst was not recorded, so the above is matched from the code, `Generic.kl`, and this keyboard's capabilities. It was not counted off a `getevent` log.

To fire only once, a shortcut on the eraser slot should be a tap: press and release immediately, and do not cover the whole hover. If "do not fire just because the eraser end came close" is also wanted, add `BTN_TOUCH` and tap only when the eraser end actually touches. If the first side button should also avoid long-press repeat, use the same tap.

`0.4.3` changed it this way. F1–F12, and back, home, recents, app switch, menu, copy, cut, paste, volume, mute, brightness, play, previous, next, power, sleep, and wake, can be added to a shortcut. Only the keys that are used are still registered. Shortcuts on the side button and the eraser slot are both taps: when the signal goes from 0 to 1, press and release immediately. Release does not send another one. Rereading the config does not press again because the eraser end is still hovering. The eraser end still taps once as soon as it enters sensing range. It has not yet been changed to require a screen touch. Power and sleep were still not tried on the machine.

### The second side button pressed again during hover

The `0.4.3` tap only sees `BTN_TOOL_RUBBER` going from 0 to 1. This tablet's kernel is 5.10. This `hid-input` only changes an internal flag when it receives Invert. The tool key is actually sent while handling In Range: inside range it sends the current tool down, and it releases both pen and eraser only on leaving range. So after the second side button goes down, `BTN_TOOL_RUBBER` stays down. Release and press again has no new edge on evdev. The pen has to leave sensing range before the kernel clears this key. A tail eraser is already "the whole hover counts as eraser", so there is no difference on that path.

The Invert bit in the raw report follows the second side button. The kernel drops it. hidraw can still read it. In `0.4.4`, on an external pen, the same HID device's hidraw is opened, and Digitizer Invert is found in the report descriptor. When that bit goes from 0 to 1 and the pen is still in range, the shortcut is tapped again. If the same bit is set as the "second side button" (`BTN_STYLUS2`), down is 1 and up is 0. It no longer follows the tool bit the kernel has stuck. The eraser tool is still forwarded from the tool type on evdev. The internal pen has no such HID report and still watches the edge of `BTN_TOOL_RUBBER`. If hidraw cannot be opened, it falls back to that edge too.

A tail eraser's Invert is 1 for the whole hover, so it is still one tap on entering sensing range, and the next tap waits until it leaves and comes back. The second side button can be released and pressed again without leaving hover.

From `0.4.5`, the first side button can be "hold for eraser". While `BTN_STYLUS` is down, the eraser tool is sent and the tip is hidden. On release it returns to the tip immediately. This is a hold, not a tap. The P620 stock pen has only this one button, and the default is not eraser, so this sits on the first side button alone and does not take the eraser slot. Shortcuts are still a single tap.

## Acceptance

- [x] After reboot, plugging the tablet in is enough to draw
- [x] One small Lineage update: not done. This machine has no A/B partitions, and an update requires rooting again
- [x] After the module is removed and the device reboots, the tablet returns to the system's original mapping
