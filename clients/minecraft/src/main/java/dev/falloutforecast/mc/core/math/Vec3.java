package dev.falloutforecast.mc.core.math;

/** Immutable double-precision 3D vector in Godot world space (+Y up, -Z forward, metres). */
public record Vec3(double x, double y, double z) {
    public static final Vec3 ZERO = new Vec3(0, 0, 0);
    public static final Vec3 UP = new Vec3(0, 1, 0);

    public Vec3 add(Vec3 o) { return new Vec3(x + o.x, y + o.y, z + o.z); }
    public Vec3 add(double ax, double ay, double az) { return new Vec3(x + ax, y + ay, z + az); }
    public Vec3 sub(Vec3 o) { return new Vec3(x - o.x, y - o.y, z - o.z); }
    public Vec3 mul(double s) { return new Vec3(x * s, y * s, z * s); }
    public Vec3 mul(Vec3 o) { return new Vec3(x * o.x, y * o.y, z * o.z); }
    public double dot(Vec3 o) { return x * o.x + y * o.y + z * o.z; }
    public Vec3 cross(Vec3 o) { return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
    public double lengthSq() { return x * x + y * y + z * z; }
    public double length() { return Math.sqrt(lengthSq()); }
    public double horizontalLength() { return Math.sqrt(x * x + z * z); }
    public double distance(Vec3 o) { return sub(o).length(); }
    public double distanceSq(Vec3 o) { return sub(o).lengthSq(); }
    public Vec3 withY(double ny) { return new Vec3(x, ny, z); }
    public Vec3 neg() { return new Vec3(-x, -y, -z); }

    public Vec3 normalized() {
        double l = length();
        return l < 1e-12 ? ZERO : mul(1.0 / l);
    }

    public Vec3 lerp(Vec3 o, double t) {
        return new Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t);
    }

    public boolean isFinite() {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    /** Look direction for a Godot yaw/pitch: (-sin y·cos p, sin p, -cos y·cos p). */
    public static Vec3 look(double yaw, double pitch) {
        double cp = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * cp, Math.sin(pitch), -Math.cos(yaw) * cp);
    }

    /** Horizontal forward for a body yaw. */
    public static Vec3 forward(double yaw) {
        return new Vec3(-Math.sin(yaw), 0, -Math.cos(yaw));
    }

    /** Horizontal right for a body yaw. */
    public static Vec3 right(double yaw) {
        return new Vec3(Math.cos(yaw), 0, -Math.sin(yaw));
    }

    /** Rotate about +Y by angle (Godot convention, positive = counter-clockwise from above). */
    public Vec3 rotateY(double a) {
        double c = Math.cos(a), s = Math.sin(a);
        return new Vec3(x * c + z * s, y, -x * s + z * c);
    }

    @Override public String toString() {
        return String.format("(%.3f, %.3f, %.3f)", x, y, z);
    }
}
