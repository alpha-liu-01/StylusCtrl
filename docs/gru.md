# Acer Chromebook Tab 10 (gru) probe

Date: 2026-10-24. Read only. `adb connect 10.0.0.108:5555`. No `adb root`, no Magisk, no `su`. The second half recorded 120 seconds of strokes. See "Strokes".

## Conclusion

This built-in pen is the same kind of path StylusCtrl already walked on the P620 internal screen: `hid-generic` produces evdev, with pressure, tilt, and a side button, and inputflinger spreads it across the internal screen as `INPUT_PROP_DIRECT`. The pressure curve and the side button can be applied after the grab and before uinput hands the device back. Do not use the external-tablet `INPUT_PROP_POINTER` pre-compensation.

`0.4.6` treats this pen as an internal pen: the virtual device is marked `INPUT_PROP_DIRECT`, coordinates pass through, and only the internal pressure and side button change. The grab has to be turned on from the internal page. The flashable image does not yet have `/dev/uinput`, and it does not yet have an init service. Those two are done in the Lineage workspace. The steps are at the end.

## Machine

| Item | Value |
| --- | --- |
| Board | `gru` (Scarlet, Acer Chromebook Tab 10) |
| `getprop` | `ro.product.device=gru`, `ro.product.model=Google Gru`, `ro.product.name=lineage_gru` |
| System | LineageOS 23.2, Android 16, SDK 36, `userdebug` |
| Kernel | `6.6.34-phase2`, `#4 SMP PREEMPT Tue Oct 20 23:09:06 EDT 2026`, aarch64 |
| Screen | Logical frame `2048×1536`, orientation 270, density 260, `xDpi`/`yDpi` 265.4. The unrotated display bounds are `1536×2048` |
| shell | `u:r:shell:s0`, groups include `input` and `uhid`. `/system/bin/su` does not exist |

`/dev/input/event*` is `root:input` `0660`. shell can open it. `/dev/hidraw0` is `system:system`. shell cannot open it.

## Input nodes

`getevent -pl`:

| Node | Name | Use |
| --- | --- | --- |
| event0 | Elan Touchscreen | Fingers. `INPUT_PROP_DIRECT`, `ABS_MT_*`, pressure 0–255. Driver `elants_i2c`. Do not grab |
| event1 | cros_ec | Keyboard |
| event2 | cros_ec_buttons | Volume, power, `SW_TABLET_MODE` |
| event3 | hid-over-i2c 2D1F:0036 Stylus | Pen. See the table below |
| event4 | hid-over-i2c 2D1F:0036 | The second evdev of the same HID device. See below |
| event5 | gpio-keys | Only `SW_PEN_INSERTED` (0x0f). The dock. Do not grab |
| event6 / event7 | rk3399-gru-sound | Headphone jack, DP |

The pen and event4 share one sysfs device: `/sys/devices/platform/ff120000.i2c/i2c-2/2-0009/0018:2D1F:0036.0001`, driver `hid-generic`, bus i2c-hid (`i2c_hid_of`). In `dumpsys`, `UsiVersion` is unset. This is EMR, not USI. The device-tree note is in `device/google/gru/idc/Vendor_2d1f_Product_0036.idc`: a portrait tablet `14746×19661`, matching the `1536×2048` DSI panel. The IDC is three lines: `device.internal = 1`, `touch.deviceType = touchScreen`, `touch.orientationAware = 1`. The finger IDC is `Elan_Touchscreen.idc`, because Elan's vendor and product are both 0.

event3 "Stylus":

| Item | Value |
| --- | --- |
| Property | `INPUT_PROP_DIRECT` |
| `ABS_X` | 0–14746, resolution 100 (147.46 mm) |
| `ABS_Y` | 0–19661, resolution 100 (196.61 mm) |
| `ABS_PRESSURE` | 0–4095 |
| `ABS_TILT_X` / `ABS_TILT_Y` | −9000–9000, resolution 5730. 5730 ≈ 100×180/π, units are hundredths of a degree, which is ±90° |
| Keys | `BTN_TOOL_PEN`, `BTN_TOOL_RUBBER`, `BTN_TOUCH`, `BTN_STYLUS`, `BTN_STYLUS2` |
| Absent | `ABS_DISTANCE`, `ABS_MT_*` |

event4 has the same axis range as event3. It is missing `BTN_STYLUS2`. It has neither `INPUT_PROP_DIRECT` nor `INPUT_PROP_POINTER`. inputflinger still marks it `TOUCH_SCREEN`. Sources are `KEYBOARD | TOUCHSCREEN | STYLUS`, and it uses the same IDC as event3. `IsExternal` is false for both.

The stroke log has zero lines from event4. Coordinates, pressure, tilt, and the side button are all on event3. Grab only the node whose name contains `Stylus`.

## How the system uses this pen now

In `dumpsys input`, event3's Touch Input Mapper is `DIRECT`:

- Raw axes copy the ranges above. `HaveTilt: true`
- `touch.pressure.calibration: physical`. Pressure is first folded into 0–1
- The transform is a uniform `0.1042`, then rotation. `14746×0.1042` is about 1536. `19661×0.1042` is about 2048. It covers this screen. There is no short-side crop of the kind an external tablet gets
- Keyboard mapping `OrientationAware: true`. The current value is `Rotation270`

So what is worth doing on this machine is the pressure curve and the side button. If area mapping is done later, it has to scale inside this pen's own `ABS` range, then hand the point to the original DIRECT transform. The external-tablet algorithm that first cancels the POINTER fit-and-crop will draw in the wrong place here.

## How 0.4.6 recognizes it

`is_builtin_pen` accepts two kinds of internal pen:

- The name is exactly `sec_e-pen`
- The bus is `BUS_I2C` (0x18), with `INPUT_PROP_DIRECT` and `BTN_TOOL_PEN`, with `ABS_PRESSURE`, and without `ABS_MT_SLOT`

The second kind covers event3. event4 has no `DIRECT`. Elan has `ABS_MT_SLOT` and no pen tool bit. Neither is grabbed. A virtual device whose name starts with `StylusCtrl` is not grabbed either. A USB device that reports `DIRECT` does not take this path. An external tablet still needs `INPUT_PROP_POINTER`, and it has to match the vendor and product in the config.

An internal pen is grabbed only when `internal.enabled` is true. The virtual device is marked `INPUT_PROP_DIRECT`. Axes are copied as-is from `EVIOCGABS`. There is no `map_point`. The Samsung extras, dock, cover, hover distance, and Home, are sent back only when the name is `sec_e-pen`. This pen's dock is on `gpio-keys`. The virtual device does not invent `SW_PEN_INSERTED`.

Button 1 is `BTN_STYLUS`. Button 2 while in contact is `BTN_TOOL_RUBBER`. They use the existing first side button and eraser slot. `BTN_STYLUS2` during hover is not forwarded. On 6.6 the eraser releases on pen-up. This pen does not read hidraw.

Vendor and product on the virtual device are copied from the original node. bustype is still written as USB. The IDC is looked up by vendor and product, so `Vendor_2d1f_Product_0036.idc` applies to the virtual device. Do not write another name-based IDC. The daemon deletes the one generated from the virtual device name under `/data/system/devices/idc/`.

## Strokes

120 seconds, `getevent -lt`. event3 has 60178 lines and 15485 reports, spanning 90.7 seconds. event4 has 0 lines. `getevent -l` prints `BTN_TOOL_PEN` (0x140) as `BTN_DIGI`.

Three ways of drawing match three reports, and they do not overlap:

| Action | Keys while in contact | Pressure |
| --- | --- | --- |
| Tip only | `BTN_DIGI` is already down during hover. Contact adds `BTN_TOUCH`. On lift, `BTN_TOUCH` releases first. `BTN_DIGI` releases after the person leaves sensing range | 0–3985 |
| Button 1 + tip | The set above is still there, plus `BTN_STYLUS`. The pen tool is not dropped. The key can go down before contact, or after contact (8.0 seconds and 22.8 seconds in the log). Release has its own UP | Still above 3000 while in contact |
| Button 2 + tip | On entry it is already `BTN_TOOL_RUBBER`, `BTN_DIGI` is 0, then `BTN_TOUCH` is added. At pen-up, eraser UP and pen-tool DOWN happen at the same moment. The person stays in sensing range for about 0.1 seconds, then leaves | 0–3575 |

Button 1 and the eraser were never down together. The eraser releases on pen-up. It does not stay locked until sensing range is left. This is 6.6 `hid-input`, which is not the P620 5.10 behavior that locks `BTN_TOOL_RUBBER`. This run did not press the eraser a second time inside the same hover, so "press again during hover" was not recorded.

`BTN_STYLUS2` happened 4 more times, all during hover, pressure 0, no `BTN_TOUCH`: about 6.3–7.6 seconds, 21.1–22.3 seconds, 56.6–57.5 seconds, and 88.2–89.1 seconds. Each lasted about 1 second and did not overlap a stroke. The second drawing style while in contact uses `BTN_TOOL_RUBBER`, not `BTN_STYLUS2`.

Tilt in this run reached X −62.00°–4.00° and Y −38.00°–53.00°, inside the descriptor's ±90°. Pressure during hover is 0.

## `/dev/uinput` is missing

`/proc/config.gz` has `CONFIG_INPUT_UINPUT=m` and `CONFIG_UHID=m`. `/proc/modules` has `uhid` and does not have `uinput`. `/dev/uinput` does not exist, and neither does `/sys/module/uinput`. `/dev/uhid` is present, `0660 uhid:uhid`.

The module file is not somewhere `insmod` can use:

- `/vendor/lib/modules` is a symlink to `/vendor_dlkm/lib/modules`, and the target does not exist
- `/vendor_dlkm` is mounted, and it contains only `etc`
- `modprobe uinput` reports that `/lib/modules/` does not exist
- `device/google/gru/modules/` has 89 ko files. `prebuilt/6.6.34-phase2/modules.load` does not contain `uinput.ko`
- `ueventd.gru.rc` sets permissions for `/dev/uhid` and not for `/dev/uinput`

For the daemon to create a virtual device, the kernel has to build `uinput` into the image, or `uinput.ko` has to be placed in the ramdisk `modules.load`. After the node appears, ueventd has to give it permissions. On the P620 this node's owner is `uhid:uhid` and the SELinux type is `uhid_device`.

## Moving it into the Lineage workspace

What `0.4.6` already finished in this repo: the daemon recognizes this pen, and the settings app writes the config into its own directory when there is no `su`. What the workspace has to do is make the node and the process exist after boot. The device tree is `device/google/gru`. Do not change `inputflinger`. Do not grab Elan, `event4`, `cros_ec`, or `gpio-keys`.

Build this repo first:

```sh
tools/build.sh
tools/build-apk.sh
```

`out/stylusctld` is the static binary for the system image. `out/stylusctrl.apk` can be `adb install`ed. It does not have to be in the image. The package name is `app.stylusctrl`.

### 1. Put uinput in the ramdisk

`CONFIG_INPUT_UINPUT` is already `m`. What is missing is that the module is not in `modules.load`. In the kernel module directory (it has to contain `modules.dep`), add one line to the `extra` tuple of `device/google/gru/prepare-ramdisk-modules.sh` and run it:

```text
kernel/drivers/input/misc/uinput.ko.xz
```

The script is used as `prepare-ramdisk-modules.sh /path/to/lib/modules/6.6.34-phase2`. It rewrites `modules.mk`, `prebuilt/6.6.34-phase2/modules.load`, and the matching ko files. If that module tree is already gone, change `CONFIG_INPUT_UINPUT` to `y` and rebuild the kernel. After it is built into the kernel, this section can be skipped.

Add this to `ueventd.gru.rc`, next to the existing `/dev/uhid` line:

```text
/dev/uinput                                                                 0660   uhid       uhid
```

After the node appears, look at `ls -lZ /dev/uinput`. AOSP usually already labels it `uhid_device`. If it is `unlabeled`, add this to `file_contexts` in `sepolicy`:

```text
/dev/uinput    u:object_r:uhid_device:s0
```

### 2. init service

`init.gru.rc`:

```text
service stylusctrl /system/bin/stylusctld
    class late_start
    user root
    group root input uhid
    seclabel u:r:stylusctrl:s0
```

Put the binary at `/system/bin/stylusctld`. The source file needs the executable bit. For example in `device.mk`:

```make
PRODUCT_COPY_FILES += \
    /path/to/StylusCtrl/out/stylusctld:system/bin/stylusctld
```

At `late_start`, `/data` is already mounted. The app directory can appear later. The daemon checks the config file's mtime once a second, and a file that arrives late is still read.

Without Magisk, the config path is `/data/user/0/app.stylusctrl/files/config.json`. If `/data/adb/stylusctrl/config.json` or `/data/local/tmp/stylusctrl.json` is already readable, those two are still preferred. They are the P620 path and the temporary probe path. This machine has neither, so it uses the app directory.

The switch on the internal page writes `internal.enabled`. When it is not on, the daemon does not grab the pen, and the system's original plug-and-play remains.

### 3. sepolicy

`sepolicy/private/stylusctrl.te`:

```text
type stylusctrl, domain, coredomain;
type stylusctrl_exec, system_file_type, exec_type, file_type;

init_daemon_domain(stylusctrl)

allow stylusctrl input_device:dir r_dir_perms;
allow stylusctrl input_device:chr_file rw_file_perms;
allow stylusctrl uhid_device:chr_file rw_file_perms;

allow stylusctrl sysfs:dir r_dir_perms;
allow stylusctrl sysfs:file r_file_perms;

allow stylusctrl system_data_file:dir search;
allow stylusctrl app_data_file:dir { search getattr };
allow stylusctrl app_data_file:file { getattr open read };
```

`sepolicy/private/file_contexts`:

```text
/system/bin/stylusctld    u:object_r:stylusctrl_exec:s0
```

Screen pixel width, height, and rotation are written in the config's `display`. The daemon uses that to set `disp_w`, `disp_h`, `orientation`, and `have_display`. It no longer runs `dumpsys`. Do not allow shell for this.

The external pen's second side button goes through `/dev/hidraw*`. Add `/dev/hidraw*    0660    system    input` to `ueventd.gru.rc`. `stylusctrl.te` allows reading `hidraw_device`. The owner stays `system`, so `system_server` can still open it. The daemon is already in the `input` group. The descriptor is read with `HIDIOCGRDESCSIZE` first. The length does not exceed 4095.

The virtual pen's name is `StylusCtrl`, the raw `xmin xmax ymin ymax`, then the kernel name. The settings page uses those four numbers, not `MotionRange.getMax()`. The name still starts with `StylusCtrl`, so it is not treated as an external pen.

If Android 16 fails the build on an ioctl neverallow, first add `permissive stylusctrl;` to `stylusctrl.te`, grab the pen once on userdebug, then tighten from the denials in `dmesg`. What is expected is `EVIOCGRAB` and reading events on `input_device`, and `UI_SET_*` / `UI_DEV_CREATE` on `uhid_device` (`/dev/uinput`).

The log is on stderr. To send it to logcat, change the service to `service stylusctrl /system/bin/logwrapper /system/bin/stylusctld`.

### 4. How to confirm after it is installed

1. `ls -l /dev/uinput` exists.
2. Install the apk, open the internal page, turn the grab on, and save.
3. `logcat -s stylusctld`, or the process stderr, contains `internal grabbed` and `hid-over-i2c 2D1F:0036 Stylus`.
4. In `dumpsys input` the virtual device is `DIRECT`, the configuration file is `Vendor_2d1f_Product_0036.idc`, and the Elan finger device is still there.
5. Draw once with the tip only, once with button 1, and once with button 2. The pressure curve changes `ABS_PRESSURE`. Button 1 uses the first side button. Button 2 uses the eraser slot.
