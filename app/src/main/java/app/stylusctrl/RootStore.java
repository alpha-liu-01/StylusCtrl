package app.stylusctrl;

import android.content.Context;
import android.graphics.Point;
import android.hardware.input.InputManager;
import android.os.Build;
import android.util.Base64;
import android.view.Display;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.WindowManager;

import com.topjohnwu.superuser.Shell;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RootStore {
    public static final String CONFIG_PATH = "/data/adb/stylusctrl/config.json";

    /** The profile the screen is showing. Device classification uses its match rules. */
    private static Profile shown;

    private RootStore() {}

    public static void useProfile(Profile profile) {
        shown = profile;
    }

    public static final class Pen {
        public String name = "";
        public String vendor = "";
        public String product = "";
        public boolean external;
        public boolean internal;
        public boolean pointer;
        public boolean direct;
        public boolean penTool;
        /** Sends pen buttons but no INPUT_PROP_POINTER (UGEE S640). */
        public boolean penButtons;
        public boolean mouse;
        public boolean pressure;
        public boolean multitouch;
        public String bustype = "";
        public int maxX;
        public int maxY;
        /** Axis exists. The numeric max is not taken from MotionRange. */
        public boolean ranged;
        /** This name was published by the daemon and carries the raw axis limits. */
        public boolean daemon;
        public String sourceName = "";
    }

    public static final class Snapshot {
        public boolean root;
        public String configText;
        public String daemonPid;
        public String devices;
        public String error;
        /** Settings live in the app directory. The system daemon reads that file. */
        public boolean local;
        public int tabletMaxX;
        public int tabletMaxY;
        public int screenW;
        public int screenH;
        public final List<Pen> pens = new ArrayList<>();
    }

    public static Snapshot read(Context context) {
        Snapshot snap = new Snapshot();
        try {
            snap.root = isRoot();
            if (!snap.root) {
                snap.local = true;
                snap.configText = readLocal(context);
                rememberProfile(snap.configText);
                readInputDevices(context, snap);
                readScreen(context, snap);
                return snap;
            }
            Shell.Result cfg = Shell.cmd("base64 " + CONFIG_PATH).exec();
            if (cfg.isSuccess() && !cfg.getOut().isEmpty()) {
                String b64 = joinRaw(cfg.getOut());
                byte[] raw = Base64.decode(b64, Base64.DEFAULT);
                snap.configText = new String(raw, StandardCharsets.UTF_8);
            }
            rememberProfile(snap.configText);
            Shell.Result pid = Shell.cmd("pidof stylusctld || true").exec();
            snap.daemonPid = pid.getOut().isEmpty() ? "" : pid.getOut().get(0).trim();
            Shell.Result ev = Shell.cmd(DEVICE_CMD).exec();
            applyDeviceDump(snap, join(ev.getOut()));
            readScreen(context, snap);
        } catch (Exception e) {
            snap.error = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        return snap;
    }

    /** Names, axes, and ids only. Used while the screen is open to notice plug and unplug. */
    public static Snapshot readDevices(Context context) {
        Snapshot snap = new Snapshot();
        try {
            snap.root = isRoot();
            if (!snap.root) {
                snap.local = true;
                readInputDevices(context, snap);
                return snap;
            }
            Shell.Result ev = Shell.cmd(DEVICE_CMD).exec();
            applyDeviceDump(snap, join(ev.getOut()));
        } catch (Exception e) {
            snap.error = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        return snap;
    }

    /** Pixel size of the internal panel, and Surface.ROTATION_* (0–3). */
    public static final class Screen {
        public int width;
        public int height;
        public int rotation;
    }

    @SuppressWarnings("deprecation")
    public static Screen currentScreen(Context context) {
        Screen screen = new Screen();
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return screen;
        Display display = wm.getDefaultDisplay();
        Point size = new Point();
        display.getRealSize(size);
        screen.width = size.x;
        screen.height = size.y;
        screen.rotation = display.getRotation();
        return screen;
    }

    public static String write(Context context, String json) {
        try {
            if (!isRoot()) return writeLocal(context, json);
            String b64 = Base64.encodeToString(json.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            Shell.Result result = Shell.cmd(
                    "mkdir -p /data/adb/stylusctrl",
                    "printf '%s' '" + b64 + "' | base64 -d > " + CONFIG_PATH,
                    "chmod 644 " + CONFIG_PATH,
                    "if pidof stylusctld >/dev/null 2>&1; then kill -USR1 $(pidof stylusctld); echo notified; else echo stopped; fi"
            ).exec();
            if (!result.isSuccess()) {
                return result.getErr().isEmpty() ? "failed" : join(result.getErr());
            }
            String last = result.getOut().isEmpty() ? "" : result.getOut().get(result.getOut().size() - 1).trim();
            if ("notified".equals(last) || "stopped".equals(last)) return last;
            return "written";
        } catch (Exception e) {
            return e.getMessage() == null ? e.toString() : e.getMessage();
        }
    }

    public static boolean rooted() {
        return isRoot();
    }

    /** One file next to the daemon config. Empty means the device baseline. */
    public static void writeForeground(Context context, String pkg) {
        String body = pkg == null || pkg.isEmpty() ? "\n" : pkg.trim() + "\n";
        try {
            writeLocalFile(context, "foreground", body);
            if (isRoot()) writeAbs("/data/adb/stylusctrl/foreground", body);
        } catch (Exception ignored) {
        }
    }

    public static void writeAbs(String path, String text) {
        int slash = path.lastIndexOf('/');
        if (slash <= 0) return;
        String b64 = Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        Shell.cmd(
                "mkdir -p " + path.substring(0, slash),
                "printf '%s' '" + b64 + "' | base64 -d > " + path,
                "chmod 644 " + path
        ).exec();
    }

    private static void writeLocalFile(Context context, String name, String text) throws IOException {
        File out = new File(context.getFilesDir(), name);
        File tmp = new File(context.getFilesDir(), name + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(text.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        }
        if (out.exists() && !out.delete()) return;
        if (!tmp.renameTo(out)) return;
        context.getDataDir().setExecutable(true, false);
        context.getFilesDir().setExecutable(true, false);
        out.setReadable(true, false);
    }

    private static volatile boolean rootKnown;

    /** A granted root shell stays for this process. A denial is checked again next time. */
    private static boolean isRoot() {
        if (rootKnown) return true;
        Shell.Result id = Shell.cmd("id -u").exec();
        boolean ok = id.isSuccess() && !id.getOut().isEmpty() && "0".equals(id.getOut().get(0).trim());
        if (ok) rootKnown = true;
        return ok;
    }

    private static File localConfig(Context context) {
        return new File(context.getFilesDir(), "config.json");
    }

    private static String readLocal(Context context) throws IOException {
        File file = localConfig(context);
        if (!file.isFile()) return null;
        byte[] raw = new byte[(int) file.length()];
        try (FileInputStream in = new FileInputStream(file)) {
            int off = 0;
            while (off < raw.length) {
                int n = in.read(raw, off, raw.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    /** Atomic enough for one settings file. The daemon watches the mtime of config.json. */
    private static String writeLocal(Context context, String json) throws IOException {
        File dir = context.getFilesDir();
        File out = new File(dir, "config.json");
        File tmp = new File(dir, "config.json.tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        }
        if (out.exists() && !out.delete()) return "failed";
        if (!tmp.renameTo(out)) return "failed";
        // The daemon runs as root without dac_override. The app directory must be
        // traversable (0711) and the file world-readable (0644). files/ is already 0771.
        boolean opened = context.getDataDir().setExecutable(true, false)
                && context.getFilesDir().setExecutable(true, false)
                && out.setReadable(true, false);
        return opened ? "local" : "failed";
    }

    private static final String DEVICE_CMD =
            "getevent -pl; echo '##IDS##'; "
                    + "for ev in /sys/class/input/event*; do "
                    + "name=$(cat \"$ev/device/name\" 2>/dev/null | tr '\\n' ' '); "
                    + "vendor=$(cat \"$ev/device/id/vendor\" 2>/dev/null | tr -d '\\n'); "
                    + "product=$(cat \"$ev/device/id/product\" 2>/dev/null | tr -d '\\n'); "
                    + "bustype=$(cat \"$ev/device/id/bustype\" 2>/dev/null | tr -d '\\n'); "
                    + "printf '%s\\t%s\\t%s\\t%s\\n' \"$name\" \"$vendor\" \"$product\" \"$bustype\"; "
                    + "done";

    private static void applyDeviceDump(Snapshot snap, String dump) {
        if (dump == null) return;
        String events = dump;
        String ids = "";
        int mark = dump.indexOf("##IDS##");
        if (mark >= 0) {
            events = dump.substring(0, mark);
            ids = dump.substring(mark + "##IDS##".length());
        }
        snap.devices = events.trim();
        snap.pens.addAll(parseGetevent(snap.devices));
        attachIds(snap.pens, ids);
        for (Pen pen : snap.pens) classify(pen);
        dropDirectSiblings(snap.pens);
        for (Pen pen : snap.pens) {
            if (!pen.external) continue;
            snap.tabletMaxX = pen.maxX;
            snap.tabletMaxY = pen.maxY;
            break;
        }
    }

    static List<Pen> parseGetevent(String text) {
        List<Pen> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        Pen cur = null;
        boolean inProps = false;
        boolean sawPressure = false;
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (line.startsWith("add device")) {
                cur = new Pen();
                out.add(cur);
                inProps = false;
                sawPressure = false;
                continue;
            }
            if (cur == null) continue;
            if (trimmed.startsWith("name:")) {
                int q = trimmed.indexOf('"');
                String name = q >= 0 ? trimmed.substring(q + 1) : trimmed.substring(5).trim();
                if (name.endsWith("\"")) name = name.substring(0, name.length() - 1);
                cur.name = name.trim();
                inProps = false;
            } else if (trimmed.startsWith("input props")) {
                inProps = true;
            } else if (inProps && trimmed.startsWith("INPUT_PROP_POINTER")) {
                cur.pointer = true;
            } else if (inProps && trimmed.startsWith("INPUT_PROP_DIRECT")) {
                cur.direct = true;
            } else if (axisCode(trimmed) == 0x00) {
                int max = axisMax(trimmed);
                if (max > 0) cur.maxX = max;
            } else if (axisCode(trimmed) == 0x01) {
                int max = axisMax(trimmed);
                if (max > 0) cur.maxY = max;
            } else if (axisCode(trimmed) == 0x18) {
                sawPressure = true;
                cur.pressure = true;
            } else if (trimmed.contains("BTN_DIGI") || trimmed.contains("BTN_TOOL_PEN")) {
                cur.penTool = true;
                cur.penButtons = true;
            } else if (trimmed.contains("BTN_TOUCH") || trimmed.contains("BTN_TOOL_RUBBER")
                    || trimmed.contains("BTN_STYLUS")) {
                cur.penButtons = true;
            } else if (trimmed.contains("BTN_MOUSE") || trimmed.contains("BTN_LEFT")) {
                cur.mouse = true;
            } else if (trimmed.contains("ABS_MT_SLOT") || trimmed.contains("ABS_MT_POSITION_X")) {
                cur.multitouch = true;
            } else if (trimmed.endsWith(":") && !trimmed.startsWith("ABS")) {
                inProps = false;
            }
            cur.pressure = sawPressure;
        }
        return out;
    }

    /** Same rule as stylusctld. internal.match in the open profile replaces the built-in rule. */
    static void classify(Pen pen) {
        boolean builtin = false;
        if (!pen.name.startsWith("StylusCtrl")) {
            if (shown != null && shown.hasInternalMatch) builtin = configuredInternal(pen, shown);
            else builtin = heuristicInternal(pen);
        }
        pen.internal = builtin;
        pen.external = !pen.direct && !pen.multitouch && !pen.mouse && pen.pressure && penHasAxes(pen)
                && (pen.pointer || pen.penButtons)
                && !pen.name.startsWith("StylusCtrl") && !builtin;
    }

    /** A non-pointer node that shares ids with a direct pen is the companion evdev, not a tablet. */
    private static void dropDirectSiblings(List<Pen> pens) {
        for (Pen pen : pens) {
            if (!pen.external || pen.pointer) continue;
            if (pen.vendor.isEmpty() || ("0000".equals(pen.vendor) && "0000".equals(pen.product))) continue;
            for (Pen other : pens) {
                if (!other.direct || !pen.vendor.equals(other.vendor) || !pen.product.equals(other.product)) continue;
                pen.external = false;
                break;
            }
        }
    }

    private static boolean heuristicInternal(Pen pen) {
        if ("sec_e-pen".equals(pen.name)) return true;
        if (!(pen.direct && pen.penTool && pen.pressure && !pen.multitouch && penHasAxes(pen))) return false;
        String bus = pen.bustype == null ? "" : pen.bustype.trim().toLowerCase(Locale.US);
        if (bus.startsWith("0x")) bus = bus.substring(2);
        if (bus.isEmpty()) return pen.name.startsWith("hid-over-i2c ");
        return "18".equals(bus) || "0018".equals(bus);
    }

    private static boolean configuredInternal(Pen pen, Profile profile) {
        if (pen.multitouch && !profile.internalMultitouch) return false;
        boolean any = false;
        if (!profile.internalName.isEmpty()) {
            any = true;
            if (!pen.name.equals(profile.internalName)) return false;
        }
        if (!profile.internalPrefix.isEmpty()) {
            any = true;
            if (!pen.name.startsWith(profile.internalPrefix)) return false;
        }
        if (!profile.internalVendor.isEmpty()) {
            any = true;
            if (!hex4(profile.internalVendor).equals(pen.vendor)) return false;
        }
        if (!profile.internalProduct.isEmpty()) {
            any = true;
            if (!hex4(profile.internalProduct).equals(pen.product)) return false;
        }
        if (!profile.internalBus.isEmpty()) {
            any = true;
            if (!busMatches(pen, profile.internalBus)) return false;
        }
        if (profile.internalDirectSet) {
            any = true;
            if (pen.direct != profile.internalDirect) return false;
        }
        if (profile.internalPenSet) {
            any = true;
            if (pen.penTool != profile.internalPen) return false;
        }
        return any;
    }

    private static boolean busMatches(Pen pen, String want) {
        String bus = want.trim().toLowerCase(Locale.US);
        String have = pen.bustype == null ? "" : pen.bustype.trim().toLowerCase(Locale.US);
        if (have.startsWith("0x")) have = have.substring(2);
        if ("i2c".equals(bus)) {
            if (have.isEmpty()) return pen.name.startsWith("hid-over-i2c ");
            return "18".equals(have) || "0018".equals(have);
        }
        if ("usb".equals(bus)) return "3".equals(have) || "03".equals(have) || "0003".equals(have);
        if ("bluetooth".equals(bus) || "bt".equals(bus)) return "5".equals(have) || "05".equals(have) || "0005".equals(have);
        if ("spi".equals(bus)) return "1c".equals(have) || "001c".equals(have);
        if (bus.startsWith("0x")) bus = bus.substring(2);
        return !have.isEmpty() && (have.equals(bus) || have.replaceFirst("^0+", "").equals(bus.replaceFirst("^0+", "")));
    }

    private static void rememberProfile(String text) {
        if (text == null || text.isEmpty()) return;
        try {
            shown = Profile.parse(text);
        } catch (Exception ignored) {
        }
    }

    private static boolean penHasAxes(Pen pen) {
        return pen.ranged || (pen.maxX > 0 && pen.maxY > 0);
    }

    private static void attachIds(List<Pen> pens, String table) {
        List<String[]> rows = new ArrayList<>();
        for (String line : table.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String[] parts = trimmed.split("\t");
            if (parts.length < 3) continue;
            rows.add(parts);
        }
        boolean[] used = new boolean[rows.size()];
        for (Pen pen : pens) {
            for (int i = 0; i < rows.size(); i++) {
                if (used[i]) continue;
                if (!pen.name.equals(rows.get(i)[0].trim())) continue;
                used[i] = true;
                pen.vendor = hex4(rows.get(i)[1]);
                pen.product = hex4(rows.get(i)[2]);
                if (rows.get(i).length >= 4) pen.bustype = rows.get(i)[3].trim();
                break;
            }
        }
    }

    static String hex4(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.startsWith("0x")) s = s.substring(2);
        if (s.isEmpty()) return "";
        try {
            int value = Integer.parseInt(s, 16);
            return String.format(Locale.US, "%04x", value);
        } catch (NumberFormatException e) {
            return s;
        }
    }

    private static final Pattern AXIS_CODE = Pattern.compile("(?:ABS_X\\b|ABS_Y\\b|ABS_PRESSURE\\b|([0-9a-fA-F]{4}))\\s+:\\s+value");

    /** ABS_X/Y/PRESSURE, or the hex codes this tablet's getevent prints (0000, 0001, 0018). */
    private static int axisCode(String line) {
        // getevent -pl puts the first axis of a group behind an "ABS (0003):" label.
        int group = line.indexOf("):");
        String body = group > 0 ? line.substring(group + 2).trim() : line;
        if (body.startsWith("ABS_X")) return 0x00;
        if (body.startsWith("ABS_Y")) return 0x01;
        if (body.startsWith("ABS_PRESSURE")) return 0x18;
        Matcher matcher = AXIS_CODE.matcher(body);
        if (!matcher.find() || matcher.group(1) == null) return -1;
        try {
            return Integer.parseInt(matcher.group(1), 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int axisMax(String line) {
        int at = line.indexOf("max ");
        if (at < 0) return -1;
        int start = at + 4;
        int end = start;
        while (end < line.length() && (Character.isDigit(line.charAt(end)) || line.charAt(end) == '-')) end++;
        try {
            return Integer.parseInt(line.substring(start, end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void readScreen(Context context, Snapshot snap) {
        Screen screen = currentScreen(context);
        snap.screenW = screen.width;
        snap.screenH = screen.height;
    }

    /** Plug, name, and ids come from InputManager. Raw limits come from the daemon's virtual device name. */
    private static void readInputDevices(Context context, Snapshot snap) {
        InputManager manager = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
        if (manager == null) return;
        for (int id : manager.getInputDeviceIds()) {
            InputDevice dev = manager.getInputDevice(id);
            if (dev == null) continue;
            Pen pen = new Pen();
            pen.name = dev.getName() == null ? "" : dev.getName();
            pen.vendor = String.format(Locale.US, "%04x", dev.getVendorId() & 0xffff);
            pen.product = String.format(Locale.US, "%04x", dev.getProductId() & 0xffff);
            int[] raw = daemonAxes(pen.name);
            if (raw != null) {
                pen.daemon = true;
                pen.maxX = raw[1];
                pen.maxY = raw[3];
                pen.sourceName = daemonTail(pen.name);
                if (!pen.sourceName.isEmpty()) pen.name = "StylusCtrl " + pen.sourceName;
            }
            int sources = dev.getSources();
            boolean touch = (sources & InputDevice.SOURCE_TOUCHSCREEN) != 0;
            boolean stylus = (sources & InputDevice.SOURCE_STYLUS) != 0;
            boolean mouse = (sources & InputDevice.SOURCE_MOUSE) != 0;
            pen.penTool = stylus;
            pen.direct = touch;
            pen.pointer = !touch && (stylus || mouse);
            pen.mouse = mouse && !stylus;
            InputDevice.MotionRange x = dev.getMotionRange(MotionEvent.AXIS_X);
            InputDevice.MotionRange y = dev.getMotionRange(MotionEvent.AXIS_Y);
            InputDevice.MotionRange pressure = dev.getMotionRange(MotionEvent.AXIS_PRESSURE);
            pen.ranged = x != null && y != null;
            pen.pressure = pressure != null && pressure.getMax() > 0;
            boolean externalDevice = Build.VERSION.SDK_INT >= 29 && dev.isExternal();
            if (externalDevice && pen.pressure && pen.ranged && !pen.name.startsWith("StylusCtrl")) {
                pen.pointer = true;
                pen.direct = false;
            }
            snap.pens.add(pen);
        }
        attachDaemonAxes(snap.pens);
        for (Pen pen : snap.pens) classify(pen);
        dropDirectSiblings(snap.pens);
    }

    /** StylusCtrl xmin xmax ymin ymax, then the kernel name. Null when this is not that form. */
    static int[] daemonAxes(String name) {
        if (name == null || !name.startsWith("StylusCtrl ")) return null;
        String[] parts = name.split(" ", 6);
        if (parts.length < 5) return null;
        try {
            return new int[] {
                    Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]),
                    Integer.parseInt(parts[3]),
                    Integer.parseInt(parts[4])
            };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String daemonTail(String name) {
        String[] parts = name.split(" ", 6);
        return parts.length >= 6 ? parts[5] : "";
    }

    private static void attachDaemonAxes(List<Pen> pens) {
        for (Pen pen : pens) {
            if (pen.daemon || pen.name.startsWith("StylusCtrl")) continue;
            for (Pen src : pens) {
                if (!src.daemon || !sameTablet(pen, src)) continue;
                pen.maxX = src.maxX;
                pen.maxY = src.maxY;
                break;
            }
        }
    }

    private static boolean sameTablet(Pen physical, Pen reported) {
        if (reported.vendor.length() == 4 && !"0000".equals(reported.vendor)
                && reported.vendor.equals(physical.vendor) && reported.product.equals(physical.product)) {
            return true;
        }
        String tail = reported.sourceName == null ? "" : reported.sourceName;
        return !tail.isEmpty() && (physical.name.equals(tail) || physical.name.startsWith(tail + " "));
    }

    public static String axesSummary(Context context, List<Pen> pens) {
        if (pens == null || pens.isEmpty()) return context.getString(R.string.no_input_devices);
        StringBuilder out = new StringBuilder();
        for (Pen pen : pens) {
            boolean show = pen.external || pen.internal || pen.name.startsWith("StylusCtrl");
            if (!show) continue;
            if (out.length() > 0) out.append("\n");
            if (pen.external) out.append(context.getString(R.string.pen_external_short)).append(' ');
            else if (pen.internal) out.append(context.getString(R.string.pen_internal_short)).append(' ');
            out.append(pen.name);
            if (!pen.vendor.isEmpty() && !pen.product.isEmpty()) {
                out.append("  ").append(pen.vendor).append(":").append(pen.product);
            }
            if (pen.maxX > 0 && pen.maxY > 0) {
                out.append("\n  X 0–").append(pen.maxX).append("  Y 0–").append(pen.maxY);
            }
        }
        return out.length() == 0 ? context.getString(R.string.no_pen) : out.toString();
    }

    private static String join(List<String> lines) {
        StringBuilder b = new StringBuilder();
        for (String line : lines) {
            if (b.length() > 0) b.append('\n');
            b.append(line);
        }
        return b.toString();
    }

    private static String joinRaw(List<String> lines) {
        StringBuilder b = new StringBuilder();
        for (String line : lines) b.append(line.trim());
        return b.toString();
    }
}
