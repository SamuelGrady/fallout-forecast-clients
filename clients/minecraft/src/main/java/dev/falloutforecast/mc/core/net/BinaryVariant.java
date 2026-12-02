package dev.falloutforecast.mc.core.net;

import dev.falloutforecast.mc.core.math.Vec3;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Godot 4 {@code var_to_bytes}/{@code bytes_to_var} codec (objects disallowed), spec-full §9. */
public final class BinaryVariant {
    private BinaryVariant() {}

    private static final int FLAG_64 = 1 << 16;

    public static final class DecodeException extends RuntimeException {
        public DecodeException(String m) { super(m); }
    }

    // =========================================================== decode

    public static Object decode(ByteBuffer b) {
        need(b, 4);
        int header = b.getInt();
        int type = header & 0xFF;
        boolean wide = (header & FLAG_64) != 0;
        switch (type) {
            case V.NIL: return null;
            case V.BOOL: need(b, 4); return b.getInt() != 0;
            case V.INT:
                if (wide) { need(b, 8); return b.getLong(); }
                need(b, 4); return (long) b.getInt();
            case V.FLOAT:
                if (wide) { need(b, 8); return b.getDouble(); }
                need(b, 4); return (double) b.getFloat();
            case V.STRING: return str4(b);
            case V.STRING_NAME: return new V.StringName(str4(b));
            case V.VECTOR3: {
                double[] c = reals(b, 3, wide);
                return new Vec3(c[0], c[1], c[2]);
            }
            case V.VECTOR2: case V.RECT2: case V.TRANSFORM2D: case V.VECTOR4: case V.PLANE: case V.QUATERNION:
            case V.AABB: case V.PROJECTION:
                return new V.Compound(type, reals(b, compCount(type), wide));
            case V.VECTOR2I: case V.RECT2I: case V.VECTOR3I: case V.VECTOR4I: {
                int n = compCount(type);
                need(b, n * 4);
                double[] c = new double[n];
                for (int i = 0; i < n; i++) c[i] = b.getInt();
                return new V.Compound(type, c);
            }
            case V.BASIS: {
                double[] rm = reals(b, 9, wide);
                return new V.Compound(V.BASIS, rowMajorToColumns(rm));
            }
            case V.TRANSFORM3D: {
                double[] rm = reals(b, 12, wide);
                double[] col = rowMajorToColumns(rm);
                return new V.Transform3D(new Vec3(col[0], col[1], col[2]), new Vec3(col[3], col[4], col[5]),
                        new Vec3(col[6], col[7], col[8]), new Vec3(rm[9], rm[10], rm[11]));
            }
            case V.COLOR: {
                need(b, 16);
                return new V.Color(b.getFloat(), b.getFloat(), b.getFloat(), b.getFloat());
            }
            case V.NODE_PATH: return nodePath(b);
            case V.RID: need(b, 8); b.getLong(); return null;
            case V.OBJECT: case V.CALLABLE: case V.SIGNAL:
                throw new DecodeException("unsupported variant type " + type);
            case V.DICTIONARY: {
                V.GDict d = new V.GDict();
                d.keyKind = (header >> 16) & 3;
                d.valueKind = (header >> 18) & 3;
                if (d.keyKind == 1) { need(b, 4); d.keyId = b.getInt(); } else if (d.keyKind >= 2) d.keyName = str4(b);
                if (d.valueKind == 1) { need(b, 4); d.valueId = b.getInt(); } else if (d.valueKind >= 2) d.valueName = str4(b);
                need(b, 4);
                int count = b.getInt() & 0x7FFFFFFF;
                checkCount(b, count, 8);
                for (int i = 0; i < count; i++) {
                    Object k = decode(b);
                    Object v = decode(b);
                    d.put(k, v);
                }
                return d;
            }
            case V.ARRAY: {
                V.GArray a = new V.GArray();
                a.typeKind = (header >> 16) & 3;
                if (a.typeKind == 1) { need(b, 4); a.typeId = b.getInt(); } else if (a.typeKind >= 2) a.typeName = str4(b);
                need(b, 4);
                int count = b.getInt() & 0x7FFFFFFF;
                checkCount(b, count, 4);
                for (int i = 0; i < count; i++) a.add(decode(b));
                return a;
            }
            case V.PACKED_BYTE_ARRAY: {
                need(b, 4);
                int n = b.getInt();
                checkCount(b, n, 1);
                byte[] out = new byte[n];
                b.get(out);
                skipPad(b, n);
                return new V.Packed(type, out);
            }
            case V.PACKED_INT32_ARRAY: {
                int n = count(b, 4);
                int[] out = new int[n];
                for (int i = 0; i < n; i++) out[i] = b.getInt();
                return new V.Packed(type, out);
            }
            case V.PACKED_INT64_ARRAY: {
                int n = count(b, 8);
                long[] out = new long[n];
                for (int i = 0; i < n; i++) out[i] = b.getLong();
                return new V.Packed(type, out);
            }
            case V.PACKED_FLOAT32_ARRAY: {
                int n = count(b, 4);
                float[] out = new float[n];
                for (int i = 0; i < n; i++) out[i] = b.getFloat();
                return new V.Packed(type, out);
            }
            case V.PACKED_FLOAT64_ARRAY: {
                int n = count(b, 8);
                double[] out = new double[n];
                for (int i = 0; i < n; i++) out[i] = b.getDouble();
                return new V.Packed(type, out);
            }
            case V.PACKED_STRING_ARRAY: {
                need(b, 4);
                int n = b.getInt();
                checkCount(b, n, 4);
                String[] out = new String[n];
                for (int i = 0; i < n; i++) out[i] = str4(b);
                return new V.Packed(type, out);
            }
            case V.PACKED_VECTOR2_ARRAY: case V.PACKED_VECTOR3_ARRAY: case V.PACKED_COLOR_ARRAY: case V.PACKED_VECTOR4_ARRAY: {
                int w = type == V.PACKED_VECTOR2_ARRAY ? 2 : type == V.PACKED_VECTOR3_ARRAY ? 3 : 4;
                need(b, 4);
                int n = b.getInt();
                checkCount(b, n, 4 * w);
                float[] out = new float[n * w];
                for (int i = 0; i < out.length; i++) out[i] = b.getFloat();
                return new V.Packed(type, out);
            }
            default:
                throw new DecodeException("unknown variant type " + type);
        }
    }

    private static int compCount(int type) {
        return switch (type) {
            case V.VECTOR2, V.VECTOR2I -> 2;
            case V.VECTOR3, V.VECTOR3I -> 3;
            case V.RECT2, V.RECT2I, V.VECTOR4, V.VECTOR4I, V.PLANE, V.QUATERNION, V.COLOR -> 4;
            case V.TRANSFORM2D, V.AABB -> 6;
            case V.BASIS -> 9;
            case V.TRANSFORM3D -> 12;
            case V.PROJECTION -> 16;
            default -> 0;
        };
    }

    /** Basis row-major (x.x, y.x, z.x, x.y, …) → columns flattened (x.x, x.y, x.z, y.x, …). */
    private static double[] rowMajorToColumns(double[] rm) {
        double[] c = new double[9];
        for (int row = 0; row < 3; row++)
            for (int col = 0; col < 3; col++) c[col * 3 + row] = rm[row * 3 + col];
        return c;
    }

    private static double[] reals(ByteBuffer b, int n, boolean wide) {
        need(b, n * (wide ? 8 : 4));
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = wide ? b.getDouble() : b.getFloat();
        return out;
    }

    private static V.NodePath nodePath(ByteBuffer b) {
        need(b, 4);
        int nc = b.getInt();
        if ((nc & 0x80000000) == 0) throw new DecodeException("old-format NodePath");
        nc &= 0x7FFFFFFF;
        need(b, 8);
        int sc = b.getInt();
        int flags = b.getInt();
        StringBuilder sb = new StringBuilder();
        if ((flags & 1) != 0) sb.append('/');
        for (int i = 0; i < nc; i++) {
            if (i > 0) sb.append('/');
            sb.append(str4(b));
        }
        for (int i = 0; i < sc; i++) sb.append(':').append(str4(b));
        return new V.NodePath(sb.toString());
    }

    private static String str4(ByteBuffer b) {
        need(b, 4);
        int len = b.getInt();
        if (len < 0 || len > b.remaining()) throw new DecodeException("bad string length " + len);
        byte[] bytes = new byte[len];
        b.get(bytes);
        skipPad(b, len);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void skipPad(ByteBuffer b, int len) {
        int pad = (4 - (len & 3)) & 3;
        if (pad > b.remaining()) throw new DecodeException("missing padding");
        b.position(b.position() + pad);
    }

    private static int count(ByteBuffer b, int elemSize) {
        need(b, 4);
        int n = b.getInt();
        checkCount(b, n, elemSize);
        return n;
    }

    private static void checkCount(ByteBuffer b, int n, int minElemSize) {
        if (n < 0 || (long) n * minElemSize > b.remaining()) throw new DecodeException("bad element count " + n);
    }

    private static void need(ByteBuffer b, int n) {
        if (b.remaining() < n) throw new DecodeException("truncated variant");
    }

    // =========================================================== encode

    public static void encode(Out o, Object v) {
        if (v == null) {
            o.i32(V.NIL);
        } else if (v instanceof Boolean bo) {
            o.i32(V.BOOL);
            o.i32(bo ? 1 : 0);
        } else if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
            long l = ((Number) v).longValue();
            if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
                o.i32(V.INT);
                o.i32((int) l);
            } else {
                o.i32(V.INT | FLAG_64);
                o.i64(l);
            }
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if ((double) (float) d == d || Double.isNaN(d)) {
                o.i32(V.FLOAT);
                o.f32((float) d);
            } else {
                o.i32(V.FLOAT | FLAG_64);
                o.f64(d);
            }
        } else if (v instanceof String s) {
            o.i32(V.STRING);
            o.str4(s);
        } else if (v instanceof V.StringName sn) {
            o.i32(V.STRING_NAME);
            o.str4(sn.value());
        } else if (v instanceof Vec3 vec) {
            o.i32(V.VECTOR3);
            o.f32((float) vec.x());
            o.f32((float) vec.y());
            o.f32((float) vec.z());
        } else if (v instanceof V.Color c) {
            o.i32(V.COLOR);
            o.f32((float) c.r());
            o.f32((float) c.g());
            o.f32((float) c.b());
            o.f32((float) c.a());
        } else if (v instanceof V.Transform3D t) {
            o.i32(V.TRANSFORM3D);
            Vec3[] cols = {t.x(), t.y(), t.z()};
            for (int row = 0; row < 3; row++)
                for (int col = 0; col < 3; col++) o.f32((float) comp(cols[col], row));
            o.f32((float) t.origin().x());
            o.f32((float) t.origin().y());
            o.f32((float) t.origin().z());
        } else if (v instanceof V.Compound k) {
            o.i32(k.type());
            boolean ints = k.type() == V.VECTOR2I || k.type() == V.RECT2I || k.type() == V.VECTOR3I || k.type() == V.VECTOR4I;
            double[] c = k.c();
            if (k.type() == V.BASIS) {
                for (int row = 0; row < 3; row++)
                    for (int col = 0; col < 3; col++) o.f32((float) c[col * 3 + row]);
            } else {
                for (double x : c) {
                    if (ints) o.i32((int) x);
                    else o.f32((float) x);
                }
            }
        } else if (v instanceof V.NodePath np) {
            encodeNodePath(o, np.path());
        } else if (v instanceof V.GDict d) {
            int header = V.DICTIONARY | (d.keyKind << 16) | (d.valueKind << 18);
            o.i32(header);
            if (d.keyKind == 1) o.i32(d.keyId); else if (d.keyKind >= 2) o.str4(d.keyName);
            if (d.valueKind == 1) o.i32(d.valueId); else if (d.valueKind >= 2) o.str4(d.valueName);
            o.i32(d.size());
            for (Map.Entry<Object, Object> e : d.entrySet()) {
                encode(o, e.getKey());
                encode(o, e.getValue());
            }
        } else if (v instanceof Map<?, ?> m) {
            o.i32(V.DICTIONARY);
            o.i32(m.size());
            for (Map.Entry<?, ?> e : m.entrySet()) {
                encode(o, e.getKey());
                encode(o, e.getValue());
            }
        } else if (v instanceof V.GArray a) {
            o.i32(V.ARRAY | (a.typeKind << 16));
            if (a.typeKind == 1) o.i32(a.typeId); else if (a.typeKind >= 2) o.str4(a.typeName);
            o.i32(a.size());
            for (Object x : a) encode(o, x);
        } else if (v instanceof List<?> l) {
            o.i32(V.ARRAY);
            o.i32(l.size());
            for (Object x : l) encode(o, x);
        } else if (v instanceof V.Packed p) {
            o.i32(p.type());
            switch (p.type()) {
                case V.PACKED_BYTE_ARRAY -> {
                    byte[] bytes = p.bytes();
                    o.i32(bytes.length);
                    o.raw(bytes);
                    o.pad(bytes.length);
                }
                case V.PACKED_INT32_ARRAY -> { o.i32(p.ints().length); for (int x : p.ints()) o.i32(x); }
                case V.PACKED_INT64_ARRAY -> { o.i32(p.longs().length); for (long x : p.longs()) o.i64(x); }
                case V.PACKED_FLOAT64_ARRAY -> { o.i32(p.doubles().length); for (double x : p.doubles()) o.f64(x); }
                case V.PACKED_STRING_ARRAY -> { o.i32(p.strings().length); for (String s : p.strings()) o.str4(s); }
                default -> { o.i32(p.count()); for (float x : p.floats()) o.f32(x); }
            }
        } else {
            throw new IllegalArgumentException("cannot encode " + v.getClass().getName());
        }
    }

    private static double comp(Vec3 v, int i) {
        return i == 0 ? v.x() : i == 1 ? v.y() : v.z();
    }

    private static void encodeNodePath(Out o, String path) {
        boolean absolute = path.startsWith("/");
        String p = absolute ? path.substring(1) : path;
        String[] subParts = p.split(":", -1);
        String[] names = subParts[0].isEmpty() ? new String[0] : subParts[0].split("/");
        o.i32(V.NODE_PATH);
        o.i32(names.length | 0x80000000);
        o.i32(subParts.length - 1);
        o.i32(absolute ? 1 : 0);
        for (String n : names) o.str4(n);
        for (int i = 1; i < subParts.length; i++) o.str4(subParts[i]);
    }

    public static byte[] encode(Object v) {
        Out o = new Out();
        encode(o, v);
        return o.toByteArray();
    }

    /** Little-endian byte writer. */
    public static final class Out {
        private final ByteArrayOutputStream bos = new ByteArrayOutputStream(64);

        public void u8(int v) { bos.write(v & 0xFF); }

        public void u16(int v) { u8(v); u8(v >> 8); }

        public void i32(int v) { u8(v); u8(v >> 8); u8(v >> 16); u8(v >> 24); }

        public void i64(long v) { i32((int) v); i32((int) (v >>> 32)); }

        public void f32(float f) { i32(Float.floatToRawIntBits(f)); }

        public void f64(double d) { i64(Double.doubleToRawLongBits(d)); }

        public void raw(byte[] b) { bos.write(b, 0, b.length); }

        public void pad(int len) { for (int i = 0; i < ((4 - (len & 3)) & 3); i++) u8(0); }

        public void str4(String s) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            i32(b.length);
            raw(b);
            pad(b.length);
        }

        public int size() { return bos.size(); }

        public byte[] toByteArray() { return bos.toByteArray(); }
    }

    public static ByteBuffer le(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }
}
