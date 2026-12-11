# Writing a config for a new machine

StylusCtrl already knows two kinds of pen. No code change is required for them:

- An external pointer pen. The kernel reports `INPUT_PROP_POINTER` and `ABS_PRESSURE`. Vendor and product go in `match`. Coordinates follow the config for area, crop, and rotation. Axis min and max are read from that pen's own `EVIOCGABS`. They are not written into the config.
- An internal direct pen. With no `internal.match`, the name is exactly `sec_e-pen`, or the bus is I2C with `INPUT_PROP_DIRECT` and `BTN_TOOL_PEN` and without `ABS_MT_SLOT`. Coordinates pass through. When the kernel axes do not match the screen's natural orientation, `internal.orientation` (0, 90, 180, 270) puts the same `touch.orientation` on the virtual device. When the pen's own IDC says `touch.deviceType = pointer`, set `internal.pointer` to true. The finger touchscreen already owns the panel, and a second touchscreen is left unused. The Samsung dock, cover, hover distance, and Home are forwarded only when this node itself reports those events. The name is no longer the rule.

If the next machine falls into one of these two kinds, change the vendor and product in `match`, or change nothing. If it falls outside them, hand the block below to someone who can run `adb`. They write one json in the fixed format, and it is loaded from the Device page in settings.

Do not put these in the config:

- Marking an `INPUT_PROP_POINTER` tablet as internal. That turns area mapping off.
- Axis maxima such as 15200 and 9500. The daemon reads them when it grabs the node.
- Side-button scan codes. Both real devices use `BTN_STYLUS` and `BTN_TOOL_RUBBER`. If the kernel has no edge for the second press, the daemon looks for Invert in the HID descriptor itself.

## Prompt

Paste the whole block to the person running the probe. Replace the brackets with this machine's serial.

```
This Android tablet's adb serial is [serial]. Do not adb root. Do not change the system. Read only.

The goal is one StylusCtrl config. StylusCtrl grabs one pen's evdev, creates a virtual device, and hands it back to inputflinger.

Run these commands and keep the raw output:

adb -s [serial] shell getevent -p
adb -s [serial] shell getevent -il

For every event node whose name does not look like StylusCtrl, if it has ABS_X, ABS_Y, and ABS_PRESSURE, also record:

- name
- bustype, vendor, and product from EVIOCGID (the bus, vendor, and product at the start of getevent -p)
- whether INPUT_PROP_DIRECT is present, and whether INPUT_PROP_POINTER is present
- whether BTN_TOOL_PEN, BTN_STYLUS, BTN_STYLUS2, and BTN_TOOL_RUBBER are present
- whether ABS_MT_SLOT is present
- whether ABS_DISTANCE, KEY_HOMEPAGE, SW_PEN_INSERTED, and SW_MACHINE_COVER are present
- min and max of ABS_X, ABS_Y, and ABS_PRESSURE

Do not write screen pixels or rotation. The settings app writes display when it opens.

Also read this pen's own IDC, and Orientation: for this pen in dumpsys input. IDC files are under /vendor/usr/idc/, /system/usr/idc/, and /odm/usr/idc/. The file name is the node name with spaces and colons replaced by underscores, plus .idc. When touch.orientation is ORIENTATION_90, ORIENTATION_180, or ORIENTATION_270, write internal.orientation in the json as 90, 180, or 270. If the key is missing, or it is ORIENTATION_0, write 0. When touch.deviceType = pointer, write internal.pointer as true. If that line is missing, write false. Do not copy the finger screen's IDC.

Then output one json and no explanation. Use the format below. Leave out any field you are not sure of.

An external tablet (INPUT_PROP_POINTER, no INPUT_PROP_DIRECT) goes in match. vendor and product are four hex digits, without 0x. If the same USB device first appears as another product id and then becomes the target id, match the stable one. Write name only when vendor and product are not enough, and it must be the getevent name, not an extra suffix from dumpsys.

Write internal.match only for an internal pen (INPUT_PROP_DIRECT, the tip already covers this panel, no ABS_MT_SLOT). name is the full getevent name. bus is i2c, usb, spi, bluetooth, or hex. direct is true. pen is true when the node has BTN_TOOL_PEN. The finger screen has ABS_MT_SLOT. Do not write it. internal.enabled is true. internal.orientation is the mount angle read above: 0, 90, 180, or 270. internal.pointer is true when the pen's IDC is pointer, otherwise false. The mapping page's rotation does not apply to this direct pen.

internal.pressure and internal.buttons may start as a copy of the external ones. mapping.mode is fit. In buttons, the action for BTN_STYLUS and BTN_TOOL_RUBBER is passthrough, shortcut, or eraser. shortcut keys are uppercase names, for example CTRL and Z.

Example:

{
  "match": { "vendor": "0531", "product": "0104" },
  "mapping": { "mode": "fit", "crop": "center", "rotation": 0 },
  "pressure": { "curve": [0, 0, 0.4, 0.7, 0.4, 0.7, 1, 1], "deadzone": 0, "ceiling": 1 },
  "buttons": {
    "BTN_STYLUS": { "action": "shortcut", "keys": ["CTRL", "Z"] },
    "BTN_TOOL_RUBBER": { "action": "eraser" }
  },
  "tools": { "eraserWins": true },
  "internal": {
    "enabled": true,
    "orientation": 0,
    "pointer": false,
    "match": { "name": "hid-over-i2c 2D1F:0036 Stylus", "bus": "i2c", "direct": true, "pen": true },
    "pressure": { "curve": [0, 0, 0.4, 0.7, 0.4, 0.7, 1, 1], "deadzone": 0, "ceiling": 1 },
    "buttons": {
      "BTN_STYLUS": { "action": "passthrough" },
      "BTN_TOOL_RUBBER": { "action": "eraser" }
    },
    "tools": { "eraserWins": true }
  }
}

If there is no internal pen, do not write internal.match, and set internal.enabled to false.
```

After loading, read the daemon log. An external pen shows a line such as `match 0531:0104 only`. When this file replaces the internal rule, there is `internal match loaded`. Without that line, the old `sec_e-pen` and I2C direct-pen rule is still in use. When the mount angle is not 0, there is a line such as `internal orientation 270`.
