package com.orion.emu;

import java.util.ArrayList;
import java.util.List;

/**
 * Which part of Wine's screen is the game, so that the phone shows that part, as large as it fits.
 *
 * A game that is not fullscreen sits in a window of its own on a bigger screen (a 1024x768 game in a 1600x900 container) and the rest is empty
 * desktop. The window is found among the screen's top-level windows: the largest one that is shown, and the windows over it that stick out of it
 * (a dialog, a menu) so that those are not cut off. Where the game takes (nearly) the whole screen, or enlarging it would gain next to nothing,
 * the whole screen is shown. Pure logic: the caller reads the windows and acts on the result.
 */
public final class GameArea {

    /** A top-level window as the X server holds it. */
    public static final class Win {
        public final int id, x, y, width, height;
        /** Mapped and all its parents too. */
        public final boolean viewable;
        /** The shell's own windows (Wine's desktop and taskbar), which are never the game. */
        public final boolean shell;
        public final boolean overrideRedirect;

        public Win(int id, int x, int y, int width, int height, boolean viewable, boolean shell, boolean overrideRedirect) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.viewable = viewable;
            this.shell = shell;
            this.overrideRedirect = overrideRedirect;
        }
    }

    /** A rectangle of the screen, in the screen's pixels. */
    public static final class Rect {
        public final int x, y, width, height;

        public Rect(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Rect)) return false;
            Rect r = (Rect) other;
            return x == r.x && y == r.y && width == r.width && height == r.height;
        }

        @Override
        public int hashCode() {
            return ((x * 31 + y) * 31 + width) * 31 + height;
        }

        @Override
        public String toString() {
            return width + "x" + height + "+" + x + "+" + y;
        }
    }

    /** Smaller windows are tooltips, cursors and the like. */
    static final int MIN_WIDTH = 160, MIN_HEIGHT = 120;
    /** A window with this share of the screen's width and height is fullscreen for all that matters. */
    static final double WHOLE = 0.96;
    /** Enlarging by less than this is not worth moving the picture for. */
    static final double MIN_GAIN = 1.08;

    private GameArea() {}

    /**
     * @param windows the screen's top-level windows, bottom to top
     * @param bounds where the picture is, when the desktop has been made smaller than the screen (a game that picks a lower resolution), else null
     * @param viewWidth the display's size, which decides how much enlarging gains (0 when not known: then the screen's own shape stands for it)
     * @param viewHeight see viewWidth
     * @return the part to show, or null for the whole screen
     */
    public static Rect choose(List<Win> windows, int screenWidth, int screenHeight, Rect bounds, int viewWidth, int viewHeight) {
        if (screenWidth <= 0 || screenHeight <= 0) return null;
        if (viewWidth <= 0 || viewHeight <= 0) {
            viewWidth = screenWidth;
            viewHeight = screenHeight;
        }
        Rect screen = new Rect(0, 0, screenWidth, screenHeight);
        Rect limit = screen;
        if (bounds != null) {
            Rect inside = clip(bounds.x, bounds.y, bounds.width, bounds.height, screenWidth, screenHeight);
            if (inside != null) limit = inside;
        }
        List<Win> candidates = new ArrayList<>();
        for (Win w : windows) {
            if (!w.viewable || w.shell) continue;
            // Clip to the screen, not to the shrunk desktop: the game window itself may be larger than the
            // bounds (a mode change the desktop has not caught up with), and enlarging must fit the whole
            // window, not crop it to the bounds. The bounds still say which windows are the game's desktop.
            Rect clipped = clipTo(screen, w);
            if (clipped == null || clipped.width < MIN_WIDTH || clipped.height < MIN_HEIGHT) continue;
            if (limit != screen && !intersects(limit, clipped)) continue;
            candidates.add(w);
        }
        // no window to go by: the desktop's own size is the game's display mode
        if (candidates.isEmpty()) return worthShowing(limit, screenWidth, screenHeight, viewWidth, viewHeight);

        // the game: the largest window that is not a pop-up; on a tie the one on top
        Win game = null;
        long best = -1;
        for (Win w : candidates) {
            if (w.overrideRedirect && candidates.size() > 1) continue;
            Rect c = clipTo(screen, w);
            long area = (long) c.width * c.height;
            if (area >= best) {
                best = area;
                game = w;
            }
        }
        if (game == null) game = candidates.get(candidates.size() - 1);

        Rect area = clipTo(screen, game);
        // what is over the game and reaches out of it (a dialog, a menu) is part of what has to stay in view
        for (Win w : candidates) {
            if (w == game) continue;
            Rect c = clipTo(screen, w);
            if (intersects(area, c)) area = union(area, c);
        }
        return worthShowing(area, screenWidth, screenHeight, viewWidth, viewHeight);
    }

    public static Rect choose(List<Win> windows, int screenWidth, int screenHeight) {
        return choose(windows, screenWidth, screenHeight, null, 0, 0);
    }

    /** The part itself, or null when it is (nearly) the whole screen or enlarging it would gain next to nothing. */
    private static Rect worthShowing(Rect area, int screenWidth, int screenHeight, int viewWidth, int viewHeight) {
        if (isWhole(area, screenWidth, screenHeight)) return null;
        // how much larger the part is on the display than the whole screen is: each is fitted to the display
        double whole = Math.min((double) viewWidth / screenWidth, (double) viewHeight / screenHeight);
        double part = Math.min((double) viewWidth / area.width, (double) viewHeight / area.height);
        return part / whole < MIN_GAIN ? null : area;
    }

    private static Rect clipTo(Rect limit, Win w) {
        Rect c = clip(w.x, w.y, w.width, w.height, limit.x + limit.width, limit.y + limit.height);
        if (c == null) return null;
        int left = Math.max(limit.x, c.x), top = Math.max(limit.y, c.y);
        int right = c.x + c.width, bottom = c.y + c.height;
        return right <= left || bottom <= top ? null : new Rect(left, top, right - left, bottom - top);
    }

    /** The part of the screen that a window covers, null when it is not on the screen at all. */
    static Rect clip(int x, int y, int width, int height, int screenWidth, int screenHeight) {
        int left = Math.max(0, x), top = Math.max(0, y);
        int right = Math.min(screenWidth, x + width), bottom = Math.min(screenHeight, y + height);
        if (right <= left || bottom <= top) return null;
        return new Rect(left, top, right - left, bottom - top);
    }

    private static boolean intersects(Rect a, Rect b) {
        return a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height;
    }

    private static Rect union(Rect a, Rect b) {
        int left = Math.min(a.x, b.x), top = Math.min(a.y, b.y);
        int right = Math.max(a.x + a.width, b.x + b.width), bottom = Math.max(a.y + a.height, b.y + b.height);
        return new Rect(left, top, right - left, bottom - top);
    }

    private static boolean isWhole(Rect r, int screenWidth, int screenHeight) {
        return r.width >= screenWidth * WHOLE && r.height >= screenHeight * WHOLE;
    }

    /** The same rectangle, grown to the aspect of the view only if asked: not used, the picture is fitted by the renderer. */
    public static boolean sameArea(Rect a, Rect b) {
        return a == null ? b == null : a.equals(b);
    }
}
