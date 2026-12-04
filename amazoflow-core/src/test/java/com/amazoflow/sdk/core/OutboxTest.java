package com.amazoflow.sdk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Port of test/outbox_test.dart (MemoryOutboxStore and FileOutboxStore groups). */
class OutboxTest {

    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    /** Port of Dart fakes.dart eventItem. */
    static JSONObject eventItem(String id) {
        return eventItem(id, "event", null);
    }

    static JSONObject eventItem(String id, String kind) {
        return eventItem(id, kind, null);
    }

    static JSONObject eventItem(String id, String kind, String ts) {
        JSONObject o = new JSONObject();
        o.put("messageId", id);
        o.put("kind", kind);
        o.put("ts", ts != null ? ts : isoUtc(System.currentTimeMillis()));
        if ("event".equals(kind)) o.put("name", "e");
        if ("identify".equals(kind)) o.put("userId", "u");
        return o;
    }

    static String isoUtc(long millis) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(millis));
    }

    static List<String> ids(List<JSONObject> items) {
        List<String> out = new ArrayList<String>();
        for (JSONObject o : items) out.add(o.getString("messageId"));
        return out;
    }

    static List<String> ids(String... values) {
        return Arrays.asList(values);
    }

    // ---- MemoryOutboxStore ------------------------------------------------------------

    @Test
    void memoryIsFifoAndRemovesById() {
        MemoryOutboxStore s = new MemoryOutboxStore();
        s.add(eventItem("aaaaaaaa1"));
        s.add(eventItem("aaaaaaaa2"));
        s.add(eventItem("aaaaaaaa3"));
        assertEquals(ids("aaaaaaaa1", "aaaaaaaa2"), ids(s.peek(2)));
        s.remove(Collections.singletonList("aaaaaaaa2"));
        assertEquals(ids("aaaaaaaa1", "aaaaaaaa3"), ids(s.peek(10)));
        assertEquals(2, s.count());
    }

    @Test
    void memoryRemoveWithNoIdsIsNoop() {
        MemoryOutboxStore s = new MemoryOutboxStore();
        s.add(eventItem("aaaaaaaa1"));
        s.remove(Collections.<String>emptyList());
        assertEquals(1, s.count());
    }

    @Test
    void memoryEvictsTheOldestNonIdentifyItemsFirst() {
        MemoryOutboxStore s = new MemoryOutboxStore(3, 7 * DAY_MS, Clock.SYSTEM);
        s.add(eventItem("id000001", "identify"));
        s.add(eventItem("ev000002"));
        s.add(eventItem("ev000003"));
        s.add(eventItem("ev000004")); // evicts ev000002
        assertEquals(ids("id000001", "ev000003", "ev000004"), ids(s.peek(10)));
    }

    @Test
    void memoryEvictsIdentifyItemsOnlyWhenNothingElseIsLeft() {
        MemoryOutboxStore s = new MemoryOutboxStore(2, 7 * DAY_MS, Clock.SYSTEM);
        s.add(eventItem("id000001", "identify"));
        s.add(eventItem("id000002", "identify"));
        s.add(eventItem("id000003", "identify"));
        assertEquals(ids("id000002", "id000003"), ids(s.peek(10)));
    }

    @Test
    void memoryDropsItemsOlderThanSevenDays() {
        final long now = utcMillis(2026, 12, 10);
        MemoryOutboxStore s = new MemoryOutboxStore(10000, 7 * DAY_MS, () -> now);
        s.add(eventItem("old00001", "event", isoUtc(now - 8 * DAY_MS)));
        s.add(eventItem("new00001", "event", isoUtc(now - 6 * DAY_MS)));
        assertEquals(ids("new00001"), ids(s.peek(10)));
    }

    @Test
    void memoryKeepsItemsWithUnparseableTimestamp() {
        MemoryOutboxStore s = new MemoryOutboxStore();
        JSONObject item = eventItem("keep0001");
        item.put("ts", "not a date");
        s.add(item);
        assertEquals(ids("keep0001"), ids(s.peek(10)));
    }

    @Test
    void isoParserHandlesFractionsAndOffsets() {
        long base = utcMillis(2026, 12, 2);
        assertEquals(base + 120L, IsoTime.parseLenient("2026-12-02T00:00:00.120Z"));
        assertEquals(base, IsoTime.parseLenient("2026-12-02T00:00:00Z"));
        // +02:00 means two hours earlier in UTC.
        assertEquals(base - 2 * 3_600_000L,
                IsoTime.parseLenient("2026-12-02T00:00:00+02:00"));
        assertEquals(base + 5_000L, IsoTime.parseLenient("2026-12-02T00:00:05.000-00:00"));
        assertNull(IsoTime.parseLenient("2026-13-02T00:00:00Z"));
        assertNull(IsoTime.parseLenient("yesterday"));
    }

    // ---- FileOutboxStore --------------------------------------------------------------

    @TempDir
    File dir;

    private File file() {
        return new File(dir, "outbox.jsonl");
    }

    static String readText(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    /** Non-blank lines of the file. */
    private static List<String> lines(File f) throws IOException {
        List<String> out = new ArrayList<String>();
        for (String line : readText(f).split("\n")) {
            if (line.trim().length() > 0) out.add(line);
        }
        return out;
    }

    @Test
    void filePersistsAcrossInstancesAsJsonLines() throws IOException {
        FileOutboxStore a = new FileOutboxStore(file());
        a.add(eventItem("aaaaaaaa1"));
        a.add(eventItem("aaaaaaaa2"));
        assertEquals(2, lines(file()).size());

        FileOutboxStore b = new FileOutboxStore(file());
        assertEquals(ids("aaaaaaaa1", "aaaaaaaa2"), ids(b.peek(10)));
    }

    @Test
    void fileDeleteRewritesAtomicallyAndLeavesNoTempFile() throws IOException {
        FileOutboxStore a = new FileOutboxStore(file());
        a.add(eventItem("aaaaaaaa1"));
        a.add(eventItem("aaaaaaaa2"));
        a.remove(Collections.singletonList("aaaaaaaa1"));
        assertEquals(1, lines(file()).size());
        assertFalse(new File(file().getPath() + ".tmp").exists());
        assertEquals("aaaaaaaa2", new FileOutboxStore(file()).peek(10).get(0).getString("messageId"));
    }

    @Test
    void fileEvictionIsPersisted() throws IOException {
        FileOutboxStore a = new FileOutboxStore(file(), 2, 7 * DAY_MS, Clock.SYSTEM);
        a.add(eventItem("ev000001"));
        a.add(eventItem("ev000002"));
        a.add(eventItem("ev000003")); // evicts ev000001 and rewrites the file
        assertEquals(2, lines(file()).size());
        assertEquals(ids("ev000002", "ev000003"), ids(new FileOutboxStore(file(), 2, 7 * DAY_MS, Clock.SYSTEM).peek(10)));
    }

    @Test
    void fileSkipsCorruptLines() throws IOException {
        String ts = isoUtc(System.currentTimeMillis());
        String content = "{\"messageId\":\"aaaaaaaa1\",\"kind\":\"event\",\"ts\":\"" + ts
                + "\",\"name\":\"e\"}\nnot json\n";
        FileOutputStream out = new FileOutputStream(file());
        try {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
        FileOutboxStore s = new FileOutboxStore(file());
        assertEquals(1, s.count());
    }

    @Test
    void fileDropsExpiredItemsOnLoad() throws IOException {
        long now = System.currentTimeMillis();
        FileOutboxStore s = new FileOutboxStore(file());
        s.add(eventItem("old00001", "event", isoUtc(now - 8 * DAY_MS)));
        s.add(eventItem("new00001"));
        FileOutboxStore reopened = new FileOutboxStore(file());
        assertEquals(ids("new00001"), ids(reopened.peek(10)));
        assertEquals(1, lines(file()).size());
    }

    @Test
    void concurrentAddsFromSeveralThreadsKeepEachThreadsOrder() throws Exception {
        final FileOutboxStore s = new FileOutboxStore(file());
        final int threads = 4;
        final int perThread = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int t = 0; t < threads; t++) {
            final int thread = t;
            futures.add(pool.submit(new Runnable() {
                @Override
                public void run() {
                    for (int i = 0; i < perThread; i++) {
                        s.add(eventItem("t" + thread + "-" + String.format(Locale.US, "%03d", i)));
                    }
                }
            }));
        }
        for (Future<?> f : futures) f.get();
        pool.shutdown();

        List<String> all = ids(new FileOutboxStore(file()).peek(1000));
        assertEquals(threads * perThread, all.size());
        assertEquals(threads * perThread, lines(file()).size());
        for (int t = 0; t < threads; t++) {
            List<String> mine = new ArrayList<String>();
            for (String id : all) {
                if (id.startsWith("t" + t + "-")) mine.add(id);
            }
            List<String> expected = new ArrayList<String>();
            for (int i = 0; i < perThread; i++) {
                expected.add("t" + t + "-" + String.format(Locale.US, "%03d", i));
            }
            assertEquals(expected, mine, "order for thread " + t);
        }
    }

    private static long utcMillis(int year, int month, int day) {
        GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        cal.clear();
        cal.set(year, month - 1, day);
        return cal.getTimeInMillis();
    }
}
