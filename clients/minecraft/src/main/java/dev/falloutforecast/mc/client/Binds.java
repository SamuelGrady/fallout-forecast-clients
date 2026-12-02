package dev.falloutforecast.mc.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWGamepadState;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Fallout Forecast controls. Registered as Minecraft key mappings (rebindable under Options → Controls →
 * "Fallout Forecast") with the native game's defaults, and polled directly from GLFW because the game runs
 * inside a screen, where Minecraft does not update key mappings. Gamepads use the game's layout.
 */
public final class Binds {
    public static final String CATEGORY = "key.categories.falloutforecast";
    public static final Map<String, KeyMapping> KEYS = new LinkedHashMap<>();

    private static KeyMapping reg(String name, InputConstants.Type type, int code) {
        KeyMapping k = new KeyMapping("key.falloutforecast." + name, type, code, CATEGORY);
        KEYS.put(name, KeyBindingHelper.registerKeyBinding(k));
        return k;
    }

    public static void register() {
        InputConstants.Type K = InputConstants.Type.KEYSYM, M = InputConstants.Type.MOUSE;
        reg("forward", K, GLFW.GLFW_KEY_W);
        reg("back", K, GLFW.GLFW_KEY_S);
        reg("left", K, GLFW.GLFW_KEY_A);
        reg("right", K, GLFW.GLFW_KEY_D);
        reg("jump", K, GLFW.GLFW_KEY_SPACE);
        reg("sprint", K, GLFW.GLFW_KEY_LEFT_SHIFT);
        reg("crouch", K, GLFW.GLFW_KEY_LEFT_CONTROL);
        reg("crouch_alt", K, GLFW.GLFW_KEY_C);
        reg("fire", M, GLFW.GLFW_MOUSE_BUTTON_LEFT);
        reg("aim", M, GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        reg("reload", K, GLFW.GLFW_KEY_R);
        reg("interact", K, GLFW.GLFW_KEY_E);
        reg("drop", K, GLFW.GLFW_KEY_G);
        reg("frag", K, GLFW.GLFW_KEY_Q);
        reg("dome", K, GLFW.GLFW_KEY_F);
        reg("tarp", K, GLFW.GLFW_KEY_T);
        reg("ping", K, GLFW.GLFW_KEY_Z);
        reg("ping_alt", M, GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
        reg("ready", K, GLFW.GLFW_KEY_H);
        reg("loadout", K, GLFW.GLFW_KEY_TAB);
        reg("slot1", K, GLFW.GLFW_KEY_1);
        reg("slot2", K, GLFW.GLFW_KEY_2);
        reg("slot3", K, GLFW.GLFW_KEY_3);
        reg("slot4", K, GLFW.GLFW_KEY_4);
        reg("slot5", K, GLFW.GLFW_KEY_5);
        reg("retro", K, GLFW.GLFW_KEY_F8);
        reg("chat", K, GLFW.GLFW_KEY_ENTER);
    }

    private final Map<String, Boolean> prev = new HashMap<>();
    private final Map<String, Boolean> now = new HashMap<>();
    private final GLFWGamepadState pad = GLFWGamepadState.create();
    private final boolean[] padPrev = new boolean[15];
    public final boolean[] padNow = new boolean[15];
    public final float[] axes = new float[6];
    public boolean hasPad;

    /** Samples every binding; call once per frame. */
    public void poll() {
        long w = Minecraft.getInstance().getWindow().getWindow();
        prev.clear();
        prev.putAll(now);
        for (Map.Entry<String, KeyMapping> e : KEYS.entrySet()) {
            InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(e.getValue());
            boolean down = false;
            if (key != null && key != InputConstants.UNKNOWN) {
                if (key.getType() == InputConstants.Type.MOUSE) down = GLFW.glfwGetMouseButton(w, key.getValue()) == GLFW.GLFW_PRESS;
                else if (key.getType() == InputConstants.Type.KEYSYM) down = GLFW.glfwGetKey(w, key.getValue()) == GLFW.GLFW_PRESS;
            }
            now.put(e.getKey(), down);
        }
        System.arraycopy(padNow, 0, padPrev, 0, padNow.length);
        hasPad = GLFW.glfwJoystickIsGamepad(GLFW.GLFW_JOYSTICK_1) && GLFW.glfwGetGamepadState(GLFW.GLFW_JOYSTICK_1, pad);
        if (hasPad) {
            for (int i = 0; i < 15; i++) padNow[i] = pad.buttons(i) == GLFW.GLFW_PRESS;
            for (int i = 0; i < 6; i++) axes[i] = pad.axes(i);
        } else {
            java.util.Arrays.fill(padNow, false);
            java.util.Arrays.fill(axes, 0);
        }
    }

    public boolean down(String name) {
        return now.getOrDefault(name, false);
    }

    public boolean pressed(String name) {
        return now.getOrDefault(name, false) && !prev.getOrDefault(name, false);
    }

    public boolean padDown(int button) {
        return padNow[button];
    }

    public boolean padPressed(int button) {
        return padNow[button] && !padPrev[button];
    }

    /** Left stick / triggers with a dead zone. */
    public float axis(int a) {
        float v = axes[a];
        if (a == GLFW.GLFW_GAMEPAD_AXIS_LEFT_TRIGGER || a == GLFW.GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER) return (v + 1) / 2;
        return Math.abs(v) < 0.18f ? 0 : v;
    }

    /** True if this GLFW key code is bound to the named action (for Screen.keyPressed edge events). */
    public static boolean matches(String name, int keyCode) {
        KeyMapping k = KEYS.get(name);
        if (k == null) return false;
        InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(k);
        return key != null && key.getType() == InputConstants.Type.KEYSYM && key.getValue() == keyCode;
    }
}
