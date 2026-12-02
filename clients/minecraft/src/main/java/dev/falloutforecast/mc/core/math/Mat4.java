package dev.falloutforecast.mc.core.math;

/**
 * Mutable 4x4 float matrix, column-major (OpenGL / glTF layout): element (row r, col c) is {@code m[c*4+r]}.
 */
public final class Mat4 {
    public final float[] m = new float[16];

    public Mat4() {
        identity();
    }

    public Mat4(Mat4 o) {
        System.arraycopy(o.m, 0, m, 0, 16);
    }

    public static Mat4 of(float[] colMajor) {
        Mat4 r = new Mat4();
        System.arraycopy(colMajor, 0, r.m, 0, 16);
        return r;
    }

    public Mat4 identity() {
        java.util.Arrays.fill(m, 0);
        m[0] = m[5] = m[10] = m[15] = 1;
        return this;
    }

    public Mat4 set(Mat4 o) {
        System.arraycopy(o.m, 0, m, 0, 16);
        return this;
    }

    public float get(int row, int col) { return m[col * 4 + row]; }

    /** this = this * o */
    public Mat4 mul(Mat4 o) {
        float[] a = m, b = o.m;
        float[] r = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int row = 0; row < 4; row++) {
                r[c * 4 + row] = a[row] * b[c * 4] + a[4 + row] * b[c * 4 + 1] + a[8 + row] * b[c * 4 + 2] + a[12 + row] * b[c * 4 + 3];
            }
        }
        System.arraycopy(r, 0, m, 0, 16);
        return this;
    }

    public static Mat4 mul(Mat4 a, Mat4 b) {
        return new Mat4(a).mul(b);
    }

    public Mat4 translate(double x, double y, double z) {
        Mat4 t = new Mat4();
        t.m[12] = (float) x;
        t.m[13] = (float) y;
        t.m[14] = (float) z;
        return mul(t);
    }

    public Mat4 translate(Vec3 v) { return translate(v.x(), v.y(), v.z()); }

    public Mat4 scale(double x, double y, double z) {
        Mat4 t = new Mat4();
        t.m[0] = (float) x;
        t.m[5] = (float) y;
        t.m[10] = (float) z;
        return mul(t);
    }

    public Mat4 scale(double s) { return scale(s, s, s); }

    public Mat4 rotateX(double a) {
        Mat4 t = new Mat4();
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        t.m[5] = c; t.m[6] = s; t.m[9] = -s; t.m[10] = c;
        return mul(t);
    }

    public Mat4 rotateY(double a) {
        Mat4 t = new Mat4();
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        t.m[0] = c; t.m[2] = -s; t.m[8] = s; t.m[10] = c;
        return mul(t);
    }

    public Mat4 rotateZ(double a) {
        Mat4 t = new Mat4();
        float c = (float) Math.cos(a), s = (float) Math.sin(a);
        t.m[0] = c; t.m[1] = s; t.m[4] = -s; t.m[5] = c;
        return mul(t);
    }

    /** Godot Euler (YXZ order, as Node3D.rotation uses): R = Ry * Rx * Rz. */
    public Mat4 rotateEulerYXZ(double rx, double ry, double rz) {
        return rotateY(ry).rotateX(rx).rotateZ(rz);
    }

    public Mat4 rotateQuat(double qx, double qy, double qz, double qw) {
        return mul(fromQuat(qx, qy, qz, qw));
    }

    public static Mat4 fromQuat(double x, double y, double z, double w) {
        Mat4 t = new Mat4();
        double xx = x * x, yy = y * y, zz = z * z, xy = x * y, xz = x * z, yz = y * z, wx = w * x, wy = w * y, wz = w * z;
        t.m[0] = (float) (1 - 2 * (yy + zz));
        t.m[1] = (float) (2 * (xy + wz));
        t.m[2] = (float) (2 * (xz - wy));
        t.m[4] = (float) (2 * (xy - wz));
        t.m[5] = (float) (1 - 2 * (xx + zz));
        t.m[6] = (float) (2 * (yz + wx));
        t.m[8] = (float) (2 * (xz + wy));
        t.m[9] = (float) (2 * (yz - wx));
        t.m[10] = (float) (1 - 2 * (xx + yy));
        return t;
    }

    public static Mat4 trs(float[] t, float[] q, float[] s) {
        Mat4 r = new Mat4();
        if (t != null) r.translate(t[0], t[1], t[2]);
        if (q != null) r.rotateQuat(q[0], q[1], q[2], q[3]);
        if (s != null) r.scale(s[0], s[1], s[2]);
        return r;
    }

    public static Mat4 perspective(double fovYRad, double aspect, double near, double far) {
        Mat4 p = new Mat4();
        java.util.Arrays.fill(p.m, 0);
        double f = 1.0 / Math.tan(fovYRad / 2);
        p.m[0] = (float) (f / aspect);
        p.m[5] = (float) f;
        p.m[10] = (float) ((far + near) / (near - far));
        p.m[11] = -1;
        p.m[14] = (float) (2 * far * near / (near - far));
        return p;
    }

    /** Reversed-Z infinite perspective for a [0,1] clip range (glClipControl ZERO_TO_ONE): depth 1 at near, 0 at infinity. */
    public static Mat4 perspectiveReversed(double fovYRad, double aspect, double near) {
        Mat4 p = new Mat4();
        java.util.Arrays.fill(p.m, 0);
        double f = 1.0 / Math.tan(fovYRad / 2);
        p.m[0] = (float) (f / aspect);
        p.m[5] = (float) f;
        p.m[11] = -1;
        p.m[14] = (float) near;
        return p;
    }

    public static Mat4 ortho(double l, double r, double b, double t, double n, double f) {
        Mat4 p = new Mat4();
        p.m[0] = (float) (2 / (r - l));
        p.m[5] = (float) (2 / (t - b));
        p.m[10] = (float) (-2 / (f - n));
        p.m[12] = (float) (-(r + l) / (r - l));
        p.m[13] = (float) (-(t + b) / (t - b));
        p.m[14] = (float) (-(f + n) / (f - n));
        return p;
    }

    /** View matrix for a camera at {@code eye} with Godot yaw/pitch (camera looks down its local -Z). */
    public static Mat4 view(Vec3 eye, double yaw, double pitch, double roll) {
        // camera world transform = T(eye) * Ry(yaw) * Rx(pitch) * Rz(roll); view = inverse
        Mat4 v = new Mat4();
        v.rotateZ(-roll).rotateX(-pitch).rotateY(-yaw).translate(-eye.x(), -eye.y(), -eye.z());
        return v;
    }

    public Vec3 transformPoint(Vec3 p) {
        double x = p.x(), y = p.y(), z = p.z();
        return new Vec3(m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13],
                m[2] * x + m[6] * y + m[10] * z + m[14]);
    }

    public Vec3 transformDir(Vec3 p) {
        double x = p.x(), y = p.y(), z = p.z();
        return new Vec3(m[0] * x + m[4] * y + m[8] * z, m[1] * x + m[5] * y + m[9] * z, m[2] * x + m[6] * y + m[10] * z);
    }

    /** Projects to clip space and returns {x,y,z,w}. */
    public double[] project(Vec3 p) {
        double x = p.x(), y = p.y(), z = p.z();
        return new double[] {
            m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13],
            m[2] * x + m[6] * y + m[10] * z + m[14], m[3] * x + m[7] * y + m[11] * z + m[15]
        };
    }

    /** Upper-left 3x3 inverse-transpose, as a column-major float[9] (for normals). */
    public float[] normalMatrix() {
        double a = m[0], b = m[4], c = m[8], d = m[1], e = m[5], f = m[9], g = m[2], h = m[6], i = m[10];
        double A = e * i - f * h, B = -(d * i - f * g), C = d * h - e * g;
        double det = a * A + b * B + c * C;
        if (Math.abs(det) < 1e-20) det = 1e-20;
        double inv = 1.0 / det;
        // inverse-transpose = cofactor matrix / det
        return new float[] {
            (float) (A * inv), (float) (-(b * i - c * h) * inv), (float) ((b * f - c * e) * inv),
            (float) (B * inv), (float) ((a * i - c * g) * inv), (float) (-(a * f - c * d) * inv),
            (float) (C * inv), (float) (-(a * h - b * g) * inv), (float) ((a * e - b * d) * inv)
        };
    }
}
