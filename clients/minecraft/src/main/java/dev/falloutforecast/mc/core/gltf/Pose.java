package dev.falloutforecast.mc.core.gltf;

import dev.falloutforecast.mc.core.math.Mat4;

import java.util.Arrays;

/**
 * Per-node local transform overrides on top of a model's rest pose, expressed like Godot scripts do
 * ({@code node.rotation.x = …}, {@code node.position.y = …}): Euler YXZ components, position, scale.
 * Components left as NaN keep the rest value.
 */
public final class Pose {
    private final Gltf model;
    private final double[][] rot, pos, scl;
    private final double[][] restEuler;
    private final boolean[] touched;

    public Pose(Gltf model) {
        this.model = model;
        int n = model.nodes.size();
        rot = new double[n][];
        pos = new double[n][];
        scl = new double[n][];
        restEuler = new double[n][];
        touched = new boolean[n];
        for (int i = 0; i < n; i++) {
            float[] q = model.nodes.get(i).r;
            restEuler[i] = eulerYXZ(Mat4.fromQuat(q[0], q[1], q[2], q[3]));
        }
    }

    public Pose reset() {
        for (int i = 0; i < touched.length; i++) {
            touched[i] = false;
            rot[i] = pos[i] = scl[i] = null;
        }
        return this;
    }

    private int idx(String name) {
        if (name.startsWith("^")) {
            // "^Child" addresses the parent of the named node (unnamed exporter nodes)
            int c = model.node(name.substring(1));
            return c < 0 ? -1 : model.nodes.get(c).parent;
        }
        return model.node(name);
    }

    public double[] restRotation(String name) {
        int i = idx(name);
        return i < 0 ? new double[3] : restEuler[i].clone();
    }

    public float[] restPosition(String name) {
        int i = idx(name);
        return i < 0 ? new float[3] : model.nodes.get(i).t.clone();
    }

    public Pose rot(String name, double x, double y, double z) {
        int i = idx(name);
        if (i < 0) return this;
        rot[i] = new double[] {x, y, z};
        touched[i] = true;
        return this;
    }

    public Pose rotX(String name, double x) {
        return rot(name, x, Double.NaN, Double.NaN);
    }

    public Pose rotY(String name, double y) {
        return rot(name, Double.NaN, y, Double.NaN);
    }

    public Pose rotZ(String name, double z) {
        return rot(name, Double.NaN, Double.NaN, z);
    }

    /** Adds to whatever rotation is already set (or the rest rotation). */
    public Pose addRot(String name, double x, double y, double z) {
        int i = idx(name);
        if (i < 0) return this;
        double[] cur = current(i);
        rot[i] = new double[] {cur[0] + x, cur[1] + y, cur[2] + z};
        touched[i] = true;
        return this;
    }

    private double[] current(int i) {
        double[] base = restEuler[i];
        if (rot[i] == null) return base.clone();
        double[] r = rot[i];
        return new double[] {Double.isNaN(r[0]) ? base[0] : r[0], Double.isNaN(r[1]) ? base[1] : r[1], Double.isNaN(r[2]) ? base[2] : r[2]};
    }

    public Pose pos(String name, double x, double y, double z) {
        int i = idx(name);
        if (i < 0) return this;
        pos[i] = new double[] {x, y, z};
        touched[i] = true;
        return this;
    }

    public Pose posY(String name, double y) {
        return pos(name, Double.NaN, y, Double.NaN);
    }

    public Pose scale(String name, double x, double y, double z) {
        int i = idx(name);
        if (i < 0) return this;
        scl[i] = new double[] {x, y, z};
        touched[i] = true;
        return this;
    }

    /** Hides a node (scale 0). */
    public Pose hide(String name) {
        return scale(name, 0, 0, 0);
    }

    /** Local matrix for node {@code i}, or null to use the rest transform. */
    public Mat4 local(int i) {
        if (i < 0 || i >= touched.length || !touched[i]) return null;
        Gltf.Node n = model.nodes.get(i);
        if (n.matrix != null && rot[i] == null && pos[i] == null) {
            Mat4 m = Mat4.of(n.matrix);
            if (scl[i] != null) m.scale(scl[i][0], scl[i][1], scl[i][2]);
            return m;
        }
        double[] e = current(i);
        double px = n.t[0], py = n.t[1], pz = n.t[2];
        if (pos[i] != null) {
            if (!Double.isNaN(pos[i][0])) px = pos[i][0];
            if (!Double.isNaN(pos[i][1])) py = pos[i][1];
            if (!Double.isNaN(pos[i][2])) pz = pos[i][2];
        }
        double sx = n.s[0], sy = n.s[1], sz = n.s[2];
        if (scl[i] != null) {
            sx = scl[i][0];
            sy = scl[i][1];
            sz = scl[i][2];
        }
        Mat4 m = new Mat4().translate(px, py, pz);
        if (rot[i] != null) m.rotateEulerYXZ(e[0], e[1], e[2]);
        else m.rotateQuat(n.r[0], n.r[1], n.r[2], n.r[3]);
        m.scale(sx, sy, sz);
        return m;
    }

    /** Godot {@code Basis.get_euler(EULER_ORDER_YXZ)}. */
    public static double[] eulerYXZ(Mat4 m) {
        double m12 = m.get(1, 2);
        double x, y, z;
        if (m12 < 1 - 1e-6) {
            if (m12 > -(1 - 1e-6)) {
                if (m.get(1, 0) == 0 && m.get(0, 1) == 0 && m.get(0, 2) == 0 && m.get(2, 0) == 0 && m.get(0, 0) == 1) {
                    x = Math.atan2(-m12, m.get(1, 1));
                    y = 0;
                    z = 0;
                } else {
                    x = Math.asin(-m12);
                    y = Math.atan2(m.get(0, 2), m.get(2, 2));
                    z = Math.atan2(m.get(1, 0), m.get(1, 1));
                }
            } else {
                x = Math.PI / 2;
                y = Math.atan2(m.get(0, 1), m.get(0, 0));
                z = 0;
            }
        } else {
            x = -Math.PI / 2;
            y = -Math.atan2(m.get(0, 1), m.get(0, 0));
            z = 0;
        }
        return new double[] {x, y, z};
    }

    @Override public String toString() {
        return "Pose" + Arrays.toString(touched);
    }
}
