package dev.falloutforecast.mc.core.net;

import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Vec3;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Variant ↔ JSON mapping of spec-full §7 (tagged objects {@code {"_t":tag,"v":payload}}). */
public final class JsonVariant {
    private JsonVariant() {}

    // =========================================================== JSON → Variant

    /** Converts a parsed JSON value (from {@link Json#parse}) into the Variant model of {@link V}. */
    public static Object fromJson(Object j) {
        if (j == null || j instanceof Boolean || j instanceof String) return j;
        if (j instanceof Long || j instanceof Double) return j;
        if (j instanceof Number n) return n.doubleValue();
        if (j instanceof List<?> l) {
            V.GArray a = new V.GArray();
            for (Object x : l) a.add(fromJson(x));
            return a;
        }
        if (j instanceof Map<?, ?> m) {
            Object tag = m.get("_t");
            if (tag instanceof String t && m.size() == 2 && m.containsKey("v")) return tagged(t, m.get("v"));
            V.GDict d = new V.GDict();
            for (Map.Entry<?, ?> e : m.entrySet()) d.put(e.getKey(), fromJson(e.getValue()));
            return d;
        }
        throw new IllegalArgumentException("unexpected JSON value " + j);
    }

    private static Object tagged(String t, Object v) {
        switch (t) {
            case "i64": return Long.parseLong((String) v);
            case "i": return V.asLong(v);
            case "f": {
                if (v instanceof String s) {
                    return switch (s) {
                        case "NaN" -> Double.NaN;
                        case "Inf" -> Double.POSITIVE_INFINITY;
                        case "-Inf" -> Double.NEGATIVE_INFINITY;
                        default -> Double.parseDouble(s);
                    };
                }
                return V.asDouble(v);
            }
            case "v3": {
                double[] c = Json.doubles(v);
                return new Vec3(c[0], c[1], c[2]);
            }
            case "v2": return new V.Compound(V.VECTOR2, Json.doubles(v));
            case "v2i": return new V.Compound(V.VECTOR2I, Json.doubles(v));
            case "rect2": return new V.Compound(V.RECT2, Json.doubles(v));
            case "rect2i": return new V.Compound(V.RECT2I, Json.doubles(v));
            case "v3i": return new V.Compound(V.VECTOR3I, Json.doubles(v));
            case "v4": return new V.Compound(V.VECTOR4, Json.doubles(v));
            case "v4i": return new V.Compound(V.VECTOR4I, Json.doubles(v));
            case "plane": return new V.Compound(V.PLANE, Json.doubles(v));
            case "quat": return new V.Compound(V.QUATERNION, Json.doubles(v));
            case "xform2d": return new V.Compound(V.TRANSFORM2D, flatten(v));
            case "aabb": return new V.Compound(V.AABB, flatten(v));
            case "basis": return new V.Compound(V.BASIS, flatten(v));
            case "proj": return new V.Compound(V.PROJECTION, flatten(v));
            case "xform3d": {
                List<Object> cols = Json.asList(v);
                return new V.Transform3D(vec(cols.get(0)), vec(cols.get(1)), vec(cols.get(2)), vec(cols.get(3)));
            }
            case "color": {
                double[] c = Json.doubles(v);
                return new V.Color(c[0], c[1], c[2], c.length > 3 ? c[3] : 1.0);
            }
            case "sn": return new V.StringName((String) v);
            case "np": return new V.NodePath((String) v);
            case "dict": {
                V.GDict d = new V.GDict();
                for (Object pair : Json.asList(v)) {
                    List<Object> kv = Json.asList(pair);
                    Object key = fromJson(kv.get(0));
                    if (key instanceof Double dd && dd == Math.rint(dd) && Math.abs(dd) < 9.007199254740991E15) key = dd.longValue();
                    d.put(key, fromJson(kv.get(1)));
                }
                return d;
            }
            case "bytes": return new V.Packed(V.PACKED_BYTE_ARRAY, Base64.getDecoder().decode((String) v));
            case "pi32": {
                List<Object> l = Json.asList(v);
                int[] out = new int[l.size()];
                for (int i = 0; i < out.length; i++) out[i] = (int) V.asLong(l.get(i));
                return new V.Packed(V.PACKED_INT32_ARRAY, out);
            }
            case "pi64": {
                List<Object> l = Json.asList(v);
                long[] out = new long[l.size()];
                for (int i = 0; i < out.length; i++) out[i] = l.get(i) instanceof String s ? Long.parseLong(s) : V.asLong(l.get(i));
                return new V.Packed(V.PACKED_INT64_ARRAY, out);
            }
            case "pf32": return new V.Packed(V.PACKED_FLOAT32_ARRAY, Json.floats(v));
            case "pf64": return new V.Packed(V.PACKED_FLOAT64_ARRAY, Json.doubles(v));
            case "pstr": {
                List<Object> l = Json.asList(v);
                String[] out = new String[l.size()];
                for (int i = 0; i < out.length; i++) out[i] = (String) l.get(i);
                return new V.Packed(V.PACKED_STRING_ARRAY, out);
            }
            case "pv2": return new V.Packed(V.PACKED_VECTOR2_ARRAY, flattenF(v));
            case "pv3": return new V.Packed(V.PACKED_VECTOR3_ARRAY, flattenF(v));
            case "pcol": return new V.Packed(V.PACKED_COLOR_ARRAY, flattenF(v));
            case "pv4": return new V.Packed(V.PACKED_VECTOR4_ARRAY, flattenF(v));
            default:
                // Unknown tag: keep as a plain dictionary so nothing is lost.
                V.GDict d = new V.GDict();
                d.put("_t", t);
                d.put("v", fromJson(v));
                return d;
        }
    }

    private static Vec3 vec(Object o) {
        double[] c = Json.doubles(o);
        return new Vec3(c[0], c[1], c[2]);
    }

    private static double[] flatten(Object v) {
        List<Double> out = new ArrayList<>();
        for (Object inner : Json.asList(v)) for (double d : Json.doubles(inner)) out.add(d);
        double[] r = new double[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    private static float[] flattenF(Object v) {
        double[] d = flatten(v);
        float[] f = new float[d.length];
        for (int i = 0; i < d.length; i++) f[i] = (float) d[i];
        return f;
    }

    // =========================================================== Variant → JSON

    /** Converts a Variant into a JSON-writable value (Map/List/primitive) per spec-full §7. */
    public static Object toJson(Object v) {
        if (v == null || v instanceof Boolean || v instanceof String) return v;
        if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
            long l = ((Number) v).longValue();
            if (Math.abs(l) > 9007199254740991L) return tag("i64", Long.toString(l));
            return l;
        }
        if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d)) return tag("f", "NaN");
            if (Double.isInfinite(d)) return tag("f", d > 0 ? "Inf" : "-Inf");
            return d;
        }
        if (v instanceof Vec3 p) return tag("v3", List.of(p.x(), p.y(), p.z()));
        if (v instanceof V.Color c) return tag("color", List.of(c.r(), c.g(), c.b(), c.a()));
        if (v instanceof V.StringName s) return tag("sn", s.value());
        if (v instanceof V.NodePath n) return tag("np", n.path());
        if (v instanceof V.Transform3D t) {
            return tag("xform3d", List.of(l3(t.x()), l3(t.y()), l3(t.z()), l3(t.origin())));
        }
        if (v instanceof V.Compound k) {
            double[] c = k.c();
            return switch (k.type()) {
                case V.VECTOR2 -> tag("v2", flat(c));
                case V.VECTOR2I -> tag("v2i", flatInt(c));
                case V.RECT2 -> tag("rect2", flat(c));
                case V.RECT2I -> tag("rect2i", flatInt(c));
                case V.VECTOR3 -> tag("v3", flat(c));
                case V.VECTOR3I -> tag("v3i", flatInt(c));
                case V.VECTOR4 -> tag("v4", flat(c));
                case V.VECTOR4I -> tag("v4i", flatInt(c));
                case V.PLANE -> tag("plane", flat(c));
                case V.QUATERNION -> tag("quat", flat(c));
                case V.TRANSFORM2D -> tag("xform2d", group(c, 2));
                case V.AABB -> tag("aabb", group(c, 3));
                case V.BASIS -> tag("basis", group(c, 3));
                case V.PROJECTION -> tag("proj", group(c, 4));
                default -> null;
            };
        }
        if (v instanceof V.Packed p) {
            return switch (p.type()) {
                case V.PACKED_BYTE_ARRAY -> tag("bytes", Base64.getEncoder().encodeToString(p.bytes()));
                case V.PACKED_INT32_ARRAY -> {
                    List<Object> l = new ArrayList<>();
                    for (int x : p.ints()) l.add((long) x);
                    yield tag("pi32", l);
                }
                case V.PACKED_INT64_ARRAY -> {
                    List<Object> l = new ArrayList<>();
                    for (long x : p.longs()) l.add(x);
                    yield tag("pi64", l);
                }
                case V.PACKED_FLOAT32_ARRAY -> {
                    List<Object> l = new ArrayList<>();
                    for (float x : p.floats()) l.add((double) x);
                    yield tag("pf32", l);
                }
                case V.PACKED_FLOAT64_ARRAY -> {
                    List<Object> l = new ArrayList<>();
                    for (double x : p.doubles()) l.add(x);
                    yield tag("pf64", l);
                }
                case V.PACKED_STRING_ARRAY -> tag("pstr", List.of(p.strings()));
                case V.PACKED_VECTOR2_ARRAY -> tag("pv2", groupF(p.floats(), 2));
                case V.PACKED_VECTOR3_ARRAY -> tag("pv3", groupF(p.floats(), 3));
                case V.PACKED_COLOR_ARRAY -> tag("pcol", groupF(p.floats(), 4));
                case V.PACKED_VECTOR4_ARRAY -> tag("pv4", groupF(p.floats(), 4));
                default -> null;
            };
        }
        if (v instanceof Map<?, ?> m) {
            boolean plain = true;
            for (Object k : m.keySet()) {
                if (!(k instanceof String s) || s.equals("_t")) {
                    plain = false;
                    break;
                }
            }
            if (plain) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : m.entrySet()) out.put((String) e.getKey(), toJson(e.getValue()));
                return out;
            }
            List<Object> pairs = new ArrayList<>();
            for (Map.Entry<?, ?> e : m.entrySet()) pairs.add(List.of(toJsonKey(e.getKey()), toJsonNullable(e.getValue())));
            return tag("dict", pairs);
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object x : l) out.add(toJson(x));
            return out;
        }
        throw new IllegalArgumentException("cannot map " + v.getClass().getName());
    }

    private static Object toJsonKey(Object k) {
        return toJson(k);
    }

    private static Object toJsonNullable(Object v) {
        return toJson(v);
    }

    private static Map<String, Object> tag(String t, Object payload) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("_t", t);
        m.put("v", payload);
        return m;
    }

    private static List<Object> l3(Vec3 v) {
        return List.of(v.x(), v.y(), v.z());
    }

    private static List<Object> flat(double[] c) {
        List<Object> l = new ArrayList<>();
        for (double d : c) l.add(d);
        return l;
    }

    private static List<Object> flatInt(double[] c) {
        List<Object> l = new ArrayList<>();
        for (double d : c) l.add((long) d);
        return l;
    }

    private static List<Object> group(double[] c, int w) {
        List<Object> outer = new ArrayList<>();
        for (int i = 0; i < c.length; i += w) {
            List<Object> inner = new ArrayList<>();
            for (int j = 0; j < w; j++) inner.add(c[i + j]);
            outer.add(inner);
        }
        return outer;
    }

    private static List<Object> groupF(float[] c, int w) {
        List<Object> outer = new ArrayList<>();
        for (int i = 0; i < c.length; i += w) {
            List<Object> inner = new ArrayList<>();
            for (int j = 0; j < w; j++) inner.add((double) c[i + j]);
            outer.add(inner);
        }
        return outer;
    }
}
