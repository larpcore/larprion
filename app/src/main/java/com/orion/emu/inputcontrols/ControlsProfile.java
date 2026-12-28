package com.orion.emu.inputcontrols;

import android.content.Context;

import androidx.annotation.NonNull;

import com.orion.emu.core.FileUtils;
import com.orion.emu.widget.InputControlsView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class ControlsProfile implements Comparable<ControlsProfile> {
    public final int id;
    private String name;
    private float cursorSpeed = 1.0f;
    private final ArrayList<ControlElement> elements = new ArrayList<>();
    private final ArrayList<ExternalController> controllers = new ArrayList<>();
    private final List<ControlElement> immutableElements = Collections.unmodifiableList(elements);
    private boolean elementsLoaded = false;
    private boolean controllersLoaded = false;
    private boolean virtualGamepad = false;
    private final Context context;
    private GamepadState gamepadState;

    public ControlsProfile(Context context, int id) {
        this.context = context;
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public float getCursorSpeed() {
        return cursorSpeed;
    }

    public void setCursorSpeed(float cursorSpeed) {
        this.cursorSpeed = cursorSpeed;
    }

    public boolean isVirtualGamepad() {
        return virtualGamepad;
    }

    public GamepadState getGamepadState() {
        if (gamepadState == null) gamepadState = new GamepadState();
        return gamepadState;
    }

    public ExternalController addController(String id) {
        ExternalController controller = getController(id);
        if (controller == null) controllers.add(controller = ExternalController.getController(id));
        controllersLoaded = true;
        return controller;
    }

    /** Puts a controller's bindings in the place of what the layout held for it. */
    public void putController(ExternalController controller) {
        if (!controllersLoaded) loadControllers();
        int at = controllers.indexOf(controller);
        if (at >= 0) controllers.set(at, controller);
        else controllers.add(controller);
        controllersLoaded = true;
    }

    public void removeController(ExternalController controller) {
        if (!controllersLoaded) loadControllers();
        controllers.remove(controller);
    }

    public ExternalController getController(String id) {
        if (!controllersLoaded) loadControllers();
        for (ExternalController controller : controllers) if (controller.getId().equals(id)) return controller;
        return null;
    }

    /** The controllers this layout has bindings for, as far as they have been read. */
    public java.util.List<ExternalController> boundControllers() {
        return controllers;
    }

    public ExternalController getController(int deviceId) {
        if (!controllersLoaded) loadControllers();
        
        // First try direct deviceId match
        for (ExternalController controller : controllers) {
            if (controller.getDeviceId() == deviceId) return controller;
        }
        
        // If no match, try to find by descriptor
        android.view.InputDevice device = android.view.InputDevice.getDevice(deviceId);
        if (device != null) {
            String descriptor = device.getDescriptor();
            for (ExternalController controller : controllers) {
                if (controller.getId().equals(descriptor)) {
                    return controller;
                }
            }
        }
        return null;
    }

    @NonNull
    @Override
    public String toString() {
        return name;
    }

    @Override
    public int compareTo(ControlsProfile o) {
        return Integer.compare(id, o.id);
    }

    public boolean isElementsLoaded() {
        return elementsLoaded;
    }

    public void save() {
        File file = getProfileFile(context, id);

        try {
            JSONObject data = new JSONObject();
            data.put("id", id);
            data.put("name", name);
            data.put("cursorSpeed", Float.valueOf(cursorSpeed));

            JSONArray elementsJSONArray = new JSONArray();
            if (!elementsLoaded && file.isFile()) {
                JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
                elementsJSONArray = profileJSONObject.getJSONArray("elements");
            }
            else for (ControlElement element : elements) elementsJSONArray.put(element.toJSONObject());
            data.put("elements", elementsJSONArray);

            JSONArray controllersJSONArray = new JSONArray();
            if (!controllersLoaded && file.isFile()) {
                JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
                if (profileJSONObject.has("controllers")) controllersJSONArray = profileJSONObject.getJSONArray("controllers");
            }
            else {
                for (ExternalController controller : controllers) {
                    JSONObject controllerJSONObject = controller.toJSONObject();
                    if (controllerJSONObject != null) controllersJSONArray.put(controllerJSONObject);
                }
            }
            if (controllersJSONArray.length() > 0) data.put("controllers", controllersJSONArray);
            // a layout that was saved here is the user's: an update of Orion leaves it alone
            data.put(InputControlsManager.CHANGED, true);

            FileUtils.writeString(file, data.toString());
        }
        catch (JSONException e) {}
    }

    public static File getProfileFile(Context context, int id) {
        return new File(InputControlsManager.getProfilesDir(context), "controls-"+id+".icp");
    }

    public void addElement(ControlElement element) {
        elements.add(element);
        elementsLoaded = true;
    }

    public void removeElement(ControlElement element) {
        elements.remove(element);
        elementsLoaded = true;
    }

    public List<ControlElement> getElements() {
        return immutableElements;
    }

    public boolean isTemplate() {
        return name.toLowerCase(Locale.ENGLISH).contains("template");
    }

    public ArrayList<ExternalController> loadControllers() {
        controllers.clear();
        controllersLoaded = false;

        File file = getProfileFile(context, id);
        if (!file.isFile()) return controllers;

        try {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            if (!profileJSONObject.has("controllers")) return controllers;
            JSONArray controllersJSONArray = profileJSONObject.getJSONArray("controllers");
            for (int i = 0; i < controllersJSONArray.length(); i++) {
                JSONObject controllerJSONObject = controllersJSONArray.getJSONObject(i);
                String id = controllerJSONObject.getString("id");
                ExternalController controller = new ExternalController();
                controller.setId(id);
                controller.setName(controllerJSONObject.getString("name"));

                JSONArray controllerBindingsJSONArray = controllerJSONObject.getJSONArray("controllerBindings");
                for (int j = 0; j < controllerBindingsJSONArray.length(); j++) {
                    JSONObject controllerBindingJSONObject = controllerBindingsJSONArray.getJSONObject(j);
                    ExternalControllerBinding controllerBinding = new ExternalControllerBinding();
                    controllerBinding.setKeyCode(controllerBindingJSONObject.getInt("keyCode"));
                    controllerBinding.setBinding(Binding.fromString(controllerBindingJSONObject.getString("binding")));
                    controller.addControllerBinding(controllerBinding);
                }
                controllers.add(controller);
            }
            controllersLoaded = true;
        }
        catch (JSONException e) {
            e.printStackTrace();
        }
        return controllers;
    }

    /** The controls as text that {@link #restore} takes back: what the editor keeps to undo a change with. */
    public String snapshot() {
        JSONArray array = new JSONArray();
        for (ControlElement element : elements) array.put(element.toJSONObject());
        return array.toString();
    }

    /** Puts the controls back as a {@link #snapshot} had them. */
    public void restore(String snapshot, InputControlsView inputControlsView) {
        try {
            readElements(new JSONArray(snapshot), inputControlsView);
            elementsLoaded = true;
        }
        catch (JSONException e) {
            e.printStackTrace();
        }
    }

    private void readElements(JSONArray elementsJSONArray, InputControlsView inputControlsView) throws JSONException {
        elements.clear();
        virtualGamepad = false;
        for (int i = 0; i < elementsJSONArray.length(); i++) {
            JSONObject elementJSONObject = elementsJSONArray.getJSONObject(i);
            ControlElement element = new ControlElement(inputControlsView);
            try {
                element.setType(ControlElement.Type.valueOf(elementJSONObject.getString("type")));
                element.setShape(ControlElement.Shape.valueOf(elementJSONObject.getString("shape")));
                if (elementJSONObject.has("range")) element.setRange(ControlElement.Range.valueOf(elementJSONObject.getString("range")));
            }
            catch (IllegalArgumentException e) {
                // a layout made by another build or fork can hold element kinds this one does not know: skip it, keep the rest
                continue;
            }
            element.setToggleSwitch(elementJSONObject.getBoolean("toggleSwitch"));
            // rounded, not cut off: a control that is saved and read back stays where it was
            element.setX((int) Math.round(elementJSONObject.getDouble("x") * inputControlsView.getMaxWidth()));
            element.setY((int) Math.round(elementJSONObject.getDouble("y") * inputControlsView.getMaxHeight()));
            element.setScale((float)elementJSONObject.getDouble("scale"));
            element.setText(elementJSONObject.getString("text"));
            element.setIconId(elementJSONObject.getInt("iconId"));
            if (elementJSONObject.has("orientation")) element.setOrientation((byte)elementJSONObject.getInt("orientation"));

            // An element speaks gamepad when it has a gamepad binding and nothing but NONE padding besides it:
            // touch layouts pad unused binding slots with NONE, which must not disqualify the pad bindings.
            boolean hasGamepadBinding = false;
            boolean hasOtherBinding = false;
            JSONArray bindingsJSONArray = elementJSONObject.getJSONArray("bindings");
            for (int j = 0; j < bindingsJSONArray.length(); j++) {
                Binding binding = Binding.fromString(bindingsJSONArray.getString(j));
                element.setBindingAt(j, binding);
                if (binding.isGamepad()) hasGamepadBinding = true;
                else if (binding != Binding.NONE) hasOtherBinding = true;
            }

            if (!virtualGamepad && hasGamepadBinding && !hasOtherBinding) virtualGamepad = true;
            elements.add(element);
        }
    }

    public void loadElements(InputControlsView inputControlsView) {
        elements.clear();
        elementsLoaded = false;
        virtualGamepad = false;

        File file = getProfileFile(context, id);
        if (!file.isFile()) return;

        try {
            JSONObject profileJSONObject = new JSONObject(FileUtils.readString(file));
            JSONArray elementsJSONArray = profileJSONObject.getJSONArray("elements");
            readElements(elementsJSONArray, inputControlsView);
            elementsLoaded = true;
        }
        catch (JSONException e) {
            e.printStackTrace();
        }
    }
}
