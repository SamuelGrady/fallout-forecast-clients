package dev.falloutforecast.mc.client.render;

import dev.falloutforecast.mc.core.gltf.Gltf;
import dev.falloutforecast.mc.core.math.Mat4;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/** A glTF model uploaded to the GPU: one VAO per primitive, textures, and the parsed node tree. */
public final class GpuModel {
    public final Gltf gltf;
    private final List<List<Prim>> meshPrims = new ArrayList<>();
    private final int[] textures;
    public float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
    public float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;

    static final class Prim {
        int vao, vbo, ebo, count;
        Gltf.Material mat;
        boolean hasColors, hasUv;
        boolean blend;
        /** Godot's RetroMaterials leave triplanar materials unsnapped (ps1.gdshader: snap && !triplanar). */
        boolean snap = true;
    }

    public GpuModel(Gltf g) {
        this.gltf = g;
        textures = new int[g.textures.size()];
        for (int i = 0; i < textures.length; i++) {
            int[] t = g.textures.get(i);
            byte[] img = t[0] >= 0 && t[0] < g.images.size() ? g.images.get(t[0]) : null;
            textures[i] = img == null ? 0 : uploadPng(img, true);
        }
        for (Gltf.Mesh m : g.meshes) {
            List<Prim> list = new ArrayList<>();
            for (Gltf.Primitive p : m.primitives) {
                list.add(upload(p, p.material >= 0 && p.material < g.materials.size() ? g.materials.get(p.material) : new Gltf.Material()));
                minX = Math.min(minX, p.minX); minY = Math.min(minY, p.minY); minZ = Math.min(minZ, p.minZ);
                maxX = Math.max(maxX, p.maxX); maxY = Math.max(maxY, p.maxY); maxZ = Math.max(maxZ, p.maxZ);
            }
            meshPrims.add(list);
        }
    }

    private static Prim upload(Gltf.Primitive p, Gltf.Material mat) {
        Prim out = new Prim();
        out.mat = mat;
        out.hasColors = p.colors != null;
        out.hasUv = p.uvs != null;
        out.blend = "BLEND".equals(mat.alphaMode) || mat.baseColor[3] < 0.999f;
        out.snap = mat.name == null || !mat.name.startsWith("tri_");
        int n = p.vertexCount();
        FloatBuffer fb = MemoryUtil.memAllocFloat(n * 12);
        try {
            for (int i = 0; i < n; i++) {
                fb.put(p.positions, i * 3, 3);
                fb.put(p.normals, i * 3, 3);
                if (p.uvs != null) fb.put(p.uvs, i * 2, 2);
                else fb.put(0).put(0);
                if (p.colors != null) fb.put(p.colors, i * 4, 4);
                else fb.put(1).put(1).put(1).put(1);
            }
            fb.flip();
            out.vao = GL30.glGenVertexArrays();
            Gl.bindVao(out.vao);
            out.vbo = GL15.glGenBuffers();
            Gl.bindArrayBuffer(out.vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, fb, GL15.GL_STATIC_DRAW);
            attribs();
        } finally {
            MemoryUtil.memFree(fb);
        }
        IntBuffer ib = MemoryUtil.memAllocInt(p.indices.length);
        try {
            ib.put(p.indices).flip();
            out.ebo = GL15.glGenBuffers();
            Gl.bindElementBuffer(out.ebo);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ib, GL15.GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(ib);
        }
        out.count = p.indices.length;
        Gl.bindVao(0);
        return out;
    }

    /** Interleaved layout: pos3 normal3 uv2 color4 (48 bytes). */
    static void attribs() {
        int stride = 12 * 4;
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 3, GL11.GL_FLOAT, false, stride, 12);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, stride, 24);
        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 4, GL11.GL_FLOAT, false, stride, 32);
    }

    /** Decodes a PNG with stb_image and uploads it (RGBA8, nearest + mipmaps like the PS1 material). */
    public static int uploadPng(byte[] png, boolean mipmaps) {
        ByteBuffer src = MemoryUtil.memAlloc(png.length);
        try (MemoryStack st = MemoryStack.stackPush()) {
            src.put(png).flip();
            IntBuffer w = st.mallocInt(1), h = st.mallocInt(1), c = st.mallocInt(1);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(src, w, h, c, 4);
            if (pixels == null) return 0;
            try {
                int id = Gl.genTexture();
                Gl.bindTexture(0, id);
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w.get(0), h.get(0), 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                if (mipmaps) GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, mipmaps ? GL11.GL_NEAREST_MIPMAP_LINEAR : GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
                Gl.bindTexture(0, 0);
                return id;
            } finally {
                STBImage.stbi_image_free(pixels);
            }
        } finally {
            MemoryUtil.memFree(src);
        }
    }

    /** Material overrides for one draw (tint for cosmetics/turned, emissive boost, alpha). */
    public static final class Style {
        public float r = 1, g = 1, b = 1, a = 1;
        public float emissiveBoost = 0;
        public float[] emissiveAdd = {0, 0, 0};
        public boolean forceUnlit;
        public float foliage;

        public static final Style NONE = new Style();
    }

    /**
     * Draws all mesh nodes. {@code opaquePass}: draw only opaque (true) or only blended (false) primitives.
     */
    public void draw(Shader s, Mat4 root, IntFunction<Mat4> pose, Style style, boolean opaquePass) {
        Mat4[] world = gltf.worldMatrices(root, pose);
        for (int i = 0; i < gltf.nodes.size(); i++) {
            Gltf.Node n = gltf.nodes.get(i);
            if (n.mesh < 0 || n.mesh >= meshPrims.size() || world[i] == null) continue;
            Mat4 w = world[i];
            if (w.m[0] == 0 && w.m[5] == 0 && w.m[10] == 0) continue; // hidden (scale 0)
            boolean setMatrix = false;
            for (Prim p : meshPrims.get(n.mesh)) {
                boolean blend = p.blend || style.a < 0.999f;
                if (blend == opaquePass) continue;
                if (!setMatrix) {
                    s.mat4("uModel", w.m);
                    s.mat3("uNormalMat", w.normalMatrix());
                    setMatrix = true;
                }
                drawPrim(s, p, style);
            }
        }
    }

    private void drawPrim(Shader s, Prim p, Style st) {
        Gltf.Material m = p.mat;
        s.v4("uBase", m.baseColor[0], m.baseColor[1], m.baseColor[2], m.baseColor[3]);
        s.v4("uTint", st.r, st.g, st.b, st.a);
        float eb = 1 + st.emissiveBoost;
        s.v3("uEmissive", m.emissive[0] * eb + st.emissiveAdd[0], m.emissive[1] * eb + st.emissiveAdd[1], m.emissive[2] * eb + st.emissiveAdd[2]);
        s.i("uUnlit", m.unlit || st.forceUnlit ? 1 : 0);
        s.i("uUseVColor", p.hasColors ? 1 : 0);
        s.f("uFoliage", st.foliage);
        s.f("uSnapMul", p.snap ? 1 : 0);
        int tex = m.baseTexture >= 0 && m.baseTexture < textures.length ? textures[m.baseTexture] : 0;
        if (tex != 0 && p.hasUv) {
            Gl.bindTexture(0, tex);
            s.i("uUseTex", 1);
        } else {
            s.i("uUseTex", 0);
        }
        s.f("uAlphaCut", "MASK".equals(m.alphaMode) ? m.alphaCutoff : 0.0);
        Gl.cull(!m.doubleSided);
        Gl.bindVao(p.vao);
        GL11.glDrawElements(GL11.GL_TRIANGLES, p.count, GL11.GL_UNSIGNED_INT, 0);
    }

    public void delete() {
        for (List<Prim> l : meshPrims)
            for (Prim p : l) {
                GL30.glDeleteVertexArrays(p.vao);
                GL15.glDeleteBuffers(p.vbo);
                GL15.glDeleteBuffers(p.ebo);
            }
        for (int t : textures) if (t != 0) com.mojang.blaze3d.platform.GlStateManager._deleteTexture(t);
    }
}
