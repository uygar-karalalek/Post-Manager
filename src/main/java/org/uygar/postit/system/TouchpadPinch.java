package org.uygar.postit.system;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ZoomEvent;
import javafx.stage.Window;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Stream;

/**
 * Two-finger pinch on the touchpad. On GNOME (Wayland) the pinch reaches only native Wayland apps:
 * JavaFX runs through Xwayland and never gets it, not even as an X gesture. So the touchpad is read
 * here directly (/dev/input, readable for the logged-in user thanks to the udev rule
 * /etc/udev/rules.d/71-touchpad-uaccess.rules), the pinch is recognized from the two fingers, and
 * it becomes an ordinary JavaFX {@link ZoomEvent} for the window under the mouse: whatever zooms
 * with a pinch elsewhere (document editor, preview) zooms here too.
 *
 * No access to the touchpad (or no touchpad) only means: no pinch, as before. It is tried again
 * every 30 seconds, so granting the access works without restarting.
 */
public final class TouchpadPinch {

    interface LibC extends Library {
        int open(String path, int flags);
        int read(int fd, Pointer buffer, long count);
        int ioctl(int fd, long request, Pointer argument);
        int close(int fd);
    }

    // linux/input-event-codes.h
    private static final int EV_SYN = 0, EV_ABS = 3, SYN_REPORT = 0, SYN_DROPPED = 3;
    private static final int ABS_MT_SLOT = 0x2f, ABS_MT_POSITION_X = 0x35, ABS_MT_POSITION_Y = 0x36, ABS_MT_TRACKING_ID = 0x39;
    private static final int O_RDONLY = 0, EVENT_SIZE = 24, SLOTS = 10;

    // Pinch or two-finger scroll: decided once the fingers moved this much (millimetres)
    private static final double DECIDE_MM = 5;

    private static volatile Window hovered;
    private static double hoveredX, hoveredY;
    private static boolean started;

    private TouchpadPinch() {
    }

    /** Call once on the JavaFX thread. */
    public static void start() {
        if (started || !System.getProperty("os.name", "").toLowerCase().contains("linux")) return;
        started = true;
        Window.getWindows().forEach(TouchpadPinch::watch);
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) change.getAddedSubList().forEach(TouchpadPinch::watch);
        });
        Thread thread = new Thread(TouchpadPinch::run, "touchpad-pinch");
        thread.setDaemon(true);
        thread.start();
    }

    // Where the mouse is: the pinch goes to that window, at that point
    private static void watch(Window window) {
        if (window.getProperties().containsKey(TouchpadPinch.class)) return;
        window.getProperties().put(TouchpadPinch.class, Boolean.TRUE);
        if (window.getScene() != null) watch(window, window.getScene());
        window.sceneProperty().addListener((obs, old, scene) -> {
            if (scene != null) watch(window, scene);
        });
    }

    private static void watch(Window window, Scene scene) {
        scene.addEventFilter(MouseEvent.ANY, event -> {
            if (event.getEventType() == MouseEvent.MOUSE_EXITED_TARGET && event.getTarget() == scene) {
                if (hovered == window) hovered = null;
                return;
            }
            hovered = window;
            hoveredX = event.getSceneX();
            hoveredY = event.getSceneY();
        });
    }

    private static void run() {
        LibC libc;
        try {
            libc = Native.load("c", LibC.class);
        } catch (Throwable e) {
            System.err.println("Pinch del touchpad non disponibile: " + e);
            return;
        }
        boolean told = false;
        while (true) {
            Path device = findTouchpad();
            int fd = device == null ? -1 : libc.open(device.toString(), O_RDONLY);
            if (fd >= 0) {
                told = false;
                try {
                    read(libc, fd);
                } catch (Throwable e) {
                    System.err.println("Touchpad: " + e);
                } finally {
                    libc.close(fd);
                }
            } else if (!told) {
                told = true;
                System.err.println("Pinch del touchpad: " + (device == null ? "nessun touchpad" : "nessun accesso a " + device));
            }
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** The touchpad according to udev (ID_INPUT_TOUCHPAD), or by its name. */
    static Path findTouchpad() {
        try (Stream<Path> inputs = Files.list(Paths.get("/sys/class/input"))) {
            Path byName = null;
            for (Path input : (Iterable<Path>) inputs.filter(p -> p.getFileName().toString().startsWith("event"))::iterator) {
                Path dev = Paths.get("/dev/input", input.getFileName().toString());
                String numbers = read(input.resolve("dev"));
                if (numbers != null && Files.isReadable(Paths.get("/run/udev/data/c" + numbers.strip()))
                        && read(Paths.get("/run/udev/data/c" + numbers.strip())).contains("E:ID_INPUT_TOUCHPAD=1"))
                    return dev;
                String name = read(input.resolve("device/name"));
                if (name != null && name.toLowerCase().contains("touchpad")) byName = dev;
            }
            return byName;
        } catch (IOException e) {
            return null;
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return null;
        }
    }

    /** Units per millimetre of an axis (EVIOCGABS), 1 if unknown. */
    private static double resolution(LibC libc, int fd, int axis) {
        Memory info = new Memory(24); // struct input_absinfo: value, min, max, fuzz, flat, resolution
        long request = (2L << 30) | (24L << 16) | ('E' << 8) | (0x40 + axis);
        if (libc.ioctl(fd, request, info) != 0) return 1;
        int resolution = info.getInt(20);
        return resolution > 0 ? resolution : 1;
    }

    private static void read(LibC libc, int fd) {
        double resX = resolution(libc, fd, ABS_MT_POSITION_X), resY = resolution(libc, fd, ABS_MT_POSITION_Y);
        int[] id = new int[SLOTS], x = new int[SLOTS], y = new int[SLOTS];
        java.util.Arrays.fill(id, -1);
        int slot = 0;
        Gesture gesture = new Gesture();
        Memory buffer = new Memory(EVENT_SIZE * 64L);
        boolean dropped = false;
        while (true) {
            int n = libc.read(fd, buffer, buffer.size());
            if (n <= 0) return; // unplugged, or access taken away
            for (int offset = 0; offset + EVENT_SIZE <= n; offset += EVENT_SIZE) {
                int type = buffer.getShort(offset + 16) & 0xffff;
                int code = buffer.getShort(offset + 18) & 0xffff;
                int value = buffer.getInt(offset + 20);
                if (type == EV_SYN && code == SYN_DROPPED) {
                    dropped = true; // the state is unreliable until the next report
                    gesture.reset();
                } else if (type == EV_SYN && code == SYN_REPORT) {
                    if (dropped) {
                        dropped = false;
                        continue;
                    }
                    int count = 0, a = -1, b = -1;
                    for (int i = 0; i < SLOTS; i++)
                        if (id[i] >= 0) {
                            count++;
                            if (a < 0) a = i;
                            else if (b < 0) b = i;
                        }
                    if (count == 2) gesture.fingers(x[a] / resX, y[a] / resY, x[b] / resX, y[b] / resY);
                    else gesture.reset();
                } else if (type == EV_ABS) {
                    if (code == ABS_MT_SLOT) slot = value;
                    else if (slot >= 0 && slot < SLOTS) {
                        if (code == ABS_MT_TRACKING_ID) id[slot] = value;
                        else if (code == ABS_MT_POSITION_X) x[slot] = value;
                        else if (code == ABS_MT_POSITION_Y) y[slot] = value;
                    }
                }
            }
        }
    }

    /** Two fingers down: a pinch if their distance changes more than they move together. */
    static final class Gesture {
        private boolean active, pinch, scroll;
        private double startDistance, startX, startY, lastDistance, total = 1;
        private double pending = 1;
        private boolean posted;

        void reset() {
            active = pinch = scroll = false;
        }

        void fingers(double x1, double y1, double x2, double y2) {
            double distance = Math.hypot(x2 - x1, y2 - y1);
            double cx = (x1 + x2) / 2, cy = (y1 + y2) / 2;
            if (distance < 1) return;
            if (!active) {
                active = true;
                startDistance = lastDistance = distance;
                startX = cx;
                startY = cy;
                total = 1;
                return;
            }
            if (scroll) return;
            if (!pinch) {
                double spread = Math.abs(distance - startDistance), moved = Math.hypot(cx - startX, cy - startY);
                if (spread > DECIDE_MM && spread > moved) pinch = true;
                else if (moved > DECIDE_MM) scroll = true;
                if (!pinch) return;
            }
            double factor = distance / lastDistance;
            lastDistance = distance;
            total *= factor;
            zoom(factor, total);
        }

        // At most one zoom waiting for the JavaFX thread: the steps in between are multiplied
        private synchronized void zoom(double factor, double total) {
            pending *= factor;
            if (posted) return;
            posted = true;
            Platform.runLater(() -> {
                double f;
                synchronized (this) {
                    f = pending;
                    pending = 1;
                    posted = false;
                }
                if (Math.abs(f - 1) > 1e-4) deliver(f, total);
            });
        }
    }

    /** Like a pinch delivered by the system: a ZoomEvent to the node under the mouse. */
    private static void deliver(double factor, double total) {
        Window window = hovered;
        if (window == null || !window.isShowing() || window.getScene() == null) return;
        deliver(window, hoveredX, hoveredY, factor, total);
    }

    static void deliver(Window window, double x, double y, double factor, double total) {
        Scene scene = window.getScene();
        if (scene == null || !window.isShowing()) return;
        Node target = pick(scene.getRoot(), x, y);
        if (target == null) return;
        Event.fireEvent(target, new ZoomEvent(ZoomEvent.ZOOM, x, y, window.getX() + x, window.getY() + y,
                false, false, false, false, false, false, factor, total, null));
    }

    private static Node pick(Node node, double sceneX, double sceneY) {
        if (!node.isVisible() || node.isMouseTransparent()) return null;
        Point2D local = node.sceneToLocal(sceneX, sceneY);
        if (local == null) return null;
        Bounds bounds = node.getBoundsInLocal();
        if (!bounds.contains(local)) return null;
        if (node instanceof Parent parent) {
            List<Node> children = parent.getChildrenUnmodifiable();
            for (int i = children.size() - 1; i >= 0; i--) {
                Node hit = pick(children.get(i), sceneX, sceneY);
                if (hit != null) return hit;
            }
        }
        return node;
    }
}
