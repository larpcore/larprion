package com.orion.emu.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.preference.PreferenceManager;

import com.orion.emu.R;
import com.orion.emu.inputcontrols.Binding;
import com.orion.emu.inputcontrols.ControlElement;
import com.orion.emu.inputcontrols.ControlsProfile;
import com.orion.emu.inputcontrols.ExternalController;
import com.orion.emu.inputcontrols.ExternalControllerBinding;
import com.orion.emu.inputcontrols.GamepadState;
import com.orion.emu.math.Mathf;
import com.orion.emu.winhandler.MouseEventFlags;
import com.orion.emu.winhandler.WinHandler;
import com.orion.emu.xserver.Pointer;
import com.orion.emu.xserver.XServer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;

public class InputControlsView extends View {
    public static final float DEFAULT_OVERLAY_OPACITY = 0.55f;
    public static final byte MOUSE_WHEEL_DELTA = 120;
    private static final int[] NO_OVERLAY_PLACES = new int[0];
    private boolean editMode = false;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Point cursor = new Point();
    private boolean readyToDraw = false;
    private boolean moveCursor = false;
    private int snappingSize;
    private float offsetX;
    private float offsetY;
    private ControlElement selectedElement;
    private ControlsProfile profile;
    private float overlayOpacity = DEFAULT_OVERLAY_OPACITY;
    private TouchpadView touchpadView;
    private XServer xServer;
    private Timer mouseMoveTimer;
    private final Object timerLock = new Object();
    private final PointF mouseMoveOffset = new PointF();
    private volatile boolean suppressed; // read by the input thread of WinHandler
    private static final float KEY_PRESS_THRESHOLD = 0.25f;
    private static final float KEY_RELEASE_THRESHOLD = 0.15f;
    private final Map<Binding, Boolean> keyStates = new HashMap<>();
    /** Mouse buttons a control or a controller holds down. */
    private final java.util.Set<Pointer.Button> pointerStates = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private boolean showTouchscreenControls = true;
    /** Pure DisplayX: the controls still take touch input, but nothing of them is drawn over the game. */
    private volatile boolean drawHidden;
    private volatile boolean performanceMode;
    private Handler timeoutHandler;
    private Runnable hideControlsRunnable;
    private SharedPreferences preferences;
    private ControlElement stickElement;
    private boolean focusOnStick = false;
    private ControlsOverlay overlay;
    private volatile boolean overlayPlacesDirty = true;
    private int[] cachedOverlayPlaces = NO_OVERLAY_PLACES;
    private int cachedOverlayWidth = -1;
    private int cachedOverlayHeight = -1;

    /** The overlay that shows the controls over the game in place of this view; see {@link ControlsOverlay}. */
    public void setOverlay(ControlsOverlay overlay) {
        this.overlay = overlay;
    }

    public boolean isPerformanceMode() {
        return performanceMode;
    }

    public void setPerformanceMode(boolean enabled) {
        if (performanceMode == enabled) return;
        performanceMode = enabled;
        if (enabled) {
            if (overlay != null) overlay.setStickThumb(0, 0, 0, 0, false);
        } else {
            restoreOverlayStickThumb();
        }
        invalidate();
    }

    private void restoreOverlayStickThumb() {
        if (overlay == null) return;
        if (stickElement != null && stickElement.isTouchActive()) {
            updateOverlayStickThumb(stickElement);
            return;
        }
        if (profile != null) {
            for (ControlElement element : profile.getElements()) {
                if (element.getType() == ControlElement.Type.STICK && element.isTouchActive()) {
                    updateOverlayStickThumb(element);
                    return;
                }
            }
        }
        overlay.setStickThumb(0, 0, 0, 0, false);
    }

    private boolean isPerformanceModeActive() {
        return performanceMode && !editMode;
    }

    public void invalidateControlState() {
        if (!isPerformanceModeActive()) invalidate();
    }

    /** Whether the overlay, and not this view, draws the controls just now; the editor always draws them here. */
    private boolean drawsInOverlay() {
        return overlay != null && !editMode && overlay.isReady();
    }

    /** Pure DisplayX: the controls keep working for touch input, but are neither drawn by this view nor sent to the overlay. */
    public void setDrawHidden(boolean hidden) {
        drawHidden = hidden;
        if (hidden) {
            if (overlay != null) overlay.setShown(false);
        } else {
            updateOverlay();
            super.invalidate();
        }
        if (hidden) prepareHiddenControls();
    }

    public boolean isDrawHidden() {
        return drawHidden;
    }

    private void prepareHiddenControls() {
        if (getWidth() <= 0 || getHeight() <= 0 || profile == null) return;
        snappingSize = getWidth() / 100;
        if (!profile.isElementsLoaded()) profile.loadElements(this);
    }

    /** Shown by the overlay when this view is on screen, and by the view itself when it is being edited. */
    private void updateOverlay() {
        if (overlay != null) overlay.setShown(!drawHidden && getVisibility() == VISIBLE && !editMode);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (drawHidden) prepareHiddenControls();
    }

    @Override
    public void invalidate() {
        if (drawHidden) return;
        overlayPlacesDirty = true;
        if (drawsInOverlay()) overlay.request(null);
        else super.invalidate();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == this) {
            if (visibility == VISIBLE) prepareHiddenControls();
            updateOverlay();
        }
        // a finger still on a hidden control would hold it for ever: its release goes to a view that is gone
        if (visibility != VISIBLE) releaseTouches();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (!hasWindowFocus) releaseTouches();
    }

    /**
     * Lets go of every control a finger is on. For when the finger's release will not arrive here: the touch was
     * cancelled, a menu or another window took the screen, or the controls were hidden or changed under the finger.
     * Left held, a button stays pressed in the game and the control ignores every later touch.
     */
    public synchronized void releaseTouches() {
        if (profile == null) return;
        for (ControlElement element : profile.getElements()) {
            if (element.cancelTouch()) {
                updateOverlayStickThumb(element);
                invalidateElement(element);
            }
        }
    }

    public boolean isFocusedOnStick() {
        return focusOnStick;
    }

    public void setFocusOnStick(boolean focus) {
        this.focusOnStick = focus;
        invalidate();
    }

    @SuppressLint("ResourceType")
    public InputControlsView(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        requestFocus();
        setBackgroundColor(0x00000000);
        setPointerIcon(PointerIcon.load(getResources(), R.drawable.hidden_pointer_arrow));
        setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        preferences = PreferenceManager.getDefaultSharedPreferences(this.getContext());
        performanceMode = preferences.getBoolean("touch_controls_performance_mode", false);
    }

    @SuppressLint("ResourceType")
    public InputControlsView(Context context, Handler timeoutHandler, Runnable hideControlsRunnable) {
        super(context);
        this.timeoutHandler = timeoutHandler;
        this.hideControlsRunnable = hideControlsRunnable;
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        requestFocus();
        setBackgroundColor(0x00000000);
        setPointerIcon(PointerIcon.load(getResources(), R.drawable.hidden_pointer_arrow));
        setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        preferences = PreferenceManager.getDefaultSharedPreferences(this.getContext());
        performanceMode = preferences.getBoolean("touch_controls_performance_mode", false);
    }

    private Runnable editListener;

    /** Told when a touch in edit mode has chosen, dropped or moved a control. */
    public void setEditListener(Runnable editListener) {
        this.editListener = editListener;
    }

    public boolean isEditMode() {
        return editMode;
    }

    public void setEditMode(boolean editMode) {
        this.editMode = editMode;
        updateOverlay();
        super.invalidate();
    }

    public void setOverlayOpacity(float overlayOpacity) {
        this.overlayOpacity = overlayOpacity;
    }

    public float getOverlayOpacity() {
        return overlayOpacity;
    }

    public int getSnappingSize() {
        return snappingSize;
    }

    /**
     * Keeps the buttons out of the way while a controller, keyboard or mouse plays: nothing is drawn or redrawn, and
     * touches go to the screen beneath. A touch of the screen brings them back.
     */
    public void setSuppressed(boolean on) {
        if (suppressed == on) return;
        suppressed = on;
        if (on) releaseTouches();
        invalidate();
    }

    /** Whether a controller, keyboard or mouse has pushed the buttons away; a touch of the screen undoes it. */
    public boolean isSuppressed() {
        return suppressed;
    }

    /** Whether the buttons give way to a controller, keyboard or mouse (the setting; on unless it was turned off). */
    public boolean yieldsToExternalInput() {
        return preferences != null && preferences.getBoolean("hide_touch_with_external_input", true);
    }

    /** Told of a key, a pushed stick or a mouse movement that did not come from the screen. */
    public void onExternalInput() {
        if (suppressed || editMode || profile == null || getVisibility() != VISIBLE) return;
        if (!yieldsToExternalInput()) return;
        setSuppressed(true);
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        if (suppressed) return;
        int width, height;
        if (stickElement != null && isFocusedOnStick()) {
            Rect boundingBox = stickElement.getBoundingBox();
            width = boundingBox.width();
            height = boundingBox.height();
        } else {
            width = getWidth();
            height = getHeight();
        }

        if (width == 0 || height == 0) {
            readyToDraw = false;
            overlayPlacesDirty = true;
            return;
        }

        snappingSize = width / 100;
        if (!readyToDraw) overlayPlacesDirty = true;
        readyToDraw = true;
        if (drawHidden) {
            prepareHiddenControls();
            return;
        }
        if (drawsInOverlay()) {
            overlay.request(null);
            return;
        }

        drawControls(canvas);
        super.onDraw(canvas);
    }

    /** Draws everything the view shows, on its own canvas or on the overlay's. */
    synchronized void drawControls(Canvas canvas) {
        if (suppressed || !readyToDraw) return;
        if (editMode) drawGrid(canvas);

        boolean performanceModeActive = isPerformanceModeActive();
        boolean drawHeldThumb = !performanceModeActive && !drawsInOverlay();
        boolean drawInputState = !performanceModeActive;
        if (stickElement != null) stickElement.draw(canvas, drawHeldThumb, drawInputState);
        final Rect clip = canvas.getClipBounds();

        if (profile != null && showTouchscreenControls && !isFocusedOnStick()) {
            if (!profile.isElementsLoaded()) profile.loadElements(this);
            for (ControlElement element : profile.getElements()) {
                if (clip != null && !Rect.intersects(clip, element.getBoundingBox())) continue;
                element.draw(canvas, drawHeldThumb, drawInputState);
            }
        }
        if (editMode) drawCursor(canvas);
        if (editMode && selectedElement != null) drawSelection(canvas, selectedElement);
    }

    /**
     * Where the controls are, as left, top, right, bottom for each, padded as far as a control draws beyond its box
     * (the same room {@link #invalidateElement} redraws); empty when none is shown. The overlay shows only these places.
     */
    synchronized int[] overlayPlaces() {
        int width = getWidth(), height = getHeight();
        if (!overlayPlacesDirty && width == cachedOverlayWidth && height == cachedOverlayHeight) return cachedOverlayPlaces;
        if (suppressed || !readyToDraw) {
            cachedOverlayPlaces = NO_OVERLAY_PLACES;
            cachedOverlayWidth = width;
            cachedOverlayHeight = height;
            overlayPlacesDirty = false;
            return cachedOverlayPlaces;
        }
        ArrayList<ControlElement> shown = new ArrayList<>();
        if (stickElement != null) shown.add(stickElement);
        if (profile != null && showTouchscreenControls && !isFocusedOnStick()) {
            if (!profile.isElementsLoaded()) profile.loadElements(this);
            shown.addAll(profile.getElements());
        }
        int[] places = new int[shown.size() * 4];
        int n = 0;
        for (ControlElement element : shown) {
            Rect r = element.getBoundingBox();
            int pad = (int) (r.width() * 0.35f) + 8;
            places[n++] = r.left - pad;
            places[n++] = r.top - pad;
            places[n++] = r.right + pad;
            places[n++] = r.bottom + pad;
        }
        cachedOverlayPlaces = places;
        cachedOverlayWidth = width;
        cachedOverlayHeight = height;
        overlayPlacesDirty = false;
        return cachedOverlayPlaces;
    }

    private final Paint selectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] dots;
    private float downX, downY;
    private boolean dragging;

    /** Whether a control is being carried across the screen just now. */
    public boolean isDragging() {
        return dragging;
    }

    /** An amber ring with a faint wash around the control being set up, clear of any look the control has. */
    private void drawSelection(Canvas canvas, ControlElement element) {
        float density = getResources().getDisplayMetrics().density;
        RectF around = new RectF(element.getBoundingBox());
        around.inset(-4 * density, -4 * density);
        ControlElement.Type type = element.getType();
        boolean round = type == ControlElement.Type.STICK || type == ControlElement.Type.RANGE_BUTTON
                || (type == ControlElement.Type.BUTTON && element.getShape() != ControlElement.Shape.RECT);
        float corner = round ? Math.min(around.width(), around.height()) / 2 : 14 * density;
        selectionPaint.setStyle(Paint.Style.FILL);
        selectionPaint.setColor(0x38FFAD66);
        canvas.drawRoundRect(around, corner, corner, selectionPaint);
        selectionPaint.setStyle(Paint.Style.STROKE);
        selectionPaint.setStrokeWidth(3 * density);
        selectionPaint.setColor(0xFFFFAD66);
        canvas.drawRoundRect(around, corner, corner, selectionPaint);
    }

    /** Redraw only the area around one element, once per frame, instead of the whole overlay. */
    public void invalidateElement(ControlElement element) {
        if (isPerformanceModeActive()) return;
        if (element.getType() == ControlElement.Type.TRACKPAD) return; // draws nothing that changes while it is used
        overlayPlacesDirty = true;
        Rect r = element.getBoundingBox();
        int pad = (int) (r.width() * 0.35f) + 8;
        if (drawsInOverlay()) overlay.request(new Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad));
        else postInvalidateOnAnimation(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad);
    }

    /** A control a finger is moving on: a stick redraws only its thumb's old and new place, and nothing when the thumb stayed. */
    private void invalidateMoved(ControlElement element) {
        if (isPerformanceModeActive()) return;
        if (element.getType() == ControlElement.Type.STICK && element.isTouchActive()) return;
        if (!drawsInOverlay()) {
            invalidateElement(element);
            return;
        }
        if (element.getType() == ControlElement.Type.TRACKPAD) return;
        if (element.getType() == ControlElement.Type.STICK) {
            Rect area = element.thumbMoved();
            if (area == null) invalidateElement(element);
            else if (!area.isEmpty()) overlay.requestMotion(area);
            return;
        }
        Rect r = element.getBoundingBox();
        int pad = (int) (r.width() * 0.35f) + 8;
        overlay.requestMotion(new Rect(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad));
    }

    private void updateOverlayStickThumb(ControlElement element) {
        if (element.getType() != ControlElement.Type.STICK || overlay == null) return;
        if (isPerformanceModeActive()) return;
        if (!drawsInOverlay() || !element.isTouchActive()) {
            overlay.setStickThumb(0, 0, 0, 0, false);
            return;
        }
        Rect bounds = element.getBoundingBox();
        float radius = Math.min(bounds.width(), bounds.height()) * 0.21f;
        float alpha = Math.max(getOverlayOpacity(), 0.1f) * 0.65f;
        android.graphics.PointF position = element.getCurrentPosition();
        overlay.setStickThumb(position.x, position.y, radius, alpha, true);
    }

    public void resetStickPosition() {
        if (stickElement != null) {
            Rect boundingBox = stickElement.getBoundingBox();
            stickElement.setCurrentPosition(boundingBox.centerX(), boundingBox.centerY());
            invalidate();
        }
    }

    public void initializeStickElement(float x, float y, float scale) {
        stickElement = new ControlElement(this);
        stickElement.setType(ControlElement.Type.STICK);
        stickElement.setX((int) x);
        stickElement.setY((int) y);
        stickElement.setScale(scale);
        invalidate();
    }

    public void updateStickPosition(float x, float y) {
        if (stickElement != null) {
            stickElement.getCurrentPosition().x = x;
            stickElement.getCurrentPosition().y = y;
            invalidate();
        }
    }

    public ControlElement getStickElement() {
        return stickElement;
    }

    /** Faint dots to line controls up by, and dashed amber lines through the middle; the backdrop shows through. */
    private void drawGrid(Canvas canvas) {
        float density = getResources().getDisplayMetrics().density;
        int width = getMaxWidth(), height = getMaxHeight(), step = Math.max(1, snappingSize * 2);
        int count = (width / step + 1) * (height / step + 1) * 2;
        if (dots == null || dots.length != count) {
            dots = new float[count];
            int at = 0;
            for (int i = 0; i <= width / step; i++) for (int j = 0; j <= height / step; j++) {
                dots[at++] = i * step;
                dots[at++] = j * step;
            }
        }
        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeCap(Paint.Cap.ROUND);
        guidePaint.setStrokeWidth(2f * density);
        guidePaint.setColor(0x1FFFFFFF);
        canvas.drawPoints(dots, guidePaint);
        float cx = Mathf.roundTo(width * 0.5f, snappingSize), cy = Mathf.roundTo(height * 0.5f, snappingSize);
        guidePaint.setStrokeWidth(density);
        guidePaint.setColor(0x33FFAD66);
        for (int i = 0; i < height; i += snappingSize * 2) canvas.drawLine(cx, i, cx, i + snappingSize, guidePaint);
        for (int i = 0; i < width; i += snappingSize * 2) canvas.drawLine(i, cy, i + snappingSize, cy, guidePaint);
    }

    /** Where the next control will go: a dashed amber ring with a plus in it. */
    private void drawCursor(Canvas canvas) {
        if (selectedElement != null || (cursor.x == 0 && cursor.y == 0)) return;
        float density = getResources().getDisplayMetrics().density;
        float radius = snappingSize * 2.6f, arm = snappingSize * 0.8f;
        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeCap(Paint.Cap.ROUND);
        guidePaint.setStrokeWidth(1.5f * density);
        guidePaint.setColor(0xB3FFAD66);
        for (int i = 0; i < 12; i++) canvas.drawArc(cursor.x - radius, cursor.y - radius, cursor.x + radius, cursor.y + radius, i * 30, 18, false, guidePaint);
        canvas.drawLine(cursor.x - arm, cursor.y, cursor.x + arm, cursor.y, guidePaint);
        canvas.drawLine(cursor.x, cursor.y - arm, cursor.x, cursor.y + arm, guidePaint);
    }

    public synchronized boolean addElement() {
        if (editMode && profile != null) {
            ControlElement element = new ControlElement(this);
            element.setX(cursor.x);
            element.setY(cursor.y);
            profile.addElement(element);
            profile.save();
            selectElement(element);
            return true;
        }
        else return false;
    }

    public synchronized boolean removeElement() {
        if (editMode && selectedElement != null && profile != null) {
            profile.removeElement(selectedElement);
            selectedElement = null;
            profile.save();
            invalidate();
            return true;
        }
        else return false;
    }

    /** Adds a control like the chosen one, a little down and to the right of it, and chooses that. */
    public synchronized boolean duplicateElement() {
        if (!editMode || selectedElement == null || profile == null) return false;
        ControlElement copy = selectedElement.duplicate();
        int step = Math.max(1, snappingSize) * 4;
        copy.setX(Mathf.clamp(copy.getX() + step, 0, getMaxWidth()));
        copy.setY(Mathf.clamp(copy.getY() + step, 0, getMaxHeight()));
        profile.addElement(copy);
        profile.save();
        selectElement(copy);
        return true;
    }

    /** Moves the chosen control by whole steps of the grid, for the last pixels a finger cannot place. */
    public synchronized boolean nudgeElement(int stepsX, int stepsY) {
        if (!editMode || selectedElement == null || profile == null) return false;
        int step = Math.max(1, snappingSize);
        selectedElement.setX(Mathf.clamp(selectedElement.getX() + stepsX * step, 0, getMaxWidth()));
        selectedElement.setY(Mathf.clamp(selectedElement.getY() + stepsY * step, 0, getMaxHeight()));
        profile.save();
        invalidate();
        return true;
    }

    /** Turns the layout around its vertical middle, for a hand that plays the other way round. Sticks and pads stay what they are. */
    public synchronized boolean mirrorLayout() {
        if (!editMode || profile == null) return false;
        int width = getMaxWidth();
        for (ControlElement element : profile.getElements()) element.setX(Mathf.clamp(width - element.getX(), 0, width));
        profile.save();
        invalidate();
        return true;
    }

    /** Puts the controls back as the editor's history had them, with nothing chosen. */
    public synchronized void restoreLayout(String snapshot) {
        if (profile == null) return;
        profile.restore(snapshot, this);
        deselectAllElements();
        profile.save();
        invalidate();
        if (editListener != null) editListener.run();
    }

    public ControlElement getSelectedElement() {
        return selectedElement;
    }

    private synchronized void deselectAllElements() {
        selectedElement = null;
        if (profile != null) for (ControlElement element : profile.getElements()) element.setSelected(false);
    }

    private void selectElement(ControlElement element) {
        deselectAllElements();
        if (element != null) {
            selectedElement = element;
            selectedElement.setSelected(true);
        }
        invalidate();
    }

    public synchronized ControlsProfile getProfile() {
        return profile;
    }

    public synchronized void setProfile(ControlsProfile profile) {
        releaseTouches();
        if (profile != null) {
            this.profile = profile;
            deselectAllElements();
        }
        else this.profile = null;
        overlayPlacesDirty = true;
        if (drawHidden) prepareHiddenControls();
        // Announce the touch pad at once: games that enumerate controllers once at startup must find
        // the device already there, instead of only appearing after the first button or stick touch.
        if (profile != null && xServer != null && xServer.getWinHandler() != null) xServer.getWinHandler().sendGamepadState();
    }

    public boolean isShowTouchscreenControls() {
        return showTouchscreenControls;
    }

    public void setShowTouchscreenControls(boolean showTouchscreenControls) {
        this.showTouchscreenControls = showTouchscreenControls;
        overlayPlacesDirty = true;
    }

    private synchronized ControlElement intersectElement(float x, float y) {
        if (profile != null) for (ControlElement element : profile.getElements()) if (element.containsPoint(x, y)) return element;
        return null;
    }

    public Paint getPaint() { return paint; }
    public Path getPath() { return path; }
    public TouchpadView getTouchpadView() { return touchpadView; }
    public void setTouchpadView(TouchpadView touchpadView) { this.touchpadView = touchpadView; }
    public XServer getXServer() { return xServer; }

    public void setXServer(XServer xServer) {
        this.xServer = xServer;
        createMouseMoveTimer();
    }

    public int getMaxWidth() { return (int)Mathf.roundTo(getWidth(), snappingSize); }
    public int getMaxHeight() { return (int)Mathf.roundTo(getHeight(), snappingSize); }

    /**
     * Lets go of everything controls and controllers hold in the game. For when their releases will not arrive,
     * because something else takes the input.
     */
    public void releaseHeld() {
        releaseTouches();
        mouseMoveOffset.set(0, 0);
        WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
        synchronized (keyStates) {
            for (Map.Entry<Binding, Boolean> entry : keyStates.entrySet()) {
                if (entry.getValue()) xServer.injectKeyRelease(entry.getKey().keycode);
            }
            keyStates.clear();
        }
        for (Pointer.Button button : pointerStates.toArray(new Pointer.Button[0])) {
            if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.getFlagFor(button, false), 0, 0, 0);
            else xServer.injectPointerButtonRelease(button);
        }
        pointerStates.clear();
        if (profile == null) return;
        // what the touch controls had pressed or pushed is let go too, whatever they believe themselves to hold
        profile.getGamepadState().clear();
        if (winHandler != null) winHandler.sendGamepadState();
        for (ExternalController controller : profile.boundControllers()) {
            controller.state.clear();
            controller.remappedState.clear();
            if (winHandler != null && controller.getDeviceId() >= 0) winHandler.releaseController(controller.getDeviceId());
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseTouches();
        if (overlay != null) overlay.release();
        synchronized (timerLock) {
            if (mouseMoveTimer != null) mouseMoveTimer.cancel();
            mouseMoveTimer = null;
        }
        synchronized(keyStates) {
            for (Map.Entry<Binding, Boolean> entry : keyStates.entrySet()) {
                if (entry.getValue()) xServer.injectKeyRelease(entry.getKey().keycode);
            }
            keyStates.clear();
        }
        super.onDetachedFromWindow();
    }

    private void createMouseMoveTimer() {
        final WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
        synchronized (timerLock) {
        if (mouseMoveTimer == null && profile != null && winHandler != null) {
            final float cursorSpeed = profile.getCursorSpeed();
            final Timer timer = new Timer();
            mouseMoveTimer = timer;
            timer.schedule(new TimerTask() {
                private float velocityX = 0;
                private float velocityY = 0;
                private static final float ACCELERATION = 0.2f;

                @Override
                public void run() {
                    if (mouseMoveOffset.x != 0 || mouseMoveOffset.y != 0 || velocityX != 0 || velocityY != 0) {
                        velocityX += (mouseMoveOffset.x - velocityX) * ACCELERATION;
                        velocityY += (mouseMoveOffset.y - velocityY) * ACCELERATION;
                        if (mouseMoveOffset.x == 0 && Math.abs(velocityX) < 0.05f) velocityX = 0;
                        if (mouseMoveOffset.y == 0 && Math.abs(velocityY) < 0.05f) velocityY = 0;

                        if (velocityX != 0 || velocityY != 0) {
                            float magnitude = (float) Math.sqrt(velocityX * velocityX + velocityY * velocityY);
                            float factor = (float) Math.pow(magnitude, 1.5f) * cursorSpeed * 15.0f;
                            int dx = Math.round((velocityX / magnitude) * factor);
                            int dy = Math.round((velocityY / magnitude) * factor);
                            if (dx != 0 || dy != 0) {
                                if (xServer.isRelativeMouseMovement()) winHandler.mouseMoveRelative(dx, dy);
                                else xServer.injectPointerMoveDelta(dx, dy);
                            }
                        }
                    }

                    // nothing moves the mouse any more: stop waking sixty times a second until a stick asks again
                    if (velocityX == 0 && velocityY == 0) {
                        synchronized (timerLock) {
                            if (mouseMoveOffset.x == 0 && mouseMoveOffset.y == 0) {
                                timer.cancel();
                                if (mouseMoveTimer == timer) mouseMoveTimer = null;
                            }
                        }
                    }
                }
            }, 0, 1000 / 60);
        }
        }
    }

    private void processJoystickInput(ExternalController controller) {
        processStickAxes(controller, MotionEvent.AXIS_X, MotionEvent.AXIS_Y, controller.state.thumbLX, controller.state.thumbLY);
        processStickAxes(controller, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, controller.state.thumbRX, controller.state.thumbRY);

        final float dpadX = controller.state.getDPadX();
        final float dpadY = controller.state.getDPadY();
        final int[] dpadAxes = {MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y};
        final float[] dpadValues = {dpadX, dpadY};
        for (int i = 0; i < 2; i++) {
            if (Math.abs(dpadValues[i]) > 0.5f) {
                int keyCode = ExternalControllerBinding.getKeyCodeForAxis(dpadAxes[i], Mathf.sign(dpadValues[i]));
                ExternalControllerBinding cb = controller.getControllerBinding(keyCode);
                if (cb != null) handleInputEvent(controller, cb.getBinding(), true, 1.0f, false);
            } else {
                for (byte sign = -1; sign <= 1; sign += 2) {
                    int keyCode = ExternalControllerBinding.getKeyCodeForAxis(dpadAxes[i], sign);
                    ExternalControllerBinding cb = controller.getControllerBinding(keyCode);
                    if (cb != null) handleInputEvent(controller, cb.getBinding(), false, 0, false);
                }
            }
        }
        processTriggerInput(controller, controller.state.triggerL, KeyEvent.KEYCODE_BUTTON_L2, false);
        processTriggerInput(controller, controller.state.triggerR, KeyEvent.KEYCODE_BUTTON_R2, false);
        if (xServer != null) xServer.getWinHandler().sendGamepadState(controller);
    }

    private void processStickAxes(ExternalController controller, int axisX, int axisY, float valX, float valY) {
        // Detect if this stick is used for Mouse Move or Gamepad for 360-degree analog support
        int keyCodeUp = ExternalControllerBinding.getKeyCodeForAxis(axisY, (byte)-1);
        ExternalControllerBinding cbUp = controller.getControllerBinding(keyCodeUp);
        Binding bUp = cbUp != null ? cbUp.getBinding() : Binding.NONE;

        if (bUp.isMouseMove()) {
            handleMouseMovement(valX, valY);
            return;
        }

        if (bUp.isGamepad() && bUp.name().contains("THUMB")) {
            handleStickInput(controller, bUp, valX, valY);
            return;
        }

        float magnitude = (float)Math.sqrt(valX * valX + valY * valY);
        if (magnitude > ControlElement.STICK_DEAD_ZONE) {
            float angle = (float)Math.toDegrees(Math.atan2(valY, valX));
            if (angle < 0) angle += 360;
            final boolean[] states = {angle >= 202.5f && angle <= 337.5f, angle >= 292.5f || angle <= 67.5f, angle >= 22.5f && angle <= 157.5f, angle >= 112.5f && angle <= 247.5f};
            final int[] axes = {axisY, axisX, axisY, axisX};
            final byte[] signs = {-1, 1, 1, -1};
            final float[] components = {Math.abs(valY), Math.abs(valX), Math.abs(valY), Math.abs(valX)};
            for (int i = 0; i < 4; i++) {
                int keyCode = ExternalControllerBinding.getKeyCodeForAxis(axes[i], signs[i]);
                ExternalControllerBinding cb = controller.getControllerBinding(keyCode);
                if (cb != null) handleInputEvent(controller, cb.getBinding(), states[i], components[i], false);
            }
        } else {
            for (int axis : new int[]{axisY, axisX}) {
                for (byte sign = -1; sign <= 1; sign += 2) {
                    int keyCode = ExternalControllerBinding.getKeyCodeForAxis(axis, sign);
                    ExternalControllerBinding cb = controller.getControllerBinding(keyCode);
                    if (cb != null) handleInputEvent(controller, cb.getBinding(), false, 0, false);
                }
            }
        }
    }

    private void processTriggerInput(ExternalController controller, float value, int keyCode, boolean sendUpdate) {
        ExternalControllerBinding binding = controller.getControllerBinding(keyCode);
        if (binding != null) handleInputEvent(controller, binding.getBinding(), value > ControlElement.STICK_DEAD_ZONE, value, sendUpdate);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (!editMode && profile != null) {
            ExternalController controller = profile.getController(event.getDeviceId());
            if (controller != null && controller.updateStateFromMotionEvent(event)) {
                processJoystickInput(controller);
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    private Boolean dynamicJoysticksOverride; // per-shortcut setting; null = follow the global preference
    private Boolean hapticsOverride;           // the game's own choice; null = follow the global preference

    public void setHapticsOverride(Boolean value) {
        hapticsOverride = value;
    }

    public void setDynamicJoysticksOverride(Boolean value) {
        dynamicJoysticksOverride = value;
    }

    public boolean isDynamicJoysticks() {
        if (dynamicJoysticksOverride != null) return dynamicJoysticksOverride;
        return preferences != null && preferences.getBoolean("dynamic_joysticks", false);
    }

    /**
     * Where a floating stick of [radius] can stand for a finger that came down at the touch point: as near to it as
     * possible, with the whole circle clear of every other control (a trackpad lies under everything, so it does not
     * count) and on the screen. Null when that would put the circle too far from the finger, so that the touch is left to
     * the game, and never a stick drawn over a button.
     */
    public PointF floatingSpot(ControlElement self, float touchX, float touchY, float radius) {
        if (profile == null || getWidth() <= 0 || getHeight() <= 0) return null;
        float need = radius + 4 * getResources().getDisplayMetrics().density;
        float cx = Mathf.clamp(touchX, radius, Math.max(radius, getWidth() - radius));
        float cy = Mathf.clamp(touchY, radius, Math.max(radius, getHeight() - radius));
        for (int pass = 0; pass < 8; pass++) {
            boolean moved = false;
            for (ControlElement element : profile.getElements()) {
                if (element == self || element.getType() == ControlElement.Type.TRACKPAD) continue;
                Rect box = element.getBoundingBox();
                float dx = cx - Mathf.clamp(cx, box.left, box.right), dy = cy - Mathf.clamp(cy, box.top, box.bottom);
                float distance = (float)Math.hypot(dx, dy);
                if (distance >= need) continue;
                if (distance > 0.001f) {
                    cx += dx / distance * (need - distance);
                    cy += dy / distance * (need - distance);
                }
                else {
                    // the centre is inside the control: leave by the nearest side
                    float left = cx - box.left, right = box.right - cx, top = cy - box.top, bottom = box.bottom - cy;
                    float least = Math.min(Math.min(left, right), Math.min(top, bottom));
                    if (least == left) cx = box.left - need;
                    else if (least == right) cx = box.right + need;
                    else if (least == top) cy = box.top - need;
                    else cy = box.bottom + need;
                }
                moved = true;
            }
            cx = Mathf.clamp(cx, radius, Math.max(radius, getWidth() - radius));
            cy = Mathf.clamp(cy, radius, Math.max(radius, getHeight() - radius));
            if (!moved) break;
        }
        for (ControlElement element : profile.getElements()) {
            if (element == self || element.getType() == ControlElement.Type.TRACKPAD) continue;
            Rect box = element.getBoundingBox();
            if (Math.hypot(cx - Mathf.clamp(cx, box.left, box.right), cy - Mathf.clamp(cy, box.top, box.bottom)) < radius) return null;
        }
        return Math.hypot(cx - touchX, cy - touchY) > radius * 0.6f ? null : new PointF(cx, cy);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (suppressed && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            // a finger on the screen brings the buttons back; a mouse click is left to the screen beneath
            if (!event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return false;
            setSuppressed(false);
        }
        resetTouchscreenTimeout();
        if (editMode && readyToDraw) {
            float x = event.getX(), y = event.getY();
            boolean wasDragging = dragging;
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN -> {
                    downX = x;
                    downY = y;
                    ControlElement element = intersectElement(x, y);
                    moveCursor = element == null;
                    if (element != null) { offsetX = x - element.getX(); offsetY = y - element.getY(); }
                    selectElement(element);
                }
                case MotionEvent.ACTION_MOVE -> {
                    // a finger that only trembles while tapping does not shift the control
                    if (!dragging && Math.hypot(x - downX, y - downY) < ViewConfiguration.get(getContext()).getScaledTouchSlop()) break;
                    if (selectedElement != null) {
                        dragging = true;
                        selectedElement.setX((int)Mathf.roundTo(x - offsetX, snappingSize));
                        selectedElement.setY((int)Mathf.roundTo(y - offsetY, snappingSize));
                        invalidate();
                    }
                }
                case MotionEvent.ACTION_UP -> { if (selectedElement != null) profile.save(); if (moveCursor) cursor.set((int)Mathf.roundTo(x, snappingSize), (int)Mathf.roundTo(y, snappingSize)); invalidate(); }
            }
            if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) dragging = false;
            if (editListener != null && (event.getAction() != MotionEvent.ACTION_MOVE || dragging != wasDragging)) editListener.run();
        }
        if (!editMode && profile != null) {
            int actionIndex = event.getActionIndex(), pointerId = event.getPointerId(actionIndex), actionMasked = event.getActionMasked();
            boolean handled = false;
            switch (actionMasked) {
                case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    float x = event.getX(actionIndex), y = event.getY(actionIndex);
                    touchpadView.setPointerButtonLeftEnabled(true);
                    boolean onControl = false;
                    for (ControlElement element : profile.getElements()) {
                        if (element.handleTouchDown(pointerId, x, y)) {
                            handled = true;
                            onControl |= element.getType() != ControlElement.Type.TRACKPAD;
                            touched(element);
                        }
                        if (element.getBindingAt(0) == Binding.MOUSE_LEFT_BUTTON) touchpadView.setPointerButtonLeftEnabled(false);
                    }
                    // a floating stick appears only where no button is: one finger never presses two controls
                    if (!onControl) for (ControlElement element : profile.getElements()) {
                        if (element.handleDynamicTouchDown(pointerId, x, y)) {
                            handled = true;
                            touched(element);
                            break;
                        }
                    }
                    if (!handled) touchpadView.onTouchEvent(event);
                }
                case MotionEvent.ACTION_MOVE -> {
                    for (byte i = 0; i < event.getPointerCount(); i++) {
                        handled = false;
                        for (ControlElement element : profile.getElements()) if (element.handleTouchMove(event.getPointerId(i), event.getX(i), event.getY(i))) { handled = true; updateOverlayStickThumb(element); invalidateMoved(element); }
                        if (!handled) touchpadView.onTouchEvent(event);
                    }
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    for (ControlElement element : profile.getElements()) if (element.handleTouchUp(pointerId)) { handled = true; updateOverlayStickThumb(element); invalidateElement(element); }
                    if (!handled) touchpadView.onTouchEvent(event);
                }
                // a cancelled touch ends every finger at once, not only the one the event names
                case MotionEvent.ACTION_CANCEL -> {
                    releaseTouches();
                    touchpadView.onTouchEvent(event);
                }
            }
        }
        return true;
    }

    private void touched(ControlElement element) {
        updateOverlayStickThumb(element);
        invalidateElement(element);
        if (hapticsOverride != null ? hapticsOverride : preferences.getBoolean("touchscreen_haptics_enabled", true)) {
            Vibrator v = (Vibrator)getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    private void resetTouchscreenTimeout() {
        if (timeoutHandler != null && hideControlsRunnable != null) {
            timeoutHandler.removeCallbacks(hideControlsRunnable);
            timeoutHandler.postDelayed(hideControlsRunnable, 5000);
        }
    }

    public boolean onKeyEvent(KeyEvent event) {
        if (profile != null && event.getRepeatCount() == 0) {
            ExternalController controller = profile.getController(event.getDeviceId());
            if (controller != null) {
                onExternalInput();
                ExternalControllerBinding cb = controller.getControllerBinding(event.getKeyCode());
                if (cb != null) {
                    handleInputEvent(controller, cb.getBinding(), event.getAction() == KeyEvent.ACTION_DOWN);
                    return true;
                }
            }
        }
        return false;
    }

    public void handleInputEvent(Binding binding, boolean isActionDown) { handleInputEvent(null, binding, isActionDown, 0); }
    public void handleInputEvent(ExternalController controller, Binding binding, boolean isActionDown) { handleInputEvent(controller, binding, isActionDown, 0); }

    public void handleStickInput(ExternalController controller, Binding firstBinding, float deltaX, float deltaY) {
        if (!firstBinding.isGamepad()) return;
        GamepadState state = (controller != null) ? controller.remappedState : profile.getGamepadState();
        if (firstBinding.name().contains("LEFT_THUMB")) {
            state.thumbLX = deltaX; state.thumbLY = deltaY;
        } else if (firstBinding.name().contains("RIGHT_THUMB")) {
            state.thumbRX = deltaX; state.thumbRY = deltaY;
        } else if (firstBinding.name().contains("DPAD")) {
            state.dpad[0] = deltaY <= -ControlElement.DPAD_DEAD_ZONE;
            state.dpad[1] = deltaX >= ControlElement.DPAD_DEAD_ZONE;
            state.dpad[2] = deltaY >= ControlElement.DPAD_DEAD_ZONE;
            state.dpad[3] = deltaX <= -ControlElement.DPAD_DEAD_ZONE;
        }
        WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
        if (winHandler != null) {
            if (controller != null) winHandler.sendGamepadState(controller);
            else winHandler.sendGamepadState();
        }
    }

    public void handleInputEvent(Binding binding, boolean isActionDown, float offset) { handleInputEvent(null, binding, isActionDown, offset); }

    public void handleMouseMovement(float deltaX, float deltaY) {
        mouseMoveOffset.set(deltaX, deltaY);
        if (deltaX != 0 || deltaY != 0) createMouseMoveTimer();
    }

    public void handleInputEvent(ExternalController controller, Binding binding, boolean isActionDown, float offset) {
        handleInputEvent(controller, binding, isActionDown, offset, true);
    }

    public void handleInputEvent(ExternalController controller, Binding binding, boolean isActionDown, float offset, boolean sendUpdate) {
        WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
        if (binding.isGamepad()) {
            GamepadState state = (controller != null) ? controller.remappedState : profile.getGamepadState();
            int buttonIdx = binding.ordinal() - Binding.GAMEPAD_BUTTON_A.ordinal();
            if (buttonIdx <= ExternalController.IDX_BUTTON_R2) {
                if (buttonIdx == ExternalController.IDX_BUTTON_L2) state.triggerL = isActionDown ? (offset != 0 ? offset : 1.0f) : 0f;
                else if (buttonIdx == ExternalController.IDX_BUTTON_R2) state.triggerR = isActionDown ? (offset != 0 ? offset : 1.0f) : 0f;
                else state.setPressed(buttonIdx, isActionDown);
            }
            else if (binding.name().contains("THUMB")) {
                float val = (isActionDown && offset == 0) ? 1.0f : Math.abs(offset);
                if (binding.name().contains("LEFT_THUMB_U")) state.thumbLY = isActionDown ? -val : 0;
                else if (binding.name().contains("LEFT_THUMB_D")) state.thumbLY = isActionDown ? val : 0;
                else if (binding.name().contains("LEFT_THUMB_L")) state.thumbLX = isActionDown ? -val : 0;
                else if (binding.name().contains("LEFT_THUMB_R")) state.thumbLX = isActionDown ? val : 0;
                else if (binding.name().contains("RIGHT_THUMB_U")) state.thumbRY = isActionDown ? -val : 0;
                else if (binding.name().contains("RIGHT_THUMB_D")) state.thumbRY = isActionDown ? val : 0;
                else if (binding.name().contains("RIGHT_THUMB_L")) state.thumbRX = isActionDown ? -val : 0;
                else if (binding.name().contains("RIGHT_THUMB_R")) state.thumbRX = isActionDown ? val : 0;
            }
            else if (binding.name().contains("DPAD")) {
                if (binding == Binding.GAMEPAD_DPAD_UP) state.dpad[0] = isActionDown;
                else if (binding == Binding.GAMEPAD_DPAD_RIGHT) state.dpad[1] = isActionDown;
                else if (binding == Binding.GAMEPAD_DPAD_DOWN) state.dpad[2] = isActionDown;
                else if (binding == Binding.GAMEPAD_DPAD_LEFT) state.dpad[3] = isActionDown;
            }

            if (winHandler != null && sendUpdate) { if (controller != null) winHandler.sendGamepadState(controller); else winHandler.sendGamepadState(); }
        }
        else {
            if (binding.name().startsWith("MOUSE_MOVE")) {
                float value = (offset != 0) ? Math.abs(offset) : 1.0f;
                if (binding == Binding.MOUSE_MOVE_LEFT) mouseMoveOffset.x = isActionDown ? -value : 0;
                else if (binding == Binding.MOUSE_MOVE_RIGHT) mouseMoveOffset.x = isActionDown ? value : 0;
                else if (binding == Binding.MOUSE_MOVE_UP) mouseMoveOffset.y = isActionDown ? -value : 0;
                else if (binding == Binding.MOUSE_MOVE_DOWN) mouseMoveOffset.y = isActionDown ? value : 0;

                if (isActionDown) createMouseMoveTimer();
            }
            else {
                Pointer.Button pb = binding.getPointerButton();
                if (pb != null) {
                    if (isActionDown) pointerStates.add(pb); else pointerStates.remove(pb);
                    if (isActionDown) { if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.getFlagFor(pb, true), 0, 0, pb == Pointer.Button.BUTTON_SCROLL_UP ? MOUSE_WHEEL_DELTA : (pb == Pointer.Button.BUTTON_SCROLL_DOWN ? -MOUSE_WHEEL_DELTA : 0)); else xServer.injectPointerButtonPress(pb); }
                    else { if (xServer.isRelativeMouseMovement()) winHandler.mouseEvent(MouseEventFlags.getFlagFor(pb, false), 0, 0, 0); else xServer.injectPointerButtonRelease(pb); }
                }
                else {
                    // Digital hold with hysteresis: a key is either held or not. No PWM pulsing,
                    // so partial stick deflection gives steady movement instead of stutter.
                    synchronized (keyStates) {
                        boolean wasDown = Boolean.TRUE.equals(keyStates.get(binding));
                        boolean want;
                        if (!isActionDown) want = false;
                        else if (offset == 0) want = true;
                        else want = wasDown ? offset >= KEY_RELEASE_THRESHOLD : offset >= KEY_PRESS_THRESHOLD;
                        if (want != wasDown) {
                            if (want) { xServer.injectKeyPress(binding.keycode); keyStates.put(binding, true); }
                            else { xServer.injectKeyRelease(binding.keycode); keyStates.remove(binding); }
                        }
                    }                }
            }
        }
    }
}
