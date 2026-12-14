package com.NeuroIndex.parser.helperClasses;

import com.NeuroIndex.parser.dtos.PhraseToNodeDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import redis.clients.jedis.UnifiedJedis;
import java.net.ServerSocket;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Starts an isolated Redis process: never connects to the application's Redis. */
class GraphRunCounterStoreTest {
    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER) static Path directory;
    static Process process;
    static UnifiedJedis jedis;
    static GraphRunCounterStore store;
    static int redisPort;

    @BeforeAll static void startRedis() throws Exception {
        String executable = System.getProperty("redis.test.executable", "C:/Program Files/Redis/redis-server.exe");
        Assumptions.assumeTrue(Files.isExecutable(Path.of(executable)), "Set redis.test.executable for Redis integration tests");
        int port;
        try (var socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
        redisPort = port;
        process = new ProcessBuilder(executable, "--port", Integer.toString(port), "--bind", "127.0.0.1",
                "--save", "", "--appendonly", "no", "--dir", directory.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        jedis = new UnifiedJedis("redis://127.0.0.1:" + port);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (true) {
            try { jedis.ping(); break; }
            catch (Exception e) {
                if (System.nanoTime() > deadline || !process.isAlive()) throw e;
                Thread.sleep(100);
            }
        }
        store = new GraphRunCounterStore(jedis, new ObjectMapper());
    }

    @AfterAll static void stopRedis() throws Exception {
        if (process != null && process.isAlive()) {
            try (var connection = new redis.clients.jedis.Jedis("127.0.0.1", redisPort)) {
                connection.shutdown();
            } catch (redis.clients.jedis.exceptions.JedisConnectionException ignored) {
                // Some Redis versions close the socket before replying to SHUTDOWN.
            }
        }
        if (jedis != null) jedis.close();
        if (process != null) {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
            }
        }
        if (directory != null) {
            try {
                Files.deleteIfExists(directory);
            } catch (java.nio.file.FileSystemException temporarilyLockedOnWindows) {
                // Redis has exited, but Windows can retain the empty working
                // directory handle until the test JVM shuts down.
                directory.toFile().deleteOnExit();
            }
        }
    }

    static List<PhraseToNodeDTO> phrases() {
        return List.of(new PhraseToNodeDTO(1L, "alpha", "a"), new PhraseToNodeDTO(1L, "beta", "b"));
    }

    @Test void duplicateFragmentIsCountedOnceEvenWithConcurrentWriters() throws Exception {
        UUID run = UUID.randomUUID();
        store.open(1L, run);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<?>>();
            for (int i = 0; i < 32; i++) futures.add(executor.submit(() -> store.record(1L, run, 42L, phrases())));
            for (var future : futures) future.get();
        }
        assertThat(jedis.hget(GraphRunCounterStore.keys(1L, run).getFirst(), "a|b")).isEqualTo("1");
        assertThat(store.seal(1L, run)).containsOnlyKeys(42L);
    }

    @Test void cleanupDoesNotEraseAnotherRunsNewIncrements() throws Exception {
        UUID oldRun = UUID.randomUUID(), newRun = UUID.randomUUID();
        store.open(1L, oldRun);
        store.open(1L, newRun);
        store.record(1L, oldRun, 1L, phrases());
        store.seal(1L, oldRun);
        store.record(1L, newRun, 2L, phrases());
        store.cleanup(1L, oldRun);
        assertThat(jedis.exists(GraphRunCounterStore.keys(1L, oldRun).getFirst())).isFalse();
        assertThat(jedis.hget(GraphRunCounterStore.keys(1L, newRun).getFirst(), "a|b")).isEqualTo("1");
        assertThat(store.seal(1L, newRun)).containsOnlyKeys(2L);
        store.cleanup(1L, oldRun); // Cleanup retries are harmless.
        assertThatThrownBy(() -> store.record(1L, oldRun, 3L, phrases())).hasMessageContaining("no longer active");
        assertThat(jedis.exists(GraphRunCounterStore.keys(1L, oldRun).getFirst())).isFalse();
    }

    @Test void sealedRunsRejectLateWritesAndCanBeReadAgain() throws Exception {
        UUID run = UUID.randomUUID();
        store.open(1L, run);
        store.record(1L, run, 1L, phrases());
        var first = store.seal(1L, run);
        assertThatThrownBy(() -> store.record(1L, run, 2L, phrases())).hasMessageContaining("sealed");
        assertThat(store.seal(1L, run)).isEqualTo(first);
        assertThat(jedis.hget(GraphRunCounterStore.keys(1L, run).getFirst(), "a|b")).isEqualTo("1");
    }

    @Test void fragmentsWithNoPhrasesAreStillRecordedAsCompleted() throws Exception {
        UUID run = UUID.randomUUID();
        store.open(1L, run);
        store.record(1L, run, 1L, List.of());
        assertThat(store.seal(1L, run)).containsEntry(1L, List.of());
        assertThat(jedis.hgetAll(GraphRunCounterStore.keys(1L, run).getFirst())).isEmpty();
    }
}
