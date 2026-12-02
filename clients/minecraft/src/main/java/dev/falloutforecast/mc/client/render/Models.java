package dev.falloutforecast.mc.client.render;

import dev.falloutforecast.mc.core.data.AssetSource;
import dev.falloutforecast.mc.core.gltf.Gltf;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lazily loads GLB models: parsing happens on a worker thread, GPU upload on the render thread the first
 * time the model is requested after parsing finished. {@link #get} returns null until then.
 */
public final class Models {
    private final AssetSource assets;
    private final Map<String, GpuModel> ready = new HashMap<>();
    private final Map<String, CompletableFuture<Gltf>> parsing = new HashMap<>();
    private final Map<String, Boolean> missing = new HashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ffmc-model-loader");
        t.setDaemon(true);
        return t;
    });

    public Models(AssetSource assets) {
        this.assets = assets;
    }

    public GpuModel get(String path) {
        GpuModel m = ready.get(path);
        if (m != null) return m;
        if (missing.containsKey(path)) return null;
        CompletableFuture<Gltf> f = parsing.get(path);
        if (f == null) {
            f = CompletableFuture.supplyAsync(() -> {
                byte[] b = assets.read(path);
                return b == null ? null : Gltf.parse(path, b);
            }, pool);
            parsing.put(path, f);
            return null;
        }
        if (!f.isDone()) return null;
        parsing.remove(path);
        try {
            Gltf g = f.join();
            if (g == null) {
                missing.put(path, true);
                return null;
            }
            m = new GpuModel(g);
            ready.put(path, m);
            return m;
        } catch (RuntimeException e) {
            missing.put(path, true);
            return null;
        }
    }

    /** Starts parsing without uploading (warm-up while the level loads). */
    public void prefetch(String path) {
        if (!ready.containsKey(path) && !parsing.containsKey(path) && !missing.containsKey(path)) get(path);
    }

    public boolean isLoaded(String path) {
        return ready.containsKey(path) || missing.containsKey(path);
    }

    public boolean exists(String path) {
        return !missing.containsKey(path);
    }

    /** Frees a model (maps are big; drop them when the run ends). */
    public void evict(String path) {
        GpuModel m = ready.remove(path);
        if (m != null) m.delete();
    }

    public void close() {
        for (GpuModel m : ready.values()) m.delete();
        ready.clear();
        pool.shutdownNow();
    }
}
