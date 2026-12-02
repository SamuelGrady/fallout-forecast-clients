package dev.falloutforecast.mc.core.sim;

import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Static world collision (physics layer 1) from {@code maps/<id>_physics.json}: oriented boxes, cylinders,
 * spheres, capsules, convex hulls and triangles. Provides ray casts (roof ray, line of sight) and capsule
 * depenetration for the local player controller.
 */
public final class PhysicsWorld {
    /** A collision shape. Closest-point queries are in world space. */
    abstract static class Shape {
        double minX, minY, minZ, maxX, maxY, maxZ;

        abstract Vec3 closest(Vec3 p);

        /** Outward push direction for a point that lies inside (closest == p). */
        abstract Vec3 insideNormal(Vec3 p);

        /** Ray hit distance or {@code -1}. {@code dir} must be normalized. */
        abstract double ray(Vec3 o, Vec3 dir, double max);

        Vec3 center() {
            return new Vec3((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2);
        }
    }

    /** Orthonormal frame + origin. */
    abstract static class Oriented extends Shape {
        final Vec3 ax, ay, az, o;

        Oriented(double[] f, int i) {
            ax = new Vec3(f[i], f[i + 1], f[i + 2]).normalized();
            ay = new Vec3(f[i + 3], f[i + 4], f[i + 5]).normalized();
            az = new Vec3(f[i + 6], f[i + 7], f[i + 8]).normalized();
            o = new Vec3(f[i + 9], f[i + 10], f[i + 11]);
        }

        Vec3 toLocal(Vec3 p) {
            Vec3 d = p.sub(o);
            return new Vec3(d.dot(ax), d.dot(ay), d.dot(az));
        }

        Vec3 toWorld(Vec3 l) {
            return o.add(ax.mul(l.x())).add(ay.mul(l.y())).add(az.mul(l.z()));
        }

        Vec3 dirToLocal(Vec3 d) {
            return new Vec3(d.dot(ax), d.dot(ay), d.dot(az));
        }

        Vec3 dirToWorld(Vec3 l) {
            return ax.mul(l.x()).add(ay.mul(l.y())).add(az.mul(l.z()));
        }

        void boundsFromLocalExtents(double ex, double ey, double ez) {
            double hx = Math.abs(ax.x()) * ex + Math.abs(ay.x()) * ey + Math.abs(az.x()) * ez;
            double hy = Math.abs(ax.y()) * ex + Math.abs(ay.y()) * ey + Math.abs(az.y()) * ez;
            double hz = Math.abs(ax.z()) * ex + Math.abs(ay.z()) * ey + Math.abs(az.z()) * ez;
            minX = o.x() - hx; maxX = o.x() + hx;
            minY = o.y() - hy; maxY = o.y() + hy;
            minZ = o.z() - hz; maxZ = o.z() + hz;
        }
    }

    static final class Box extends Oriented {
        final double hx, hy, hz;

        Box(double[] f, int i) {
            super(f, i);
            hx = f[i + 12] / 2;
            hy = f[i + 13] / 2;
            hz = f[i + 14] / 2;
            boundsFromLocalExtents(hx, hy, hz);
        }

        @Override Vec3 closest(Vec3 p) {
            Vec3 l = toLocal(p);
            return toWorld(new Vec3(clamp(l.x(), -hx, hx), clamp(l.y(), -hy, hy), clamp(l.z(), -hz, hz)));
        }

        @Override Vec3 insideNormal(Vec3 p) {
            Vec3 l = toLocal(p);
            double dx = hx - Math.abs(l.x()), dy = hy - Math.abs(l.y()), dz = hz - Math.abs(l.z());
            Vec3 n;
            if (dy <= dx && dy <= dz) n = new Vec3(0, Math.signum(l.y()) == 0 ? 1 : Math.signum(l.y()), 0);
            else if (dx <= dz) n = new Vec3(Math.signum(l.x()) == 0 ? 1 : Math.signum(l.x()), 0, 0);
            else n = new Vec3(0, 0, Math.signum(l.z()) == 0 ? 1 : Math.signum(l.z()));
            return dirToWorld(n);
        }

        /** Penetration depth along insideNormal for an inside point. */
        double insideDepth(Vec3 p) {
            Vec3 l = toLocal(p);
            return Math.min(hy - Math.abs(l.y()), Math.min(hx - Math.abs(l.x()), hz - Math.abs(l.z())));
        }

        @Override double ray(Vec3 origin, Vec3 dir, double max) {
            Vec3 lo = toLocal(origin), ld = dirToLocal(dir);
            double t0 = 0, t1 = max;
            double[] os = {lo.x(), lo.y(), lo.z()}, ds = {ld.x(), ld.y(), ld.z()}, hs = {hx, hy, hz};
            for (int a = 0; a < 3; a++) {
                if (Math.abs(ds[a]) < 1e-12) {
                    if (os[a] < -hs[a] || os[a] > hs[a]) return -1;
                } else {
                    double ta = (-hs[a] - os[a]) / ds[a], tb = (hs[a] - os[a]) / ds[a];
                    if (ta > tb) { double t = ta; ta = tb; tb = t; }
                    t0 = Math.max(t0, ta);
                    t1 = Math.min(t1, tb);
                    if (t0 > t1) return -1;
                }
            }
            return t0;
        }
    }

    static final class Cylinder extends Oriented {
        final double r, hh;

        Cylinder(double[] f, int i) {
            super(f, i);
            r = f[i + 12];
            hh = f[i + 13] / 2;
            boundsFromLocalExtents(r, hh, r);
        }

        @Override Vec3 closest(Vec3 p) {
            Vec3 l = toLocal(p);
            double rl = Math.sqrt(l.x() * l.x() + l.z() * l.z());
            double s = rl > r ? r / rl : 1;
            return toWorld(new Vec3(l.x() * s, clamp(l.y(), -hh, hh), l.z() * s));
        }

        @Override Vec3 insideNormal(Vec3 p) {
            Vec3 l = toLocal(p);
            double rl = Math.sqrt(l.x() * l.x() + l.z() * l.z());
            double side = r - rl, cap = hh - Math.abs(l.y());
            if (cap < side) return dirToWorld(new Vec3(0, l.y() >= 0 ? 1 : -1, 0));
            if (rl < 1e-9) return dirToWorld(new Vec3(1, 0, 0));
            return dirToWorld(new Vec3(l.x() / rl, 0, l.z() / rl));
        }

        double insideDepth(Vec3 p) {
            Vec3 l = toLocal(p);
            double rl = Math.sqrt(l.x() * l.x() + l.z() * l.z());
            return Math.min(r - rl, hh - Math.abs(l.y()));
        }

        @Override double ray(Vec3 origin, Vec3 dir, double max) {
            Vec3 lo = toLocal(origin), ld = dirToLocal(dir);
            double best = -1;
            // side
            double a = ld.x() * ld.x() + ld.z() * ld.z();
            double b = 2 * (lo.x() * ld.x() + lo.z() * ld.z());
            double c = lo.x() * lo.x() + lo.z() * lo.z() - r * r;
            if (c <= 0 && Math.abs(lo.y()) <= hh) return 0; // starts inside
            if (a > 1e-12) {
                double disc = b * b - 4 * a * c;
                if (disc >= 0) {
                    double t = (-b - Math.sqrt(disc)) / (2 * a);
                    if (t >= 0 && t <= max && Math.abs(lo.y() + ld.y() * t) <= hh) best = t;
                }
            }
            // caps
            if (Math.abs(ld.y()) > 1e-12) {
                for (double capY : new double[] {-hh, hh}) {
                    double t = (capY - lo.y()) / ld.y();
                    if (t >= 0 && t <= max) {
                        double x = lo.x() + ld.x() * t, z = lo.z() + ld.z() * t;
                        if (x * x + z * z <= r * r && (best < 0 || t < best)) best = t;
                    }
                }
            }
            return best;
        }
    }

    static final class Sphere extends Shape {
        final Vec3 c;
        final double r;

        Sphere(Vec3 c, double r) {
            this.c = c;
            this.r = r;
            minX = c.x() - r; maxX = c.x() + r; minY = c.y() - r; maxY = c.y() + r; minZ = c.z() - r; maxZ = c.z() + r;
        }

        @Override Vec3 closest(Vec3 p) {
            Vec3 d = p.sub(c);
            double l = d.length();
            return l <= r ? p : c.add(d.mul(r / l));
        }

        @Override Vec3 insideNormal(Vec3 p) {
            Vec3 d = p.sub(c);
            return d.lengthSq() < 1e-12 ? Vec3.UP : d.normalized();
        }

        @Override double ray(Vec3 o, Vec3 dir, double max) {
            Vec3 oc = o.sub(c);
            double b = oc.dot(dir), cc = oc.lengthSq() - r * r;
            if (cc <= 0) return 0;
            double disc = b * b - cc;
            if (disc < 0) return -1;
            double t = -b - Math.sqrt(disc);
            return t >= 0 && t <= max ? t : -1;
        }
    }

    static final class Capsule extends Oriented {
        final double r, half;

        Capsule(double[] f, int i) {
            super(f, i);
            r = f[i + 12];
            half = Math.max(0, f[i + 13] / 2 - r);
            boundsFromLocalExtents(r, half + r, r);
        }

        @Override Vec3 closest(Vec3 p) {
            Vec3 l = toLocal(p);
            Vec3 axisPt = new Vec3(0, clamp(l.y(), -half, half), 0);
            Vec3 d = l.sub(axisPt);
            double len = d.length();
            return toWorld(len <= r ? l : axisPt.add(d.mul(r / len)));
        }

        @Override Vec3 insideNormal(Vec3 p) {
            Vec3 l = toLocal(p);
            Vec3 d = l.sub(new Vec3(0, clamp(l.y(), -half, half), 0));
            return d.lengthSq() < 1e-12 ? ax : dirToWorld(d.normalized());
        }

        @Override double ray(Vec3 origin, Vec3 dir, double max) {
            // conservative: march in 5 cm steps (capsules are absent from the shipped maps)
            for (double t = 0; t <= max; t += 0.05) {
                Vec3 p = origin.add(dir.mul(t));
                if (closest(p).distanceSq(p) < 1e-6) return t;
            }
            return -1;
        }
    }

    /** Triangle; one-sided triangles belong to closed hulls (outward normal), two-sided ones to trimesh soup. */
    static final class Tri extends Shape {
        final Vec3 a, b, c, n;
        final boolean twoSided;

        Tri(Vec3 a, Vec3 b, Vec3 c, boolean twoSided) {
            this.a = a;
            this.b = b;
            this.c = c;
            this.twoSided = twoSided;
            Vec3 nn = b.sub(a).cross(c.sub(a));
            n = nn.lengthSq() < 1e-18 ? Vec3.UP : nn.normalized();
            minX = Math.min(a.x(), Math.min(b.x(), c.x())); maxX = Math.max(a.x(), Math.max(b.x(), c.x()));
            minY = Math.min(a.y(), Math.min(b.y(), c.y())); maxY = Math.max(a.y(), Math.max(b.y(), c.y()));
            minZ = Math.min(a.z(), Math.min(b.z(), c.z())); maxZ = Math.max(a.z(), Math.max(b.z(), c.z()));
        }

        @Override Vec3 closest(Vec3 p) {
            return closestOnTriangle(p, a, b, c);
        }

        @Override Vec3 insideNormal(Vec3 p) {
            if (twoSided && p.sub(a).dot(n) < 0) return n.neg();
            return n;
        }

        @Override double ray(Vec3 o, Vec3 dir, double max) {
            Vec3 e1 = b.sub(a), e2 = c.sub(a);
            Vec3 pv = dir.cross(e2);
            double det = e1.dot(pv);
            if (Math.abs(det) < 1e-12) return -1;
            double inv = 1 / det;
            Vec3 tv = o.sub(a);
            double u = tv.dot(pv) * inv;
            if (u < 0 || u > 1) return -1;
            Vec3 qv = tv.cross(e1);
            double v = dir.dot(qv) * inv;
            if (v < 0 || u + v > 1) return -1;
            double t = e2.dot(qv) * inv;
            return t >= 0 && t <= max ? t : -1;
        }
    }

    // =========================================================== world

    private final List<Shape> shapes = new ArrayList<>();
    private final Map<Long, List<Shape>> grid = new HashMap<>();
    private static final double CELL = 4.0;
    public final String mapId;

    private PhysicsWorld(String mapId) {
        this.mapId = mapId;
    }

    public int shapeCount() {
        return shapes.size();
    }

    public static PhysicsWorld load(AssetSource src, String mapId) {
        return fromJson(mapId, Json.parseObject(src.readText("maps/" + mapId + "_physics.json")));
    }

    public static PhysicsWorld fromJson(String mapId, Map<String, Object> j) {
        PhysicsWorld w = new PhysicsWorld(mapId);
        double[] boxes = Json.doubles(j.get("boxes"));
        for (int i = 0; i + 15 <= boxes.length; i += 15) w.add(new Box(boxes, i));
        double[] cyl = Json.doubles(j.get("cylinders"));
        for (int i = 0; i + 14 <= cyl.length; i += 14) w.add(new Cylinder(cyl, i));
        double[] sph = Json.doubles(j.get("spheres"));
        for (int i = 0; i + 4 <= sph.length; i += 4) w.add(new Sphere(new Vec3(sph[i], sph[i + 1], sph[i + 2]), sph[i + 3]));
        double[] caps = Json.doubles(j.get("capsules"));
        for (int i = 0; i + 14 <= caps.length; i += 14) w.add(new Capsule(caps, i));
        for (Object hull : Json.list(j, "convex")) w.addConvex(Json.doubles(hull));
        double[] tri = Json.doubles(j.get("trimesh"));
        for (int i = 0; i + 9 <= tri.length; i += 9) {
            w.add(new Tri(new Vec3(tri[i], tri[i + 1], tri[i + 2]), new Vec3(tri[i + 3], tri[i + 4], tri[i + 5]),
                    new Vec3(tri[i + 6], tri[i + 7], tri[i + 8]), true));
        }
        return w;
    }

    private void add(Shape s) {
        shapes.add(s);
        int x0 = (int) Math.floor(s.minX / CELL), x1 = (int) Math.floor(s.maxX / CELL);
        int z0 = (int) Math.floor(s.minZ / CELL), z1 = (int) Math.floor(s.maxZ / CELL);
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) grid.computeIfAbsent(key(x, z), k -> new ArrayList<>()).add(s);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    /** Builds the hull of a convex point cloud as outward-facing triangles. */
    private void addConvex(double[] pts) {
        int n = pts.length / 3;
        if (n < 4) return;
        Vec3[] p = new Vec3[n];
        Vec3 centroid = Vec3.ZERO;
        for (int i = 0; i < n; i++) {
            p[i] = new Vec3(pts[i * 3], pts[i * 3 + 1], pts[i * 3 + 2]);
            centroid = centroid.add(p[i]);
        }
        centroid = centroid.mul(1.0 / n);
        List<Vec3[]> faces = new ArrayList<>();
        List<Vec3> planes = new ArrayList<>();
        for (int i = 0; i < n; i++)
            for (int j = i + 1; j < n; j++)
                for (int k = j + 1; k < n; k++) {
                    Vec3 nn = p[j].sub(p[i]).cross(p[k].sub(p[i]));
                    if (nn.lengthSq() < 1e-12) continue;
                    nn = nn.normalized();
                    if (p[i].sub(centroid).dot(nn) < 0) nn = nn.neg();
                    double d = nn.dot(p[i]);
                    boolean outside = false;
                    for (Vec3 q : p) if (nn.dot(q) > d + 1e-4) { outside = true; break; }
                    if (outside) continue;
                    boolean dup = false;
                    for (Vec3 pl : planes) if (pl.distanceSq(nn) < 1e-8) { dup = true; break; }
                    if (dup) continue;
                    planes.add(nn);
                    // gather coplanar points, sort around their centroid, fan triangulate
                    List<Vec3> onPlane = new ArrayList<>();
                    for (Vec3 q : p) if (Math.abs(nn.dot(q) - d) < 1e-4) onPlane.add(q);
                    Vec3 fc = Vec3.ZERO;
                    for (Vec3 q : onPlane) fc = fc.add(q);
                    fc = fc.mul(1.0 / onPlane.size());
                    Vec3 u = onPlane.get(0).sub(fc).normalized();
                    if (u.lengthSq() < 1e-12) continue;
                    Vec3 v = nn.cross(u);
                    final Vec3 fcF = fc;
                    onPlane.sort((q1, q2) -> Double.compare(
                            Math.atan2(q1.sub(fcF).dot(v), q1.sub(fcF).dot(u)),
                            Math.atan2(q2.sub(fcF).dot(v), q2.sub(fcF).dot(u))));
                    for (int t = 1; t + 1 < onPlane.size(); t++) faces.add(new Vec3[] {onPlane.get(0), onPlane.get(t), onPlane.get(t + 1)});
                }
        for (Vec3[] f : faces) {
            Tri t = new Tri(f[0], f[1], f[2], false);
            if (t.n.dot(f[0].sub(centroid)) < 0) t = new Tri(f[0], f[2], f[1], false);
            add(t);
        }
    }

    private List<Shape> query(double minX, double minZ, double maxX, double maxZ) {
        int x0 = (int) Math.floor(minX / CELL), x1 = (int) Math.floor(maxX / CELL);
        int z0 = (int) Math.floor(minZ / CELL), z1 = (int) Math.floor(maxZ / CELL);
        if (x0 == x1 && z0 == z1) return grid.getOrDefault(key(x0, z0), List.of());
        java.util.LinkedHashSet<Shape> set = new java.util.LinkedHashSet<>();
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                List<Shape> l = grid.get(key(x, z));
                if (l != null) set.addAll(l);
            }
        return new ArrayList<>(set);
    }

    // =========================================================== queries

    /** Distance to the first hit along {@code dir} (normalized) within {@code max}, or -1. */
    public double raycast(Vec3 origin, Vec3 dir, double max) {
        Vec3 end = origin.add(dir.mul(max));
        List<Shape> cand;
        if (Math.abs(dir.x()) < 1e-9 && Math.abs(dir.z()) < 1e-9) {
            cand = query(origin.x(), origin.z(), origin.x(), origin.z());
        } else if (max < 64) {
            cand = query(Math.min(origin.x(), end.x()), Math.min(origin.z(), end.z()), Math.max(origin.x(), end.x()),
                    Math.max(origin.z(), end.z()));
        } else {
            cand = shapes;
        }
        double best = -1;
        for (Shape s : cand) {
            // cheap AABB reject
            if (!segmentHitsAabb(origin, end, s)) continue;
            double t = s.ray(origin, dir, best < 0 ? max : best);
            if (t >= 0 && (best < 0 || t < best)) best = t;
        }
        return best;
    }

    private static boolean segmentHitsAabb(Vec3 a, Vec3 b, Shape s) {
        double t0 = 0, t1 = 1;
        double[] o = {a.x(), a.y(), a.z()}, d = {b.x() - a.x(), b.y() - a.y(), b.z() - a.z()};
        double[] mn = {s.minX - 1e-4, s.minY - 1e-4, s.minZ - 1e-4}, mx = {s.maxX + 1e-4, s.maxY + 1e-4, s.maxZ + 1e-4};
        for (int i = 0; i < 3; i++) {
            if (Math.abs(d[i]) < 1e-12) {
                if (o[i] < mn[i] || o[i] > mx[i]) return false;
            } else {
                double ta = (mn[i] - o[i]) / d[i], tb = (mx[i] - o[i]) / d[i];
                if (ta > tb) { double t = ta; ta = tb; tb = t; }
                t0 = Math.max(t0, ta);
                t1 = Math.min(t1, tb);
                if (t0 > t1) return false;
            }
        }
        return true;
    }

    public boolean lineOfSight(Vec3 a, Vec3 b) {
        Vec3 d = b.sub(a);
        double len = d.length();
        if (len < 1e-6) return true;
        double t = raycast(a, d.mul(1 / len), len);
        return t < 0 || t >= len - 1e-3;
    }

    /** Result of {@link #resolveCapsule}. */
    public static final class Resolve {
        public Vec3 feet;
        public boolean onFloor;
        public boolean hitCeiling;
        public Vec3 floorNormal = Vec3.UP;
        public final List<Vec3> normals = new ArrayList<>();
    }

    /**
     * Pushes a vertical capsule (feet position, radius, total height) out of the world.
     * {@code floorCos} = cosine of the maximum walkable slope.
     */
    public Resolve resolveCapsule(Vec3 feet, double radius, double height, double floorCos) {
        Resolve res = new Resolve();
        Vec3 pos = feet;
        double half = Math.max(0, height / 2 - radius);
        for (int iter = 0; iter < 4; iter++) {
            boolean moved = false;
            Vec3 center = pos.add(0, height / 2, 0);
            Vec3 segA = center.add(0, -half, 0), segB = center.add(0, half, 0);
            List<Shape> cand = query(pos.x() - radius - 0.1, pos.z() - radius - 0.1, pos.x() + radius + 0.1, pos.z() + radius + 0.1);
            for (Shape s : cand) {
                if (s.maxY < pos.y() - 0.05 || s.minY > pos.y() + height + 0.05) continue;
                if (s.maxX < pos.x() - radius - 0.05 || s.minX > pos.x() + radius + 0.05) continue;
                if (s.maxZ < pos.z() - radius - 0.05 || s.minZ > pos.z() + radius + 0.05) continue;
                // alternating closest points between segment and convex shape
                Vec3 sp = closestOnSegment(s.center(), segA, segB);
                Vec3 q = s.closest(sp);
                for (int k = 0; k < 4; k++) {
                    Vec3 sp2 = closestOnSegment(q, segA, segB);
                    Vec3 q2 = s.closest(sp2);
                    if (sp2.distanceSq(sp) < 1e-10 && q2.distanceSq(q) < 1e-10) break;
                    sp = sp2;
                    q = q2;
                }
                Vec3 delta = sp.sub(q);
                double dist = delta.length();
                Vec3 n;
                double depth;
                if (dist < 1e-6) {
                    n = s.insideNormal(sp);
                    double inside = s instanceof Box b ? b.insideDepth(sp) : s instanceof Cylinder c ? c.insideDepth(sp) : 0;
                    depth = radius + Math.max(0, inside);
                } else {
                    n = delta.mul(1 / dist);
                    if (s instanceof Tri t && !t.twoSided && n.dot(t.n) < 0) {
                        // behind a hull face: we are inside the hull, push out through this face
                        n = t.n;
                        depth = radius + dist;
                    } else {
                        depth = radius - dist;
                    }
                }
                if (depth <= 1e-5) continue;
                pos = pos.add(n.mul(depth + 1e-4));
                segA = segA.add(n.mul(depth + 1e-4));
                segB = segB.add(n.mul(depth + 1e-4));
                res.normals.add(n);
                if (n.y() >= floorCos) {
                    res.onFloor = true;
                    res.floorNormal = n;
                }
                if (n.y() < -0.7) res.hitCeiling = true;
                moved = true;
            }
            if (!moved) break;
        }
        res.feet = pos;
        return res;
    }

    // =========================================================== geometry helpers

    static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    static Vec3 closestOnSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.sub(a);
        double l2 = ab.lengthSq();
        if (l2 < 1e-12) return a;
        double t = clamp(p.sub(a).dot(ab) / l2, 0, 1);
        return a.add(ab.mul(t));
    }

    /** Ericson, Real-Time Collision Detection §5.1.5. */
    static Vec3 closestOnTriangle(Vec3 p, Vec3 a, Vec3 b, Vec3 c) {
        Vec3 ab = b.sub(a), ac = c.sub(a), ap = p.sub(a);
        double d1 = ab.dot(ap), d2 = ac.dot(ap);
        if (d1 <= 0 && d2 <= 0) return a;
        Vec3 bp = p.sub(b);
        double d3 = ab.dot(bp), d4 = ac.dot(bp);
        if (d3 >= 0 && d4 <= d3) return b;
        double vc = d1 * d4 - d3 * d2;
        if (vc <= 0 && d1 >= 0 && d3 <= 0) return a.add(ab.mul(d1 / (d1 - d3)));
        Vec3 cp = p.sub(c);
        double d5 = ab.dot(cp), d6 = ac.dot(cp);
        if (d6 >= 0 && d5 <= d6) return c;
        double vb = d5 * d2 - d1 * d6;
        if (vb <= 0 && d2 >= 0 && d6 <= 0) return a.add(ac.mul(d2 / (d2 - d6)));
        double va = d3 * d6 - d5 * d4;
        if (va <= 0 && (d4 - d3) >= 0 && (d5 - d6) >= 0) {
            return b.add(c.sub(b).mul((d4 - d3) / ((d4 - d3) + (d5 - d6))));
        }
        double denom = 1 / (va + vb + vc);
        double v = vb * denom, w = vc * denom;
        return a.add(ab.mul(v)).add(ac.mul(w));
    }
}
