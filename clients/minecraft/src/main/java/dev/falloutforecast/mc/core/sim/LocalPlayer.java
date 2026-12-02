package dev.falloutforecast.mc.core.sim;

import dev.falloutforecast.mc.core.data.GameData;
import dev.falloutforecast.mc.core.data.MapData;
import dev.falloutforecast.mc.core.math.Vec3;

import java.util.List;

/**
 * The player this client owns: a port of {@code player.gd}'s {@code _physics_process} movement
 * (capsule, accel/friction, coyote time, jump buffer, crouch, sprint rules, enemy pull) plus the
 * shelter/puddle exposure test of client-responsibilities §3.
 */
public final class LocalPlayer {
    /** Per-tick controls, already resolved from keyboard/mouse/gamepad. */
    public static final class Controls {
        /** Godot input vector: x = right, y = back (forward is -1). Length ≤ 1. */
        public double moveX, moveY;
        public boolean jumpPressed, crouchHeld, sprintHeld;
    }

    private final GameData.Player p;
    public Vec3 pos;
    public Vec3 vel = Vec3.ZERO;
    public double yaw, pitch;
    public double height;
    public boolean crouching, sprinting, onFloor;
    public String state = "ok";
    public boolean aiming, tarpRaised;
    public double sprintLock;
    public double speedScale = 1, jumpScale = 1;
    private Vec3 enemyPull = Vec3.ZERO, appliedPull = Vec3.ZERO;
    private double coyote, jumpBuffer;
    /** Distance walked since the last footstep (for audio). */
    public double stepDistance;
    public boolean footstep;
    public double landingImpact;
    private double airSpeed;
    public boolean sheltered, inPuddle;

    public LocalPlayer(GameData.Player p, Vec3 spawn, double yaw) {
        this.p = p;
        this.pos = spawn;
        this.yaw = yaw;
        this.height = p.standHeight();
    }

    public double eyeHeight() {
        return height - p.eyeBelowTop();
    }

    public Vec3 eye() {
        return pos.add(0, eyeHeight(), 0);
    }

    public Vec3 lookDir() {
        return Vec3.look(yaw, pitch);
    }

    public void look(double dYaw, double dPitch) {
        yaw += dYaw;
        double lim = Math.toRadians(p.maxPitchDeg());
        pitch = Math.max(-lim, Math.min(lim, pitch + dPitch));
    }

    public void teleport(Vec3 to, double newYaw) {
        pos = to;
        yaw = newYaw;
        vel = Vec3.ZERO;
        enemyPull = Vec3.ZERO;
        appliedPull = Vec3.ZERO;
    }

    public void receivePull(Vec3 impulse) {
        enemyPull = impulse;
    }

    /** Puddle tug used by the Undertow enemy mutation. */
    public interface PuddleField {
        /** Active puddle centres and current radii. */
        List<double[]> activePuddles();
    }

    public void step(double dt, Controls c, PhysicsWorld world, boolean undertow, boolean hydroSkin, PuddleField puddles) {
        footstep = false;
        landingImpact = 0;
        if ("out".equals(state)) {
            vel = Vec3.ZERO;
            return;
        }
        boolean wasFloor = onFloor;
        double vy = vel.y();
        if (onFloor) {
            coyote = p.coyoteTime();
        } else {
            vy -= p.gravity() * dt;
            coyote -= dt;
        }
        if (c.jumpPressed) jumpBuffer = p.jumpBuffer();
        else jumpBuffer -= dt;

        if (c.crouchHeld) crouching = true;
        else if (crouching && canStand(world)) crouching = false;
        double target = crouching ? p.crouchHeight() : p.standHeight();
        if ("downed".equals(state)) target = p.downedHeight();
        height = moveToward(height, target, p.crouchTransitionSpeed() * dt);

        if (jumpBuffer > 0 && coyote > 0 && !crouching && !"downed".equals(state)) {
            vy = p.jumpVelocity() * jumpScale;
            jumpBuffer = 0;
            coyote = 0;
        }

        double ix = c.moveX, iy = c.moveY;
        double il = Math.hypot(ix, iy);
        if (il > 1) {
            ix /= il;
            iy /= il;
        }
        // direction = basis * (x, 0, y): right * x + back * y
        Vec3 right = Vec3.right(yaw), back = Vec3.forward(yaw).neg();
        Vec3 dir = right.mul(ix).add(back.mul(iy));
        sprintLock = Math.max(0, sprintLock - dt);
        sprinting = c.sprintHeld && !crouching && iy < -0.1 && "ok".equals(state) && !aiming && sprintLock <= 0;
        double speed = p.walkSpeed();
        switch (state) {
            case "downed" -> speed = p.crawlSpeed();
            case "turned" -> speed = p.turnedSpeed();
            default -> {
                if (crouching) speed = p.crouchSpeed();
                else if (sprinting) speed = p.sprintSpeed();
                speed *= speedScale;
                if (tarpRaised || aiming) speed = Math.min(speed, p.walkSpeed() * 0.7);
            }
        }
        double accel = onFloor ? p.groundAccel() : p.airAccel();
        Vec3 own = vel.sub(appliedPull);
        double hx = own.x(), hz = own.z();
        double tx = dir.x() * speed, tz = dir.z() * speed;
        double dx = tx - hx, dz = tz - hz, dl = Math.hypot(dx, dz), step = accel * dt;
        if (dl <= step || dl < 1e-9) {
            hx = tx;
            hz = tz;
        } else {
            hx += dx / dl * step;
            hz += dz / dl * step;
        }
        if ("ok".equals(state) && undertow && puddles != null) {
            double scale = hydroSkin ? 0.3 : 1.0;
            for (double[] pd : puddles.activePuddles()) {
                double r = pd[3];
                if (r <= 0.25) continue;
                double ox = pd[0] - pos.x(), oz = pd[2] - pos.z();
                double d = Math.hypot(ox, oz);
                if (d > 0.25 && d < r + 1.8) {
                    double falloff = 1 - Math.max(0, Math.min(1, d / (r + 1.8)));
                    hx += ox / d * 22 * falloff * scale * dt;
                    hz += oz / d * 22 * falloff * scale * dt;
                }
            }
        }
        double pl = enemyPull.length();
        enemyPull = pl <= 22 * dt ? Vec3.ZERO : enemyPull.mul((pl - 22 * dt) / pl);
        appliedPull = "ok".equals(state) ? enemyPull : Vec3.ZERO;
        vel = new Vec3(hx, vy, hz).add(appliedPull);

        moveAndSlide(dt, world, wasFloor);

        if (onFloor && ("ok".equals(state) || "turned".equals(state))) {
            stepDistance += Math.hypot(vel.x(), vel.z()) * dt;
            if (stepDistance >= 1.9) {
                stepDistance = 0;
                footstep = true;
            }
        }
        if (!onFloor) airSpeed = Math.min(airSpeed, vel.y());
        else {
            if (!wasFloor && airSpeed < -4) landingImpact = -airSpeed;
            airSpeed = 0;
        }
    }

    private void moveAndSlide(double dt, PhysicsWorld world, boolean wasFloor) {
        double floorCos = Math.cos(Math.toRadians(45));
        Vec3 motion = vel.mul(dt);
        int steps = Math.max(1, (int) Math.ceil(motion.length() / 0.15));
        Vec3 stepMotion = motion.mul(1.0 / steps);
        boolean floor = false;
        Vec3 v = vel;
        for (int i = 0; i < steps; i++) {
            Vec3 target = pos.add(stepMotion);
            PhysicsWorld.Resolve r = world == null ? null : world.resolveCapsule(target, p.capsuleRadius(), height, floorCos);
            if (r == null) {
                pos = target;
                continue;
            }
            pos = r.feet;
            for (Vec3 n : r.normals) {
                double into = v.dot(n);
                if (into < 0) {
                    if (n.y() >= floorCos) {
                        // landing on walkable ground: stop vertical motion but keep horizontal speed
                        v = new Vec3(v.x(), Math.max(0, v.y()), v.z());
                    } else {
                        v = v.sub(n.mul(into));
                    }
                    appliedPull = appliedPull.sub(n.mul(Math.min(0, appliedPull.dot(n))));
                }
            }
            if (r.onFloor) floor = true;
            stepMotion = v.mul(dt / steps);
        }
        // floor snap (floor_snap_length = 0.3) while walking down steps/slopes
        if (!floor && wasFloor && v.y() <= 0 && world != null) {
            for (double drop = 0.05; drop <= 0.3001; drop += 0.05) {
                PhysicsWorld.Resolve r = world.resolveCapsule(pos.add(0, -drop, 0), p.capsuleRadius(), height, floorCos);
                if (r.onFloor) {
                    pos = r.feet;
                    floor = true;
                    break;
                }
            }
        }
        if (floor && v.y() < 0) v = new Vec3(v.x(), 0, v.z());
        // safety net: never fall forever out of the map
        if (pos.y() < -40) {
            pos = new Vec3(pos.x(), 5, pos.z());
            v = Vec3.ZERO;
        }
        vel = v;
        onFloor = floor;
    }

    private boolean canStand(PhysicsWorld world) {
        if (world == null) return true;
        double extra = p.standHeight() - height + 0.05;
        double r = p.capsuleRadius();
        // the capsule top must be free: cast from the current top upward
        Vec3 top = pos.add(0, height - r, 0);
        double hit = world.raycast(top, Vec3.UP, extra + r);
        if (hit >= 0) return false;
        PhysicsWorld.Resolve res = world.resolveCapsule(pos.add(0, 0.02, 0), r * 0.95, p.standHeight(), 0.7);
        return !res.hitCeiling && res.feet.sub(pos.add(0, 0.02, 0)).horizontalLength() < 0.05;
    }

    static double moveToward(double from, double to, double delta) {
        if (Math.abs(to - from) <= delta) return to;
        return from + Math.signum(to - from) * delta;
    }

    // ------------------------------------------------------------ exposure (client-responsibilities §3)

    /** Teammate tarp: cylinder radius 2.0, height 2.6, base at their feet. */
    public record Tarp(Vec3 feet) {}

    public void updateExposure(PhysicsWorld world, MapData map, List<Tarp> tarps, List<double[]> activePuddles) {
        boolean shelter = false;
        if (world != null) {
            Vec3 from = pos.add(0, p.roofFromFeet(), 0);
            shelter = world.raycast(from, Vec3.UP, p.roofLength()) >= 0;
        }
        Vec3 head = pos.add(0, height - p.eyeBelowTop(), 0);
        if (!shelter && map != null) {
            for (MapData.Shelter s : map.shelters) {
                if (s.contains(head)) {
                    shelter = true;
                    break;
                }
            }
        }
        if (!shelter) {
            for (Tarp t : tarps) {
                double dx = head.x() - t.feet().x(), dz = head.z() - t.feet().z(), dy = head.y() - t.feet().y();
                if (dy >= 0 && dy <= 2.6 && dx * dx + dz * dz <= 4.0) {
                    shelter = true;
                    break;
                }
            }
        }
        boolean puddle = false;
        Vec3 f = pos.add(0, 0.05, 0);
        for (double[] pd : activePuddles) {
            double r = pd[3];
            if (r <= 0.25) continue;
            double dx = f.x() - pd[0], dz = f.z() - pd[2], dy = f.y() - pd[1];
            if (Math.abs(dy) <= 0.2 && dx * dx + dz * dz <= r * r) {
                puddle = true;
                break;
            }
        }
        sheltered = shelter;
        inPuddle = puddle;
    }
}
