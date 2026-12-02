package dev.falloutforecast.mc.test;

import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.JsonVariant;
import dev.falloutforecast.mc.core.net.Rpc;
import dev.falloutforecast.mc.core.net.V;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Checks the binary and JSON codecs against spec-full §10 and every captured transcript frame. */
public final class CodecTest {
    public static void main(String[] args) throws Exception {
        Path docs = Path.of(args.length > 0 ? args[0] : "docs/open-protocol");
        workedExamples();
        binTranscript(docs.resolve("transcripts/full-bin.jsonl"));
        jsonTranscript(docs.resolve("transcripts/full-json.jsonl"));
        T.done("CodecTest");
    }

    static String hex(String spaced) {
        return spaced.replaceAll("\\s+", "");
    }

    static void workedExamples() {
        HexFormat hf = HexFormat.of();
        // 1. Net._hello
        Rpc hello = Rpc.reliable("Net", "_hello", "{\"name\":\"3DS\",\"color\":1,\"skin\":0,\"colors\":[]}", 20L);
        T.eq(hf.formatHex(hello.toBinary()), hex("""
                03 02 00 03 00 4e 65 74 06 5f 68 65 6c 6c 6f 02
                04 00 00 00 2d 00 00 00 7b 22 6e 61 6d 65 22 3a
                22 33 44 53 22 2c 22 63 6f 6c 6f 72 22 3a 31 2c
                22 73 6b 69 6e 22 3a 30 2c 22 63 6f 6c 6f 72 73
                22 3a 5b 5d 7d 00 00 00 02 00 00 00 14 00 00 00"""), "example 1 _hello");
        // 2. _request_ready(true)
        T.eq(hf.formatHex(Rpc.reliable("Net", "_request_ready", true).toBinary()), hex("""
                03 02 00 03 00 4e 65 74 0e 5f 72 65 71 75 65 73
                74 5f 72 65 61 64 79 01 01 00 00 00 01 00 00 00"""), "example 2");
        // 3. _confirm_run_ready()
        T.eq(hf.formatHex(Rpc.reliable("Net", "_confirm_run_ready").toBinary()), hex("""
                03 02 00 03 00 4e 65 74 12 5f 63 6f 6e 66 69 72
                6d 5f 72 75 6e 5f 72 65 61 64 79 00"""), "example 3");
        // 4. _push_transform
        Rpc push = Rpc.unreliableOrdered("Main/Players/P_5", "_push_transform", new Vec3(3, 0.2, 0), 1.5, -0.25, new Vec3(0, 0, -5));
        T.eq(hf.formatHex(push.toBinary()), hex("""
                03 01 00 10 00 4d 61 69 6e 2f 50 6c 61 79 65 72
                73 2f 50 5f 35 0f 5f 70 75 73 68 5f 74 72 61 6e
                73 66 6f 72 6d 04 09 00 00 00 00 00 40 40 cd cc
                4c 3e 00 00 00 00 03 00 00 00 00 00 c0 3f 03 00
                00 00 00 00 80 be 09 00 00 00 00 00 00 00 00 00
                00 00 00 00 a0 c0"""), "example 4");
        // 5. _sync_enemies decode
        Rpc sync = Rpc.fromBinary(hf.parseHex(hex("""
                03 01 00 0c 00 4d 61 69 6e 2f 45 6e 65 6d 69 65
                73 0d 5f 73 79 6e 63 5f 65 6e 65 6d 69 65 73 03
                1e 00 00 00 01 00 00 00 01 00 00 00 24 00 00 00
                01 00 00 00 00 00 20 41 00 00 00 3f 00 00 80 c0
                20 00 00 00 01 00 00 00 00 00 c0 3f""")));
        T.eq(sync.method(), "_sync_enemies", "example 5 method");
        T.eq(V.asIntArray(sync.arg(0))[0], 1, "example 5 id");
        T.eq(V.asVec3Array(sync.arg(1))[0], new Vec3(10, 0.5, -4), "example 5 pos");
        // 6. _request_starter(1, 0)
        T.eq(hf.formatHex(Rpc.reliable("Main/RunLoot", "_request_starter", 1L, 0L).toBinary()), hex("""
                03 02 00 0c 00 4d 61 69 6e 2f 52 75 6e 4c 6f 6f
                74 10 5f 72 65 71 75 65 73 74 5f 73 74 61 72 74
                65 72 02 02 00 00 00 01 00 00 00 02 00 00 00 00
                00 00 00"""), "example 6");
        // 7. FLAG_64 float
        String ex7 = hex("""
                03 02 00 0e 00 57 65 61 74 68 65 72 4d 61 6e 61
                67 65 72 0e 5f 72 65 63 65 69 76 65 5f 70 68 61
                73 65 03 02 00 00 00 03 00 00 00 02 00 00 00 01
                00 00 00 03 00 01 00 4e 69 47 e7 d6 05 46 40""");
        Rpc phase = Rpc.fromBinary(hf.parseHex(ex7));
        T.eq(phase.arg(2), 44.045620832318136, "example 7 f64");
        T.eq(hf.formatHex(phase.toBinary()), ex7, "example 7 re-encode");
        // 8. typed arrays
        String ex8 = hex("""
                03 02 00 18 00 47 61 6d 65 4d 61 6e 61 67 65 72
                2f 4d 75 74 61 74 69 6f 6e 52 6f 6c 6c 0c 5f 73
                79 6e 63 5f 61 63 74 69 76 65 02 1c 00 01 00 04
                00 00 00 00 00 00 00 1c 00 01 00 04 00 00 00 00
                00 00 00""");
        Rpc typed = Rpc.fromBinary(hf.parseHex(ex8));
        T.eq(((V.GArray) typed.arg(0)).typeId, V.STRING, "example 8 typed");
        T.eq(hf.formatHex(typed.toBinary()), ex8, "example 8 re-encode");
        // 9. NodePath
        Rpc np = Rpc.reliable("WeatherManager", "_sync_puddles", new V.NodePath("/root/Main/Level/Puddles/MainW"));
        String npHex = hf.formatHex(np.toBinary());
        T.check(npHex.contains(hex("16 00 00 00 05 00 00 80 00 00 00 00 01 00 00 00 04 00 00 00 72 6f 6f 74")), "example 9 nodepath");
        T.eq(Rpc.fromBinary(np.toBinary()).arg(0), new V.NodePath("/root/Main/Level/Puddles/MainW"), "example 9 decode");
    }

    static void binTranscript(Path p) throws Exception {
        HexFormat hf = HexFormat.of();
        int n = 0;
        for (String line : Files.readAllLines(p)) {
            Map<String, Object> row = Json.parseObject(line);
            if (!(row.get("hex") instanceof String hx)) continue;
            byte[] bytes = hf.parseHex(hx);
            if ((bytes[0] & 0xFF) != 0x03) continue;
            Rpc r = Rpc.fromBinary(bytes);
            Map<String, Object> msg = Json.asObj(row.get("msg"));
            T.eq(r.node(), msg.get("node"), "node " + n);
            T.eq(r.method(), msg.get("method"), "method " + n);
            Object mine = Json.parse(r.toJson());
            T.jsonEq(Json.asObj(mine).get("args"), msg.get("args"), "bin→json args " + r.method() + " #" + n);
            T.eq(hf.formatHex(r.toBinary()), hx, "re-encode " + r.method() + " #" + n);
            // JSON form → binary → identical bytes (the codec must agree with itself both ways)
            Rpc viaJson = Rpc.fromJson(msg);
            Rpc rebuilt = new Rpc(viaJson.node(), viaJson.method(), viaJson.args(), r.mode(), r.channel());
            Rpc back = Rpc.fromBinary(rebuilt.toBinary());
            T.jsonEq(Json.asObj(Json.parse(back.toJson())).get("args"), msg.get("args"), "json→bin→json " + r.method() + " #" + n);
            n++;
        }
        T.check(n > 300, "bin transcript has rpc frames (" + n + ")");
        System.out.println("  bin transcript frames verified: " + n);
    }

    static void jsonTranscript(Path p) throws Exception {
        int n = 0;
        for (String line : Files.readAllLines(p)) {
            Map<String, Object> row = Json.parseObject(line);
            if (!(row.get("text") instanceof String text)) continue;
            Map<String, Object> msg = Json.parseObject(text);
            if (!"rpc".equals(msg.get("t"))) continue;
            Rpc r = Rpc.fromJson(msg);
            Object mine = Json.parse(r.toJson());
            T.jsonEq(Json.asObj(mine).get("args"), msg.get("args"), "json round trip " + r.method() + " #" + n);
            // through binary as well
            Rpc back = Rpc.fromBinary(r.toBinary());
            T.jsonEq(Json.asObj(Json.parse(back.toJson())).get("args"), msg.get("args"), "json→bin " + r.method() + " #" + n);
            n++;
        }
        T.check(n > 300, "json transcript has rpc frames (" + n + ")");
        System.out.println("  json transcript frames verified: " + n);
        // sanity: tagged dictionary roster
        Object roster = JsonVariant.fromJson(Json.parse("{\"_t\":\"dict\",\"v\":[[2,{\"name\":\"A\",\"ready\":false,\"color\":0,\"skin\":0}]]}"));
        T.check(((Map<?, ?>) roster).containsKey(2L), "dict int key");
        T.eq(List.of(), List.of(), "noop");
    }
}
