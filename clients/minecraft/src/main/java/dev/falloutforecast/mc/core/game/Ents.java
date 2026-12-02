package dev.falloutforecast.mc.core.game;

import dev.falloutforecast.mc.core.math.Vec3;
import dev.falloutforecast.mc.core.net.V;

import java.util.ArrayList;
import java.util.List;

/** Client-side mirrors of everything the host replicates. Plain mutable holders; owned by the game thread. */
public final class Ents {
    private Ents() {}

    /** {@code ItemInstance.encode()}: {@code [serial, id, tier, count]}; {@code null} = empty slot. */
    public record Item(long serial, String id, int tier, int count) {
        public static Item decode(Object o) {
            List<Object> l = V.asList(o);
            if (l.size() < 4) return null;
            return new Item(V.asLong(l.get(0)), V.asString(l.get(1)), V.asInt(l.get(2)), V.asInt(l.get(3)));
        }

        public String tierName() {
            return switch (tier) {
                case 1 -> "TUNED";
                case 2 -> "OVERCLOCKED";
                default -> "";
            };
        }
    }

    /** Vending offer {@code [item_id, tier, price_scrap, offer_serial]}. */
    public record Offer(String itemId, int tier, int price, long serial) {
        public static Offer decode(Object o) {
            List<Object> l = V.asList(o);
            if (l.size() < 4) return null;
            return new Offer(V.asString(l.get(0)), V.asInt(l.get(1)), V.asInt(l.get(2)), V.asLong(l.get(3)));
        }
    }

    public static final class RosterEntry {
        public final long id;
        public String name = "";
        public boolean ready;
        public int color, skin;

        RosterEntry(long id) {
            this.id = id;
        }
    }

    /** A squad member (including our own avatar, whose transform comes from {@link dev.falloutforecast.mc.core.sim.LocalPlayer}). */
    public static final class Player {
        public final long id;
        public String name = "";
        public int color, skin;
        public Vec3 pos, vel = Vec3.ZERO, target, targetVel = Vec3.ZERO;
        public double yaw, pitch, targetYaw, targetPitch;
        public double targetAge = 999;
        public boolean hasTarget;
        public double hp = 100, suit = 100, maxHp = 100, bleed, charge;
        public String state = "ok";
        public boolean tarp, invuln;
        public String heldId = "";
        public int heldTier;
        public double reloadLeft, reloadTotal;
        public long equipRev = -1;
        // presentation
        public double animClock, hurtPulse, fireKick, revivePulse;
        public boolean local;

        Player(long id, Vec3 spawn, double yaw) {
            this.id = id;
            this.pos = spawn;
            this.target = spawn;
            this.yaw = this.targetYaw = yaw;
        }

        public String nodePath() {
            return "Main/Players/P_" + id;
        }

        public String holderPath() {
            return nodePath() + "/Head/Camera3D/WeaponHolder";
        }

        public double eyeHeight() {
            return switch (state) {
                case "downed" -> 0.55;
                default -> 1.65;
            };
        }
    }

    public static final class Enemy {
        public final int id;
        public int kind;
        public boolean small, elite;
        public int minibossWave;
        public Vec3 pos, target, vel = Vec3.ZERO;
        public double yaw, targetYaw;
        public double targetAge;
        public double hp = -1, maxHp = -1;
        // animation pulses (infected_model.gd)
        public double clock, hurt, hurtSide = 1, headKick, anticipation, attack, molt, flash;
        public String tell = "";
        public double tellLeft;
        public double age;

        Enemy(int id) {
            this.id = id;
        }

        public boolean isCloudburst() {
            return minibossWave > 0;
        }
    }

    public static final class DeadEnemy {
        public int kind;
        public boolean small, elite, miniboss, critical;
        public Vec3 pos, throwVec;
        public double yaw, age;
    }

    public static final class Boss {
        public Vec3 pos, target;
        public double[] parts = {1, 1, 1, 1};
        public int sacs = 3;
        public double burn;
        public double orbit, orbitTarget;
        public double clock, bodyRot, crownOuter, crownInner;
        public boolean alive = true;
        public double deathAge = -1;
    }

    public static final class Pickup {
        public final long id;
        public Vec3 pos;
        public Item item;
        public String flavor = "";
        public long claimPeer;
        public double claimLeft;
        public double age;

        Pickup(long id) {
            this.id = id;
        }

        public boolean isSupply() {
            return !flavor.isEmpty();
        }
    }

    /** A projectile / deployable simulated by the host ({@code WeaponProjectile.snapshot()}). */
    public static final class Effect {
        public final int seq;
        public String id = "";
        public Vec3 pos = Vec3.ZERO, vel = Vec3.ZERO;
        public int tier;
        public boolean deployed;
        public double lifeLeft, yaw, gravity = 1, age, spin;
        public boolean localPredicted;

        Effect(int seq) {
            this.seq = seq;
        }
    }

    public static final class Spore {
        public int id;
        public Vec3 from, to;
        public double flight, t, dps;
        public boolean acid, cloudburst;

        public Vec3 position() {
            double k = flight <= 0 ? 1 : Math.min(1, t / flight);
            Vec3 p = from.lerp(to, k);
            double arc = Math.max(1.0, from.distance(to) * 0.25);
            return p.add(0, 4 * arc * k * (1 - k), 0);
        }
    }

    public static final class Cloud {
        public int id;
        public Vec3 at;
        public double radius, dps, age, fade = 1;
        public boolean dispersing;
    }

    public static final class Tracer {
        public Vec3 from, to;
        public V.Color color;
        public int impact;
        public double age, life = 0.12;
    }

    public static final class Blast {
        public Vec3 at;
        public double size, age, life = 0.6;
        public V.Color color;
        public boolean big;
    }

    public static final class Arc {
        public List<Vec3> points = new ArrayList<>();
        public V.Color color;
        public double age, life = 0.25;
    }

    public static final class Ping {
        public long peer;
        public String kind;
        public Vec3 pos;
        public int enemyId;
        public double age, life = 6;
    }

    public static final class DamageNumber {
        public Vec3 pos;
        public int damage;
        public boolean critical, killed;
        public double age, life = 0.9;
    }

    public static final class Strike {
        public Vec3 pos;
        public boolean tactical;
        public long seed;
        public double age, life = 0.35;
    }

    public static final class Airdrop {
        public Vec3 at;
        public double descentLeft, descentTotal;
        public boolean landed;
    }

    public static final class Cabinet {
        public final String key;
        public Offer[] offers = new Offer[3];
        public double doorOpen;

        Cabinet(String key) {
            this.key = key;
        }
    }

    public record ChatLine(String sender, String text, double time) {}

    public record ResultRow(long peer, String name, int kills, int revives, int turned, int cursed, String weapon) {}
}
