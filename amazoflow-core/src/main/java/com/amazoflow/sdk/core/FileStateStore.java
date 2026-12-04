package com.amazoflow.sdk.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

/**
 * {@link StateStore} backed by one JSON object in a file. Saves are atomic: the state is written
 * and synced to {@code <file>.tmp}, which is then renamed over the target. A missing or corrupt
 * file loads as an empty object. All methods are synchronized.
 */
public final class FileStateStore implements StateStore {
    private final File file;

    /**
     * @param file the state file; parent directories are created on save
     */
    public FileStateStore(File file) {
        this.file = file;
    }

    @Override
    public synchronized JSONObject load() {
        try {
            if (!file.exists()) return new JSONObject();
            return new JSONObject(readUtf8(file));
        } catch (Exception e) {
            // Corrupt state: start over. Logged by AfLog once merged.
            return new JSONObject();
        }
    }

    @Override
    public synchronized void save(JSONObject state) {
        try {
            File parent = file.getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(file.getPath() + ".tmp");
            byte[] bytes = (state == null ? "{}" : state.toString()).getBytes(StandardCharsets.UTF_8);
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            replaceFile(tmp, file);
        } catch (IOException e) {
            // Failed save: keep the previous file. Logged by AfLog once merged.
        }
    }

    /**
     * Renames {@code tmp} over {@code target}. If the rename fails (some filesystems refuse to
     * rename over an existing file), the target is deleted and the rename is retried.
     *
     * @throws IOException when the rename still fails
     */
    static void replaceFile(File tmp, File target) throws IOException {
        if (tmp.renameTo(target)) return;
        //noinspection ResultOfMethodCallIgnored
        target.delete();
        if (!tmp.renameTo(target)) {
            throw new IOException("could not rename " + tmp + " to " + target);
        }
    }

    static String readUtf8(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
