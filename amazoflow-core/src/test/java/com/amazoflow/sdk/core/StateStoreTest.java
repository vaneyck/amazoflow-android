package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** State store and installation id tests (Dart storage behaviour, plus the file store checks). */
class StateStoreTest {

    private static final Pattern UUID_V4 = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$");

    @TempDir
    File dir;

    private File stateFile() {
        return new File(dir, "state.json");
    }

    @Test
    void memoryRoundTripReturnsCopies() {
        MemoryStateStore store = new MemoryStateStore();
        assertEquals(0, store.load().length());

        JSONObject state = new JSONObject();
        state.put("userId", "u-1");
        store.save(state);
        state.put("userId", "mutated after save");

        JSONObject loaded = store.load();
        assertEquals("u-1", loaded.getString("userId"));
        loaded.put("userId", "mutated after load");
        assertEquals("u-1", store.load().getString("userId"));
    }

    @Test
    void fileRoundTripSurvivesNewInstance() {
        JSONObject state = new JSONObject();
        state.put("appVersion", "1.2.3");
        state.put("session", new JSONObject().put("id", "s-1").put("start", "2026-12-02T18:00:03.120Z"));
        new FileStateStore(stateFile()).save(state);

        JSONObject loaded = new FileStateStore(stateFile()).load();
        assertEquals("1.2.3", loaded.getString("appVersion"));
        assertEquals("s-1", loaded.getJSONObject("session").getString("id"));
    }

    @Test
    void missingFileLoadsEmpty() {
        assertEquals(0, new FileStateStore(stateFile()).load().length());
    }

    private void writeRaw(String text) throws IOException {
        FileOutputStream out = new FileOutputStream(stateFile());
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
    }

    @Test
    void corruptFileLoadsEmpty() throws IOException {
        writeRaw("{not json");
        assertEquals(0, new FileStateStore(stateFile()).load().length());
    }

    @Test
    void nonObjectJsonLoadsEmpty() throws IOException {
        writeRaw("[1,2,3]");
        assertEquals(0, new FileStateStore(stateFile()).load().length());
    }

    @Test
    void saveCreatesParentDirectories() {
        File nested = new File(new File(dir, "a/b/c"), "state.json");
        FileStateStore store = new FileStateStore(nested);
        JSONObject state = new JSONObject();
        state.put("k", "v");
        store.save(state);
        assertTrue(nested.isFile());
        assertEquals("v", new FileStateStore(nested).load().getString("k"));
    }

    @Test
    void saveLeavesNoTempFile() {
        FileStateStore store = new FileStateStore(stateFile());
        store.save(new JSONObject().put("k", 1));
        store.save(new JSONObject().put("k", 2));
        assertFalse(new File(stateFile().getPath() + ".tmp").exists());
        assertEquals(2, new FileStateStore(stateFile()).load().getInt("k"));
    }

    @Test
    void concurrentSavesLeaveValidJson() throws Exception {
        final FileStateStore store = new FileStateStore(stateFile());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int t = 0; t < 4; t++) {
            final int thread = t;
            futures.add(pool.submit(new Runnable() {
                @Override
                public void run() {
                    for (int i = 0; i < 50; i++) {
                        JSONObject s = new JSONObject();
                        s.put("thread", thread);
                        s.put("seq", i);
                        s.put("pad", String.valueOf(thread * 1000 + i));
                        store.save(s);
                    }
                }
            }));
        }
        for (Future<?> f : futures) f.get();
        pool.shutdown();

        JSONObject parsed = new JSONObject(OutboxTest.readText(stateFile()));
        assertTrue(parsed.has("thread"));
        assertTrue(parsed.has("seq"));
        assertTrue(parsed.has("pad"));
        assertFalse(new File(stateFile().getPath() + ".tmp").exists());
    }

    @Test
    void installationIdIsCreatedOnceAndPersisted() {
        FileStateStore store = new FileStateStore(stateFile());
        final AtomicInteger calls = new AtomicInteger();
        Installation.IdGenerator gen = new Installation.IdGenerator() {
            @Override
            public String next() {
                calls.incrementAndGet();
                return UUID.randomUUID().toString();
            }
        };

        JSONObject s1 = store.load();
        String id1 = Installation.ensureId(s1, store, gen);
        JSONObject s2 = store.load();
        String id2 = Installation.ensureId(s2, store, gen);

        assertEquals(id1, id2);
        assertEquals(1, calls.get());
        assertTrue(UUID_V4.matcher(id1).matches(), id1);
        assertEquals(id1, new FileStateStore(stateFile()).load().getString(Installation.KEY));
    }

    @Test
    void installationIdShortExistingValueIsRegenerated() {
        MemoryStateStore store = new MemoryStateStore();
        JSONObject state = new JSONObject().put(Installation.KEY, "short");
        String id = Installation.ensureId(state, store, new Installation.IdGenerator() {
            @Override
            public String next() {
                return "generated-id-0001";
            }
        });
        assertEquals("generated-id-0001", id);
        assertNotEquals("short", id);
        assertEquals(id, store.load().getString(Installation.KEY));
    }

    @Test
    void installationIdExistingValueIsKept() {
        MemoryStateStore store = new MemoryStateStore();
        JSONObject state = new JSONObject().put(Installation.KEY, "existing-id-value");
        String id = Installation.ensureId(state, store, new Installation.IdGenerator() {
            @Override
            public String next() {
                throw new AssertionError("generator must not run");
            }
        });
        assertEquals("existing-id-value", id);
    }
}
