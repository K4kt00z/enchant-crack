package dev.alex.enchcrack.sim;

import java.lang.reflect.Method;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jetbrains.annotations.Nullable;

/**
 * NeoForge's ephemeral JUnit server loads registries and data packs but never creates levels.
 * This creates them (a flat world) the same way a real server does, minus spawn-area preparation;
 * chunks then generate on demand.
 */
final class TestLevels {
    private TestLevels() {
    }

    /** Must be called on the server thread. */
    static synchronized ServerLevel overworld(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("call on the server thread");
        }
        if (server.overworld() == null) {
            try {
                Method createLevels = MinecraftServer.class.getDeclaredMethod("createLevels", ChunkProgressListener.class);
                createLevels.setAccessible(true);
                createLevels.invoke(server, new NoOpListener());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not create levels on the test server", e);
            }
        }
        return server.overworld();
    }

    private static final class NoOpListener implements ChunkProgressListener {
        @Override
        public void updateSpawnPos(ChunkPos center) {
        }

        @Override
        public void onStatusChange(ChunkPos chunkPosition, @Nullable ChunkStatus newStatus) {
        }

        @Override
        public void start() {
        }

        @Override
        public void stop() {
        }
    }
}
