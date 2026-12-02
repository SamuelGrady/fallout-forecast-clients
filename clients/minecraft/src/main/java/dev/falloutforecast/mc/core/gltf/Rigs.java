package dev.falloutforecast.mc.core.gltf;

import dev.falloutforecast.mc.core.game.ClientGame;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.math.Vec3;

/**
 * Procedural animation of the exported rigs, ported from {@code player_model.gd}, {@code infected_model.gd}
 * and {@code boss_cumulus.gd} (equations documented in the asset pack README).
 */
public final class Rigs {
    private Rigs() {}

    /** Persistent per-player animation state. */
    public static final class PlayerAnim {
        public double speedSmooth, clock, downBlend, time;
    }

    public static void posePlayer(Pose p, PlayerAnim a, Ents.Player pl, double dt, boolean shouldered) {
        Vec3 v = pl.vel;
        double horiz = v.horizontalLength();
        a.time += dt;
        a.speedSmooth += (horiz - a.speedSmooth) * (1 - Math.exp(-10 * dt));
        boolean sprinting = a.speedSmooth > 6.5;
        a.clock += dt * (2.0 + a.speedSmooth * 1.6);
        double stride = Math.max(0, Math.min(1.3, a.speedSmooth / 5.0));
        // local velocity z (Godot: +z = backwards)
        Vec3 local = v.rotateY(-pl.yaw);
        double backwards = local.z() > 0.4 ? -1 : 1;
        boolean downed = "downed".equals(pl.state);
        a.downBlend += Math.signum((downed ? 1 : 0) - a.downBlend) * Math.min(Math.abs((downed ? 1 : 0) - a.downBlend), 3.0 * dt);
        double db = a.downBlend;
        for (int i = 0; i < 2; i++) {
            double phase = Math.PI * i;
            String side = i == 0 ? "L" : "R";
            p.rotX("Leg" + side, Math.sin(a.clock + phase) * 0.7 * stride * backwards);
            p.rotX("Shin" + side, -Math.max(0, -Math.sin(a.clock + phase)) * 1.1 * stride - 0.05);
        }
        double bob = Math.abs(Math.sin(a.clock)) * 0.05 * stride;
        double breathe = Math.sin(a.time * 2.0) * 0.012;
        p.posY("Hips", 0.92 + bob - db * 0.62);
        double pitch = pl.pitch;
        p.rotX("Torso", -pitch * 0.35 + (sprinting ? 0.25 : 0.06) + breathe);
        p.rotX("Head", -pitch * 0.55);
        double aimLift = -pitch * 0.65;
        if ("turned".equals(pl.state)) {
            p.rot("ArmL", 1.4 + Math.sin(a.clock) * 0.15, 0, 0.1);
            p.rot("ArmR", 1.4 - Math.sin(a.clock) * 0.15, 0, -0.1);
            p.rotX("ForearmL", 0.2);
            p.rotX("ForearmR", 0.3);
            p.rotX("Torso", 0.35);
            p.rot("Head", 0.3, 0, 0.35);
        } else if (sprinting) {
            p.rot("ArmL", 0.6 + Math.sin(a.clock) * 0.25, 0, 0.2);
            p.rot("ArmR", 0.9 - Math.sin(a.clock) * 0.25, 0, -0.25);
            p.rotX("ForearmL", 1.2);
            p.rotX("ForearmR", 1.1);
        } else if (shouldered) {
            p.rot("ArmL", 1.25 + aimLift, 0.15, 0.25);
            p.rot("ArmR", 1.35 + aimLift, -0.3, -0.35);
            p.rotX("ForearmL", 0.55);
            p.rotX("ForearmR", 0.25);
        } else {
            p.rot("ArmL", Math.sin(a.clock) * 0.4 * stride, 0, 0.08);
            p.rot("ArmR", -Math.sin(a.clock) * 0.4 * stride, 0, -0.08);
            p.rotX("ForearmL", 0.25);
            p.rotX("ForearmR", 0.25);
        }
        if (db > 0) {
            double crawl = Math.sin(a.time * 3.0);
            p.rot("ArmR", lerp(1.35 + aimLift, 2.6 + crawl * 0.3, db), 0, lerp(-0.35, -0.2, db));
            p.rotX("LegL", lerp(0, 0.3 + crawl * 0.2, db));
        }
    }

    /** Root roll applied by the renderer while downed: {@code root.rot.z = lerp(0, 1.35, down_blend)}. */
    public static double playerRootRoll(PlayerAnim a) {
        return lerp(0, 1.35, a.downBlend);
    }

    public static void poseInfected(Pose p, String type, Ents.Enemy e) {
        double[] g = ClientGame.gait(type);
        double reach = g[0], arm = g[3], leg = g[4], bounce = g[5], sway = g[6], lean = g[7];
        double horiz = e.vel.horizontalLength();
        double amount = Math.max(0, Math.min(1.2, horiz / 3.5));
        double clock = e.clock;
        for (int i = 0; i < 2; i++) {
            String side = i == 0 ? "L" : "R";
            double phase = i == 0 ? 0 : Math.PI;
            double restZ = "sleet".equals(type) ? (i == 0 ? 0.38 : -0.38) : "undertow".equals(type) ? (i == 0 ? 0.15 : -0.15) : Double.NaN;
            p.rot("Arm" + side, reach + Math.sin(clock + phase) * arm * amount * 0.4 + e.anticipation * 1.1 - e.attack * 1.3 - e.hurt * 0.7,
                    Double.NaN, restZ);
            p.rotX("Elbow" + side, 0.25 + 0.2 * Math.sin(clock * 0.7 + i) + e.attack * 0.6);
            double legPhase = i == 0 ? Math.PI : 0;
            p.rotX("Leg" + side, Math.sin(clock + legPhase) * leg * amount);
            p.rotX("Knee" + side, -Math.max(0, -Math.sin(clock + legPhase)) * 0.7 * amount - 0.08);
        }
        p.posY("Body", Math.abs(Math.sin(clock)) * bounce * Math.max(amount, 0.2));
        p.rot("Body", lean + e.hurt * 0.35, Double.NaN, Math.sin(clock * 0.5) * sway + e.hurt * 0.22 * e.hurtSide);
        p.rotX("Head", e.headKick * 0.7);
        p.rotX("Jaw", 0.18 + 0.1 * Math.abs(Math.sin(clock * 3.1)) + e.anticipation * 0.4 + e.attack * 0.3);
        if ("thunderhead".equals(type)) {
            double charge = Math.min(1, e.anticipation);
            double s = 1 + charge * (0.53 + 0.035 * Math.sin(12 * e.age));
            p.scale("Body", s, s, s);
        }
        if ("static".equals(type)) {
            boolean on = Math.sin(e.age * 37) > 0.2;
            if (!on) p.hide("Sparks");
        }
        if (e.isCloudburst()) {
            p.rotY("MinibossMantle", e.age * 2.4);
            p.rotY("MinibossHalo", e.age * 2.4);
            p.rotY("MinibossGroundAura", -e.age * 0.9);
        }
    }

    public static void poseBoss(Pose p, Ents.Boss b) {
        p.rotY("Body", b.bodyRot);
        p.rot("StormCrownOuter", Double.NaN, b.crownOuter, -0.18 + Math.sin(b.clock * 1.4) * 0.1);
        p.rot("StormCrownInner", -0.26 + Math.cos(b.clock * 1.7) * 0.1, b.crownInner, Double.NaN);
        for (int i = 0; i < 3; i++) {
            String sac = "^SacHalo" + i; // the sac node itself is unnamed in the export
            boolean alive = b.parts[i] > 0;
            double a = b.orbit + i * Math.PI * 2 / 3;
            p.pos(sac, Math.cos(a) * 5.0, -1.2, Math.sin(a) * 5.0);
            double pulse = 1 + 0.12 * Math.sin(5 * b.clock + i * 2.1);
            if (!alive) p.hide(sac);
            else p.scale("SacHalo" + i, pulse, pulse, pulse);
            p.rot("SacHalo" + i, b.clock * 1.4, b.clock * 1.9, 0);
        }
        boolean exposed = b.sacs == 0;
        if (exposed) p.hide("Shell");
        else p.hide("^CoreRings");
        p.rot("CoreRings", b.clock * 1.1, b.clock * 2.2, 0);
    }

    /** Animated weapon part offsets (item_pose.gd). {@code t} is 0..1 action progress. */
    public static void poseWeaponPart(Pose p, String part, double t, double spin) {
        if (part == null || part.isEmpty()) return;
        float[] rest = p.restPosition(part);
        double k = Math.sin(Math.PI * Math.max(0, Math.min(1, t)));
        switch (part) {
            case "Pump" -> p.pos(part, rest[0], rest[1], rest[2] + 0.055 * k);
            case "Magazine" -> p.pos(part, rest[0], rest[1] - 0.095 * k, rest[2]);
            case "Cylinder" -> {
                p.pos(part, rest[0] - 0.048 * k, rest[1], rest[2]);
                p.rotZ(part, spin);
            }
            case "Bolt" -> p.pos(part, rest[0], rest[1], rest[2] + 0.045 * k);
            case "Barrel" -> p.rotX(part, -0.72 * k);
            case "Fan" -> p.rotX(part, spin * 8);
            case "Dish" -> p.rotY(part, spin * 3);
            case "Lid" -> p.rotX(part, -1.4 * k);
            default -> {}
        }
    }

    static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
