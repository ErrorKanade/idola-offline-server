package com.idola.offline;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Abstraction for read-only server JSON tables, writable save directory,
 * and local user-supplied BYOA AssetBundle cache roots.
 */
public interface StorageBackend {
    InputStream openBundled(String name) throws IOException;
    File getWritableSaveDir();
    List<File> getAssetCacheRoots();
    void clearLocalClientAuth();
    void logInfo(String msg);
    void logWarn(String msg);

    final class IO {
        private IO() {}

        public static byte[] readAll(InputStream in) throws IOException {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            } finally {
                try { in.close(); } catch (IOException ignored) {}
            }
        }

        public static String readBundledText(StorageBackend st, String name) throws IOException {
            InputStream in = st.openBundled(name);
            if (in == null) return null;
            return new String(readAll(in), StandardCharsets.UTF_8);
        }

        public static byte[] readBundledBytes(StorageBackend st, String name) throws IOException {
            InputStream in = st.openBundled(name);
            if (in == null) return null;
            return readAll(in);
        }

        public static byte[] readFileBytes(File f) throws IOException {
            return readAll(new FileInputStream(f));
        }

        public static String readFileText(File f) throws IOException {
            return new String(readFileBytes(f), StandardCharsets.UTF_8);
        }

        public static void writeFileBytesAtomic(File f, byte[] data) throws IOException {
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            File tmp = new File(parent, f.getName() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(data);
                fos.getFD().sync();
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(f)) {
                FileOutputStream fos2 = new FileOutputStream(f);
                try {
                    fos2.write(data);
                } finally {
                    fos2.close();
                }
                tmp.delete();
            }
        }

        public static void writeFileTextAtomic(File f, String content) throws IOException {
            writeFileBytesAtomic(f, content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
