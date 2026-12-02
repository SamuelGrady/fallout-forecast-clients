package dev.falloutforecast.mc.client.ui;

import dev.falloutforecast.mc.client.Binds;
import dev.falloutforecast.mc.client.FfSession;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.Run;
import dev.falloutforecast.mc.core.sim.LocalPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** The run itself: captures the mouse, turns keys / mouse / gamepad into game input, draws the scene + HUD. */
public final class RunScreen extends FfScreen {
    private boolean captured, firstCursor = true, lastPadFire;
    private double lastX, lastY;

    public RunScreen(FfSession s) {
        super(s, Component.literal("Fallout Forecast"));
    }

    @Override public FfSession.Kind kind() {
        return FfSession.Kind.RUN;
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        // the 3D scene is the background
    }

    @Override protected void sessionFrame() {
        Run run = s.game.run;
        boolean active = run != null && run.confirmed && Minecraft.getInstance().isWindowActive();
        if (active) capture();
        else release();
        s.binds.poll();
        if (s.binds.pressed("retro")) {
            s.cfg.retro = !s.cfg.retro;
            s.cfg.save();
        }
        s.frame(active ? input(run) : null);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float pt) {
        sessionFrame();
        RunView.draw(s, g, width, height, true);
    }

    @Override public void removed() {
        release();
        super.removed();
    }

    private void capture() {
        if (captured) return;
        long w = Minecraft.getInstance().getWindow().getWindow();
        GLFW.glfwSetInputMode(w, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
        if (GLFW.glfwRawMouseMotionSupported()) GLFW.glfwSetInputMode(w, GLFW.GLFW_RAW_MOUSE_MOTION, GLFW.GLFW_TRUE);
        captured = true;
        firstCursor = true;
    }

    private void release() {
        if (!captured) return;
        var win = Minecraft.getInstance().getWindow();
        GLFW.glfwSetInputMode(win.getWindow(), GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        GLFW.glfwSetCursorPos(win.getWindow(), win.getWidth() / 2.0, win.getHeight() / 2.0);
        captured = false;
    }

    private LocalPlayer.Controls input(Run run) {
        ClientGame game = s.game;
        Binds b = s.binds;
        LocalPlayer.Controls c = new LocalPlayer.Controls();
        long w = Minecraft.getInstance().getWindow().getWindow();
        double[] cx = new double[1], cy = new double[1];
        GLFW.glfwGetCursorPos(w, cx, cy);
        if (firstCursor) {
            lastX = cx[0];
            lastY = cy[0];
            firstCursor = false;
        }
        double dx = cx[0] - lastX, dy = cy[0] - lastY;
        lastX = cx[0];
        lastY = cy[0];
        // the game's 0.0025 rad/px, scaled by Minecraft's sensitivity slider (100% = 1x)
        double mcSens = Minecraft.getInstance().options.sensitivity().get();
        double sens = 0.0025 * s.cfg.sensitivity * (0.2 + mcSens * 1.6) * (run.me.aiming ? 0.6 : 1.0);
        boolean invert = Minecraft.getInstance().options.invertYMouse().get();
        run.me.look(-dx * sens, (invert ? dy : -dy) * sens);
        if (b.hasPad) run.me.look(-b.axis(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_X) * 3.0 * s.dt, -b.axis(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_Y) * 2.2 * s.dt);
        double mx = 0, my = 0;
        if (b.down("forward")) my -= 1;
        if (b.down("back")) my += 1;
        if (b.down("left")) mx -= 1;
        if (b.down("right")) mx += 1;
        if (b.hasPad) {
            mx += b.axis(GLFW.GLFW_GAMEPAD_AXIS_LEFT_X);
            my += b.axis(GLFW.GLFW_GAMEPAD_AXIS_LEFT_Y);
        }
        c.moveX = mx;
        c.moveY = my;
        c.jumpPressed = b.pressed("jump") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_A);
        c.crouchHeld = b.down("crouch") || b.down("crouch_alt") || b.padDown(GLFW.GLFW_GAMEPAD_BUTTON_B);
        c.sprintHeld = b.down("sprint") || b.padDown(GLFW.GLFW_GAMEPAD_BUTTON_LEFT_THUMB);
        boolean padFire = b.axis(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER) > 0.5f;
        game.fireHeld = b.down("fire") || padFire;
        if (b.pressed("fire") || (padFire && !lastPadFire)) game.firePressed = true;
        lastPadFire = padFire;
        game.aimHeld = b.down("aim") || b.axis(GLFW.GLFW_GAMEPAD_AXIS_LEFT_TRIGGER) > 0.5f;
        game.interactHeld = b.down("interact") || b.padDown(GLFW.GLFW_GAMEPAD_BUTTON_Y);
        if (b.pressed("interact") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_Y)) game.interactPressed = true;
        if (b.pressed("reload") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_X)) game.reload();
        for (int i = 0; i < 5; i++) if (b.pressed("slot" + (i + 1))) game.selectSlot(i);
        if (b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER)) game.cycleSlot(1);
        if (b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_LEFT_BUMPER)) game.cycleSlot(-1);
        if (b.pressed("frag") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_LEFT)) game.selectPouch(0);
        if (b.pressed("dome") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_RIGHT)) game.selectPouch(1);
        if (b.pressed("drop") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_THUMB)) game.dropHeld();
        if (b.pressed("tarp") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_UP)) game.toggleTarp();
        if (b.pressed("ping") || b.pressed("ping_alt") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_DPAD_DOWN)) game.ping(null);
        if (b.pressed("ready") || b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_BACK)) game.readyUp();
        if (b.pressed("loadout")) minecraft.setScreen(new LoadoutScreen(s));
        else if (b.pressed("chat")) minecraft.setScreen(new RunChatScreen(s));
        else if (b.padPressed(GLFW.GLFW_GAMEPAD_BUTTON_START)) minecraft.setScreen(new RunMenuScreen(s));
        return c;
    }

    @Override public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (sy != 0) s.game.cycleSlot(sy > 0 ? -1 : 1);
        return true;
    }

    @Override public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override public void onClose() {
        minecraft.setScreen(new RunMenuScreen(s));
    }
}
