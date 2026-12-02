package dev.falloutforecast.mc.core.game;

import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.data.MapData;
import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.Connection;
import dev.falloutforecast.mc.core.net.Rpc;
import dev.falloutforecast.mc.core.net.V;
import dev.falloutforecast.mc.core.sim.LocalPlayer;
import dev.falloutforecast.mc.core.sim.PhysicsWorld;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Fallout Forecast Full-tier client: session state machine, lobby, run lifecycle, every server RPC handler
 * and every request the player can make. Platform-independent; the Minecraft layer renders it and feeds input.
 *
 * <p>Threading: call everything from one thread (the render thread). Network I/O is internal.
 */
public final class ClientGame {
    public enum Phase { OFFLINE, CONNECTING, HANDSHAKE, LOBBY, LOADING, CATCHUP, RUN, RESULTS, CLOSED }

    public static final String CLIENT_NAME = "minecraft-fabric/1.0";

    public final GameData data;
    public final AssetSource assets;
    private final Function<String, PhysicsWorld> worldLoader;
    private final Function<String, MapData> mapLoader;
    private Connection conn;
    public Phase phase = Phase.OFFLINE;
    public String status = "";
    public String rejectReason = "";

    // ---------------------------------------------------------------- profile
    public String name = "SURVIVOR";
    public int color, skin;
    public List<Integer> unlockedColors = new ArrayList<>();
    /** Game protocol this client implements ({@code open-protocol-schema.json}). */
    public final int implementedProtocol;

    // ---------------------------------------------------------------- session / lobby
    public long you;
    public int serverProtocol;
    public final List<String[]> maps = new ArrayList<>();
    public final Map<Long, Ents.RosterEntry> roster = new LinkedHashMap<>();
    public String defaultMap = "";
    public boolean voting;
    public final Map<String, Integer> voteCounts = new LinkedHashMap<>();
    public String myVote = "";
    public final List<Ents.ChatLine> chat = new ArrayList<>();
    public double rttMs = -1;
    public double clock;
    private double rosterWait = -1;

    // ---------------------------------------------------------------- run / results
    public Run run;
    public String pendingMap;
    public boolean resultsWon;
    public Map<String, Object> results = Map.of();
    public final List<Ents.ResultRow> resultRows = new ArrayList<>();
    public double resultsAt = -1;

    // ---------------------------------------------------------------- outputs
    public final Deque<GameEvent> events = new ArrayDeque<>();
    private final Map<String, Long> lastSent = new HashMap<>();

    public ClientGame(GameData data, AssetSource assets) {
        this(data, assets, id -> PhysicsWorld.load(assets, id), id -> MapData.load(assets, id));
    }

    public ClientGame(GameData data, AssetSource assets, Function<String, PhysicsWorld> worldLoader,
                      Function<String, MapData> mapLoader) {
        this.data = data;
        this.assets = assets;
        this.worldLoader = worldLoader;
        this.mapLoader = mapLoader;
        this.implementedProtocol = data.gameProtocol;
    }

    // =================================================================== connection

    public void connect(String endpoint, Connection.Enc enc, String joinCode) {
        disconnect();
        conn = new Connection(endpoint, enc, joinCode, CLIENT_NAME);
        phase = Phase.CONNECTING;
        status = "Connecting to " + endpoint + " …";
        roster.clear();
        chat.clear();
        maps.clear();
        rejectReason = "";
        conn.open();
    }

    /**
     * Free roam: walk a map offline (no server). Movement, shelter, puddles and weather visuals run locally;
     * nothing is sent anywhere.
     */
    public void startFreeRoam(String mapId, int phase, double intensity) {
        disconnect();
        you = 2;
        roster.clear();
        Ents.RosterEntry me = new Ents.RosterEntry(you);
        me.name = name;
        me.color = color;
        me.skin = skin;
        roster.put(you, me);
        startRun(mapId);
        run.confirmed = true;
        run.starterChosen = true;
        run.runId = 0;
        run.phase = phase;
        run.wave = 1;
        run.phaseTimeLeft = 30;
        run.intensity = intensity;
        run.deconCharges = 4;
        freeRoam = true;
        phase(Phase.RUN);
        status = "";
    }

    /** Dev/test only: populate a lobby without a server so its layout can be inspected. */
    public void debugLobby() {
        maps.clear();
        maps.add(new String[] {"pinecrest", "PINECREST"});
        maps.add(new String[] {"harbor", "HARBOR POINT"});
        maps.add(new String[] {"maple_hollow", "MAPLE HOLLOW"});
        roster.clear();
        String[] names = {name, "Drew", "Thin Bot"};
        for (int i = 0; i < names.length; i++) {
            Ents.RosterEntry e = new Ents.RosterEntry(2 + i);
            e.name = names[i];
            e.color = i * 3;
            e.ready = i == 1;
            roster.put(e.id, e);
        }
        you = 2;
        defaultMap = "pinecrest";
        voteCounts.put("harbor", 2);
        myVote = "harbor";
        chat.add(new Ents.ChatLine("Drew", "ready when you are", clock));
        phase = Phase.LOBBY;
    }

    /** True while walking a map offline. */
    public boolean freeRoam;

    private void phase(Phase p) {
        phase = p;
    }

    /** For tests: attach a pre-made connection-less session. */
    public void attachOffline() {
        phase = Phase.HANDSHAKE;
    }

    public void disconnect() {
        freeRoam = false;
        if (conn != null) {
            conn.leave();
            conn = null;
        }
        run = null;
        phase = Phase.OFFLINE;
    }

    public boolean connected() {
        return conn != null && !conn.isClosed();
    }

    public Connection connection() {
        return conn;
    }

    public void send(Rpc r) {
        if (conn != null) conn.send(r);
        if (sink != null) sink.accept(r);
    }

    /** Test hook: observe every outgoing RPC. */
    public java.util.function.Consumer<Rpc> sink;

    private boolean runReady() {
        return run != null && run.confirmed && !run.finished;
    }

    // =================================================================== frame update

    /** Drains the network, advances simulation and timers. Call once per rendered frame. */
    public void update(double dt, LocalPlayer.Controls controls) {
        dt = Math.min(dt, 0.1);
        clock += dt;
        if (conn != null) {
            Connection.Inbound in;
            int budget = 4000;
            while (budget-- > 0 && (in = conn.poll()) != null) {
                try {
                    receive(in);
                } catch (RuntimeException e) {
                    status = "Error handling " + in + ": " + e;
                }
            }
        }
        if (phase == Phase.HANDSHAKE && rosterWait >= 0) {
            rosterWait += dt;
            if (rosterWait > 10 && roster.isEmpty()) status = "Waiting for the lobby roster …";
        }
        if (run != null) updateRun(dt, controls);
    }

    private double simAccum, pushAccum;

    private void updateRun(double dt, LocalPlayer.Controls controls) {
        Run r = run;
        r.clock += dt;
        r.updateWeather(dt);
        Ents.Player self = r.self();
        if (self != null) {
            r.me.state = self.state;
        }
        r.me.speedScale = r.playerMutations.contains("adrenaline_glands") ? 1.18 : 1.0;
        r.me.jumpScale = r.playerMutations.contains("adrenaline_glands") ? 1.2 : 1.0;
        // fixed 60 Hz physics like the native host
        simAccum += dt;
        boolean simulate = runReady() && !r.tapeChoice;
        LocalPlayer.Controls none = new LocalPlayer.Controls();
        int steps = 0;
        while (simAccum >= 1.0 / 60 && steps < 8) {
            simAccum -= 1.0 / 60;
            steps++;
            if (simulate) {
                LocalPlayer.Controls c = controls != null && !r.blocked() ? controls : none;
                r.me.step(1.0 / 60, c, r.world, r.enemyMutations.contains("undertow"),
                        r.playerMutations.contains("hydro_skin"), r::activePuddles);
                if (controls != null) controls.jumpPressed = false;
                if (r.me.footstep) events.add(new GameEvent.Sound("step_" + (int) (Math.random() * 4), null, 0.6, 1));
                if (r.me.landingImpact > 0) events.add(new GameEvent.Sound("step_0", null, Math.min(1, r.me.landingImpact / 8), 0.8));
            }
        }
        if (steps >= 8) simAccum = 0;
        if (runReady()) {
            // exposure
            List<LocalPlayer.Tarp> tarps = new ArrayList<>();
            for (Ents.Player p : r.players.values()) if (p.tarp && !"out".equals(p.state)) tarps.add(new LocalPlayer.Tarp(p.pos));
            r.me.updateExposure(r.world, r.map, tarps, r.activePuddles());
            if (!r.exposureSent || r.me.sheltered != r.lastSheltered || r.me.inPuddle != r.lastPuddle) {
                send(Rpc.reliable(selfPath(), "_report_exposure", r.me.sheltered, r.me.inPuddle));
                r.exposureSent = true;
                r.lastSheltered = r.me.sheltered;
                r.lastPuddle = r.me.inPuddle;
            }
            // 20 Hz transform push
            pushAccum += dt;
            if (pushAccum >= 0.05) {
                pushAccum = Math.min(pushAccum - 0.05, 0.05);
                if (!"out".equals(r.me.state)) {
                    send(Rpc.unreliableOrdered(selfPath(), "_push_transform", r.me.pos, r.me.yaw, r.me.pitch, r.me.vel));
                }
            }
            // starter kit retry
            if (!r.starterChosen && r.starterRetry > 0) {
                r.starterRetry -= dt;
            }
            updateInteraction(dt);
            updateFiring(dt);
        }
        r.updateEntities(dt);
    }

    // =================================================================== inbound

    private void receive(Connection.Inbound in) {
        switch (in) {
            case Connection.Control c -> control(c.msg());
            case Connection.RpcIn ri -> handle(ri.rpc());
            case Connection.Closed cl -> {
                if (phase != Phase.CLOSED) {
                    status = rejectReason.isEmpty() ? cl.reason() : rejectReason;
                    events.add(new GameEvent.Status(status));
                }
                phase = Phase.CLOSED;
                run = null;
            }
        }
    }

    /** Feeds a JSON control message (public for transcript replay tests). */
    public void control(Map<String, Object> m) {
        String t = String.valueOf(m.get("t"));
        switch (t) {
            case "welcome" -> {
                you = V.asLong(m.get("you"));
                serverProtocol = V.asInt(m.get("game_protocol"));
                maps.clear();
                for (Object o : Json.asList(m.get("maps"))) {
                    Map<String, Object> mm = Json.asObj(o);
                    maps.add(new String[] {Json.str(mm, "id", ""), Json.str(mm, "name", "")});
                }
                phase = Phase.HANDSHAKE;
                rosterWait = 0;
                if (serverProtocol != implementedProtocol) {
                    status = "Server runs game protocol " + serverProtocol + ", this mod implements " + implementedProtocol + ".";
                } else {
                    status = "Joining lobby …";
                }
                Map<String, Object> hello = new LinkedHashMap<>();
                hello.put("name", name);
                hello.put("color", (long) color);
                hello.put("skin", (long) skin);
                List<Object> cols = new ArrayList<>();
                for (int c : unlockedColors) cols.add((long) c);
                hello.put("colors", cols);
                send(Rpc.reliable("Net", "_hello", Json.write(hello), (long) implementedProtocol));
            }
            case "error" -> {
                String msg = Json.str(m, "msg", "error");
                status = msg;
                events.add(new GameEvent.Status(msg));
            }
            case "pong" -> rttMs = clock * 1000 - V.asDouble(m.get("ms"));
            case "local_error" -> status = Json.str(m, "msg", "");
            default -> {}
        }
    }

    private static final String P_PREFIX = "Main/Players/P_";

    /** Dispatches one server RPC (public for transcript replay tests). */
    public void handle(Rpc r) {
        String node = r.node();
        String m = r.method();
        if (node.equals("Net")) {
            net(r);
            return;
        }
        // After _finish, ignore run RPCs (KNOWN_ISSUES §3); keep autoload broadcasts that reset state.
        if (run == null || run.finished) {
            if (node.equals("WeatherManager") || node.startsWith("GameManager")) {
                if (run != null && !run.finished) globalRpc(r);
                else if (m.equals("_finish")) finish(r);
            }
            return;
        }
        if (node.startsWith(P_PREFIX)) {
            String rest = node.substring(P_PREFIX.length());
            int slash = rest.indexOf('/');
            long pid;
            try {
                pid = Long.parseLong(slash < 0 ? rest : rest.substring(0, slash));
            } catch (NumberFormatException e) {
                return;
            }
            if (slash < 0) playerRpc(pid, r);
            else if (rest.endsWith("WeaponHolder")) holderRpc(pid, r);
            return;
        }
        switch (node) {
            case "Main/Enemies" -> enemiesRpc(r);
            case "Main/Enemies/BossCumulus" -> bossRpc(r);
            case "Main/RunLoot" -> lootRpc(r);
            case "Main/Pings" -> {
                if (m.equals("_show_ping")) {
                    Ents.Ping p = new Ents.Ping();
                    p.peer = V.asLong(r.arg(0));
                    p.kind = V.asString(r.arg(1));
                    p.pos = V.asVec3(r.arg(2));
                    p.enemyId = V.asInt(r.arg(3));
                    run.pings.removeIf(o -> o.peer == p.peer);
                    run.pings.add(p);
                    String cue = switch (p.kind) {
                        case "enemy" -> "ping_enemy";
                        case "go" -> "ping_go";
                        case "revive" -> "ping_revive";
                        case "danger" -> "ping_danger";
                        case "shelter" -> "ping_shelter";
                        default -> "ping_item";
                    };
                    events.add(GameEvent.Sound.ui(cue));
                }
            }
            case "GameManager/CrateManager" -> crateRpc(r);
            default -> {
                if (node.startsWith("Main/Level/DeconShowers/") && m.equals("play_spray")) {
                    String name = node.substring("Main/Level/DeconShowers/".length());
                    int s = name.indexOf('/');
                    if (s > 0) name = name.substring(0, s);
                    run.deconSpray.put(name, 1.2);
                    for (MapData.Decon d : run.map.decon) {
                        if (d.name().equals(name)) events.add(GameEvent.Sound.at("decon_spray", d.interactPos()));
                    }
                } else {
                    globalRpc(r);
                }
            }
        }
    }

    // ---------------------------------------------------------------- Net

    private void net(Rpc r) {
        switch (r.method()) {
            case "_rtt_ping" -> {
                send(Rpc.unreliable("Net", "_rtt_pong", V.asLong(r.arg(0))));
                rttMs = V.asDouble(r.arg(1));
            }
            case "_push_roster" -> {
                Map<Object, Object> nr = V.asMap(r.arg(0));
                roster.clear();
                for (Map.Entry<Object, Object> e : nr.entrySet()) {
                    long id = V.asLong(e.getKey());
                    Map<Object, Object> v = V.asMap(e.getValue());
                    Ents.RosterEntry re = new Ents.RosterEntry(id);
                    re.name = V.asString(v.get("name"));
                    re.ready = V.asBool(v.get("ready"));
                    re.color = V.asInt(v.get("color"));
                    re.skin = V.asInt(v.get("skin"));
                    roster.put(id, re);
                }
                defaultMap = V.asString(r.arg(1));
                voting = V.asBool(r.arg(2));
                voteCounts.clear();
                for (Map.Entry<Object, Object> e : V.asMap(r.arg(3)).entrySet()) {
                    voteCounts.put(V.asString(e.getKey()), V.asInt(e.getValue()));
                }
                myVote = V.asString(r.arg(4));
                if (phase == Phase.HANDSHAKE || phase == Phase.CONNECTING) {
                    phase = Phase.LOBBY;
                    status = "";
                }
                if (run != null && !run.finished) run.syncRoster(roster);
            }
            case "_reject" -> {
                rejectReason = V.asString(r.arg(0));
                status = rejectReason;
                events.add(new GameEvent.Status(rejectReason));
            }
            case "_chat_rpc" -> {
                chat.add(new Ents.ChatLine(V.asString(r.arg(0)), V.asString(r.arg(1)), clock));
                if (chat.size() > 60) chat.remove(0);
                events.add(GameEvent.Sound.ui("ui_tick"));
            }
            case "_start_run" -> startRun(V.asString(r.arg(0)));
            case "_confirm_run_ready" -> {
                if (run != null) {
                    run.confirmed = true;
                    phase = Phase.RUN;
                    run.exposureSent = false;
                    if (!run.starterChosen && autoStarter >= 0) requestStarter(autoStarter);
                }
            }
            default -> {}
        }
    }

    /** If ≥ 0, the starter kit index is requested automatically on run start. */
    public int autoStarter = -1;

    private void startRun(String mapId) {
        pendingMap = mapId;
        phase = Phase.LOADING;
        status = "Loading " + mapId + " …";
        MapData map = mapLoader.apply(mapId);
        PhysicsWorld world;
        try {
            world = worldLoader.apply(mapId);
        } catch (RuntimeException e) {
            world = null;
        }
        run = new Run(mapId, map, world, data.player, you);
        run.syncRoster(roster);
        resultRows.clear();
        results = Map.of();
        resultsAt = -1;
        send(Rpc.reliable("Net", "_report_in_run", true));
        run.reportedIn = true;
        phase = Phase.CATCHUP;
        events.add(GameEvent.Sound.ui("vcr_insert"));
    }

    // ---------------------------------------------------------------- autoload broadcasts

    private void globalRpc(Rpc r) {
        Run run = this.run;
        String node = r.node(), m = r.method();
        if (node.equals("WeatherManager")) {
            switch (m) {
                case "_receive_phase" -> {
                    int old = run.phase;
                    run.phase = V.asInt(r.arg(0));
                    run.wave = V.asInt(r.arg(1));
                    run.phaseTimeLeft = V.asDouble(r.arg(2));
                    if (old != run.phase && run.confirmed) {
                        switch (run.phase) {
                            case 2 -> {
                                events.add(GameEvent.Sound.ui("storm_arrival"));
                                events.add(new GameEvent.Glitch(0.6));
                            }
                            case 3 -> events.add(GameEvent.Sound.ui("downpour"));
                            case 4 -> events.add(GameEvent.Sound.ui("storm_clear"));
                            default -> {}
                        }
                    }
                }
                case "_receive_intensity" -> run.intensity = V.asDouble(r.arg(0));
                case "_override" -> run.override = V.asDouble(r.arg(0));
                case "_strike" -> {
                    Ents.Strike s = new Ents.Strike();
                    s.pos = V.asVec3(r.arg(0));
                    s.seed = V.asLong(r.arg(1));
                    s.tactical = s.seed > 0;
                    run.strikes.add(s);
                    run.lightningFlash = 1;
                    events.add(new GameEvent.Flash(1));
                    events.add(new GameEvent.Glitch(0.5));
                    events.add(new GameEvent.Sound("thunder", s.tactical ? s.pos : null, 1, 0.9 + Math.random() * 0.2));
                    if (s.tactical) {
                        for (Ents.Enemy e : run.enemies.values()) if (e.pos.distance(s.pos) < 12) e.flash = 1;
                    }
                }
                case "_sync_puddles" -> {
                    for (Map.Entry<Object, Object> e : V.asMap(r.arg(0)).entrySet()) {
                        String key = V.asString(e.getKey());
                        if (!key.startsWith("/")) key = "/root/" + key;
                        run.puddleGrowth.put(key, V.asDouble(e.getValue()));
                    }
                }
                default -> {}
            }
            return;
        }
        if (node.equals("GameManager/MutationRoll")) {
            switch (m) {
                case "_deal_rpc" -> {
                    run.draftEnemy = V.asString(r.arg(0));
                    run.draftDealt.clear();
                    run.draftDealt.addAll(V.asStringList(r.arg(1)));
                    run.draftVotes.clear();
                    run.myDraftVote = -1;
                    run.draftOpen = true;
                    run.draftPick = -1;
                    events.add(GameEvent.Sound.ui("vcr_whirr"));
                }
                case "_votes_rpc" -> {
                    run.draftVotes.clear();
                    for (Object o : V.asList(r.arg(0))) run.draftVotes.add(V.asInt(o));
                }
                case "_result_rpc" -> {
                    run.draftPick = V.asInt(r.arg(0));
                    run.enemyMutations.clear();
                    run.enemyMutations.addAll(V.asStringList(r.arg(1)));
                    run.playerMutations.clear();
                    run.playerMutations.addAll(V.asStringList(r.arg(2)));
                    run.draftOpen = false;
                    run.draftHoldUntil = run.clock + 2.2;
                    run.draftResultShown = run.clock;
                    for (String g : V.asStringList(r.arg(3))) {
                        GameData.Mutation mu = data.playerMutations.get(g);
                        events.add(new GameEvent.Toast("MUTATION: " + data.mutationName(g),
                                Run.hexColor(mu != null ? mu.color() : "#9eff40")));
                    }
                    events.add(GameEvent.Sound.ui("ui_achievement"));
                }
                case "_sync_active" -> {
                    run.enemyMutations.clear();
                    run.enemyMutations.addAll(V.asStringList(r.arg(0)));
                    run.playerMutations.clear();
                    run.playerMutations.addAll(V.asStringList(r.arg(1)));
                }
                case "_clear_rpc" -> run.enemyMutations.clear();
                case "_reset_run_rpc" -> {
                    run.enemyMutations.clear();
                    run.playerMutations.clear();
                    run.draftOpen = false;
                }
                default -> {}
            }
            return;
        }
        if (node.equals("GameManager/Feats")) {
            if (m.equals("_feat_event")) {
                events.add(new GameEvent.Toast("FEAT " + V.asString(r.arg(0)).replace('_', ' ').toUpperCase()
                        + " +" + V.asInt(r.arg(1)), new V.Color(1, 0.85, 0.3, 1)));
            }
            return;
        }
        if (!node.equals("GameManager")) return;
        switch (m) {
            case "_sync_tape_state" -> {
                run.tapeChoice = V.asBool(r.arg(0));
                run.tapeEndless = V.asBool(r.arg(1));
                run.tapeLocked = V.asBool(r.arg(2));
                if (run.tapeChoice) events.add(GameEvent.Sound.ui("vcr_eject"));
            }
            case "_sync_decon" -> run.deconCharges = V.asInt(r.arg(0));
            case "_ready_changed" -> {
                run.readyCount = V.asInt(r.arg(0));
                run.readyNeeded = V.asInt(r.arg(1));
            }
            case "_sync_pause" -> {
                run.paused = V.asBool(r.arg(0));
                run.pausedBy = V.asString(r.arg(1));
            }
            case "_banner" -> events.add(new GameEvent.Banner(V.asString(r.arg(0)), V.asColor(r.arg(1)), V.asDouble(r.arg(2))));
            case "_spawn_boss" -> {
                Ents.Boss b = new Ents.Boss();
                b.pos = V.asVec3(r.arg(0));
                b.target = b.pos;
                run.boss = b;
                events.add(GameEvent.Sound.ui("storm_arrival"));
                events.add(new GameEvent.Shake(0.6));
            }
            case "_spawn_spore" -> {
                Ents.Spore s = new Ents.Spore();
                s.id = V.asInt(r.arg(0));
                s.from = V.asVec3(r.arg(1));
                s.to = V.asVec3(r.arg(2));
                s.flight = V.asDouble(r.arg(3));
                s.dps = V.asDouble(r.arg(4));
                s.acid = V.asBool(r.arg(5));
                s.cloudburst = V.asBool(r.arg(6));
                run.spores.put(s.id, s);
                events.add(GameEvent.Sound.at(s.acid ? "smog_spit" : "spore_burst", s.from));
            }
            case "_spawn_cloud" -> {
                Ents.Cloud c = new Ents.Cloud();
                c.id = V.asInt(r.arg(0));
                c.at = V.asVec3(r.arg(1));
                c.dps = V.asDouble(r.arg(2));
                c.radius = V.asDouble(r.arg(3));
                run.clouds.put(c.id, c);
                run.spores.remove(c.id);
                events.add(GameEvent.Sound.at("smog_splash", c.at));
            }
            case "_disperse_cloud" -> {
                Ents.Cloud c = run.clouds.get(V.asInt(r.arg(0)));
                if (c != null) c.dispersing = true;
            }
            case "_draw_arc" -> {
                Ents.Arc a = new Ents.Arc();
                for (Object o : V.asList(r.arg(0))) a.points.add(V.asVec3(o));
                a.color = V.asColor(r.arg(1));
                run.arcs.add(a);
                if (!a.points.isEmpty()) events.add(GameEvent.Sound.at("static_shock", a.points.get(0)));
            }
            case "_draw_blast" -> {
                Ents.Blast b = new Ents.Blast();
                b.at = V.asVec3(r.arg(0));
                b.size = V.asDouble(r.arg(1));
                b.color = V.asColor(r.arg(2));
                run.blasts.add(b);
            }
            case "_weapon_unlocked" -> events.add(new GameEvent.Toast("UNLOCKED " + V.asString(r.arg(0)).toUpperCase(),
                    new V.Color(0.4, 1, 0.85, 1)));
            case "_finish" -> finish(r);
            default -> {}
        }
    }

    private void finish(Rpc r) {
        resultsWon = V.asBool(r.arg(0));
        Map<Object, Object> res = V.asMap(r.arg(1));
        Map<String, Object> plain = new LinkedHashMap<>();
        for (Map.Entry<Object, Object> e : res.entrySet()) plain.put(V.asString(e.getKey()), e.getValue());
        results = plain;
        resultRows.clear();
        for (Map.Entry<Object, Object> e : V.asMap(res.get("players")).entrySet()) {
            Map<Object, Object> row = V.asMap(e.getValue());
            resultRows.add(new Ents.ResultRow(V.asLong(e.getKey()), V.asString(row.get("name")), V.asInt(row.get("kills")),
                    V.asInt(row.get("revives")), V.asInt(row.get("turned")), V.asInt(row.get("cursed")),
                    V.asString(row.get("weapon"))));
        }
        resultsAt = clock;
        if (run != null) {
            run.finished = true;
            send(Rpc.reliable("Net", "_report_in_run", false));
        }
        run = null;
        phase = Phase.RESULTS;
        events.add(GameEvent.Sound.ui(resultsWon ? "storm_clear" : "vcr_eject"));
    }

    /** Leave the results screen (the lobby roster is already current). */
    public void backToLobby() {
        if (phase == Phase.RESULTS) phase = Phase.LOBBY;
    }

    // ---------------------------------------------------------------- players

    private Ents.Player player(long id) {
        return run.players.get(id);
    }

    private void playerRpc(long pid, Rpc r) {
        Ents.Player p = player(pid);
        boolean mine = pid == you;
        switch (r.method()) {
            case "_relay_transform" -> {
                if (mine || p == null) return;
                p.target = V.asVec3(r.arg(0));
                p.targetYaw = V.asDouble(r.arg(1));
                p.targetPitch = V.asDouble(r.arg(2));
                p.targetVel = V.asVec3(r.arg(3));
                p.targetAge = 0;
                if (!p.hasTarget) {
                    p.pos = p.target;
                    p.yaw = p.targetYaw;
                }
                p.hasTarget = true;
            }
            case "_apply_vitals" -> {
                if (p == null) return;
                double oldHp = p.hp;
                String oldState = p.state;
                p.hp = V.asDouble(r.arg(0));
                p.suit = V.asDouble(r.arg(1));
                p.state = V.asString(r.arg(2));
                p.bleed = V.asDouble(r.arg(3));
                p.tarp = V.asBool(r.arg(4));
                if (r.argc() > 5) p.maxHp = V.asDouble(r.arg(5));
                if (r.argc() > 6) p.charge = V.asDouble(r.arg(6));
                if (r.argc() > 7) p.invuln = V.asBool(r.arg(7));
                if (!oldState.equals(p.state)) {
                    switch (p.state) {
                        case "downed" -> events.add(new GameEvent.Sound("downed", mine ? null : p.pos, 1, 1));
                        case "turned" -> events.add(new GameEvent.Sound("turned", mine ? null : p.pos, 1, 1));
                        case "ok" -> {
                            if ("downed".equals(oldState)) events.add(new GameEvent.Sound("revive", mine ? null : p.pos, 1, 1));
                        }
                        default -> {}
                    }
                    if (mine) run.me.state = p.state;
                }
                if (mine && p.hp < oldHp - 0.5) {
                    run.hurtFlash = Math.min(1, run.hurtFlash + (oldHp - p.hp) / 25);
                }
                if (mine) {
                    run.me.tarpRaised = p.tarp;
                }
            }
            case "_apply_tarp" -> {
                if (p != null) p.tarp = V.asBool(r.arg(0));
                if (mine) run.me.tarpRaised = V.asBool(r.arg(0));
            }
            case "_grant_tarp" -> {
                run.hasTarp = true;
                events.add(new GameEvent.Toast("TARP ACQUIRED  [T]", new V.Color(0.5, 0.9, 1, 1)));
            }
            case "_receive_enemy_pull" -> run.me.receivePull(V.asVec3(r.arg(0)));
            case "_receive_hits" -> {
                if (V.asLong(r.arg(0)) != run.runId && run.runId >= 0) return;
                boolean kill = false, crit = false;
                for (Object o : V.asList(r.arg(1))) {
                    List<Object> h = V.asList(o);
                    if (h.size() < 5) continue;
                    Ents.DamageNumber d = new Ents.DamageNumber();
                    d.killed = V.asBool(h.get(0));
                    d.critical = V.asBool(h.get(1));
                    d.pos = V.asVec3(h.get(2));
                    d.damage = V.asInt(h.get(3));
                    run.damageNumbers.add(d);
                    kill |= d.killed;
                    crit |= d.critical;
                }
                run.hitMarker = 1;
                if (kill) run.hitMarkerKill = 1;
                if (crit) run.hitMarkerCrit = 1;
                events.add(GameEvent.Sound.ui(kill ? "kill_confirm" : crit ? "headshot" : "hit_enemy"));
            }
            case "_receive_hurt_from" -> {
                Vec3 at = V.asVec3(r.arg(0));
                Vec3 d = at.sub(run.me.pos);
                double ang = Math.atan2(-d.x(), -d.z());
                run.hurtFrom.add(new double[] {ang, 1.0});
                run.viewPunch = 1;
                events.add(GameEvent.Sound.ui("player_hurt"));
                events.add(new GameEvent.Shake(0.3));
            }
            case "_teleport" -> {
                Object x = r.arg(0);
                if (x instanceof V.Transform3D t) run.me.teleport(t.origin(), t.yaw());
            }
            default -> {}
        }
    }

    // ---------------------------------------------------------------- weapon holder

    private void holderRpc(long pid, Rpc r) {
        Ents.Player p = player(pid);
        boolean mine = pid == you;
        switch (r.method()) {
            case "_private_state" -> {
                if (!mine) return;
                long rrun = V.asLong(r.arg(0)), rev = V.asLong(r.arg(1));
                if (run.runId >= 0 && rrun != run.runId) return;
                if (rev <= run.invRev) return;
                run.invRev = rev;
                List<Object> rows = V.asList(r.arg(2));
                for (int i = 0; i < 5; i++) run.slots[i] = i < rows.size() ? Ents.Item.decode(rows.get(i)) : null;
                run.stash.clear();
                for (Map.Entry<Object, Object> e : V.asMap(r.arg(3)).entrySet()) run.stash.put(V.asString(e.getKey()), V.asInt(e.getValue()));
                run.slot = V.asInt(r.arg(4));
                run.pouch = V.asString(r.arg(5));
                int newScrap = V.asInt(r.arg(6));
                run.scrap = newScrap;
                run.frags = V.asInt(r.arg(7));
                run.shieldDomes = V.asInt(r.arg(8));
                double oldReload = run.reloadLeft;
                run.reloadLeft = V.asDouble(r.arg(9));
                run.reloadTotal = V.asDouble(r.arg(10));
                run.jamLeft = V.asDouble(r.arg(11));
                run.cooldown = V.asDouble(r.arg(12));
                if (run.reloadLeft > 0 && oldReload <= 0) events.add(GameEvent.Sound.ui("reload"));
            }
            case "_equip_state" -> {
                if (p == null || mine) return;
                long rev = V.asLong(r.arg(1));
                if (rev < p.equipRev) return;
                p.equipRev = rev;
                p.heldId = V.asString(r.arg(2));
                p.heldTier = V.asInt(r.arg(3));
                p.reloadLeft = V.asDouble(r.arg(4));
                p.reloadTotal = V.asDouble(r.arg(5));
            }
            case "_shot_fx" -> {
                String id = V.asString(r.arg(1));
                Vec3 origin = V.asVec3(r.arg(2));
                boolean predicted = V.asBool(r.arg(6));
                GameData.Item def = data.item(id);
                V.Color tc = Run.hexColor(def != null && def.weapon() != null ? def.weapon().tracerColor() : "#ffffff");
                Vec3 muzzle = origin;
                for (Object o : V.asList(r.arg(4))) {
                    List<Object> t = V.asList(o);
                    if (t.isEmpty()) continue;
                    Ents.Tracer tr = new Ents.Tracer();
                    tr.from = mine ? origin.add(Vec3.look(run.me.yaw, run.me.pitch).mul(0.6)).add(Vec3.right(run.me.yaw).mul(0.12)).add(0, -0.12, 0) : muzzle;
                    tr.to = V.asVec3(t.get(0));
                    tr.impact = t.size() > 1 ? V.asInt(t.get(1)) : 0;
                    tr.color = tc;
                    run.tracers.add(tr);
                    if (tr.impact == 1 || tr.impact == 3) {
                        Ents.Blast b = new Ents.Blast();
                        b.at = tr.to;
                        b.size = 0.25;
                        b.life = 0.25;
                        b.color = tr.impact == 3 ? new V.Color(1, 0.9, 0.5, 1) : new V.Color(0.7, 0.7, 0.7, 1);
                        run.blasts.add(b);
                    }
                }
                if (p != null) p.fireKick = 1;
                if (!(mine && predicted)) {
                    String cue = def != null && def.weapon() != null ? def.weapon().shotSound() : "";
                    if (!cue.isEmpty()) events.add(new GameEvent.Sound(cue, mine ? null : origin, 1, 1));
                    if (mine) {
                        run.kick = 1;
                        run.recoil = Math.min(1, run.recoil + 0.4);
                    }
                }
            }
            case "_throw_fx" -> {
                String id = V.asString(r.arg(1));
                boolean predicted = V.asBool(r.arg(4));
                if (!(mine && predicted)) {
                    String cue = "shield_dome".equals(id) ? "gun_dome_throw" : "frag".equals(id) ? "gun_frag_throw" : "throw_bomb";
                    events.add(new GameEvent.Sound(cue, mine ? null : V.asVec3(r.arg(2)), 1, 1));
                }
                if (p != null) p.fireKick = 0.7;
            }
            case "_jam" -> {
                run.jamLeft = Math.max(run.jamLeft, 0.8);
                events.add(GameEvent.Sound.ui("jam"));
                events.add(new GameEvent.Notice("JAMMED — [R]", new V.Color(1, 0.5, 0.3, 1)));
            }
            case "_play_charge" -> events.add(GameEvent.Sound.ui("gun_disruptor_charge"));
            case "_pouch_full_feedback" -> events.add(new GameEvent.Notice(data.itemName(V.asString(r.arg(1))).toUpperCase() + " POUCH FULL",
                    new V.Color(1, 0.8, 0.4, 1)));
            case "_scrap_feedback" -> events.add(GameEvent.Sound.ui("pickup"));
            default -> {}
        }
    }

    // ---------------------------------------------------------------- enemies

    private void enemiesRpc(Rpc r) {
        switch (r.method()) {
            case "_spawn_enemy" -> {
                int id = V.asInt(r.arg(0));
                Ents.Enemy e = new Ents.Enemy(id);
                e.kind = V.asInt(r.arg(1));
                e.pos = e.target = V.asVec3(r.arg(2));
                e.small = V.asBool(r.arg(3));
                e.elite = r.argc() > 4 && V.asBool(r.arg(4));
                e.minibossWave = r.argc() > 5 ? V.asInt(r.arg(5)) : 0;
                if (e.minibossWave > 0) run.minibossId = id;
                run.enemies.put(id, e);
            }
            case "_sync_enemies" -> {
                int[] ids = V.asIntArray(r.arg(0));
                Vec3[] pos = V.asVec3Array(r.arg(1));
                float[] yaws = V.asFloatArray(r.arg(2));
                for (int i = 0; i < ids.length && i < pos.length; i++) {
                    Ents.Enemy e = run.enemies.get(ids[i]);
                    if (e == null) continue;
                    if (e.targetAge > 1e-3) e.vel = pos[i].sub(e.target).mul(1.0 / Math.max(0.03, e.targetAge));
                    e.target = pos[i];
                    if (i < yaws.length) e.targetYaw = yaws[i];
                    e.targetAge = 0;
                    double speed = e.vel.horizontalLength();
                    GameData.EnemyKind k = data.enemyKind(e.kind);
                    e.clock += 0.05 * (gait(k.id())[1] + speed * gait(k.id())[2]);
                }
            }
            case "_despawn_enemy" -> {
                Ents.Enemy e = run.enemies.remove(V.asInt(r.arg(0)));
                Ents.DeadEnemy d = new Ents.DeadEnemy();
                d.pos = r.argc() > 2 ? V.asVec3(r.arg(2)) : e != null ? e.pos : Vec3.ZERO;
                d.throwVec = r.argc() > 3 ? V.asVec3(r.arg(3)) : Vec3.ZERO;
                d.critical = r.argc() > 4 && V.asBool(r.arg(4));
                if (e != null) {
                    d.kind = e.kind;
                    d.small = e.small;
                    d.elite = e.elite;
                    d.miniboss = e.minibossWave > 0;
                    d.yaw = e.yaw;
                    run.dead.add(d);
                    if (e.id == run.minibossId) {
                        run.minibossId = -1;
                        run.minibossHp = -1;
                    }
                }
                events.add(GameEvent.Sound.at("enemy_death", d.pos));
            }
            case "_retire_enemies" -> {
                for (int id : V.asIntArray(r.arg(0))) run.enemies.remove(id);
            }
            case "_play_enemy_tell" -> {
                Ents.Enemy e = run.enemies.get(V.asInt(r.arg(0)));
                String cue = V.asString(r.arg(1));
                if (e != null) {
                    e.tell = cue;
                    e.tellLeft = V.asDouble(r.arg(2));
                    events.add(new GameEvent.Sound(cue, e.pos, Math.max(0.1, V.asDouble(r.arg(3))), 1));
                }
            }
            case "_play_enemy_molt" -> {
                Ents.Enemy e = run.enemies.get(V.asInt(r.arg(0)));
                if (e != null) e.molt = 1;
            }
            case "_enemy_impacts" -> {
                for (Object o : V.asList(r.arg(0))) {
                    List<Object> row = V.asList(o);
                    if (row.size() < 2) continue;
                    Ents.Enemy e = run.enemies.get(V.asInt(row.get(0)));
                    if (e == null) continue;
                    Vec3 dir = V.asVec3(row.get(1));
                    boolean crit = row.size() > 2 && V.asBool(row.get(2));
                    e.hurt = 1;
                    e.hurtSide = Vec3.right(e.yaw).dot(dir) >= 0 ? 1 : -1;
                    if (crit) e.headKick = 1;
                }
            }
            case "_sync_miniboss_hp" -> {
                run.minibossId = V.asInt(r.arg(0));
                run.minibossHp = V.asDouble(r.arg(1));
                run.minibossMax = V.asDouble(r.arg(2));
            }
            case "_receive_group_warning" -> {
                run.groupWarnings.add(V.asVec3(r.arg(0)));
                events.add(GameEvent.Sound.ui("incoming_group"));
            }
            case "_sync_progress" -> {
                run.progWave = V.asInt(r.arg(0));
                run.progLeft = V.asInt(r.arg(1));
                run.progTotal = V.asInt(r.arg(2));
                run.recovery = V.asDouble(r.arg(3));
                run.score = V.asInt(r.arg(4));
            }
            default -> {}
        }
    }

    /** {reach, freq, freq_per_speed, arm, leg, bounce, sway, lean} from infected_model.gd. */
    public static double[] gait(String id) {
        return switch (id) {
            case "gutter" -> new double[] {0.55, 5.0, 2.6, 0.70, 0.55, 0.025, 0.02, -0.25};
            case "mister", "cloudburst" -> new double[] {0.30, 2.4, 1.4, 0.20, 0.35, 0.060, 0.07, 0.03};
            case "sleet" -> new double[] {0.70, 5.5, 1.7, 0.55, 0.85, 0.050, 0.14, -0.15};
            case "hailstone" -> new double[] {0.25, 1.8, 1.7, 0.55, 0.36, 0.070, 0.06, -0.10};
            case "undertow" -> new double[] {0.24, 2.2, 1.7, 0.95, 0.45, 0.050, 0.06, -0.17};
            case "static" -> new double[] {0.57, 5.0, 1.7, 0.70, 0.45, 0.050, 0.12, -0.10};
            case "smog" -> new double[] {0.25, 1.8, 1.7, 0.55, 0.45, 0.080, 0.13, -0.10};
            case "thunderhead" -> new double[] {0.35, 3.3, 1.7, 0.55, 0.45, 0.110, 0.12, -0.10};
            default -> new double[] {1.15, 2.6, 1.7, 0.55, 0.45, 0.050, 0.06, -0.10};
        };
    }

    private void bossRpc(Rpc r) {
        switch (r.method()) {
            case "_sync" -> {
                if (run.boss == null) {
                    run.boss = new Ents.Boss();
                    run.boss.pos = V.asVec3(r.arg(0));
                }
                Ents.Boss b = run.boss;
                b.target = V.asVec3(r.arg(0));
                List<Object> parts = V.asList(r.arg(1));
                for (int i = 0; i < 4 && i < parts.size(); i++) b.parts[i] = V.asDouble(parts.get(i));
                int sacs = V.asInt(r.arg(2));
                if (sacs < b.sacs) {
                    events.add(GameEvent.Sound.at("explosion_big", b.pos));
                    events.add(new GameEvent.Shake(0.5));
                }
                b.sacs = sacs;
                b.burn = V.asDouble(r.arg(3));
                if (r.argc() > 4) b.orbitTarget = V.asDouble(r.arg(4));
            }
            case "_died" -> {
                if (run.boss != null) {
                    run.boss.alive = false;
                    run.boss.deathAge = 0;
                    Ents.Blast bl = new Ents.Blast();
                    bl.at = run.boss.pos;
                    bl.size = 14;
                    bl.life = 1.6;
                    bl.big = true;
                    bl.color = new V.Color(0.6, 1, 0.4, 1);
                    run.blasts.add(bl);
                }
                events.add(GameEvent.Sound.ui("explosion_big"));
                events.add(new GameEvent.Shake(1));
                events.add(new GameEvent.Glitch(1));
            }
            default -> {}
        }
    }

    // ---------------------------------------------------------------- loot / projectiles

    private boolean runMatches(Object runArg) {
        long id = V.asLong(runArg);
        return run.runId < 0 || id == run.runId;
    }

    private void lootRpc(Rpc r) {
        String m = r.method();
        if (m.equals("_snapshot")) {
            run.runId = V.asLong(r.arg(0));
            run.pickups.clear();
            for (Object o : V.asList(r.arg(1))) {
                List<Object> pair = V.asList(o);
                if (pair.size() >= 2) spawnPickup(V.asLong(pair.get(0)), pair.get(1));
            }
            run.effects.clear();
            for (Object o : V.asList(r.arg(2))) {
                List<Object> pair = V.asList(o);
                if (pair.size() >= 2) spawnEffect(V.asInt(pair.get(0)), pair.get(1));
            }
            run.found.clear();
            run.found.addAll(V.asStringList(r.arg(3)));
            run.starterChosen = V.asBool(r.arg(4));
            return;
        }
        if (!runMatches(r.arg(0))) return;
        switch (m) {
            case "_spawn" -> spawnPickup(V.asLong(r.arg(1)), r.arg(2));
            case "_remove" -> {
                Ents.Pickup p = run.pickups.remove(V.asLong(r.arg(1)));
                long collector = V.asLong(r.arg(2));
                if (collector == you) {
                    events.add(GameEvent.Sound.ui("pickup"));
                    if (p != null && p.isSupply()) {
                        events.add(new GameEvent.Notice("+ " + p.flavor.replace('_', ' ').toUpperCase(), new V.Color(0.7, 1, 0.7, 1)));
                    }
                }
            }
            case "_release" -> {
                Ents.Pickup p = run.pickups.get(V.asLong(r.arg(1)));
                if (p != null) {
                    p.claimPeer = 0;
                    p.claimLeft = 0;
                }
            }
            case "_effect_spawn" -> spawnEffect(V.asInt(r.arg(1)), r.arg(2));
            case "_flight" -> {
                for (Object o : V.asList(r.arg(1))) {
                    List<Object> row = V.asList(o);
                    if (row.size() < 3) continue;
                    Ents.Effect e = run.effects.get(V.asInt(row.get(0)));
                    if (e == null) continue;
                    e.pos = V.asVec3(row.get(1));
                    e.vel = V.asVec3(row.get(2));
                }
            }
            case "_effect_deploy" -> {
                Ents.Effect e = run.effects.get(V.asInt(r.arg(1)));
                if (e == null) return;
                e.deployed = true;
                e.pos = V.asVec3(r.arg(2));
                e.vel = Vec3.ZERO;
                e.lifeLeft = V.asDouble(r.arg(3));
                e.yaw = V.asDouble(r.arg(4));
                String cue = switch (e.id) {
                    case "shield_dome" -> "dome_deploy";
                    case "umbrella" -> "gun_umbrella_open";
                    case "sandbag" -> "gun_sandbag";
                    case "lightning_rod" -> "gun_lightning_rod";
                    case "bait_radio" -> "gun_bait_activate";
                    default -> "gun_field_deploy";
                };
                events.add(GameEvent.Sound.at(cue, e.pos));
            }
            case "_effect_end" -> {
                Ents.Effect e = run.effects.remove(V.asInt(r.arg(1)));
                Vec3 at = V.asVec3(r.arg(2));
                if (V.asBool(r.arg(3))) {
                    Ents.Blast b = new Ents.Blast();
                    b.at = at;
                    GameData.Item def = e != null ? data.item(e.id) : null;
                    b.size = def != null && def.weapon() != null && def.weapon().effectRadius() > 0 ? def.weapon().effectRadius() : 4;
                    b.color = e != null && "bleach_bomb".equals(e.id) ? new V.Color(0.85, 0.95, 1, 1) : new V.Color(1, 0.6, 0.2, 1);
                    run.blasts.add(b);
                    events.add(GameEvent.Sound.at(e != null && "bleach_bomb".equals(e.id) ? "gun_bleach_burst" : "explosion", at));
                    if (run.me.pos.distance(at) < 14) events.add(new GameEvent.Shake(0.5 * (1 - run.me.pos.distance(at) / 14)));
                } else if (e != null && "shield_dome".equals(e.id)) {
                    events.add(GameEvent.Sound.at("dome_collapse", at));
                }
            }
            case "_discover" -> {
                String id = V.asString(r.arg(1));
                if (!run.found.contains(id)) {
                    run.found.add(id);
                    events.add(new GameEvent.Toast("DISCOVERED " + data.itemName(id).toUpperCase(), new V.Color(0.4, 1, 0.85, 1)));
                }
            }
            case "_starter_accepted" -> {
                run.starterChosen = true;
                run.starterAccepted = true;
                events.add(GameEvent.Sound.ui("vcr_ff"));
            }
            default -> {}
        }
    }

    private void spawnPickup(long id, Object rowObj) {
        List<Object> row = V.asList(rowObj);
        if (row.size() < 3) return;
        Ents.Pickup p = new Ents.Pickup(id);
        p.pos = V.asVec3(row.get(0));
        p.item = Ents.Item.decode(row.get(1));
        p.flavor = V.asString(row.get(2));
        p.claimPeer = row.size() > 3 ? V.asLong(row.get(3)) : 0;
        p.claimLeft = p.claimPeer != 0 ? 7 : 0;
        run.pickups.put(id, p);
    }

    private void spawnEffect(int seq, Object rowObj) {
        List<Object> row = V.asList(rowObj);
        if (row.size() < 7) return;
        Ents.Effect e = new Ents.Effect(seq);
        e.id = V.asString(row.get(0));
        e.pos = V.asVec3(row.get(1));
        e.vel = V.asVec3(row.get(2));
        e.tier = V.asInt(row.get(3));
        e.deployed = V.asBool(row.get(4));
        e.lifeLeft = V.asDouble(row.get(5));
        e.yaw = V.asDouble(row.get(6));
        GameData.Item def = data.item(e.id);
        e.gravity = def != null && def.weapon() != null ? def.weapon().projectileGravity() : 1;
        run.effects.put(seq, e);
    }

    // ---------------------------------------------------------------- vending / airdrops

    private void crateRpc(Rpc r) {
        String m = r.method();
        if (!runMatches(r.arg(0))) return;
        switch (m) {
            case "_snapshot" -> {
                for (Map.Entry<Object, Object> e : V.asMap(r.arg(1)).entrySet()) {
                    stock(V.asString(e.getKey()), e.getValue());
                }
                List<Object> drop = V.asList(r.arg(2));
                if (drop.size() >= 2) {
                    Ents.Airdrop a = new Ents.Airdrop();
                    a.at = V.asVec3(drop.get(0));
                    a.descentLeft = V.asDouble(drop.get(1));
                    a.descentTotal = Math.max(a.descentLeft, 0.01);
                    run.airdrop = a;
                } else {
                    run.airdrop = null;
                }
            }
            case "_stock" -> stock(V.asString(r.arg(1)), r.arg(2));
            case "_reveal" -> {
                Ents.Cabinet c = run.cabinets.get(V.asString(r.arg(1)));
                if (c != null) c.doorOpen = 1.5;
                String title = V.asString(r.arg(4));
                String id = V.asString(r.arg(2));
                events.add(new GameEvent.Toast((title.isEmpty() ? "" : title + ": ") + data.itemName(id).toUpperCase(),
                        new V.Color(1, 0.85, 0.4, 1)));
                events.add(GameEvent.Sound.ui("crate_open"));
            }
            case "_announce_drop" -> {
                run.airdropAnnounced = true;
                events.add(new GameEvent.Banner("SURPLUS AIRDROP INBOUND", new V.Color(1, 0.8, 0.3, 1), 3));
            }
            case "_airdrop_spawn" -> {
                Ents.Airdrop a = new Ents.Airdrop();
                a.at = V.asVec3(r.arg(1));
                a.descentLeft = V.asDouble(r.arg(2));
                a.descentTotal = Math.max(0.01, a.descentLeft);
                run.airdrop = a;
                events.add(GameEvent.Sound.ui("gun_supply_drop"));
            }
            case "_remove_drop" -> run.airdrop = null;
            default -> {}
        }
    }

    private void stock(String key, Object offers) {
        Ents.Cabinet c = run.cabinets.computeIfAbsent(key, Ents.Cabinet::new);
        List<Object> l = V.asList(offers);
        for (int i = 0; i < 3; i++) c.offers[i] = i < l.size() ? Ents.Offer.decode(l.get(i)) : null;
    }

    // =================================================================== requests: lobby

    public void lobbyReady(boolean v) {
        send(Rpc.reliable("Net", "_request_ready", v));
    }

    public void lobbyVote(String mapId) {
        send(Rpc.reliable("Net", "_request_map_vote", mapId));
    }

    public void lobbyForceStart() {
        send(Rpc.reliable("Net", "_request_force_start"));
    }

    public void chat(String text) {
        if (text == null || text.isBlank()) return;
        send(Rpc.reliable("Net", "_request_chat", text.length() > 100 ? text.substring(0, 100) : text));
    }

    public void rename(String newName) {
        name = newName;
        send(Rpc.reliable("Net", "_request_name", newName));
    }

    public void setCosmetic(int newColor, int newSkin) {
        color = newColor;
        skin = newSkin;
        List<Object> cols = new ArrayList<>();
        for (int c : unlockedColors) cols.add((long) c);
        send(Rpc.reliable("Net", "_request_cosmetic", (long) newColor, (long) newSkin, cols));
    }

    public boolean myReady() {
        Ents.RosterEntry e = roster.get(you);
        return e != null && e.ready;
    }

    public boolean amFirstPeer() {
        return !roster.isEmpty() && roster.keySet().iterator().next() == you;
    }

    // =================================================================== requests: run

    private String selfPath() {
        return "Main/Players/P_" + you;
    }

    private String holderPath() {
        return selfPath() + "/Head/Camera3D/WeaponHolder";
    }

    public void requestStarter(int index) {
        // One request in flight at a time; the host grants a kit once per peer per run.
        if (!runReady() || run.starterChosen || run.starterRetry > 0) return;
        send(Rpc.reliable("Main/RunLoot", "_request_starter", run.runId, (long) index));
        run.starterRetry = 1.5;
    }

    public void selectSlot(int s) {
        if (!runReady() || s < 0 || s > 4) return;
        Ents.Item held = run.held();
        send(Rpc.reliable(holderPath(), "_action", run.runId, "select", held != null ? held.serial() : 0L, (long) s));
        events.add(GameEvent.Sound.ui("ui_click"));
    }

    public void cycleSlot(int dir) {
        if (run == null) return;
        selectSlot(Math.floorMod(run.slot + dir, 5));
    }

    /** 0 = frag, 1 = shield dome, -1 = none. Pressing the active pouch again clears it. */
    public void selectPouch(int which) {
        if (!runReady()) return;
        String want = which == 0 ? "frag" : which == 1 ? "shield_dome" : "";
        if (want.equals(run.pouch)) which = -1;
        send(Rpc.reliable(holderPath(), "_action", run.runId, "select_pouch", 0L, (long) which));
    }

    public void reload() {
        if (!runReady()) return;
        Ents.Item h = run.held();
        if (h == null) return;
        send(Rpc.reliable(holderPath(), "_action", run.runId, "reload", h.serial(), -1L));
    }

    public void dropHeld() {
        if (!runReady()) return;
        Ents.Item h = run.held();
        if (h == null) return;
        send(Rpc.reliable(holderPath(), "_action", run.runId, "drop", h.serial(), -1L));
    }

    public void dropSlot(int s) {
        if (!runReady() || s < 0 || s > 4 || run.slots[s] == null) return;
        send(Rpc.reliable(holderPath(), "_action", run.runId, "drop_slot", run.slots[s].serial(), (long) s));
    }

    public void swapSlots(int from, int to) {
        if (!runReady() || from == to || run.slots[from] == null) return;
        send(Rpc.reliable(holderPath(), "_action", run.runId, "swap", run.slots[from].serial(), (long) (from * 5 + to)));
    }

    public void toggleTarp() {
        if (!runReady() || !run.hasTarp) return;
        boolean v = !run.me.tarpRaised;
        send(Rpc.reliable(selfPath(), "_push_tarp", v));
    }

    public void readyUp() {
        if (!runReady() || run.voting()) return;
        if ((run.phase == 0 || run.phase == 4) && run.phaseTimeLeft > 3) send(Rpc.reliable("GameManager", "_request_ready"));
    }

    public void draftVote(int index) {
        if (run == null || !run.draftOpen || index < 0 || index > 2) return;
        run.myDraftVote = index;
        send(Rpc.reliable("GameManager/MutationRoll", "_request_vote", (long) index));
        events.add(GameEvent.Sound.ui("ui_click"));
    }

    public void tapeChoice(boolean keepPlaying) {
        if (run == null || !run.tapeChoice) return;
        send(Rpc.reliable("GameManager", "_request_tape_choice", keepPlaying));
    }

    public void togglePause() {
        if (run == null) return;
        send(Rpc.reliable("GameManager", "_request_pause_rpc", !run.paused, name));
    }

    /** Contextual ping at whatever the player looks at. */
    public void ping(String forcedKind) {
        if (!runReady()) return;
        Vec3 eye = run.me.eye(), dir = run.me.lookDir();
        double hit = run.world != null ? run.world.raycast(eye, dir, 120) : -1;
        double reach = hit < 0 ? 120 : hit;
        // enemies near the look ray
        Ents.Enemy best = null;
        double bestScore = 1e9;
        for (Ents.Enemy e : run.enemies.values()) {
            Vec3 c = e.pos.add(0, 1.0, 0);
            double t = c.sub(eye).dot(dir);
            if (t < 0 || t > reach + 1) continue;
            double off = eye.add(dir.mul(t)).distance(c);
            if (off < 1.2 + t * 0.03 && t < bestScore) {
                bestScore = t;
                best = e;
            }
        }
        String kind;
        Vec3 pos;
        int enemyId = 0;
        if (forcedKind != null) {
            kind = forcedKind;
            pos = eye.add(dir.mul(Math.min(reach, 60)));
        } else if (best != null) {
            kind = "enemy";
            pos = best.pos;
            enemyId = best.id;
        } else if ("downed".equals(run.me.state)) {
            kind = "revive";
            pos = run.me.pos;
        } else {
            kind = "go";
            pos = eye.add(dir.mul(Math.max(0, reach - 0.1)));
            for (Ents.Pickup p : run.pickups.values()) {
                if (p.pos.distance(pos) < 2.0) {
                    kind = p.isSupply() ? switch (p.flavor) {
                        case "ammo", "ammo_box" -> p.flavor;
                        case "health" -> "health";
                        case "suit" -> "suit";
                        case "tarp" -> "tarp";
                        default -> "supply";
                    } : "crate";
                    pos = p.pos;
                    break;
                }
            }
            for (MapData.Decon d : run.map.decon) if (d.pos().distance(pos) < 3) { kind = "decon"; pos = d.pos(); }
        }
        if (!throttle("ping", 250)) return;
        send(Rpc.reliable("Main/Pings", "_request_ping", kind, pos, (long) enemyId));
    }

    private boolean throttle(String key, long ms) {
        long now = System.nanoTime() / 1_000_000;
        Long last = lastSent.get(key);
        if (last != null && now - last < ms) return false;
        lastSent.put(key, now);
        return true;
    }

    // =================================================================== firing

    /** Set by the platform every frame. */
    public boolean fireHeld, firePressed, aimHeld;
    private double fireCooldown, chargeTimer = -1, throwCooldown, meleeCooldown;

    private void updateFiring(double dt) {
        Run r = run;
        fireCooldown = Math.max(0, fireCooldown - dt);
        throwCooldown = Math.max(0, throwCooldown - dt);
        meleeCooldown = Math.max(0, meleeCooldown - dt);
        r.me.aiming = aimHeld && "ok".equals(r.me.state) && r.pouch.isEmpty() && !r.blocked();
        boolean pressed = firePressed;
        firePressed = false;
        if (r.blocked()) return;
        if ("turned".equals(r.me.state)) {
            if (pressed && meleeCooldown <= 0) {
                meleeCooldown = data.player.meleeCooldown();
                send(Rpc.reliable(selfPath(), "_request_melee"));
                events.add(GameEvent.Sound.ui("hit_flesh"));
            }
            return;
        }
        if (!"ok".equals(r.me.state)) return;
        Vec3 eye = r.me.eye(), dir = r.me.lookDir();
        if (!r.pouch.isEmpty()) {
            if (pressed && throwCooldown <= 0) {
                int have = "frag".equals(r.pouch) ? r.frags : r.shieldDomes;
                if (have <= 0) return;
                throwCooldown = 0.35;
                r.me.sprintLock = 0.3;
                send(Rpc.reliable(holderPath(), "_request_throw", r.runId, r.pouch, eye, dir));
                events.add(GameEvent.Sound.ui("frag".equals(r.pouch) ? "gun_frag_throw" : "gun_dome_throw"));
            }
            return;
        }
        Ents.Item held = r.held();
        if (held == null) return;
        GameData.Item def = data.item(held.id());
        GameData.Weapon w = def != null ? def.weapon() : null;
        boolean gun = def != null && def.isGun();
        boolean automatic = w != null && w.automatic();
        double interval = w != null ? w.fireInterval() : 0.4;
        if (r.playerMutations.contains("reflex_tendons")) interval *= 0.8;
        if (r.me.tarpRaised) return;
        // charge weapons (Disruptor)
        if (w != null && w.chargeTime() > 0) {
            if (pressed && chargeTimer < 0 && fireCooldown <= 0 && held.count() > 0 && r.reloadLeft <= 0) {
                send(Rpc.reliable(holderPath(), "_action", r.runId, "charge", held.serial(), -1L));
                chargeTimer = w.chargeTime();
                r.me.sprintLock = w.chargeTime() + 0.25;
            }
            if (chargeTimer >= 0) {
                chargeTimer -= dt;
                if (chargeTimer < 0) {
                    shoot(held, eye, dir, gun, w);
                    fireCooldown = interval;
                }
            }
            return;
        }
        boolean wants = automatic ? fireHeld : pressed;
        if (!wants || fireCooldown > 0) return;
        if (gun) {
            if (r.jamLeft > 0) return;
            boolean shell = w != null && w.shellReload();
            if (r.reloadLeft > 0 && !shell) return;
            if (held.count() <= 0) {
                if (pressed) {
                    if (r.reserveFor(data, held) > 0) reload();
                    else events.add(GameEvent.Sound.ui("ui_tick"));
                }
                return;
            }
        }
        shoot(held, eye, dir, gun, w);
        fireCooldown = interval;
    }

    private void shoot(Ents.Item held, Vec3 eye, Vec3 dir, boolean gun, GameData.Weapon w) {
        Run r = run;
        r.me.sprintLock = 0.25;
        r.me.sprinting = false;
        boolean predict = gun;
        send(Rpc.reliable(holderPath(), "_request_shot", r.runId, held.serial(), eye, dir, r.me.aiming, predict));
        if (predict) {
            r.kick = 1;
            r.recoil = Math.min(1, r.recoil + 0.4);
            r.lastShotAt = r.clock;
            if (w != null && !w.shotSound().isEmpty()) events.add(GameEvent.Sound.ui(w.shotSound()));
        }
    }

    // =================================================================== interaction

    /** Set by the platform every frame. */
    public boolean interactHeld, interactPressed;
    /** What the interact key would do right now, for the HUD prompt (empty = nothing). */
    public String interactPrompt = "";
    /** 0..1 hold progress for the prompt. */
    public double interactProgress;
    private String holdKey = "";
    private double holdTime;
    private boolean crateHoldBegun;
    private String crateKey = "", crateMode = "";
    private long crateOffer;
    private boolean selfReviveUsedThisWave;
    private int selfReviveWave = -1;

    private record Target(String key, String prompt, double hold, Runnable finish, Runnable begin, Runnable cancel) {}

    private void updateInteraction(double dt) {
        Run r = run;
        boolean pressed = interactPressed;
        interactPressed = false;
        Target t = r.blocked() ? null : findTarget();
        if (t == null) {
            cancelHold();
            interactPrompt = "";
            interactProgress = 0;
            return;
        }
        interactPrompt = t.prompt;
        if (t.hold <= 0) {
            interactProgress = 0;
            if (pressed) t.finish.run();
            return;
        }
        if (interactHeld) {
            if (!holdKey.equals(t.key)) {
                cancelHold();
                holdKey = t.key;
                holdTime = 0;
                if (t.begin != null) t.begin.run();
            }
            holdTime += dt;
            interactProgress = Math.min(1, holdTime / t.hold);
            if (holdTime >= t.hold) {
                t.finish.run();
                holdKey = "";
                holdTime = 0;
                crateHoldBegun = false;
                interactProgress = 0;
            }
        } else {
            cancelHold();
            interactProgress = 0;
        }
        lastTarget = t;
    }

    private Target lastTarget;

    private void cancelHold() {
        if (!holdKey.isEmpty() && lastTarget != null && lastTarget.cancel != null && lastTarget.key.equals(holdKey)) lastTarget.cancel.run();
        holdKey = "";
        holdTime = 0;
        crateHoldBegun = false;
    }

    private Target findTarget() {
        Run r = run;
        Vec3 feet = r.me.pos, eye = r.me.eye(), dir = r.me.lookDir();
        String st = r.me.state;
        if (selfReviveWave != r.wave) {
            selfReviveWave = r.wave;
            selfReviveUsedThisWave = false;
        }
        if ("downed".equals(st)) {
            if (roster.size() <= 1 && !selfReviveUsedThisWave) {
                String path = "/root/Main/Players/P_" + you + "/ReviveSpot";
                return new Target("self_revive", "HOLD [E] SELF-REVIVE", 3.0, () -> {
                    send(Rpc.reliable("GameManager", "_request_interact", new V.NodePath(path)));
                    selfReviveUsedThisWave = true;
                }, null, null);
            }
            return null;
        }
        if (!"ok".equals(st)) return null;
        // revive teammates
        for (Ents.Player p : r.players.values()) {
            if (p.local || !"downed".equals(p.state)) continue;
            if (p.pos.distance(feet) <= 2.2) {
                String path = "/root/Main/Players/P_" + p.id + "/ReviveSpot";
                return new Target("revive_" + p.id, "HOLD [E] REVIVE " + p.name.toUpperCase(), 3.0,
                        () -> send(Rpc.reliable("GameManager", "_request_interact", new V.NodePath(path))), null, null);
            }
        }
        // world pickups (weapons/items): in reach and in view with line of sight
        Ents.Pickup bestP = null;
        double bestDot = 0.9;
        for (Ents.Pickup p : r.pickups.values()) {
            if (p.isSupply() || p.item == null) continue;
            if (p.claimPeer != 0 && p.claimPeer != you && p.claimLeft > 0) continue;
            Vec3 c = p.pos.add(0, 0.28, 0);
            if (c.distance(feet.add(0, 0.9, 0)) > 2.55 && c.distance(eye) > 2.55) continue;
            Vec3 to = c.sub(eye);
            double dd = to.normalized().dot(dir);
            if (dd > bestDot && (r.world == null || r.world.lineOfSight(eye, c))) {
                bestDot = dd;
                bestP = p;
            }
        }
        if (bestP != null) {
            Ents.Pickup p = bestP;
            String tier = p.item.tierName();
            return new Target("pickup_" + p.id, "[E] TAKE " + (tier.isEmpty() ? "" : tier + " ") + data.itemName(p.item.id()).toUpperCase(), 0,
                    () -> {
                        Ents.Item h = r.held();
                        send(Rpc.reliable("Main/RunLoot", "_claim", r.runId, p.id, h != null ? h.serial() : 0L, (long) r.slot));
                    }, null, null);
        }
        // decon showers
        for (MapData.Decon d : r.map.decon) {
            if (d.interactPos().distance(eye) <= 2.2 + 1.5 && d.pos().distance(feet) <= 2.2 + 1.0) {
                Ents.Player self = r.self();
                double suit = self != null ? self.suit : 100;
                if (r.deconCharges <= 0) return new Target("decon_empty", "DECON SHOWER EMPTY", 0, () -> {}, null, null);
                if (suit >= 99) return new Target("decon_full", "SUIT INTACT", 0, () -> {}, null, null);
                return new Target("decon_" + d.name(), "HOLD [E] DECONTAMINATE (" + r.deconCharges + ")", d.holdTime(),
                        () -> send(Rpc.reliable("GameManager", "_request_interact", new V.NodePath(d.absoluteInteractPath()))),
                        null, null);
            }
        }
        // vending bays, ammo, airdrop
        Target crate = crateTarget(eye);
        if (crate != null) return crate;
        return null;
    }

    private static final double[][] BAY_OFFSETS = {{-0.62, 1.25, -0.58}, {0, 1.25, -0.58}, {0.62, 1.25, -0.58}};
    private static final double[] AMMO_OFFSET = {-0.68, 0.56, -0.58};

    public static Vec3 cabinetPad(MapData.Vending v, double[] off) {
        return v.pos().add(new Vec3(off[0], off[1], off[2]).rotateY(v.yaw()));
    }

    private Target crateTarget(Vec3 eye) {
        Run r = run;
        Target best = null;
        double bestD = 2.8;
        for (MapData.Vending v : r.map.vending) {
            Ents.Cabinet c = r.cabinets.get(v.key());
            for (int i = 0; i < 3; i++) {
                Vec3 pad = cabinetPad(v, BAY_OFFSETS[i]);
                double d = pad.distance(eye);
                if (d >= bestD) continue;
                Ents.Offer o = c != null ? c.offers[i] : null;
                if (o == null) continue;
                if (pad.sub(eye).normalized().dot(r.me.lookDir()) < 0.8) continue;
                bestD = d;
                String mode = "offer_" + (i + 1);
                String label = "HOLD [E] BUY " + (o.tier() > 0 ? new Ents.Item(0, o.itemId(), o.tier(), 0).tierName() + " " : "")
                        + data.itemName(o.itemId()).toUpperCase() + " — " + o.price() + " SCRAP";
                best = crateHold(v.key(), mode, o.serial(), label);
            }
            Vec3 ammo = cabinetPad(v, AMMO_OFFSET);
            double d = ammo.distance(eye);
            if (d < bestD && ammo.sub(eye).normalized().dot(r.me.lookDir()) > 0.75) {
                bestD = d;
                best = crateHold(v.key(), "ammo", 0, "HOLD [E] AMMO REFILL");
            }
        }
        if (r.airdrop != null && r.airdrop.descentLeft <= 0) {
            Vec3 pad = r.airdrop.at.add(0, 0.85, 0);
            if (pad.distance(eye) < Math.max(bestD, 2.8)) best = crateHold("Airdrop", "airdrop", 0, "HOLD [E] OPEN AIRDROP");
        }
        return best;
    }

    private Target crateHold(String key, String mode, long offerSerial, String label) {
        Run r = run;
        return new Target("crate_" + key + "_" + mode, label, 0.6,
                () -> send(Rpc.reliable("GameManager/CrateManager", "_hold_request", r.runId, key, mode, "finish", offerSerial)),
                () -> send(Rpc.reliable("GameManager/CrateManager", "_hold_request", r.runId, key, mode, "begin", offerSerial)),
                () -> send(Rpc.reliable("GameManager/CrateManager", "_hold_request", r.runId, key, mode, "cancel", offerSerial)));
    }
}
