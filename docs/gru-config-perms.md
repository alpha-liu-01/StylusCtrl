# gru: without Magisk the config cannot be read

Date: 2026-10-24. Device `adb connect 10.0.0.108:5555`. The system is LineageOS 23.2. `getenforce` is Enforcing. The build started this time is Sat Oct 24 15:58:38 EDT 2026. super SHA-256 `46397948f5be0063ee0b75f1a271bdaa3e009382a4a7970f15904e4e8df3ef15`. `stylusctld` runs as root in `u:r:stylusctrl:s0`. `/dev/uinput` is already there.

## Conclusion

The MLS block that stopped directory search on the Lineage side last time is gone. The daemon can now walk into `/data/user/0`, but it cannot read the config file. The file is the app's own `0600`. The app directory is `0700`. The kernel asks for `dac_read_search` first, then `dac_override`. Both are denied. The config never gets in, `internal.enabled` has no effect, so the pressure curve and the shortcuts do not change at all.

Do not allow these two capabilities in sepolicy. `domain.te` limits `dac_override` to a list, and the comment says to change file permissions first, rather than give the domain the capability. The `stylusctrl` allow rule is every `app_data_file`, not only `app.stylusctrl`. Once it is allowed, this process can ignore permission bits and read any app's private files.

Change `writeLocal()`. After save, make the app directory traversable by others, and make `config.json` readable by others. `files/` is already `0771`. Leave it.

## Log from this boot

`stylusctld` pid 3142, two lines a second from 16:08:59 until the test ended:

```
avc: denied { dac_read_search } for comm="stylusctld" capability=2 scontext=u:r:stylusctrl:s0 tcontext=u:r:stylusctrl:s0 tclass=capability
avc: denied { dac_override } for comm="stylusctld" capability=1 scontext=u:r:stylusctrl:s0 tcontext=u:r:stylusctrl:s0 tclass=capability
```

The matching kmsg line is:

```
/data/user/0/app.stylusctrl/files/config.json: Permission denied
```

There is no new denial for `app_data_file` or `system_data_file`. The previous round's directory `search` denial did not appear again.

Permissions seen by `run-as app.stylusctrl`:

| Path | Mode | Owner |
| --- | --- | --- |
| `/data/user/0/app.stylusctrl` | `0700` | `u0_a144` |
| `/data/user/0/app.stylusctrl/files` | `0771` | `u0_a144` |
| `.../files/config.json` | `0600` | `u0_a144`, 767 bytes |

`/data`, `/data/user`, and `/data/user/0` all have the execute bit for other, so a root process can walk through them. It stops at the app directory.

The config content is already the copy with the internal pen on. `internal.enabled` is true. The internal pressure curve and the `BTN_STYLUS` shortcut are both under `internal`. The top-level `match` is `0531:0104`. The vendor comparison in `try_add()` is only for a non-internal pen. This pen is not affected by it. Once the file can be read, it will be grabbed with the internal copy.

## Code to change

`writeLocal()` in `app/src/main/java/app/stylusctrl/RootStore.java`. After `renameTo` succeeds:

1. `context.getDataDir().setExecutable(true, false)`. `0700` becomes `0711`. Others can only traverse it. They cannot list it.
2. `out.setReadable(true, false)`. `0600` becomes `0644`.
3. `context.getFilesDir().setExecutable(true, false)`. It is already `0771`. This step keeps a later install from tightening `files/` to `0700`.

The Magisk `chmod 644` stays on the root path that writes `/data/adb/stylusctrl/config.json`. Leave it.

The daemon `stat`s this path once a second. After the mode is right, the next successful `stat` rereads. No signal is needed, and the super image does not have to be replaced. The daemon already on this machine is the version that rereads.

## How to confirm after the change

1. Save once more. `run-as app.stylusctrl ls -ld` shows the app directory as `0711` and `config.json` as `0644`.
2. `logcat -b kernel` no longer shows `dac_read_search` and `dac_override`.
3. `internal grabbed` and `hid-over-i2c 2D1F:0036 Stylus` appear.
4. `dumpsys input` has one more `DIRECT` device whose name starts with `StylusCtrl`. Draw once with the tip only, once with button 1, and once with button 2. Pressure follows `internal.pressure`. Button 1 follows the first side button.

## The 2026-10-24 16:35 boot

Build time Sat Oct 24 16:26:18 EDT 2026. `getenforce` is Enforcing. `stylusctld` pid 3144, domain `u:r:stylusctrl:s0`. `/dev/uinput` is `0660 uhid:uhid`, label `uhid_device`. The kernel log has no `stylusctrl` `avc`.

Permissions were already changed as in the previous section. The app directory is `0711`, `files/` is `0771`, and `config.json` is `0644`, 767 bytes. At 16:35:41, when the process had just started, the file was still the old `0600`, and it printed one `Permission denied`. After the save at 16:37:56 the config was read. The next four rereads all succeeded. `dac_read_search` and `dac_override` did not appear again.

The grab succeeded at 16:37:56. The kernel input subsystem registered `StylusCtrl hid-over-i2c 2D1F:0036 Stylus`. `getevent -p` matches:

| Node | Name | Properties |
| --- | --- | --- |
| `/dev/input/event3` | `hid-over-i2c 2D1F:0036 Stylus` | Grabbed. `INPUT_PROP_DIRECT`. Axes `0–14746`, `0–19661`, pressure `0–4095`. Keys include `BTN_STYLUS2` (`0x14c`) |
| `/dev/input/event9` | `StylusCtrl hid-over-i2c 2D1F:0036 Stylus` | `INPUT_PROP_DIRECT`, same axes as event3. Coordinates at the time were `7102,13184`, the same as the grabbed node |
| `/dev/input/event8` | `StylusCtrl keys` | Only `KEY_LEFTCTRL` and `KEY_Z`, matching `CTRL+Z` in the config |

In `dumpsys input` this virtual pen is `DIRECT`, `IsExternal: false`, sources include `STYLUS`, and the configuration file is `Vendor_2d1f_Product_0036.idc`. The Elan touchscreen is still there. The shortcut device was rebuilt three times (`input9`, `input11`, `input12`). `sync_keyboard()` removes the previous one first, and only event8 remains at the end.

The built-in pen does not go through `open_pen_hidraw()`. This pen's second side button is already `BTN_STYLUS2` on event3, and the current config puts the eraser slot on `BTN_TOOL_RUBBER`, so this path is unused this time.

When reading the kernel log, the `stylusctld: ` prefix and a colon in the body are split into two lines. `2D1F:0036` cuts the grab line into `virtual /dev/input/event9` and, on the next line, `, x 0-14746, y 0-19661, pressure 0-4095`.

### One thing that is still failing every second

The external `mapping.mode` is `fit`. `need_display()` looks only at that, not at whether an external pen is present. After the internal pen is grabbed, `refresh_display()` runs `popen("dumpsys display")` every second. `sh` starts, `/system/bin/dumpsys` returns `Permission denied`, stdout is empty, and it prints `dumpsys has no internal display`. From 16:37:56 to 16:41:18 there were 153 of these. Next to them is `logd: HexToBytes: Invalid size`. At 16:41:18, `audit_lost=4 audit_rate_limit=5 audit_backlog_limit=64` appeared.

Internal coordinates pass through and do not read the screen size. Pressure and shortcuts are therefore unaffected, which matches this test. Fit-and-crop and stretch for an external pen cannot get the screen width and height, so mapping will not take effect.

Do not allow `dumpsys` for `stylusctrl` because of this. That would also allow executing shell, and it would let the daemon ask SurfaceFlinger through binder. While the internal pen is on, it does not need to be called every second. After `dumpsys` fails it should stop, rather than try again every second.

`/dev/input/event4` (`hid-over-i2c 2D1F:0036`, no `INPUT_PROP_DIRECT`) was not grabbed. The same `Vendor_2d1f_Product_0036.idc` still makes inputflinger mark it `DIRECT`. Its axes are stuck at `0,0,0`. The virtual pen and event3 are stuck at `7102,13184`. This run did not feed the stroke into a second copy.

### Unrelated lines in the same log

At 16:36:12, four `exec_background` commands from `init` had no domain transition. `/system/bin/sh` is `shell_exec` and cannot pass from `u:r:init:s0`. `pm enable com.android.bluetooth`, `boot_settings.sh`, and two `settings put` commands did not run. `tinymix2` is executed directly, and it finished. At 16:39:54, during suspend, there was one `clk_spi1 already disabled`. The call stack is in `rockchip_spi_suspend`, not in `stylusctld`.

## CPU and heat

Measured at 16:54, 1179 seconds after boot. `CLK_TCK` is 100. `stylusctld` is still pid 3144, one thread.

| Process | Its own CPU | Exited children | Share of one core |
| --- | --- | --- | --- |
| `stylusctld` | 2.77 s | 18.17 s | itself 0.23%, plus children 1.8% |
| `app.stylusctrl` | 58.1 s | 0 | about 6% of one core over the ~17 minutes the process was alive |
| `system_server` | 93.8 s | | 8.0% |
| `surfaceflinger` | 50.7 s | | 4.3% |
| `com.android.systemui` | 27.4 s | | 2.3% |
| `logd` | 5.5 s | | 0.47% |

The children's 18 seconds are `sh` and `dumpsys` being started and failing immediately, once a second. In the 10 seconds that were measured, the daemon itself gained only 1 tick (10 milliseconds), and the children gained 0.23 seconds. The settings app was 0 over those 10 seconds. In `dumpsys cpuinfo` for the minute 16:52–16:53, the whole machine totaled 2.9% (out of 600% across six cores), and `stylusctld` was recorded at 0.2%.

One snapshot saw the daemon in `D` (uninterruptible sleep), with no child at that moment. The next two were `S`. That matches a failed `exec` once a second. The process is not stuck.

Big cores `cpu4` and `cpu5` use `schedutil`. From boot to this sample, `cpu4` spent 38% of the time at 2.016 GHz and 56% at 816 MHz. Little core `cpu0` spent 78% of the time at 600 MHz. The hot chassis matches the time the big cores spent at 2 GHz. `stylusctld`'s own 2.8 seconds do not fill that full-speed stretch. Stopping the once-a-second `dumpsys` gets back about 1.5% of one core, and the log stops scrolling every second. That share does not fill the big-core full-speed time in this boot.

## External Wacom One, 2026-10-24 18:25

Same super image. Build time is still Sat Oct 24 16:26:18 EDT 2026. After the tablet was plugged in, the kernel first reported `idVendor=0531, idProduct=0100`, then re-enumerated as `0531:0104` 3 seconds later. Both product names are `Wacom Co.,Ltd. Wacom One pen tablet small`. `match` in the config is `0531:0104`, so that `0100` moment is not grabbed.

At 18:25:12 the daemon grabbed the pen interface:

```
grabbed /dev/input/event11 "Wacom Co.,Ltd. Wacom One pen tablet small", virtual /dev/input/event13
x 0-15200, y 0-9500, pressure 0-4095
```

In `getevent -p`, event11 and event13 are both `INPUT_PROP_POINTER`. Coordinates at the time were both `9325,1850`. The virtual device is forwarding. Elan and the internal pen are still there. The tablet cursor can move because coordinates are handed back to inputflinger unchanged, and the system itself spreads the pointer across the screen.

### The UI cannot see it

`RootStore.readDevices()` sets `error` to `no_root` and returns immediately when `id -u` is not 0. It does not run `getevent`. Without Magisk, libsu's shell is not root, and the device list is empty. The daemon has already grabbed `0531:0104`. The settings page does not know that.

Without root, use `InputManager.getInputDeviceIds()`. `InputDevice` has the name, vendor, product, sources, and axis ranges. Skip names that start with `StylusCtrl`, the same rule `classify()` uses now. The `dumpsys display` that reads screen size in `read()` is also only on the root branch. Change that to `Display.getRealSize()` and the current rotation as well.

### Area, crop, and rotation have no effect

The external config is `fit`. `map_point()` returns the point unchanged when `have_display` is false. `have_display` is set only by `dumpsys display`, and that command is denied every second. See the previous section. The logs at 18:27:42 and 18:27:57 have `tablet rotation 90` and `tablet rotation 180`. The config was read. The coordinates did not change. At 18:27:43 there was one `/dev/input/event11 SYN_DROPPED`.

Pressure does not look at screen size. `apply_axes()` still calls `pressure_out()` for a non-internal pen. Side button `BTN_STYLUS` (`0x14b`) and eraser `BTN_TOOL_RUBBER` (`0x141`) are on event11. Shortcuts do not depend on hidraw. Tilt is rotated when `rotation` is not 0. The "controls do nothing" the user can feel is the area, the crop, and coordinate rotation.

Write the current screen's pixel width, height, and rotation into the config. The daemon uses those numbers to set `disp_w`, `disp_h`, `orientation`, and `have_display`. Do not execute `dumpsys` for this anymore. The internal pen does not change coordinates anyway, and when no external pen is open there is no reason to call it every second.

### Second side button

event11 has no `BTN_STYLUS2`. The second press goes through HID Invert and has to open `/dev/hidraw1`. The node is `0660 system:system`, label `hidraw_device`. The daemon is root, but it is not in the `system` group and it has no `dac_override`. The log at 18:25:12 is `open /dev/hidraw1 failed: Permission denied`.

This is changed on the Lineage side: `ueventd` sets `/dev/hidraw*` to `0660 system input`, and `stylusctrl.te` allows reading `hidraw_device`. The owner stays `system`, so `system_server` can still open it. The daemon is already in the `input` group.

## Mapping does not take effect, 2026-10-24 19:12

Build time Sat Oct 24 19:00:47 EDT 2026. The pressure curve and the `BTN_STYLUS` shortcut already change with a save. The mapping page's menu item does not appear or disappear as the tablet is plugged and unplugged. Stretch, rotation, and the area are drawn, and the whole tablet is still mapped to the whole screen.

### The config reached the daemon. The coordinates did not change

The 19:15 `config.json` is already this save: `mapping.mode` is `stretch`, `rotation` is 180, `rect` is `[6970, 3819, 15200, 9500]`. The file is `0644`. The daemon rereads every second. The kernel log has:

```
config stretch, center, stylus shortcut, eraser eraser, deadzone 0.00-1.00
tablet rect 6970,3819-15200,9500
screen rect 0.000,0.000-1.000,1.000
tablet rotation 180
```

The whole log has no `display %dx%d`. `map_point()` returns coordinates unchanged when `have_display` is false. Pressure and `BTN_STYLUS` do not go through that step, so those two are fine, and mapping is still the default whole-tablet fill.

`have_display` is now set only by `display.width` and `display.height` in the config. This file has no `display` object.

### What is running is the 16:37 APK

The SHA-256 of `/system/app/StylusCtrl/StylusCtrl.apk` is `2a3c73db26fd6f75bb3d0b73e2d1b30e86fda483e54791e4e0685ec78f397a8c`. It writes `display`, and it enumerates with `InputManager`. `pm path` points at `/data/app/.../base.apk`. Its SHA-256 is `ef50a302517d48e0440c1b70fe0f943dad4de0a25c56b660571d382bc4739268`. `lastUpdateTime` is 16:37:37. Both sides have `versionCode` 8. The package flag is `UPDATED_SYSTEM_APP`, so the copy on the system partition is not the one that starts.

The 16:37 copy returns immediately when there is no root. It does not enumerate devices, and it does not write `display`. The mapping item in `nav.xml` is visible by default. `setMappingVisible()` is never called, so the menu item stays as it is when the tablet is plugged or unplugged.

After the system-partition copy is installed, the same config becomes:

```
"display": { "width": 2048, "height": 1536, "rotation": 1 }
```

At 19:21:02 the daemon recorded `display 2048x1536, rotation 1`. This tablet is landscape. `getRealSize()` has already swapped width and height, which matches `map_point()` using `disp_w` and `disp_h` as the target rectangle. The `rotation` field only goes into `orientation` in the log.

In `dumpsys input`, while the tablet is plugged in there is `Wacom Co.,Ltd. Wacom One pen tablet small System Control`, `IsExternal: true`, axes `0–15200` and `0–9500`, pressure `0–4095`. The name does not start with `StylusCtrl`. `readInputDevices()` marks it as an external pen, and the mapping menu item is shown. The virtual device `StylusCtrl Wacom ...` is skipped by the name prefix. After unplug this device disappears, and the menu item should hide.

### The version code to change

Every APK baked into the system image needs a `versionCode` higher than the one already installed on this machine. Both sides are 8 now, so PackageManager keeps the copy under `/data/app`. Raise `versionCode` in `app/build.gradle` to 9 and rebuild. On the next system-image boot, the old package on the data partition is replaced.

### hidraw descriptor

The permission is already open. At 19:14:57 `/dev/hidraw1` opened successfully. The next line is `report descriptor unreadable: Invalid argument`. `open_pen_hidraw()` sets `rdesc.size` to `HID_MAX_DESCRIPTOR_SIZE` (4096). In 6.6.34, `drivers/hid/hidraw.c` rejects `len > HID_MAX_DESCRIPTOR_SIZE - 1` inside `HIDIOCGRDESC`. 4096 is rejected exactly. Call `HIDIOCGRDESCSIZE` first, or set `size` to `HID_MAX_DESCRIPTOR_SIZE - 1`. `BTN_STYLUS` is on the event node and does not use this path. The second press's HID Invert still cannot be read.

## The resolution that was read is 2457×1535, 2026-10-24 19:21

After the app that writes `display` was installed, it saved the config once more itself. `mapping.rect` became `[0, 0, 2457, 1535]`, `mapping.span` became `[2457, 1535]`, and rotation was written as 0. The `15200×9500` that the Magisk `getevent -p` reads is this pen's raw axes. The daemon uses that pair too.

The same device in `dumpsys input` has two sets of numbers:

| | X | Y |
| --- | --- | --- |
| Motion Ranges | `0–2457.341` | `0–1535.838` |
| Raw Touch Axes | `0–15200`, resolution 100 | `0–9500`, resolution 100 |

`readInputDevices()` uses `MotionRange.getMax()`, which is the first row. In `POINTER` mode, `TouchInputMapper` uses one scale to spread the raw axes across the current screen, so all four screen edges can be reached and the shape is not distorted:

```
scale = max(2048/15201, 1536/9501) = 0.161667
2457.34 = 15200 × 0.161667
1535.84 = 9500 × 0.161667
```

2048×1536 is the screen at the time. `getMax()` changes with screen rotation. It is not the tablet's native resolution. `getResolution()` is the scaled 16.167 as well. `getMax()/getResolution()` leaves about 152 mm, and it does not invert back to 15200. Raw Touch Axes are not in `InputDevice`'s public API.

`adoptAxes()` sees the maximum change from 15200×9500 to 2457×1535 and rewrites the existing `rect` by that ratio. The daemon does not read `span` (the `parse_config` test name is `span ignored`). It compares `rect` directly with the kernel axes `0–15200` and `0–9500`. `[0, 0, 2457, 1535]` covers only about a sixth of the tablet, the upper-left corner, and is then stretched to the whole screen.

`InputManager` is still used to judge plug and unplug, the name, the vendor, and the product. Do not write `getMax()` into `pen.maxX` and `pen.maxY`, and do not call `adoptAxes()` because of it to change `span` and `rect`. Keep the axis maxima as the `getevent -p` pair. Without root the app cannot read Raw Touch Axes. On this machine the daemon already has `x 0-15200, y 0-9500` when it grabs. To show the raw range for a tablet that has not been seen before, the daemon should hand that raw min/max pair to the app. Do not convert it from `MotionRange`.

The `versionCode` and `HIDIOCGRDESC` from the previous section do not change this pair of axes.

## Model and resolution disappear after save or plug, 2026-10-24 19:28

The line under the title is `page_sub`. With an external pen it is the name plus `maxX×maxY`. Without one it is "No external tablet". At 19:28 it was plugged and unplugged twice. Both times the kernel was `0531:0100` first, then `0531:0104` about 3 seconds later, and the daemon grabbed `event11` again. After the grab, `System Control` is still in `dumpsys input`, `IsExternal: true`, and the raw axes are still `15200×9500`. The list is not empty.

### Save hides this line

Without root, `haveRoot` is false. After `save()` writes the config it runs `pageSub.setText("")` and `setVisibility(GONE)`. The success message is already in the Snackbar. `watchDevices` calls `applyDevices()` every 1.5 seconds. That only `setText`s when the text changes. It does not `setVisibility(VISIBLE)`. `deviceLine` still holds the line from before the save. On the next poll the text is the same, so it does not even `setText`. The line stays empty. A mapping change has to be saved, so it looks like the line vanishes as soon as something is adjusted.

`save()` should not touch `page_sub`. `applyDevices()` sets it back to `VISIBLE` when it writes the model line.

### One empty poll is treated as an unplug

Between `0100` going away and `0104` appearing, `InputManager` has a short stretch with no external pen. A 1.5 second poll can land in it. `applyDevices()` immediately treats `external` as absent: the subtitle becomes "No external tablet", `setMappingVisible(false)` removes the mapping page from the menu, and if the user was on the mapping page the selection jumps to pressure. The tablet comes back right away, but that moment has already switched the page being looked at.

The external pen has to be absent continuously for longer than this re-enumeration (about 3 seconds, more than two 1.5 second polls) before the menu is hidden and the subtitle is cleared. Polls in between keep showing the previous name and axes. The virtual device name starts with `StylusCtrl`. It cannot stand in for the external pen.
