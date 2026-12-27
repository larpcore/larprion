package com.orion.emu.widget;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import androidx.preference.PreferenceManager;

import com.orion.emu.math.XForm;
import com.orion.emu.xserver.Pointer;
import com.orion.emu.xserver.XKeycode;
import com.orion.emu.xserver.XServer;

/**
 * "Touchscreen mouse": fingers work as on a Windows tablet, through ordinary mouse input.
 * Nothing is pressed until it is known which gesture the fingers are making.
 */
public class TouchscreenGestures {
    public static final String SWIPE_SCROLLS = "touchmouse_swipe_scroll";
    public static final String LONG_PRESS_MS = "touchmouse_long_press";
    public static final String JITTER = "touchmouse_jitter";
    public static final String SCROLL_SPEED = "touchmouse_scroll_speed";
    public static final String PINCH_ZOOM = "touchmouse_zoom";
    public static final String HOLD_RING = "touchmouse_ring";
    public static final String HOLD_VIBRATE = "touchmouse_vibrate";
    public static final String KEYBOARD_TAP = "touchmouse_keyboard_tap";
    public static final String SHOW_POINTER = "touchmouse_show_pointer";

    /** What a game's "Touch controls" setting holds for this mode, and its number where layouts are listed by id. */
    public static final String CHOICE = "touchscreen";
    public static final int CHOICE_ID = -1;

    private static final int DOUBLE_TAP_MS = 300;
    private static final int MULTI_TAP_MS = 400;
    private static final int CLICK_MS = 30;

    private enum State { IDLE, PENDING, HELD, DRAG, SWIPE, TWO, SCROLL, ZOOM, MANY, DONE }

    private final View view;
    private final XServer xServer;
    private final float[] xform;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Runnable keyboardCallback, menuCallback;

    private State state = State.IDLE;
    private int first = -1, second = -1, fingers;
    private long downTime;
    // in view pixels
    private float startX, startY, lastY, startSpan, lastSpan, startMidX, startMidY, lastMidY, scrollLeft, zoomLeft;
    private boolean moved, ctrlDown, ring;
    private Pointer.Button clicking;
    // the last tap, so that a second one lands on the very same spot
    private long tapTime;
    private float tapX, tapY;

    // read when a gesture starts
    private boolean swipeScrolls, zoomOn, ringOn, vibrateOn, keyboardTapOn;
    private int longPress;
    private float slop, scrollSpeed;

    private final Runnable hold = this::onHold;
    private final Runnable release = this::finishClick;

    TouchscreenGestures(View view, XServer xServer, float[] xform) {
        this.view = view;
        this.xServer = xServer;
        this.xform = xform;
        this.density = view.getResources().getDisplayMetrics().density;
    }

    void setCallbacks(Runnable keyboard, Runnable menu) {
        keyboardCallback = keyboard;
        menuCallback = menu;
    }

    private void readSettings() {
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(view.getContext());
        swipeScrolls = p.getBoolean(SWIPE_SCROLLS, false);
        longPress = p.getInt(LONG_PRESS_MS, 500);
        int jitter = Math.max(0, Math.min(2, p.getInt(JITTER, 1)));
        slop = (jitter == 0 ? 6 : jitter == 1 ? 12 : 20) * density;
        scrollSpeed = p.getFloat(SCROLL_SPEED, 1f);
        zoomOn = p.getBoolean(PINCH_ZOOM, true);
        ringOn = p.getBoolean(HOLD_RING, true);
        vibrateOn = p.getBoolean(HOLD_VIBRATE, true);
        keyboardTapOn = p.getBoolean(KEYBOARD_TAP, true);
    }

    boolean onTouchEvent(MotionEvent event) {
        int index = event.getActionIndex();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                reset();
                readSettings();
                first = event.getPointerId(0);
                second = -1;
                fingers = 1;
                downTime = event.getEventTime();
                startX = event.getX();
                startY = lastY = event.getY();
                moved = false;
                state = State.PENDING;
                view.postDelayed(hold, longPress);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                fingers = Math.max(fingers, event.getPointerCount());
                if (state == State.PENDING || state == State.HELD) {
                    cancelHold();
                    second = event.getPointerId(index);
                    int a = event.findPointerIndex(first);
                    if (a < 0) break;
                    startSpan = lastSpan = (float) Math.hypot(event.getX(a) - event.getX(index), event.getY(a) - event.getY(index));
                    startMidX = (event.getX(a) + event.getX(index)) / 2;
                    startMidY = lastMidY = (event.getY(a) + event.getY(index)) / 2;
                    state = State.TWO;
                } else if (state == State.TWO && event.getPointerCount() > 2) {
                    state = State.MANY;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                onMove(event);
                break;
            case MotionEvent.ACTION_POINTER_UP: {
                int id = event.getPointerId(index);
                if ((state == State.SCROLL || state == State.ZOOM) && (id == first || id == second)) {
                    releaseCtrl();
                    state = State.DONE;
                } else if ((state == State.DRAG || state == State.SWIPE) && id == first) {
                    if (state == State.DRAG) releaseDrag();
                    state = State.DONE;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
                onUp(event);
                break;
            case MotionEvent.ACTION_CANCEL:
                reset();
                break;
        }
        return true;
    }

    private void onMove(MotionEvent event) {
        int a = event.findPointerIndex(first);
        if (a < 0) return;
        float x = event.getX(a), y = event.getY(a);
        if (state == State.PENDING || state == State.HELD) {
            if (Math.hypot(x - startX, y - startY) <= slop) return;
            boolean held = state == State.HELD;
            cancelHold();
            finishClick();
            warp(startX, startY);
            if (swipeScrolls && !held) {
                scrollLeft = 0;
                state = State.SWIPE;
            } else {
                xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT);
                state = State.DRAG;
            }
        }
        if (state == State.DRAG) {
            float[] point = XForm.transformPoint(xform, x, y);
            xServer.injectPointerMove((int) point[0], (int) point[1]);
        } else if (state == State.SWIPE) {
            scroll(y - lastY);
            lastY = y;
        } else if (state == State.TWO || state == State.SCROLL || state == State.ZOOM) {
            int b = event.findPointerIndex(second);
            if (b < 0) return;
            float span = (float) Math.hypot(x - event.getX(b), y - event.getY(b));
            float midX = (x + event.getX(b)) / 2;
            float midY = (y + event.getY(b)) / 2;
            if (state == State.TWO) {
                float spread = Math.abs(span - startSpan);
                float travel = (float) Math.hypot(midX - startMidX, midY - startMidY);
                if (Math.max(spread, travel) <= slop) return;
                moved = true;
                finishClick();
                warp(midX, midY);
                // the first clear movement decides, and it stays decided until a finger lifts
                if (zoomOn && spread > travel) {
                    xServer.injectKeyPress(XKeycode.KEY_CTRL_L);
                    ctrlDown = true;
                    zoomLeft = 0;
                    state = State.ZOOM;
                } else {
                    scrollLeft = 0;
                    state = State.SCROLL;
                }
            }
            if (state == State.ZOOM) {
                zoomLeft += span - lastSpan;
                float step = 32 * density;
                while (zoomLeft >= step) { wheel(Pointer.Button.BUTTON_SCROLL_UP); zoomLeft -= step; }
                while (zoomLeft <= -step) { wheel(Pointer.Button.BUTTON_SCROLL_DOWN); zoomLeft += step; }
            } else {
                scroll(midY - lastMidY);
            }
            lastSpan = span;
            lastMidY = midY;
        } else if (state == State.MANY) {
            if (Math.hypot(x - startX, y - startY) > slop) moved = true;
        }
    }

    private void onUp(MotionEvent event) {
        boolean quick = event.getEventTime() - downTime < MULTI_TAP_MS;
        cancelHold();
        switch (state) {
            case PENDING: {
                long now = event.getEventTime();
                if (now - tapTime < DOUBLE_TAP_MS && Math.hypot(startX - tapX, startY - tapY) < 40 * density) {
                    startX = tapX;
                    startY = tapY;
                }
                tapTime = now;
                tapX = startX;
                tapY = startY;
                click(Pointer.Button.BUTTON_LEFT, startX, startY);
                break;
            }
            case HELD:
                click(Pointer.Button.BUTTON_RIGHT, startX, startY);
                break;
            case DRAG:
                releaseDrag();
                break;
            case TWO:
                if (quick) click(Pointer.Button.BUTTON_RIGHT, startMidX, startMidY);
                break;
            case MANY:
                if (quick && !moved) {
                    if (fingers == 3 && keyboardTapOn && keyboardCallback != null) keyboardCallback.run();
                    else if (fingers == 4 && menuCallback != null) menuCallback.run();
                }
                break;
            default:
                break;
        }
        releaseCtrl();
        state = State.IDLE;
    }

    private void onHold() {
        if (state != State.PENDING) return;
        state = State.HELD;
        warp(startX, startY);
        if (vibrateOn) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (ringOn) {
            ring = true;
            view.invalidate();
        }
    }

    private void cancelHold() {
        view.removeCallbacks(hold);
        if (ring) {
            ring = false;
            view.invalidate();
        }
    }

    private void warp(float x, float y) {
        float[] point = XForm.transformPoint(xform, x, y);
        xServer.injectPointerWarp((int) point[0], (int) point[1]);
    }

    private void click(Pointer.Button button, float x, float y) {
        finishClick();
        warp(x, y);
        xServer.injectPointerButtonPress(button);
        clicking = button;
        view.postDelayed(release, CLICK_MS);
    }

    private void finishClick() {
        view.removeCallbacks(release);
        if (clicking != null) xServer.injectPointerButtonRelease(clicking);
        clicking = null;
    }

    private void wheel(Pointer.Button button) {
        xServer.injectPointerButtonPress(button);
        xServer.injectPointerButtonRelease(button);
    }

    // the page follows the finger: dragging down scrolls up
    private void scroll(float dy) {
        scrollLeft += dy * scrollSpeed;
        float step = 36 * density;
        while (scrollLeft >= step) { wheel(Pointer.Button.BUTTON_SCROLL_UP); scrollLeft -= step; }
        while (scrollLeft <= -step) { wheel(Pointer.Button.BUTTON_SCROLL_DOWN); scrollLeft += step; }
    }

    private void releaseDrag() {
        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
    }

    private void releaseCtrl() {
        if (ctrlDown) xServer.injectKeyRelease(XKeycode.KEY_CTRL_L);
        ctrlDown = false;
    }

    /** Lets go of anything held: the menu opened, the focus left, or the mode was switched off. */
    void reset() {
        cancelHold();
        finishClick();
        if (state == State.DRAG) releaseDrag();
        releaseCtrl();
        state = State.IDLE;
    }

    void draw(Canvas canvas) {
        if (!ring) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5 * density);
        paint.setColor(0x80000000);
        canvas.drawCircle(startX, startY, 34 * density, paint);
        paint.setStrokeWidth(2.5f * density);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(startX, startY, 34 * density, paint);
    }
}
