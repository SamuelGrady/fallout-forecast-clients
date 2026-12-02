package dev.falloutforecast.mc.client.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

/**
 * The only place that touches OpenGL state Minecraft caches. Every cached state change goes through
 * {@link GlStateManager} so Minecraft's own rendering (the GUI drawn on top of our scene) stays correct,
 * and {@link #end()} restores the state Minecraft expects.
 */
public final class Gl {
    private Gl() {}

    /** True while our scene pass uses reversed-Z (depth 1 = near, compare GEQUAL, clear to 0). */
    public static boolean reversed;
    private static Boolean clipControl;

    /** GL 4.5 or ARB_clip_control: lets the scene use a float reversed-Z depth buffer. */
    public static boolean hasClipControl() {
        if (clipControl == null) {
            var caps = org.lwjgl.opengl.GL.getCapabilities();
            clipControl = caps.OpenGL45 || caps.GL_ARB_clip_control;
        }
        return clipControl;
    }

    /** Switches clip-space depth range; Minecraft expects [-1,1] (reversed = false) outside our pass. */
    public static void setReversed(boolean on) {
        if (on && !hasClipControl()) on = false;
        if (on == reversed) return;
        int mode = on ? org.lwjgl.opengl.GL45C.GL_ZERO_TO_ONE : org.lwjgl.opengl.GL45C.GL_NEGATIVE_ONE_TO_ONE;
        if (org.lwjgl.opengl.GL.getCapabilities().OpenGL45) org.lwjgl.opengl.GL45C.glClipControl(org.lwjgl.opengl.GL45C.GL_LOWER_LEFT, mode);
        else org.lwjgl.opengl.ARBClipControl.glClipControl(org.lwjgl.opengl.ARBClipControl.GL_LOWER_LEFT, mode);
        reversed = on;
    }

    public static void begin() {
        RenderSystem.assertOnRenderThread();
        BufferUploader.invalidate();
    }

    /** Restores Minecraft's expected GL state after our passes. */
    public static void end() {
        setReversed(false);
        // Minecraft clears its depth buffer with whatever clear-depth is current and expects 1.0.
        GlStateManager._clearDepth(1.0);
        GlStateManager._clearColor(0, 0, 0, 0);
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        GlStateManager._glUseProgram(0);
        // Forget Minecraft's cached "current shader program" so its next draw re-binds its own program.
        var shader = GameRenderer.getPositionTexShader();
        if (shader != null) shader.clear();
        for (int unit = 3; unit >= 0; unit--) {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
            GlStateManager._bindTexture(0);
        }
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GlStateManager._enableCull();
        GlStateManager._depthMask(true);
        GlStateManager._depthFunc(GL11.GL_LEQUAL);
        GlStateManager._disableDepthTest();
        GlStateManager._enableBlend();
        GlStateManager._blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager._colorMask(true, true, true, true);
        Minecraft mc = Minecraft.getInstance();
        mc.getMainRenderTarget().bindWrite(true);
        BufferUploader.invalidate();
    }

    public static void depth(boolean test, boolean write) {
        if (test) GlStateManager._enableDepthTest();
        else GlStateManager._disableDepthTest();
        GlStateManager._depthMask(write);
        GlStateManager._depthFunc(reversed ? GL11.GL_GEQUAL : GL11.GL_LEQUAL);
    }

    public static void cull(boolean on) {
        if (on) GlStateManager._enableCull();
        else GlStateManager._disableCull();
    }

    public static void blendAlpha() {
        GlStateManager._enableBlend();
        GlStateManager._blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
    }

    public static void blendAdd() {
        GlStateManager._enableBlend();
        GlStateManager._blendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
    }

    public static void noBlend() {
        GlStateManager._disableBlend();
    }

    public static void viewport(int x, int y, int w, int h) {
        GlStateManager._viewport(x, y, w, h);
    }

    public static void clear(float r, float g, float b, float a) {
        GlStateManager._clearColor(r, g, b, a);
        GlStateManager._clearDepth(reversed ? 0.0 : 1.0);
        GlStateManager._depthMask(true);
        GlStateManager._colorMask(true, true, true, true);
        GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    public static void clearDepth() {
        GlStateManager._depthMask(true);
        GlStateManager._clearDepth(reversed ? 0.0 : 1.0);
        GlStateManager._clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    public static void useProgram(int id) {
        GlStateManager._glUseProgram(id);
    }

    public static void bindTexture(int unit, int id) {
        GlStateManager._activeTexture(GL13.GL_TEXTURE0 + unit);
        GlStateManager._bindTexture(id);
    }

    public static void bindVao(int vao) {
        GlStateManager._glBindVertexArray(vao);
    }

    public static void bindArrayBuffer(int id) {
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, id);
    }

    public static void bindElementBuffer(int id) {
        GlStateManager._glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, id);
    }

    public static void bindFramebuffer(int id) {
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, id);
    }

    public static int genTexture() {
        return GlStateManager._genTexture();
    }

    public static int windowWidth() {
        return Minecraft.getInstance().getWindow().getWidth();
    }

    public static int windowHeight() {
        return Minecraft.getInstance().getWindow().getHeight();
    }
}
