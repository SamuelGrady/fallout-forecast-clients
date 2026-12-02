package dev.falloutforecast.mc.client.render;

import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.data.MapData;
import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.game.Run;
import dev.falloutforecast.mc.core.gltf.Pose;
import dev.falloutforecast.mc.core.gltf.Rigs;
import dev.falloutforecast.mc.core.json.Json;
import dev.falloutforecast.mc.core.math.Mat4;
import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.V;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws a run: sky, level, squad, infected, boss, loot, projectiles, weather and first-person weapon into a
 * 4:3 off-screen target, then composites it to Minecraft's framebuffer through the VHS post pass.
 */
public final class SceneRenderer {
    private final AssetSource assets;
    private final GameData data;
    public final Models models;
    private Shader world, sky, fx, post;
    private DynMesh sphere, disc, tube, quad, rain, stream;
    private int fbo, colorTex, depthRb, fbW, fbH;
    public final Environment env = new Environment();
    private final Map<String, Object> weaponsMeta;
    private final Map<Long, Rigs.PlayerAnim> playerAnims = new HashMap<>();
    private double time;

    // camera
    public Mat4 view = new Mat4(), proj = new Mat4(), viewProj = new Mat4();
    public Vec3 eye = Vec3.ZERO;
    public double camYaw, camPitch, camRoll, fovDeg = 75;
    /** The 4:3 (or full window) rectangle the scene occupies, in window pixels (GL origin bottom-left). */
    public int rectX, rectY, rectW, rectH;

    // presentation inputs (set by the screen each frame)
    public boolean retro = true, widescreen;
    public double glitch, shake, aim;
    public double mcFov = 75;
    private double sprintFov, bobPhase, swayX, swayY;

    public SceneRenderer(AssetSource assets, GameData data) {
        this.assets = assets;
        this.data = data;
        this.models = new Models(assets);
        Map<String, Object> wm;
        try {
            wm = Json.obj(Json.parseObject(assets.readText("weapons/weapons.json")), "weapons");
        } catch (RuntimeException e) {
            wm = Map.of();
        }
        this.weaponsMeta = wm;
    }

    private void init() {
        if (world != null) return;
        world = new Shader("ff_world", Shader.WORLD_VERT, Shader.WORLD_FRAG);
        sky = new Shader("ff_sky", Shader.SKY_VERT, Shader.SKY_FRAG);
        fx = new Shader("ff_fx", Shader.FX_VERT, Shader.FX_FRAG);
        post = new Shader("ff_post", Shader.POST_VERT, Shader.POST_FRAG);
        sphere = DynMesh.sphere(10, 16);
        disc = DynMesh.disc(24);
        tube = DynMesh.tube(16);
        quad = DynMesh.screenQuad();
        rain = DynMesh.rain(5000, 1987);
        stream = new DynMesh();
    }

    // =================================================================== frame

    public void render(ClientGame game, double dt) {
        Run run = game.run;
        if (run == null) return;
        Gl.begin();
        try {
            init();
            time += dt;
            layout();
            ensureTarget();
            Gl.bindFramebuffer(fbo);
            Gl.viewport(0, 0, fbW, fbH);
            Gl.setReversed(true);
            env.update(run.map.environment, run, (float) run.lightningFlash);
            setupCamera(run, dt);
            Gl.clear(env.fogSrgb[0], env.fogSrgb[1], env.fogSrgb[2], 1);
            drawSky(run);
            world.use();
            worldUniforms(run);
            drawLevel(run, true);
            drawActors(game, run, dt, true);
            // translucent
            Gl.blendAlpha();
            Gl.depth(true, false);
            world.use();
            drawLevel(run, false);
            drawActors(game, run, 0, false);
            drawFx(run);
            Gl.noBlend();
            Gl.depth(true, true);
            drawViewmodel(game, run, dt);
            composite(run);
        } finally {
            Gl.end();
        }
    }

    private void layout() {
        int ww = Gl.windowWidth(), wh = Gl.windowHeight();
        if (widescreen) {
            rectX = 0;
            rectY = 0;
            rectW = ww;
            rectH = wh;
        } else {
            int w = Math.min(ww, wh * 4 / 3);
            int h = w * 3 / 4;
            rectX = (ww - w) / 2;
            rectY = (wh - h) / 2;
            rectW = w;
            rectH = h;
        }
    }

    private void ensureTarget() {
        int h = Math.max(240, Math.min(rectH, 720));
        int w = Math.max(1, (int) Math.round(h * (double) rectW / rectH));
        if (fbo != 0 && w == fbW && h == fbH) return;
        if (fbo != 0) {
            GL30.glDeleteFramebuffers(fbo);
            com.mojang.blaze3d.platform.GlStateManager._deleteTexture(colorTex);
            GL30.glDeleteRenderbuffers(depthRb);
        }
        fbW = w;
        fbH = h;
        colorTex = Gl.genTexture();
        Gl.bindTexture(0, colorTex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        depthRb = GL30.glGenRenderbuffers();
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, depthRb);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, Gl.hasClipControl() ? GL30.GL_DEPTH_COMPONENT32F : org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24, w, h);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
        fbo = GL30.glGenFramebuffers();
        Gl.bindFramebuffer(fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTex, 0);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depthRb);
        Gl.bindTexture(0, 0);
    }

    private void setupCamera(Run run, double dt) {
        Ents.Player self = run.self();
        eye = run.me.eye();
        camYaw = run.me.yaw;
        camPitch = run.me.pitch;
        camRoll = 0;
        if (self != null && "downed".equals(self.state)) camRoll = 0.25;
        double sh = shake + run.viewPunch * 0.25;
        if (sh > 0) {
            camYaw += (Math.random() - 0.5) * 0.02 * sh;
            camPitch += (Math.random() - 0.5) * 0.02 * sh;
        }
        camPitch += run.recoil * 0.035;
        sprintFov += ((run.me.sprinting ? 6.0 : 0.0) - sprintFov) * (1 - Math.exp(-6 * dt));
        double adsFov = mcFov;
        Ents.Item held = run.held();
        if (held != null) {
            Object meta = weaponsMeta.get(held.id());
            if (meta != null) adsFov = Json.num(meta, "ads_fov", mcFov);
        }
        fovDeg = mcFov + sprintFov + (adsFov - mcFov - sprintFov) * aim;
        double aspect = (double) fbW / fbH;
        proj = projection(fovDeg, aspect, 0.05, 400);
        view = Mat4.view(eye, camYaw, camPitch, camRoll);
        viewProj = Mat4.mul(proj, view);
    }

    /** Reversed-Z infinite projection when the scene runs reversed, a standard one otherwise. */
    private static Mat4 projection(double fovDeg, double aspect, double near, double far) {
        return Gl.reversed ? Mat4.perspectiveReversed(Math.toRadians(fovDeg), aspect, near)
                : Mat4.perspective(Math.toRadians(fovDeg), aspect, Math.max(near, 0.1), far);
    }

    // =================================================================== passes

    private void drawSky(Run run) {
        Gl.depth(false, false);
        Gl.cull(false);
        Gl.noBlend();
        sky.use();
        Mat4 rot = Mat4.view(Vec3.ZERO, camYaw, camPitch, camRoll);
        Mat4 vp = Mat4.mul(Mat4.perspective(Math.toRadians(fovDeg), (double) fbW / fbH, 0.1, 100), rot);
        sky.mat4("uInvViewProj", invert(vp));
        sky.v3("uTop", env.skyTop);
        sky.v3("uHorizon", env.skyHorizon);
        sky.v3("uGround", env.ground);
        sky.v3("uGroundHorizon", env.groundHorizon);
        sky.v3("uFogColor", env.fogSrgb);
        sky.f("uFogAmount", Math.min(0.85, run.intensity * 0.9));
        sky.f("uEnergy", env.skyEnergy);
        sky.f("uFlash", env.flash);
        sky.f("uCurve", env.skyCurve);
        sky.f("uTime", time);
        sky.f("uStorm", run.intensity);
        quad.draw();
        Gl.depth(true, true);
    }

    private void worldUniforms(Run run) {
        Shader s = world;
        s.mat4("uView", view.m);
        s.mat4("uProj", proj.m);
        s.f("uSnap", retro ? 120 : 0);
        s.v2("uViewport", fbW, fbH);
        s.v3("uAmbient", env.ambient);
        Vec3 sd = new Vec3(env.sunDir[0], env.sunDir[1], env.sunDir[2]).normalized();
        s.v3("uSunDir", sd.x(), sd.y(), sd.z());
        s.v3("uSunColor", env.sunColor);
        s.v3("uFogColor", env.fogColor);
        s.f("uFogBegin", env.fogBegin);
        s.f("uFogEnd", env.fogEnd);
        s.f("uFogMax", env.fogMax);
        s.f("uFlash", env.flash);
        s.f("uWet", Math.min(1, run.intensity * 1.2));
        s.f("uWind", run.intensity);
        s.f("uWindTime", time);
        s.f("uExposure", env.exposure);
        s.i("uTex", 0);
        // nearest 16 omni lights (neon, lamps)
        List<MapData.Light> lights = new ArrayList<>(run.map.lights);
        lights.sort((a, b) -> Double.compare(a.pos().distanceSq(eye), b.pos().distanceSq(eye)));
        int n = Math.min(16, lights.size());
        float[] pos = new float[48], col = new float[48], range = new float[16];
        for (int i = 0; i < n; i++) {
            MapData.Light l = lights.get(i);
            pos[i * 3] = (float) l.pos().x();
            pos[i * 3 + 1] = (float) l.pos().y();
            pos[i * 3 + 2] = (float) l.pos().z();
            float[] c = Environment.lin(Environment.rgb(l.color()));
            float e = (float) l.energy() * 1.6f;
            col[i * 3] = c[0] * e;
            col[i * 3 + 1] = c[1] * e;
            col[i * 3 + 2] = c[2] * e;
            range[i] = (float) Math.max(0.5, l.range());
        }
        s.i("uLightCount", n);
        s.v3array("uLightPos", pos, n);
        s.v3array("uLightColor", col, n);
        s.farray("uLightRange", range, n);
    }

    private void drawLevel(Run run, boolean opaque) {
        GpuModel map = models.get("maps/" + run.mapId + ".glb");
        if (map == null) return;
        GpuModel.Style st = new GpuModel.Style();
        map.draw(world, new Mat4(), null, st, opaque);
        // decon showers
        GpuModel shower = models.get("props/decon_shower_cells.glb");
        if (shower != null) {
            for (MapData.Decon d : run.map.decon) {
                Pose p = new Pose(shower.gltf);
                for (int i = 0; i < 4; i++) if (i >= run.deconCharges) p.hide("Cell" + i);
                double spray = run.deconSpray.getOrDefault(d.name(), 0.0);
                if (spray <= 0) p.hide("Spray");
                else p.rotY("HeadRing", time * 6);
                shower.draw(world, new Mat4().translate(d.pos().add(0, 1.0, 0)), p::local, GpuModel.Style.NONE, opaque);
            }
        }
        // vending cabinets with their stock floating in the bays
        GpuModel vend = models.get("props/vending_station.glb");
        for (MapData.Vending v : run.map.vending) {
            Mat4 root = new Mat4().translate(v.pos()).rotateY(v.yaw());
            if (vend != null) vend.draw(world, root, null, GpuModel.Style.NONE, opaque);
            Ents.Cabinet c = run.cabinets.get(v.key());
            if (c == null || !opaque) continue;
            double[][] bays = {{-0.62, 1.25, -0.58}, {0, 1.25, -0.58}, {0.62, 1.25, -0.58}};
            for (int i = 0; i < 3; i++) {
                Ents.Offer o = c.offers[i];
                if (o == null) continue;
                GpuModel item = models.get("weapons/pickup/" + o.itemId() + ".glb");
                if (item == null) continue;
                Vec3 pad = ClientGame.cabinetPad(v, bays[i]);
                Mat4 m = new Mat4().translate(pad.add(0, 0.08 * Math.sin(time * 2 + i), 0)).rotateY(time * 0.8 + i).scale(0.55);
                item.draw(world, m, null, tierStyle(o.tier()), true);
            }
        }
        // airdrop
        if (run.airdrop != null) {
            GpuModel ad = models.get("props/airdrop.glb");
            if (ad != null) {
                double fall = run.airdrop.descentLeft * 6.0;
                Pose p = new Pose(ad.gltf);
                if (run.airdrop.descentLeft <= 0) p.hide("Parachute");
                p.rotY("BeaconRingOuter", time * 1.5);
                p.rotY("BeaconRingInner", -time * 2.2);
                ad.draw(world, new Mat4().translate(run.airdrop.at.add(0, fall, 0)), p::local, GpuModel.Style.NONE, opaque);
            }
        }
    }

    private GpuModel.Style tierStyle(int tier) {
        GpuModel.Style s = new GpuModel.Style();
        if (tier == 1) s.emissiveAdd = new float[] {0.05f, 0.18f, 0.25f};
        if (tier == 2) s.emissiveAdd = new float[] {0.3f, 0.1f, 0.3f};
        return s;
    }

    private void drawActors(ClientGame game, Run run, double dt, boolean opaque) {
        // squad
        for (Ents.Player p : run.players.values()) {
            if (p.local) continue; // first person
            if ("out".equals(p.state)) continue;
            Rigs.PlayerAnim anim = playerAnims.computeIfAbsent(p.id, k -> new Rigs.PlayerAnim());
            String path = "turned".equals(p.state) ? "characters/enemies/turned.glb"
                    : "characters/player/" + data.skinKey(p.skin) + "_" + data.colorKey(p.color) + ".glb";
            GpuModel m = models.get(path);
            if (m == null) m = models.get("characters/player/standard_" + data.colorKey(p.color) + ".glb");
            if (m == null) continue;
            Pose pose = new Pose(m.gltf);
            if (opaque) Rigs.posePlayer(pose, anim, p, dt, !p.heldId.isEmpty());
            else Rigs.posePlayer(pose, anim, p, 0, !p.heldId.isEmpty());
            Mat4 root = new Mat4().translate(p.pos).rotateY(p.yaw).rotateZ(Rigs.playerRootRoll(anim));
            GpuModel.Style st = new GpuModel.Style();
            if (p.invuln) st.emissiveAdd = new float[] {0.15f, 0.15f, 0.15f};
            if (p.hurtPulse > 0) st.emissiveAdd = new float[] {(float) p.hurtPulse * 0.5f, 0, 0};
            m.draw(world, root, pose::local, st, opaque);
            // third-person weapon on WeaponMount
            if (!p.heldId.isEmpty() && !"turned".equals(p.state)) {
                GpuModel w = models.get("weapons/view/" + p.heldId + ".glb");
                int mount = m.gltf.node("WeaponMount");
                if (w != null && mount >= 0) {
                    Mat4[] wm = m.gltf.worldMatrices(root, pose::local);
                    Mat4 mm = new Mat4(wm[mount]).scale(1.6).translate(-0.026, 0.045, -0.033);
                    w.draw(world, mm, null, tierStyle(p.heldTier), opaque);
                }
            }
        }
        // infected
        for (Ents.Enemy e : run.enemies.values()) {
            String type = enemyModel(e.kind, e.minibossWave);
            GpuModel m = models.get("characters/enemies/" + type + ".glb");
            if (m == null) continue;
            Pose pose = new Pose(m.gltf);
            Rigs.poseInfected(pose, type, e);
            double scale = e.small ? 0.6 : 1.0;
            Mat4 root = new Mat4().translate(e.pos).rotateY(e.yaw).scale(scale);
            GpuModel.Style st = new GpuModel.Style();
            if (e.elite) st.emissiveAdd = new float[] {0.25f, 0.05f, 0.05f};
            if (e.flash > 0) st.emissiveAdd = new float[] {(float) e.flash, (float) e.flash, (float) e.flash};
            if (e.hurt > 0.6) st.emissiveAdd = new float[] {0.4f, 0.4f, 0.4f};
            if (e.molt > 0) st.a = (float) (1 - e.molt * 0.6);
            m.draw(world, root, pose::local, st, opaque);
        }
        // death ragdolls: fall over along the throw vector, then sink
        for (Ents.DeadEnemy d : run.dead) {
            String type = enemyModel(d.kind, d.miniboss ? 3 : 0);
            GpuModel m = models.get("characters/enemies/" + type + ".glb");
            if (m == null) continue;
            double fall = Math.min(1, d.age / 0.45);
            Vec3 tv = d.throwVec.withY(0);
            double tilt = fall * Math.PI / 2;
            Vec3 slide = tv.lengthSq() > 1e-6 ? tv.normalized().mul(Math.min(1.5, tv.length() * 0.15) * fall) : Vec3.ZERO;
            double sink = Math.max(0, d.age - 1.5) * 0.6;
            double axisYaw = tv.lengthSq() > 1e-6 ? Math.atan2(-tv.x(), -tv.z()) : d.yaw;
            Mat4 root = new Mat4().translate(d.pos.add(slide).add(0, -sink, 0)).rotateY(axisYaw).rotateX(-tilt)
                    .rotateY(d.yaw - axisYaw).scale(d.small ? 0.6 : 1.0);
            GpuModel.Style st = new GpuModel.Style();
            st.a = (float) Math.max(0, 1 - Math.max(0, d.age - 1.8) / 0.7);
            if (st.a < 0.999f && opaque) continue;
            m.draw(world, root, null, st, opaque);
        }
        // boss
        if (run.boss != null) {
            GpuModel m = models.get("characters/enemies/cumulus.glb");
            if (m != null) {
                Pose pose = new Pose(m.gltf);
                Rigs.poseBoss(pose, run.boss);
                GpuModel.Style st = new GpuModel.Style();
                st.emissiveBoost = (float) (run.boss.burn > 0 ? 0.6 : 0);
                if (!run.boss.alive) st.a = (float) Math.max(0, 1 - run.boss.deathAge / 2);
                m.draw(world, new Mat4().translate(run.boss.pos), pose::local, st, opaque);
            }
        }
        // pickups
        for (Ents.Pickup p : run.pickups.values()) {
            String path = p.isSupply() ? "props/" + supplyModel(p.flavor) + ".glb"
                    : p.item != null ? "weapons/pickup/" + p.item.id() + ".glb" : null;
            if (path == null) continue;
            GpuModel m = models.get(path);
            if (m == null) continue;
            double bob = Math.sin(p.age * 2.2 + p.id) * 0.06;
            Mat4 root = new Mat4().translate(p.pos.add(0, 0.12 + bob, 0)).rotateY(p.age * 1.2);
            m.draw(world, root, null, p.item != null ? tierStyle(p.item.tier()) : GpuModel.Style.NONE, opaque);
        }
        // projectiles & deployables
        for (Ents.Effect e : run.effects.values()) {
            String path = effectModel(e);
            GpuModel m = path != null ? models.get(path) : null;
            if (m == null) continue;
            Mat4 root = new Mat4().translate(e.pos);
            GpuModel.Style st = new GpuModel.Style();
            if (e.deployed) {
                root.rotateY(e.yaw);
                if ("shield_dome".equals(e.id)) {
                    double grow = Math.min(1, e.age * 3);
                    root.scale(grow);
                    st.a = 0.55f;
                    st.emissiveAdd = new float[] {0.1f, 0.25f, 0.35f};
                    if (e.lifeLeft < 2 && Math.sin(time * 18) > 0) st.emissiveAdd = new float[] {0.45f, 0.35f, 0.1f};
                }
            } else {
                Vec3 v = e.vel;
                if (v.lengthSq() > 1e-4) {
                    double yaw = Math.atan2(-v.x(), -v.z());
                    double pitch = Math.atan2(v.y(), v.horizontalLength());
                    root.rotateY(yaw).rotateX(pitch);
                }
                if (!"harpoon".equals(e.id) && !"nail_driver".equals(e.id)) root.rotateX(e.spin);
            }
            m.draw(world, root, null, st, opaque);
        }
        // enemy spores in flight
        for (Ents.Spore s : run.spores.values()) {
            GpuModel m = models.get(s.acid ? "projectiles/acid_glob.glb" : "projectiles/spore_glob.glb");
            if (m == null) continue;
            m.draw(world, new Mat4().translate(s.position()).scale(s.cloudburst ? 1.8 : 1.0), null, GpuModel.Style.NONE, opaque);
        }
    }

    private String enemyModel(int kind, int minibossWave) {
        String id = data.enemyKind(kind).id();
        if (minibossWave > 0 && "mister".equals(id)) return "cloudburst";
        return id;
    }

    private static String supplyModel(String flavor) {
        return switch (flavor) {
            case "ammo" -> "pickup_ammo";
            case "health" -> "pickup_health";
            case "suit", "decon" -> "pickup_suit";
            case "scrap" -> "pickup_scrap";
            case "scrap_large" -> "pickup_scrap_large";
            default -> "pickup_supply";
        };
    }

    private String effectModel(Ents.Effect e) {
        if (e.deployed) {
            return switch (e.id) {
                case "shield_dome" -> "props/shield_dome.glb";
                case "umbrella" -> "props/umbrella_open.glb";
                case "sandbag" -> "props/sandbag_wall.glb";
                case "lightning_rod" -> "props/lightning_rod_planted.glb";
                case "bug_bomb" -> "props/bug_bomb_canister.glb";
                default -> models.exists("projectiles/" + e.id + ".glb") ? "projectiles/" + e.id + ".glb" : null;
            };
        }
        String p = "projectiles/" + e.id + ".glb";
        return models.exists(p) ? p : "projectiles/frag.glb";
    }

    // =================================================================== effects

    private void drawFx(Run run) {
        fx.use();
        fx.mat4("uView", view.m);
        fx.mat4("uProj", proj.m);
        fx.v3("uFogColor", env.fogSrgb);
        fx.f("uFogBegin", env.fogBegin);
        fx.f("uFogEnd", env.fogEnd);
        fx.f("uFogMax", env.fogMax);
        fx.i("uRain", 0);
        Gl.cull(false);
        // puddles
        fx.i("uMode", 1);
        V.Color pc = null;
        for (MapData.Puddle p : run.map.puddles) {
            double r = run.puddleRadius(p);
            if (r <= 0.05) continue;
            V.Color c = Run.hexColor(env.acid ? p.acidColor() : p.color());
            fx.mat4("uModel", new Mat4().translate(p.pos().x(), p.floorY() + 0.02, p.pos().z()).scale(r, 1, r).m);
            fx.v4("uColor", c.r(), c.g(), c.b(), Math.max(0.35, c.a()));
            disc.draw();
            pc = c;
        }
        // raised tarps: a 2 m canvas over the holder (exposure radius)
        for (Ents.Player p : run.players.values()) {
            if (!p.tarp || "out".equals(p.state)) continue;
            Vec3 at = p.local ? run.me.pos : p.pos;
            fx.mat4("uModel", new Mat4().translate(at.add(0, 2.35, 0)).scale(2.0, 1, 2.0).m);
            fx.v4("uColor", 0.25, 0.45, 0.75, 0.55);
            fx.i("uMode", 0);
            disc.draw();
        }
        // hazard clouds
        for (Ents.Cloud c : run.clouds.values()) {
            double grow = Math.min(1, c.age * 2.5);
            fx.mat4("uModel", new Mat4().translate(c.at.add(0, c.radius * 0.35, 0)).scale(c.radius * grow, c.radius * 0.55 * grow, c.radius * grow).m);
            fx.v4("uColor", 0.45, 0.9, 0.25, 0.28 * c.fade);
            fx.i("uMode", 0);
            sphere.draw();
        }
        // blasts
        Gl.blendAdd();
        for (Ents.Blast b : run.blasts) {
            double k = b.age / b.life;
            double r = b.size * (0.3 + 0.7 * Math.sqrt(k));
            fx.mat4("uModel", new Mat4().translate(b.at).scale(r).m);
            fx.v4("uColor", b.color.r(), b.color.g(), b.color.b(), (1 - k) * (b.big ? 0.7 : 0.5));
            fx.i("uMode", 0);
            sphere.draw();
        }
        // tracers, arcs, lightning bolts, Undertow/Static beams, group warnings
        stream.reset();
        for (Ents.Tracer t : run.tracers) {
            float a = (float) (1 - t.age / t.life);
            stream.beam(t.from, t.to, eye, 0.035, (float) t.color.r(), (float) t.color.g(), (float) t.color.b(), a * 0.3f, a);
        }
        for (Ents.Arc arc : run.arcs) {
            float a = (float) (1 - arc.age / arc.life);
            for (int i = 0; i + 1 < arc.points.size(); i++) {
                Vec3 p0 = jitter(arc.points.get(i), 0.15), p1 = jitter(arc.points.get(i + 1), 0.15);
                stream.beam(p0, p1, eye, 0.12, (float) arc.color.r(), (float) arc.color.g(), (float) arc.color.b(), a, a);
            }
        }
        for (Ents.Strike s : run.strikes) {
            float a = (float) (1 - s.age / s.life);
            Vec3 top = s.tactical ? s.pos.add(0, 60, 0) : eye.add(Math.sin(s.seed) * 70, 70, Math.cos(s.seed) * 70);
            Vec3 bottom = s.tactical ? s.pos : top.add(0, -40, 0);
            Vec3 prev = top;
            java.util.Random rnd = new java.util.Random(s.seed);
            for (int i = 1; i <= 8; i++) {
                Vec3 next = top.lerp(bottom, i / 8.0).add((rnd.nextDouble() - 0.5) * 3, 0, (rnd.nextDouble() - 0.5) * 3);
                if (i == 8) next = bottom;
                stream.beam(prev, next, eye, s.tactical ? 0.5 : 1.2, 0.85f, 0.9f, 1f, a, a);
                prev = next;
            }
        }
        if (stream.size() > 0) {
            fx.mat4("uModel", new Mat4().m);
            fx.v4("uColor", 1, 1, 1, 1);
            fx.i("uMode", 0);
            stream.draw();
        }
        Gl.blendAlpha();
        // rain (and its acid colour)
        if (run.raining() || run.intensity > 0.02) {
            double k = Math.min(1, run.intensity / 0.7);
            fx.i("uRain", 1);
            fx.f("uRainTime", time);
            fx.v3("uRainOrigin", eye.x(), eye.y(), eye.z());
            fx.f("uRainBox", 26);
            fx.f("uRainLen", 0.45 + run.intensity * 0.5);
            fx.v3("uRainWind", 2.5 * run.intensity, 0, 1.2 * run.intensity);
            float[] rc = env.rainColor;
            fx.v4("uColor", rc[0], rc[1], rc[2], rc[3] * k);
            fx.i("uMode", 0);
            rain.draw();
            fx.i("uRain", 0);
        }
    }

    private static Vec3 jitter(Vec3 p, double amt) {
        return p.add((Math.random() - 0.5) * amt, (Math.random() - 0.5) * amt, (Math.random() - 0.5) * amt);
    }

    // =================================================================== first-person weapon

    private void drawViewmodel(ClientGame game, Run run, double dt) {
        Ents.Player self = run.self();
        if (self == null || !"ok".equals(self.state)) return;
        String id = !run.pouch.isEmpty() ? run.pouch : run.held() != null ? run.held().id() : null;
        if (id == null) return;
        GpuModel m = models.get("weapons/view/" + id + ".glb");
        if (m == null) return;
        Object meta = weaponsMeta.get(id);
        double[] vp = triple(meta, "view_position", 0.15, -0.15, -0.3);
        double[] vr = triple(meta, "view_rotation_degrees", 0, 0, 0);
        double vs = meta != null ? Json.num(meta, "view_scale", 1) : 1;
        double relief = meta != null ? Json.num(meta, "ads_eye_relief", 0.3) : 0.3;
        double[] sight = triple(meta, "sight", Double.NaN, 0, 0);
        // walk bob (weapon_holder.gd)
        double speed = run.me.vel.horizontalLength();
        bobPhase += dt * speed * 1.6;
        double bobK = Math.min(speed, 6.0) / 6.0 * (1 - aim * 0.85);
        double bx = Math.sin(bobPhase) * 0.012 * bobK, by = Math.abs(Math.cos(bobPhase)) * 0.014 * bobK;
        Mat4 basis = new Mat4().rotateEulerYXZ(Math.toRadians(vr[0]), Math.toRadians(vr[1]), Math.toRadians(vr[2])).scale(vs);
        Vec3 hip = new Vec3(vp[0], vp[1], vp[2]);
        Vec3 ads;
        if (!Double.isNaN(sight[0])) ads = new Vec3(0, 0, -relief).sub(basis.transformDir(new Vec3(sight[0], sight[1], sight[2])));
        else ads = new Vec3(0, -0.12, vp[2] - 0.08);
        Vec3 pos = hip.lerp(ads, aim).add(bx, by, 0);
        double kick = run.kick, recoil = run.recoil;
        pos = pos.add(0, 0, 0.08 * kick);
        double reload = run.reloadTotal > 0 && run.reloadLeft > 0 ? 1 - run.reloadLeft / run.reloadTotal : 0;
        double dip = Math.sin(Math.PI * reload);
        pos = pos.add(0, -0.08 * dip, 0);
        if (run.me.sprinting) pos = pos.add(-0.04, -0.04, 0.02);
        Mat4 cam = new Mat4().translate(eye).rotateY(camYaw).rotateX(camPitch).rotateZ(camRoll);
        Mat4 local = new Mat4().translate(pos).rotateX(Math.toRadians(6 * kick + 8 * recoil) + dip * 0.5)
                .rotateZ(run.me.sprinting ? 0.35 : 0).rotateEulerYXZ(Math.toRadians(vr[0]), Math.toRadians(vr[1]), Math.toRadians(vr[2]))
                .scale(vs);
        Mat4 w = Mat4.mul(cam, local);
        Pose pose = new Pose(m.gltf);
        String part = meta != null ? Json.str(meta, "animated_part", "") : "";
        double partT = reload > 0 ? reload : Math.max(0, 1 - (run.clock - run.lastShotAt) / 0.35);
        Rigs.poseWeaponPart(pose, part, partT, time * 4);
        Gl.clearDepth();
        world.use();
        world.mat4("uView", view.m);
        Mat4 vmProj = projection(Math.min(fovDeg, 75), (double) fbW / fbH, 0.01, 50);
        world.mat4("uProj", vmProj.m);
        world.f("uSnap", retro ? 160 : 0);
        Ents.Item held = run.held();
        m.draw(world, w, pose::local, held != null && run.pouch.isEmpty() ? tierStyle(held.tier()) : GpuModel.Style.NONE, true);
        Gl.blendAlpha();
        Gl.depth(true, false);
        m.draw(world, w, pose::local, GpuModel.Style.NONE, false);
        Gl.noBlend();
        Gl.depth(true, true);
        // muzzle flash
        if (run.clock - run.lastShotAt < 0.05 && meta != null) {
            double[] mz = triple(meta, "muzzle", 0, 0, -0.4);
            Vec3 mw = w.transformPoint(new Vec3(mz[0], mz[1], mz[2]));
            fx.use();
            fx.mat4("uView", view.m);
            fx.mat4("uProj", vmProj.m);
            fx.i("uRain", 0);
            fx.i("uMode", 0);
            fx.f("uFogMax", 0);
            Gl.blendAdd();
            fx.mat4("uModel", new Mat4().translate(mw).scale(0.06).m);
            fx.v4("uColor", 1, 0.85, 0.5, 0.9);
            sphere.draw();
            Gl.noBlend();
        }
    }

    private static double[] triple(Object meta, String key, double x, double y, double z) {
        if (meta == null) return new double[] {x, y, z};
        Object v = ((Map<?, ?>) meta).get(key);
        double[] d = Json.doubles(v);
        return d.length >= 3 ? d : new double[] {x, y, z};
    }

    // =================================================================== composite

    private void composite(Run run) {
        Gl.end(); // back to Minecraft's framebuffer with a clean state
        Gl.begin();
        Gl.viewport(rectX, rectY, rectW, rectH);
        Gl.depth(false, false);
        Gl.noBlend();
        Gl.cull(false);
        post.use();
        Gl.bindTexture(0, colorTex);
        post.i("uScreen", 0);
        post.v2("uSize", rectW, rectH);
        post.f("uLines", 240);
        post.f("uLevels", 32);
        post.f("uDither", 1);
        post.f("uBleed", 0.75);
        post.f("uScanline", 0.18);
        post.f("uVignette", 0.35);
        post.f("uGlitch", Math.min(1, glitch));
        post.f("uTime", time);
        post.i("uEnabled", retro ? 1 : 0);
        double hurt = run.hurtFlash;
        post.v4("uOverlay", 0.7, 0.05, 0.05, Math.min(0.45, hurt * 0.45));
        quad.draw();
        Gl.viewport(0, 0, Gl.windowWidth(), Gl.windowHeight());
    }

    // =================================================================== helpers

    /** World → window pixel (origin top-left) inside the scene rect; null if behind the camera. */
    public double[] project(Vec3 p) {
        double[] c = viewProj.project(p);
        if (c[3] <= 0.05) return null;
        double nx = c[0] / c[3], ny = c[1] / c[3];
        double x = rectX + (nx * 0.5 + 0.5) * rectW;
        double yUp = rectY + (ny * 0.5 + 0.5) * rectH;
        return new double[] {x, Gl.windowHeight() - yUp, c[3]};
    }

    public void forget(String mapId) {
        if (mapId != null) models.evict("maps/" + mapId + ".glb");
        playerAnims.clear();
    }

    public void prefetch(String mapId) {
        models.prefetch("maps/" + mapId + ".glb");
        for (String p : List.of("props/decon_shower_cells.glb", "props/vending_station.glb", "props/airdrop.glb",
                "characters/enemies/drip.glb", "characters/enemies/gutter.glb", "characters/enemies/mister.glb")) {
            models.prefetch(p);
        }
    }

    public boolean mapReady(String mapId) {
        return models.get("maps/" + mapId + ".glb") != null;
    }

    /** 4x4 inverse (general). */
    static float[] invert(Mat4 mm) {
        float[] m = mm.m, inv = new float[16];
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10];
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10];
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9];
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9];
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10];
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10];
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9];
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9];
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6];
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6];
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5];
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5];
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6];
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6];
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5];
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5];
        float det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12];
        if (Math.abs(det) < 1e-20f) return new Mat4().m;
        for (int i = 0; i < 16; i++) inv[i] /= det;
        return inv;
    }

    public void close() {
        models.close();
    }
}
