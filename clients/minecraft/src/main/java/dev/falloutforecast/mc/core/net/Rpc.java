package dev.falloutforecast.mc.core.net;

import dev.falloutforecast.mc.core.json.Json;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One Full-tier game RPC (spec-full §6 JSON envelope, §8.1 binary frame tag 0x03). */
public record Rpc(String node, String method, List<Object> args, int mode, int channel) {
    public static final int UNRELIABLE = 0, UNRELIABLE_ORDERED = 1, RELIABLE = 2;

    public Rpc {
        if (node.startsWith("/root/")) node = node.substring(6);
        else if (node.startsWith("/")) node = node.substring(1);
    }

    public static Rpc reliable(String node, String method, Object... args) {
        return new Rpc(node, method, java.util.Arrays.asList(args), RELIABLE, 0);
    }

    public static Rpc unreliableOrdered(String node, String method, Object... args) {
        return new Rpc(node, method, java.util.Arrays.asList(args), UNRELIABLE_ORDERED, 0);
    }

    public static Rpc unreliable(String node, String method, Object... args) {
        return new Rpc(node, method, java.util.Arrays.asList(args), UNRELIABLE, 0);
    }

    public boolean reliable() {
        return mode == RELIABLE;
    }

    public Object arg(int i) {
        return i < args.size() ? args.get(i) : null;
    }

    public int argc() {
        return args.size();
    }

    // ------------------------------------------------------------ binary

    public byte[] toBinary() {
        BinaryVariant.Out o = new BinaryVariant.Out();
        o.u8(0x03);
        o.u8(mode & 3);
        o.u8(channel);
        byte[] n = node.getBytes(StandardCharsets.UTF_8);
        byte[] m = method.getBytes(StandardCharsets.UTF_8);
        if (n.length > 0xFFFF || m.length > 0xFF || args.size() > 255) throw new IllegalArgumentException("rpc too large");
        o.u16(n.length);
        o.raw(n);
        o.u8(m.length);
        o.raw(m);
        o.u8(args.size());
        for (Object a : args) BinaryVariant.encode(o, a);
        return o.toByteArray();
    }

    public static Rpc fromBinary(byte[] frame) {
        ByteBuffer b = BinaryVariant.le(frame);
        if (b.remaining() < 7) throw new BinaryVariant.DecodeException("Binary RPC frame too short");
        int tag = b.get() & 0xFF;
        if (tag != 0x03) throw new BinaryVariant.DecodeException("not an rpc frame: tag " + tag);
        int flags = b.get() & 0xFF;
        int ch = b.get() & 0xFF;
        int nlen = b.getShort() & 0xFFFF;
        if (b.remaining() < nlen + 2) throw new BinaryVariant.DecodeException("Truncated binary RPC node path");
        byte[] n = new byte[nlen];
        b.get(n);
        int mlen = b.get() & 0xFF;
        if (b.remaining() < mlen + 1) throw new BinaryVariant.DecodeException("Truncated binary RPC method");
        byte[] m = new byte[mlen];
        b.get(m);
        int argc = b.get() & 0xFF;
        List<Object> args = new ArrayList<>(argc);
        for (int i = 0; i < argc; i++) args.add(BinaryVariant.decode(b));
        return new Rpc(new String(n, StandardCharsets.UTF_8), new String(m, StandardCharsets.UTF_8), args, flags & 3, ch);
    }

    // ------------------------------------------------------------ JSON

    public String toJson() {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("t", "rpc");
        o.put("node", node);
        o.put("method", method);
        List<Object> a = new ArrayList<>(args.size());
        for (Object x : args) a.add(JsonVariant.toJson(x));
        o.put("args", a);
        o.put("ch", channel);
        o.put("rel", mode == RELIABLE);
        return Json.write(o);
    }

    public static Rpc fromJson(Map<String, Object> msg) {
        String node = (String) msg.get("node");
        String method = (String) msg.get("method");
        List<Object> raw = Json.asList(msg.get("args"));
        List<Object> args = new ArrayList<>(raw.size());
        for (Object x : raw) args.add(JsonVariant.fromJson(x));
        boolean rel = !(msg.get("rel") instanceof Boolean b) || b;
        int ch = msg.get("ch") instanceof Number n ? n.intValue() : 0;
        return new Rpc(node, method, args, rel ? RELIABLE : UNRELIABLE_ORDERED, ch);
    }

    @Override public String toString() {
        return node + "." + method + args;
    }
}
