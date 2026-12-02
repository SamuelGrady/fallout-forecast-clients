package dev.falloutforecast.mc.core.net;

import dev.falloutforecast.mc.core.math.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Godot Variant value model used by both wire encodings.
 *
 * <p>Java mapping:
 * <ul>
 *   <li>NIL → {@code null}, BOOL → {@link Boolean}, INT → {@link Long}, FLOAT → {@link Double}</li>
 *   <li>STRING → {@link String}, STRING_NAME → {@link StringName}, NODE_PATH → {@link NodePath}</li>
 *   <li>VECTOR3 → {@link Vec3}, COLOR → {@link Color}, TRANSFORM3D → {@link Transform3D}</li>
 *   <li>other math types → {@link Compound} (components in the JSON flattening order)</li>
 *   <li>ARRAY → {@link GArray} (a {@link List} that remembers its typed-array header)</li>
 *   <li>DICTIONARY → {@link GDict} (insertion-ordered map with arbitrary Variant keys)</li>
 *   <li>PACKED_* arrays → {@link Packed}</li>
 * </ul>
 */
public final class V {
    private V() {}

    public static final int NIL = 0, BOOL = 1, INT = 2, FLOAT = 3, STRING = 4, VECTOR2 = 5, VECTOR2I = 6,
            RECT2 = 7, RECT2I = 8, VECTOR3 = 9, VECTOR3I = 10, TRANSFORM2D = 11, VECTOR4 = 12, VECTOR4I = 13,
            PLANE = 14, QUATERNION = 15, AABB = 16, BASIS = 17, TRANSFORM3D = 18, PROJECTION = 19, COLOR = 20,
            STRING_NAME = 21, NODE_PATH = 22, RID = 23, OBJECT = 24, CALLABLE = 25, SIGNAL = 26, DICTIONARY = 27,
            ARRAY = 28, PACKED_BYTE_ARRAY = 29, PACKED_INT32_ARRAY = 30, PACKED_INT64_ARRAY = 31,
            PACKED_FLOAT32_ARRAY = 32, PACKED_FLOAT64_ARRAY = 33, PACKED_STRING_ARRAY = 34,
            PACKED_VECTOR2_ARRAY = 35, PACKED_VECTOR3_ARRAY = 36, PACKED_COLOR_ARRAY = 37, PACKED_VECTOR4_ARRAY = 38;

    public record StringName(String value) {
        @Override public String toString() { return "&" + value; }
    }

    public record NodePath(String path) {
        @Override public String toString() { return "^" + path; }
    }

    public record Color(double r, double g, double b, double a) {
        public static Color hex(String hex) {
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            double r = Integer.parseInt(h.substring(0, 2), 16) / 255.0;
            double g = Integer.parseInt(h.substring(2, 4), 16) / 255.0;
            double b = Integer.parseInt(h.substring(4, 6), 16) / 255.0;
            double a = h.length() >= 8 ? Integer.parseInt(h.substring(6, 8), 16) / 255.0 : 1.0;
            return new Color(r, g, b, a);
        }

        public int argb() {
            return ((int) Math.round(clamp(a) * 255) << 24) | ((int) Math.round(clamp(r) * 255) << 16)
                    | ((int) Math.round(clamp(g) * 255) << 8) | (int) Math.round(clamp(b) * 255);
        }

        private static double clamp(double v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    }

    /** Basis columns x, y, z and origin, as in the JSON form. */
    public record Transform3D(Vec3 x, Vec3 y, Vec3 z, Vec3 origin) {
        public static Transform3D fromYaw(Vec3 origin, double yaw) {
            double c = Math.cos(yaw), s = Math.sin(yaw);
            return new Transform3D(new Vec3(c, 0, -s), new Vec3(0, 1, 0), new Vec3(s, 0, c), origin);
        }

        /** Yaw of the basis about +Y (Godot convention: forward is -Z). */
        public double yaw() {
            // -Z column is forward; facing (-sin y, 0, -cos y) == -z  =>  z = (sin y, 0, cos y)
            return Math.atan2(z.x(), z.z());
        }
    }

    /** Any other fixed-size math type. Components are kept in the JSON flattening order. */
    public record Compound(int type, double[] c) {
        @Override public boolean equals(Object o) {
            return o instanceof Compound k && k.type == type && Arrays.equals(k.c, c);
        }
        @Override public int hashCode() { return type * 31 + Arrays.hashCode(c); }
        @Override public String toString() { return "Compound" + type + Arrays.toString(c); }
    }

    /** A Godot Array. {@code typeKind} 0 untyped, 1 builtin ({@code typeId}), 2 class / 3 script ({@code typeName}). */
    public static final class GArray extends ArrayList<Object> {
        public int typeKind;
        public int typeId;
        public String typeName = "";

        public GArray() {}

        public GArray(List<?> items) {
            super(items);
        }

        public static GArray typed(int builtinType, List<?> items) {
            GArray a = new GArray(items);
            a.typeKind = 1;
            a.typeId = builtinType;
            return a;
        }

        public static GArray of(Object... items) {
            return new GArray(Arrays.asList(items));
        }
    }

    /** A Godot Dictionary with arbitrary Variant keys. Container type fields are kept for re-encoding. */
    public static final class GDict extends LinkedHashMap<Object, Object> {
        public int keyKind, keyId, valueKind, valueId;
        public String keyName = "", valueName = "";

        public GDict() {}

        public GDict(Map<?, ?> m) {
            super(m);
        }
    }

    /**
     * A packed array. {@code data} is a primitive array: byte[] (29), int[] (30), long[] (31), float[] (32, 35–38
     * flattened), double[] (33), String[] (34).
     */
    public record Packed(int type, Object data) {
        public int[] ints() { return (int[]) data; }
        public long[] longs() { return (long[]) data; }
        public float[] floats() { return (float[]) data; }
        public double[] doubles() { return (double[]) data; }
        public byte[] bytes() { return (byte[]) data; }
        public String[] strings() { return (String[]) data; }

        public int width() {
            return switch (type) {
                case PACKED_VECTOR2_ARRAY -> 2;
                case PACKED_VECTOR3_ARRAY -> 3;
                case PACKED_COLOR_ARRAY, PACKED_VECTOR4_ARRAY -> 4;
                default -> 1;
            };
        }

        public int count() {
            return switch (type) {
                case PACKED_BYTE_ARRAY -> bytes().length;
                case PACKED_INT32_ARRAY -> ints().length;
                case PACKED_INT64_ARRAY -> longs().length;
                case PACKED_FLOAT64_ARRAY -> doubles().length;
                case PACKED_STRING_ARRAY -> strings().length;
                default -> floats().length / width();
            };
        }

        public Vec3 vec3(int i) {
            float[] f = floats();
            return new Vec3(f[i * 3], f[i * 3 + 1], f[i * 3 + 2]);
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Packed p) || p.type != type) return false;
            return Arrays.deepEquals(new Object[] {data}, new Object[] {p.data});
        }

        @Override public int hashCode() { return type; }
    }

    // ------------------------------------------------------------ lenient readers for RPC args

    public static long asLong(Object o) {
        if (o instanceof Number n) return n instanceof Double || n instanceof Float ? Math.round(n.doubleValue()) : n.longValue();
        if (o instanceof Boolean b) return b ? 1 : 0;
        return 0;
    }

    public static int asInt(Object o) {
        return (int) asLong(o);
    }

    public static double asDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof Boolean b) return b ? 1 : 0;
        return 0;
    }

    public static float asFloat(Object o) {
        return (float) asDouble(o);
    }

    public static boolean asBool(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.doubleValue() != 0;
        return false;
    }

    public static String asString(Object o) {
        if (o == null) return "";
        if (o instanceof String s) return s;
        if (o instanceof StringName sn) return sn.value();
        if (o instanceof NodePath np) return np.path();
        return String.valueOf(o);
    }

    public static Vec3 asVec3(Object o) {
        if (o instanceof Vec3 v) return v;
        if (o instanceof Compound c && c.c.length >= 3) return new Vec3(c.c[0], c.c[1], c.c[2]);
        if (o instanceof List<?> l && l.size() >= 3) return new Vec3(asDouble(l.get(0)), asDouble(l.get(1)), asDouble(l.get(2)));
        return Vec3.ZERO;
    }

    public static Color asColor(Object o) {
        if (o instanceof Color c) return c;
        if (o instanceof String s && s.startsWith("#")) return Color.hex(s);
        return new Color(1, 1, 1, 1);
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object o) {
        if (o instanceof List) return (List<Object>) o;
        if (o instanceof Packed p) {
            List<Object> out = new ArrayList<>();
            switch (p.type) {
                case PACKED_INT32_ARRAY -> { for (int v : p.ints()) out.add((long) v); }
                case PACKED_INT64_ARRAY -> { for (long v : p.longs()) out.add(v); }
                case PACKED_FLOAT32_ARRAY -> { for (float v : p.floats()) out.add((double) v); }
                case PACKED_FLOAT64_ARRAY -> { for (double v : p.doubles()) out.add(v); }
                case PACKED_STRING_ARRAY -> out.addAll(Arrays.asList(p.strings()));
                case PACKED_VECTOR3_ARRAY -> { for (int i = 0; i < p.count(); i++) out.add(p.vec3(i)); }
                default -> {}
            }
            return out;
        }
        return new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    public static Map<Object, Object> asMap(Object o) {
        if (o instanceof Map) return (Map<Object, Object>) o;
        return new LinkedHashMap<>();
    }

    public static int[] asIntArray(Object o) {
        if (o instanceof Packed p && p.type == PACKED_INT32_ARRAY) return p.ints();
        List<Object> l = asList(o);
        int[] out = new int[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = asInt(l.get(i));
        return out;
    }

    public static float[] asFloatArray(Object o) {
        if (o instanceof Packed p && p.type == PACKED_FLOAT32_ARRAY) return p.floats();
        List<Object> l = asList(o);
        float[] out = new float[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = asFloat(l.get(i));
        return out;
    }

    public static Vec3[] asVec3Array(Object o) {
        if (o instanceof Packed p && p.type == PACKED_VECTOR3_ARRAY) {
            Vec3[] out = new Vec3[p.count()];
            for (int i = 0; i < out.length; i++) out[i] = p.vec3(i);
            return out;
        }
        List<Object> l = asList(o);
        Vec3[] out = new Vec3[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = asVec3(l.get(i));
        return out;
    }

    public static List<String> asStringList(Object o) {
        List<String> out = new ArrayList<>();
        for (Object x : asList(o)) out.add(asString(x));
        return out;
    }
}
