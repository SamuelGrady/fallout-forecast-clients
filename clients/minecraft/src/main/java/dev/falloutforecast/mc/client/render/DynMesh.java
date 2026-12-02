package dev.falloutforecast.mc.client.render;

import dev.falloutforecast.mc.core.math.Vec3;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

/**
 * Vertex soup in the shared 12-float layout. Used both as a per-frame streaming buffer (effects, tracers)
 * and, after {@link #freeze()}, as a static mesh (spheres, discs, rain streaks).
 */
public final class DynMesh {
    private FloatBuffer data = MemoryUtil.memAllocFloat(12 * 4096);
    private int vertices;
    private final int vao, vbo;
    private int uploaded;
    private boolean frozen;
    private int mode = GL11.GL_TRIANGLES;

    public DynMesh() {
        vao = GL30.glGenVertexArrays();
        vbo = GL15.glGenBuffers();
        Gl.bindVao(vao);
        Gl.bindArrayBuffer(vbo);
        GpuModel.attribs();
        Gl.bindVao(0);
    }

    public DynMesh lines() {
        mode = GL11.GL_LINES;
        return this;
    }

    public void reset() {
        data.clear();
        vertices = 0;
    }

    public int size() {
        return vertices;
    }

    public DynMesh v(double x, double y, double z, double nx, double ny, double nz, double u, double vv, float r, float g, float b, float a) {
        if (data.remaining() < 12) {
            FloatBuffer bigger = MemoryUtil.memAllocFloat(data.capacity() * 2);
            data.flip();
            bigger.put(data);
            MemoryUtil.memFree(data);
            data = bigger;
        }
        data.put((float) x).put((float) y).put((float) z).put((float) nx).put((float) ny).put((float) nz)
                .put((float) u).put((float) vv).put(r).put(g).put(b).put(a);
        vertices++;
        return this;
    }

    public DynMesh v(Vec3 p, double u, double vv, float r, float g, float b, float a) {
        return v(p.x(), p.y(), p.z(), 0, 1, 0, u, vv, r, g, b, a);
    }

    /** Camera-facing quad strip segment from a to b with the given width (for tracers / bolts). */
    public void beam(Vec3 a, Vec3 b, Vec3 eye, double width, float r, float g, float bl, float alphaA, float alphaB) {
        Vec3 dir = b.sub(a);
        Vec3 toEye = eye.sub(a);
        Vec3 side = dir.cross(toEye).normalized().mul(width / 2);
        if (side.lengthSq() < 1e-12) side = new Vec3(width / 2, 0, 0);
        Vec3 a0 = a.sub(side), a1 = a.add(side), b0 = b.sub(side), b1 = b.add(side);
        v(a0, 0, 0, r, g, bl, alphaA);
        v(a1, 1, 0, r, g, bl, alphaA);
        v(b1, 1, 1, r, g, bl, alphaB);
        v(a0, 0, 0, r, g, bl, alphaA);
        v(b1, 1, 1, r, g, bl, alphaB);
        v(b0, 0, 1, r, g, bl, alphaB);
    }

    /** Camera-facing square centred at p. */
    public void billboard(Vec3 p, Vec3 right, Vec3 up, double size, float r, float g, float b, float a) {
        Vec3 rr = right.mul(size / 2), uu = up.mul(size / 2);
        Vec3 p00 = p.sub(rr).sub(uu), p10 = p.add(rr).sub(uu), p11 = p.add(rr).add(uu), p01 = p.sub(rr).add(uu);
        v(p00, 0, 0, r, g, b, a);
        v(p10, 1, 0, r, g, b, a);
        v(p11, 1, 1, r, g, b, a);
        v(p00, 0, 0, r, g, b, a);
        v(p11, 1, 1, r, g, b, a);
        v(p01, 0, 1, r, g, b, a);
    }

    /** Uploads (once if frozen, otherwise every call) and draws. */
    public void draw() {
        if (vertices == 0) return;
        Gl.bindVao(vao);
        if (!frozen || uploaded != vertices) {
            Gl.bindArrayBuffer(vbo);
            FloatBuffer view = data.duplicate();
            view.flip();
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, view, frozen ? GL15.GL_STATIC_DRAW : GL15.GL_STREAM_DRAW);
            uploaded = vertices;
        }
        GL11.glDrawArrays(mode, 0, vertices);
    }

    public DynMesh freeze() {
        frozen = true;
        return this;
    }

    public void delete() {
        GL30.glDeleteVertexArrays(vao);
        GL15.glDeleteBuffers(vbo);
        MemoryUtil.memFree(data);
    }

    // =================================================================== procedural shapes

    public static DynMesh sphere(int rings, int segs) {
        DynMesh m = new DynMesh();
        for (int i = 0; i < rings; i++) {
            double t0 = Math.PI * i / rings, t1 = Math.PI * (i + 1) / rings;
            for (int j = 0; j < segs; j++) {
                double p0 = 2 * Math.PI * j / segs, p1 = 2 * Math.PI * (j + 1) / segs;
                Vec3 a = sph(t0, p0), b = sph(t1, p0), c = sph(t1, p1), d = sph(t0, p1);
                for (Vec3 v : new Vec3[] {a, b, c, a, c, d}) m.v(v.x(), v.y(), v.z(), v.x(), v.y(), v.z(), 0.5, 0.5, 1, 1, 1, 1);
            }
        }
        return m.freeze();
    }

    private static Vec3 sph(double theta, double phi) {
        return new Vec3(Math.sin(theta) * Math.cos(phi), Math.cos(theta), Math.sin(theta) * Math.sin(phi));
    }

    /** Unit disc in XZ (radius 1), UVs mapped 0..1 across the disc. */
    public static DynMesh disc(int segs) {
        DynMesh m = new DynMesh();
        for (int j = 0; j < segs; j++) {
            double a0 = 2 * Math.PI * j / segs, a1 = 2 * Math.PI * (j + 1) / segs;
            m.v(0, 0, 0, 0, 1, 0, 0.5, 0.5, 1, 1, 1, 1);
            m.v(Math.cos(a1), 0, Math.sin(a1), 0, 1, 0, 0.5 + Math.cos(a1) / 2, 0.5 + Math.sin(a1) / 2, 1, 1, 1, 1);
            m.v(Math.cos(a0), 0, Math.sin(a0), 0, 1, 0, 0.5 + Math.cos(a0) / 2, 0.5 + Math.sin(a0) / 2, 1, 1, 1, 1);
        }
        return m.freeze();
    }

    /** Open unit cylinder (radius 1, y 0..1). */
    public static DynMesh tube(int segs) {
        DynMesh m = new DynMesh();
        for (int j = 0; j < segs; j++) {
            double a0 = 2 * Math.PI * j / segs, a1 = 2 * Math.PI * (j + 1) / segs;
            double c0 = Math.cos(a0), s0 = Math.sin(a0), c1 = Math.cos(a1), s1 = Math.sin(a1);
            m.v(c0, 0, s0, c0, 0, s0, 0, 0, 1, 1, 1, 1);
            m.v(c1, 0, s1, c1, 0, s1, 1, 0, 1, 1, 1, 1);
            m.v(c1, 1, s1, c1, 0, s1, 1, 1, 1, 1, 1, 1);
            m.v(c0, 0, s0, c0, 0, s0, 0, 0, 1, 1, 1, 1);
            m.v(c1, 1, s1, c1, 0, s1, 1, 1, 1, 1, 1, 1);
            m.v(c0, 1, s0, c0, 0, s0, 0, 1, 1, 1, 1, 1);
        }
        return m.freeze();
    }

    /** Fullscreen triangle pair in NDC. */
    public static DynMesh screenQuad() {
        DynMesh m = new DynMesh();
        m.v(-1, -1, 0, 0, 0, 1, 0, 0, 1, 1, 1, 1);
        m.v(1, -1, 0, 0, 0, 1, 1, 0, 1, 1, 1, 1);
        m.v(1, 1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1);
        m.v(-1, -1, 0, 0, 0, 1, 0, 0, 1, 1, 1, 1);
        m.v(1, 1, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1);
        m.v(-1, 1, 0, 0, 0, 1, 0, 1, 1, 1, 1, 1);
        return m.freeze();
    }

    /** Rain streaks: {@code count} random points in a unit box (centred), each a line (uv.x 0→1). */
    public static DynMesh rain(int count, long seed) {
        java.util.Random rnd = new java.util.Random(seed);
        DynMesh m = new DynMesh().lines();
        for (int i = 0; i < count; i++) {
            double x = rnd.nextDouble() - 0.5, y = rnd.nextDouble() - 0.5, z = rnd.nextDouble() - 0.5;
            double phase = rnd.nextDouble();
            float a = (float) (0.35 + rnd.nextDouble() * 0.4);
            m.v(x, y, z, phase, 0, 0, 0, 0, 1, 1, 1, 0);
            m.v(x, y, z, phase, 0, 0, 1, 0, 1, 1, 1, a);
        }
        return m.freeze();
    }
}
