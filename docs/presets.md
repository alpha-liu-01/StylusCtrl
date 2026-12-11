# Presets, and choosing them by device and foreground app

Date: 2026-11-06. Read-only investigation. The P620 is on wired adb, serial `R52X800YGRN`. No `adb root`.

## Conclusion

Both features can be done, and both should start as "which feel is selected", not as "swap in a completely different daemon config".

Feel is these fields in the current json: `mapping`, `pressure`, `buttons`, `tools`, plus the internal `internal.pressure`, `internal.buttons`, and `internal.tools`. Screen size, which node is grabbed, and whether the internal pen is enabled are not part of a preset.

- Switching presets only touches the settings app. The library stays on the device. The selected preset is written into the `config.json` the daemon is already reading. The daemon does not need a change.
- Per-device and per-app selection does change the daemon. Right now every external pen shares one feel, and every internal pen shares another. The split is only `INPUT_PROP_DIRECT`. The foreground package name is written by the settings app into a small file. The daemon reads that file in the once-a-second check it already has.

## Current config

The daemon reads one file. On the P620 that is `/data/adb/stylusctrl/config.json`. Without Magisk it is `/data/user/0/app.stylusctrl/files/config.json`. A changed mtime is reread, at most about once a second. On the P620 the process is root, `u:r:magisk:s0`, and the settings app can still send `SIGUSR1`. On gru there is no root, only that one-second poll.

After a successful reread, a pen that is already grabbed is not torn down and rebuilt. `cfg_loaded` was already 1, so the virtual device stays. A held shortcut is released first. The next report uses the new curve, side button, and area. If a stroke has not lifted yet, the mapping can jump on that frame.

Unknown keys are skipped. A known value that is broken rejects the whole file and keeps the previous one. New fields can be written first. An old daemon still sees only the current feel.

`view_for_pen` only looks at whether this pen is `DIRECT`. Two external tablets share one `mapping` and one `pressure`. `match` is also only one vendor and product. An external node that does not match is not grabbed. The grab limit is 4 at once.

## Foreground seen on the P620 this time

`ro.build.type` is `userdebug`. The shell can read windows and usage stats without su. The settings app was open:

```
mCurrentFocus=Window{b69ed4e u0 app.stylusctrl/app.stylusctrl.MainActivity}
topResumedActivity=ActivityRecord{24127918 u0 app.stylusctrl/.MainActivity t7}
```

The same stretch of `dumpsys usagestats` has paired events. The package is the app package:

```
time="2026-11-06 13:20:13" type=ACTIVITY_RESUMED package=app.stylusctrl class=app.stylusctrl.MainActivity
time="2026-11-06 13:21:16" type=ACTIVITY_PAUSED package=app.stylusctrl class=app.stylusctrl.MainActivity
time="2026-11-06 13:21:16" type=ACTIVITY_RESUMED package=com.android.systemui class=com.android.systemui.usb.UsbDebuggingActivity
time="2026-11-06 13:21:18" type=ACTIVITY_RESUMED package=app.stylusctrl class=app.stylusctrl.MainActivity
```

An ordinary app has no dump permission and cannot run `dumpsys` itself. The gru daemon domain also cannot be given shell. The path that works on both machines: the settings app asks the user once for usage access, watches `ACTIVITY_RESUMED` with `UsageStatsManager`, and writes the package name into a directory the daemon can already read.

## Switching presets

A preset is one feel, with a local name. The library lives in the settings app's files directory, for example `presets/<id>.json`, plus a list. On the P620 a copy is also stored under `/data/adb/stylusctrl/presets/`, so it can be copied back after the app is uninstalled or its data is cleared. The daemon does not read that directory.

On switch, the settings app reads that feel, writes it back into the live `config.json`, and keeps these fields that were already in the file:

- `display`
- `match`, and a later `match.name`
- `internal.enabled` and `internal.match`

When only the feel changes, the grabbed node stays, and screen size is not overwritten by an old preset. After the write, the P620 sends `SIGUSR1`. gru waits for the next second's mtime.

The UI sits next to the existing "load config" on the device page: list presets, save the current feel, rename, delete, apply. Apply uses the same write as the current save.

The internal pen keeps ignoring `mapping`. One preset can hold both an external area and an internal curve. On the internal pen, the daemon takes only the internal group, which is the same as `view_for_pen` today.

### Implementation steps

1. Define the preset file fields as the current `mapping`, `pressure`, `buttons`, and `tools`, plus an optional internal feel. Do not store `display` or `match`.
2. The settings app reads and writes the list and each preset. On first open, store the feel from the current `config.json` under the name "Current".
3. On apply, merge into `config.json`, keep the fields listed above, then use the existing `RootStore.write`.
4. Add a list and four actions on the device page: save, rename, delete, apply. Deleting the preset that is in use does not change the live file. The library just has one fewer entry.
5. On the P620, change one curve and apply another preset, without replugging the pen. Confirm the next stroke in the drawing app uses the new curve and the virtual device was not removed. Do the same on gru, and accept about a second of delay.

### Implementation notes

2026-11-06: the library is the settings app's `presets/`. The device page can save, rename, delete, and apply. Apply writes that feel as each device's baseline and writes `config.json` back. Screen size and match stay. Deleting the preset that is in use leaves the top-level feel alone. If the daemon cannot find the matching preset, it keeps using that top-level feel.

### Events



## Choosing by device and foreground app

Each device starts with one baseline preset, used for every app that has no record of its own. A device is a pen that has already been grabbed: the internal screen, tablet A, tablet B. It is not a Bluetooth device in the phone. When an app needs a different curve or side button, record one override under that device. It applies only when the package name matches.

The live feel is: which device this pen belongs to, and whether the foreground package has an override under that device. No override means the baseline.

The settings app does two things that are not the daemon's job: edit the library, and write the package name when the foreground changes. The daemon picks the feel before a report is sent. Do not rewrite the whole `config.json` on every app switch. That races the screen that is being edited, and it releases shortcuts every second.

The foreground file, for example `foreground`, sits in the same directory as `config.json`. Its content is one package name. After the settings app has usage access, a foreground service watches `ACTIVITY_RESUMED` and writes only when the package changes. If nothing is written for a few seconds, watching is treated as stopped and the daemon falls back to that device's baseline, so it does not stick on the last app it saw.

These packages do not trigger an override: `app.stylusctrl` itself, `com.android.systemui`, and the launcher. While the pen is on the test page, the feel from before the switch stays. In split screen, usage stats can have two `ACTIVITY_RESUMED` at once. The pen actually enters the focused window. The first version uses the last resumed package. If split screen picks the wrong one on the P620, the Magisk-domain daemon can then read `mCurrentFocus`. gru does not get that path.

Two tablets with the same vendor and product are one device in the first version. Separating them means reading `EVIOCGUNIQ` later. The CTC4110WL uniq is `4DH01F1000849`, and that string is on the node.

Suggested file shape. With no `devices`, the daemon keeps today's behavior:

```json
{
  "display": { "width": 2000, "height": 1200, "rotation": 1 },
  "match": { "vendor": "0531", "product": "0104" },
  "presets": {
    "writing": {
      "mapping": { "mode": "fit", "crop": "center", "rotation": 0 },
      "pressure": { "curve": [0, 0, 0.4, 0.7, 0.4, 0.7, 1, 1], "deadzone": 0, "ceiling": 1 },
      "buttons": { "BTN_STYLUS": { "action": "passthrough" }, "BTN_TOOL_RUBBER": { "action": "eraser" } },
      "tools": { "eraserWins": true }
    }
  },
  "devices": [
    {
      "id": "internal",
      "match": { "name": "sec_e-pen" },
      "baseline": "writing",
      "apps": { "com.steadfastinnovation.android.projectpapyrus": "sketch" }
    },
    {
      "id": "wacom-one",
      "match": { "vendor": "0531", "product": "0104" },
      "baseline": "writing",
      "apps": {}
    }
  ]
}
```

The top-level `mapping`, `pressure`, and `buttons` are still "the feel being edited now", for a daemon that has not read `devices` yet, and for the UI before a preset is chosen. `devices[].match` uses the same fields as the current `internal.match` and the top-level `match`.

### Implementation steps

Do preset switching first, then this section.

1. When the daemon sees `devices`, it picks a device from the identity of each grabbed pen. The internal pen uses the `internal.match` comparison. An external pen uses vendor, product, and an optional name. A matching device uses its `baseline` preset in place of the one shared feel. An external pen that matches nothing is still not grabbed.
2. When two pens with different vendor ids are plugged in at once, each uses its own baseline. Unplugging one leaves the other unchanged.
3. The settings app requests `PACKAGE_USAGE_STATS`, runs a foreground service, and writes the last `ACTIVITY_RESUMED` package into `foreground`. Ignore the packages listed above.
4. In the once-a-second config check, the daemon looks at that file's mtime and contents. If the package finds a preset in that device's `apps`, use the override. Otherwise use the baseline. If the file has not been updated for several seconds, use the baseline.
5. Do not change the shortcut target while the side button is held. Use the new preset on the frame after the pen lifts. The area may change on the next frame.
6. On the P620, prepare two presets. Assign the Concepts package `com.steadfastinnovation.android.projectpapyrus` as an override. The launcher and other apps use the baseline. Switch to Concepts and the next stroke uses the override. Return to the desktop and the next stroke uses the baseline. Walk the same files once on gru, and confirm the switch works without dump permission.

### Implementation notes

2026-11-06: once the daemon reads `devices`, an external pen must match one entry. The internal pen is still grabbed by the old rule. A matching device uses `baseline`. The package in `foreground` switches only when it has an override. If the file has not been updated for 5 seconds, fall back to the baseline. While the tip or the side button is still down, pressure and shortcuts stay on the feel from before the press, and the area changes immediately. Watching the foreground requires usage access in system settings. The service writes the package next to the config. The launcher clears the package. StylusCtrl itself and the system UI do not replace the previous drawing app.

The apps page selects internal or external and lists installed apps. Each row can stay on default, or switch to custom and pick a preset from the dropdown. The plus copies a new preset from the current baseline. The pencil on the left changes the display name. The trash on the right deletes that preset and the overrides that point at it. The global one cannot be deleted from here. The other pages edit this selection: global edits that device's baseline, custom edits that app's preset. The line under the title names the target, for example "internal pen, Squid, preset 1".

2026-11-06: on the P620, SpeedyNote (`org.speedynote.app`) "Search" is already written as an internal override. The internal first side button is Ctrl+F. Usage access was denied by default, the watch service was not running, so `foreground` was not updated and the daemon kept the baseline. The apps page says so. After it is allowed, the service starts with the app and at boot.

Watching the foreground writes the file on a background thread and no longer holds the UI thread. The app list creates only the rows that are on screen.

2026-11-06: recents makes `com.android.launcher3`'s QuickstepLauncher resume for a second or two, and returning to the original app often has no new `ACTIVITY_RESUMED`. If the watch service treats that resume as a return to the desktop, the override is cleared and the tablet orientation falls back to global. Now the baseline is restored only when the launcher is still in front and the previous app has already stopped.

Host tests cover preset selection and vendor filtering. The step below has to be done on the tablet.

### Events

