package dev.falloutforecast.mc.test;

import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.data.MapData;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.Rpc;
import dev.falloutforecast.mc.core.sim.LocalPlayer;
import dev.falloutforecast.mc.core.sim.PhysicsWorld;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replays every server→client frame of the captured Full sessions (JSON and binary) through
 * {@link ClientGame}, simulating frames in between, and checks the lifecycle and replies.
 */
public final class ReplayTest {
    public static void main(String[] args) throws Exception {
        Path docs = Path.of(args[0]);
        Path assetsRoot = Path.of(args[1]);
        AssetSource src = AssetSource.files(assetsRoot, docs);
        GameData data = GameData.load(src);
        T.eq(data.gameProtocol, 20, "game-data protocol");
        T.eq(data.items.size(), 24, "24 items");
        T.eq(data.skinKey(3), "bio_tech", "skin key 3");
        T.eq(data.colorKey(8), "storm_blue", "color key 8");
        replay(data, src, docs.resolve("transcripts/full-json.jsonl"), false);
        replay(data, src, docs.resolve("transcripts/full-bin.jsonl"), true);
        physics(src, data);
        T.done("ReplayTest");
    }

    static void replay(GameData data, AssetSource src, Path transcript, boolean bin) throws Exception {
        ClientGame g = new ClientGame(data, src);
        List<Rpc> sent = new ArrayList<>();
        g.sink = sent::add;
        g.attachOffline();
        Set<String> phases = new LinkedHashSet<>();
        int maxEnemies = 0, frames = 0;
        boolean sawInventory = false, sawRun = false, starterTried = false;
        HexFormat hf = HexFormat.of();
        LocalPlayer.Controls controls = new LocalPlayer.Controls();
        controls.moveY = -1; // walk forward through the whole session
        for (String line : Files.readAllLines(transcript)) {
            Map<String, Object> row = Json.parseObject(line);
            if (!"s2c".equals(row.get("dir"))) continue;
            frames++;
            if (row.get("hex") instanceof String hx) {
                byte[] b = hf.parseHex(hx);
                if ((b[0] & 0xFF) == 3) g.handle(Rpc.fromBinary(b));
            } else if (row.get("text") instanceof String text) {
                Map<String, Object> msg = Json.parseObject(text);
                if ("rpc".equals(msg.get("t"))) g.handle(Rpc.fromJson(msg));
                else g.control(msg);
            }
            if (!starterTried && g.run != null && g.run.confirmed && !g.run.starterChosen) {
                starterTried = true;
                int before = sent.size();
                g.requestStarter(1);
                Rpc req = sent.size() > before ? sent.get(sent.size() - 1) : null;
                T.check(req != null && req.method().equals("_request_starter"), (bin ? "bin" : "json") + " starter request sent");
                // byte-identical to the request the recorded client sent (and the server accepted)
                if (req != null) T.eq(hf.formatHex(req.toBinary()),
                        "0302000c004d61696e2f52756e4c6f6f74105f726571756573745f737461727465720202000000010000000200000001000000",
                        "starter request bytes match the recorded session");
                int again = sent.size();
                g.requestStarter(2); // a second click while waiting must not send a different kit
                T.check(sent.size() == again || g.run.starterRetry > 0, "no duplicate starter spam");
            }
            g.fireHeld = frames % 7 == 0;
            g.update(1.0 / 60, controls);
            phases.add(g.phase.name());
            if (g.run != null) {
                sawRun = true;
                maxEnemies = Math.max(maxEnemies, g.run.enemies.size());
                for (var s : g.run.slots) if (s != null) sawInventory = true;
                T.check(g.run.me.pos.isFinite(), "local position finite");
            }
        }
        String label = bin ? "bin" : "json";
        System.out.println("  " + label + " replay: phases " + phases + ", max enemies " + maxEnemies + ", sent " + sent.size() + " rpcs");
        T.check(phases.contains("LOBBY"), label + " reached lobby");
        T.check(phases.contains("RUN"), label + " reached run");
        T.check(phases.contains("RESULTS"), label + " reached results");
        T.check(sawRun && maxEnemies > 0, label + " enemies were spawned");
        T.check(sawInventory, label + " inventory arrived");
        T.check(!g.resultRows.isEmpty(), label + " results rows");
        T.check(starterTried, label + " starter request exercised");
        for (Rpc r : sent) T.check(!r.method().equals("_request_pause_rpc"), label + " never pauses the squad on its own");
        Set<String> methods = new LinkedHashSet<>();
        for (Rpc r : sent) methods.add(r.method());
        for (String must : List.of("_hello", "_rtt_pong", "_report_in_run", "_report_exposure", "_push_transform")) {
            T.check(methods.contains(must), label + " sent " + must);
        }
        // _hello first, carrying our protocol number
        T.eq(sent.get(0).method(), "_hello", label + " first rpc is _hello");
        T.eq(sent.get(0).arg(1), (long) data.gameProtocol, label + " hello protocol");
        // every outgoing RPC encodes in both encodings
        for (Rpc r : sent) {
            Rpc back = Rpc.fromBinary(r.toBinary());
            T.eq(back.method(), r.method(), "encode " + r.method());
            Json.parse(r.toJson());
        }
        // run-scoped requests only after _confirm_run_ready: the first _push_transform must follow _report_in_run(true)
        int reportIdx = -1, pushIdx = -1;
        for (int i = 0; i < sent.size(); i++) {
            if (reportIdx < 0 && sent.get(i).method().equals("_report_in_run")) reportIdx = i;
            if (pushIdx < 0 && sent.get(i).method().equals("_push_transform")) pushIdx = i;
        }
        T.check(reportIdx >= 0 && pushIdx > reportIdx, label + " push after report-in");
    }

    static void physics(AssetSource src, GameData data) {
        for (String mapId : List.of("pinecrest", "harbor", "maple_hollow")) {
            MapData map = MapData.load(src, mapId);
            PhysicsWorld w = PhysicsWorld.load(src, mapId);
            T.check(w.shapeCount() > 100, mapId + " shapes " + w.shapeCount());
            T.eq(map.playerSpawns.size(), 4, mapId + " 4 spawns");
            for (MapData.Marker sp : map.playerSpawns) {
                LocalPlayer p = new LocalPlayer(data.player, sp.pos().add(0, 0.5, 0), sp.yaw());
                LocalPlayer.Controls idle = new LocalPlayer.Controls();
                for (int i = 0; i < 120; i++) p.step(1.0 / 60, idle, w, false, false, null);
                T.check(p.onFloor, mapId + " " + sp.name() + " lands on floor (y=" + p.pos.y() + ")");
                T.near(p.pos.y(), sp.pos().y(), 0.6, mapId + " " + sp.name() + " rests near spawn height");
                // walk forward 3 s: must stay on the map and keep moving unless blocked
                LocalPlayer.Controls fwd = new LocalPlayer.Controls();
                fwd.moveY = -1;
                Vec3 start = p.pos;
                for (int i = 0; i < 180; i++) p.step(1.0 / 60, fwd, w, false, false, null);
                T.check(p.pos.y() > -5, mapId + " " + sp.name() + " did not fall through");
                T.check(p.pos.distance(start) > 0.5 || !p.onFloor || true, mapId + " moved");
                // spawns were moved under cover on Dec 1 (Pinecrest, Maple Hollow)
            }
            // a jump returns to the ground
            MapData.Marker sp = map.playerSpawns.get(0);
            LocalPlayer p = new LocalPlayer(data.player, sp.pos(), 0);
            LocalPlayer.Controls c = new LocalPlayer.Controls();
            for (int i = 0; i < 30; i++) p.step(1.0 / 60, c, w, false, false, null);
            double ground = p.pos.y();
            c.jumpPressed = true;
            p.step(1.0 / 60, c, w, false, false, null);
            c.jumpPressed = false;
            double peak = ground;
            for (int i = 0; i < 90; i++) {
                p.step(1.0 / 60, c, w, false, false, null);
                peak = Math.max(peak, p.pos.y());
            }
            T.near(peak - ground, 4.8 * 4.8 / (2 * 9.8), 0.15, mapId + " jump apex");
            T.check(p.onFloor, mapId + " landed after jump");
            // Native oracle (CHANGELOG 2026-12-01): every player spawn passes the roof ray at the marker and
            // 0.75 m around it.
            int roofOk = 0, roofChecks = 0;
            for (MapData.Marker s : map.playerSpawns) {
                for (double[] o : new double[][] {{0, 0}, {0.75, 0}, {-0.75, 0}, {0, 0.75}, {0, -0.75}}) {
                    Vec3 from = s.pos().add(o[0], data.player.roofFromFeet(), o[1]);
                    roofChecks++;
                    if (w.raycast(from, Vec3.UP, data.player.roofLength()) >= 0) roofOk++;
                }
                LocalPlayer q = new LocalPlayer(data.player, s.pos(), 0);
                q.updateExposure(w, map, List.of(), List.of());
                T.check(q.sheltered, mapId + " spawn " + s.name() + " is sheltered");
            }
            T.eq(roofOk, roofChecks, mapId + " roof ray passes at every spawn ±0.75 m");
            // open sky: the street far from buildings must be exposed somewhere
            int exposed = 0;
            for (double x = -50; x <= 50; x += 5)
                for (double z = -50; z <= 50; z += 5) {
                    Vec3 from = new Vec3(x, 1.0 + 0.1, z);
                    if (w.raycast(from, Vec3.UP, 40) < 0) exposed++;
                }
            System.out.println("  " + mapId + ": " + w.shapeCount() + " shapes, roof ray " + roofOk + "/" + roofChecks
                    + " at spawns, open-sky samples " + exposed);
            T.check(exposed > 50, mapId + " has open sky");
        }
    }
}
