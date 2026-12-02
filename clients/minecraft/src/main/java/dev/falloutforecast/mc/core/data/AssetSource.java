package dev.falloutforecast.mc.core.data;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Where the exported asset pack and protocol data files come from.
 *
 * <p>Paths are relative to the asset pack root (the {@code assets/} folder of fallout-forecast-clients), e.g.
 * {@code maps/pinecrest.glb}. Protocol data uses the {@code protocol/} prefix
 * ({@code protocol/game-data.json}, {@code protocol/level-markers.json}).
 */
public interface AssetSource {
    /** Returns the file's bytes, or {@code null} if it does not exist. */
    byte[] read(String path);

    default String readText(String path) {
        byte[] b = read(path);
        if (b == null) throw new UncheckedIOException(new IOException("missing asset " + path));
        return new String(b, StandardCharsets.UTF_8);
    }

    default boolean exists(String path) {
        return read(path) != null;
    }

    /** Filesystem source: {@code assetsRoot} = clients repo {@code assets/}, {@code protocolRoot} = docs/open-protocol. */
    static AssetSource files(Path assetsRoot, Path protocolRoot) {
        return path -> {
            Path p = path.startsWith("protocol/") ? protocolRoot.resolve(path.substring(9)) : assetsRoot.resolve(path);
            try {
                return Files.exists(p) ? Files.readAllBytes(p) : null;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /** Classpath source (inside the mod jar): everything lives under {@code prefix}. */
    static AssetSource classpath(Class<?> anchor, String prefix) {
        return path -> {
            try (InputStream in = anchor.getResourceAsStream(prefix + path)) {
                return in == null ? null : in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }
}
