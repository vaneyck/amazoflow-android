package com.amazoflow.sdk.core;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

/**
 * {@link OutboxStore} persisted as JSON lines (one object per line). The file is read once, on
 * first use; corrupt lines are skipped. Appends are a single write and flush. Removals and
 * evictions rewrite the whole file through {@code <file>.tmp} and a rename. Behaviour otherwise
 * matches {@link MemoryOutboxStore}; all methods are synchronized.
 *
 * <p>Unlike the Dart store, I/O failures are not thrown: the item stays in memory and the file may
 * lag behind it until the next successful write. Logged by AfLog once merged.
 */
public final class FileOutboxStore extends MemoryOutboxStore {
    private final File file;
    private boolean loaded;

    /**
     * Uses the default limits and the system clock.
     *
     * @param file the JSON-lines file; parent directories are created on write
     */
    public FileOutboxStore(File file) {
        this(file, DEFAULT_MAX_QUEUE, DEFAULT_MAX_AGE_MS, Clock.SYSTEM);
    }

    /**
     * @param file the JSON-lines file; parent directories are created on write
     * @param maxQueue maximum number of items kept
     * @param maxAgeMs items older than this (ms, relative to {@code clock}) are dropped
     * @param clock source of the current time
     */
    public FileOutboxStore(File file, int maxQueue, long maxAgeMs, Clock clock) {
        super(maxQueue, maxAgeMs, clock);
        this.file = file;
    }

    @Override
    protected synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        load();
    }

    private void load() {
        try {
            if (file.exists()) {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.trim().length() == 0) continue;
                        try {
                            items.add(new JSONObject(line));
                        } catch (RuntimeException corrupt) {
                            // Skip corrupt line.
                        }
                    }
                } finally {
                    reader.close();
                }
            }
        } catch (IOException e) {
            // Unreadable file: start with what could be read. Logged by AfLog once merged.
        }
        if (evict() | expire()) persistRewrite();
    }

    @Override
    protected void persistAppend(JSONObject added) {
        try {
            mkParent();
            OutputStream out = new FileOutputStream(file, true);
            try {
                out.write((added.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                out.close();
            }
        } catch (IOException e) {
            // Append failed; item remains in memory. Logged by AfLog once merged.
        }
    }

    @Override
    protected void persistRewrite() {
        try {
            mkParent();
            StringBuilder buf = new StringBuilder();
            for (JSONObject item : items) buf.append(item.toString()).append('\n');
            File tmp = new File(file.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(buf.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            FileStateStore.replaceFile(tmp, file);
        } catch (IOException e) {
            // Rewrite failed; the old file is kept. Logged by AfLog once merged.
        }
    }

    private void mkParent() {
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) parent.mkdirs();
    }
}
