package dev.falloutforecast.mc.test;

import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.game.Ents;
import dev.falloutforecast.mc.core.gltf.Gltf;
import dev.falloutforecast.mc.core.gltf.Pose;
import dev.falloutforecast.mc.core.gltf.Rigs;
import dev.falloutforecast.mc.core.math.Mat4;
import dev.falloutforecast.mc.core.math.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Loads every GLB in the asset pack, checks geometry sanity and that the animation rigs resolve. */
public final class AssetTest {
    public static void main(String[] args) throws Exception {
        Path assets = Path.of(args[1]);
        AssetSource src = AssetSource.files(assets, Path.of(args[0]));
        int files = 0, tris = 0;
        try (Stream<Path> s = Files.walk(assets)) {
            for (Path p : (Iterable<Path>) s.filter(x -> x.toString().endsWith(".glb"))::iterator) {
                String rel = assets.relativize(p).toString();
                Gltf g = Gltf.parse(rel, Files.readAllBytes(p));
                files++;
                tris += g.triangleCount();
                T.check(g.triangleCount() > 0, rel + " has triangles");
                for (Gltf.Mesh m : g.meshes)
                    for (Gltf.Primitive pr : m.primitives) {
                        T.check(pr.normals.length == pr.positions.length, rel + " normals");
                        for (int ix : pr.indices) if (ix < 0 || ix >= pr.vertexCount()) { T.check(false, rel + " index range"); break; }
                        if (pr.material >= 0) T.check(pr.material < g.materials.size(), rel + " material");
                    }
                Mat4[] w = g.worldMatrices(new Mat4(), null);
                for (Mat4 m : w) T.check(m != null, rel + " world matrix");
            }
        }
        System.out.println("  loaded " + files + " GLBs, " + tris + " triangles");
        T.check(files > 100, "asset pack GLB count");
        // map textures decode as PNG
        Gltf map = Gltf.parse("pinecrest", src.read("maps/pinecrest.glb"));
        T.check(!map.images.isEmpty() && map.images.get(0)[1] == 'P', "map images are PNG");
        // Euler round trip
        Mat4 r = new Mat4().rotateEulerYXZ(0.3, -0.7, 0.2);
        double[] e = Pose.eulerYXZ(r);
        T.near(e[0], 0.3, 1e-5, "euler x");
        T.near(e[1], -0.7, 1e-5, "euler y");
        T.near(e[2], 0.2, 1e-5, "euler z");
        // rigs: every node the animators drive exists in the models
        Gltf drip = Gltf.parse("drip", src.read("characters/enemies/drip.glb"));
        for (String n : List.of("Rig", "Body", "Head", "Jaw", "ArmL", "ElbowL", "ArmR", "ElbowR", "LegL", "KneeL", "LegR", "KneeR"))
            T.check(drip.node(n) >= 0, "drip node " + n);
        Gltf pl = Gltf.parse("player", src.read("characters/player/standard_teal.glb"));
        for (String n : List.of("Hips", "Torso", "Head", "ArmL", "ForearmL", "ArmR", "ForearmR", "LegL", "ShinL", "LegR", "ShinR", "WeaponMount"))
            T.check(pl.node(n) >= 0, "player node " + n);
        Gltf boss = Gltf.parse("cumulus", src.read("characters/enemies/cumulus.glb"));
        for (String n : List.of("Body", "StormCrownOuter", "StormCrownInner", "SacHalo0", "SacHalo1", "SacHalo2", "Shell", "CoreRings"))
            T.check(boss.node(n) >= 0, "cumulus node " + n);
        Pose bp = new Pose(boss);
        Ents.Boss bs = new Ents.Boss();
        bs.sacs = 2;
        bs.parts = new double[] {0, 50, 50, 100};
        Rigs.poseBoss(bp, bs);
        T.check(bp.local(boss.nodes.get(boss.node("SacHalo0")).parent) != null, "boss sac 0 resolved via parent");
        T.check(bp.local(boss.nodes.get(boss.node("SacHalo0")).parent).m[0] == 0, "dead sac hidden");
        // posing produces finite matrices
        Pose pose = new Pose(drip);
        Ents.Enemy en = newEnemy();
        Rigs.poseInfected(pose, "drip", en);
        for (Mat4 m : drip.worldMatrices(new Mat4(), pose::local)) for (float f : m.m) T.check(Float.isFinite(f), "posed finite");
        // a rest-pose override with no rotation change reproduces the rest matrix
        Pose same = new Pose(pl);
        same.pos("Hips", pl.nodes.get(pl.node("Hips")).t[0], pl.nodes.get(pl.node("Hips")).t[1], pl.nodes.get(pl.node("Hips")).t[2]);
        Mat4 a = pl.nodes.get(pl.node("Hips")).local(), b = same.local(pl.node("Hips"));
        for (int i = 0; i < 16; i++) T.near(a.m[i], b.m[i], 1e-5, "rest override " + i);
        // normal matrix of a rotation is the rotation
        float[] nm = r.normalMatrix();
        T.near(nm[0], r.m[0], 1e-5, "normal matrix");
        T.near(nm[4], r.m[5], 1e-5, "normal matrix 2");
        T.done("AssetTest");
    }

    static Ents.Enemy newEnemy() {
        try {
            var c = Ents.Enemy.class.getDeclaredConstructor(int.class);
            c.setAccessible(true);
            Ents.Enemy e = c.newInstance(1);
            e.pos = e.target = Vec3.ZERO;
            e.vel = new Vec3(2, 0, 0);
            e.clock = 1.3;
            e.attack = 0.5;
            return e;
        } catch (ReflectiveOperationException ex) {
            throw new RuntimeException(ex);
        }
    }
}
