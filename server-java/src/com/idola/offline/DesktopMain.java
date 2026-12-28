package com.idola.offline;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;

/**
 * Standalone BYOA (Bring Your Own Assets) JVM entry point.
 * Usage: java -cp build/classes:lib/json.jar com.idola.offline.DesktopMain [dataDir] [cacheDir] [saveDir] [port]
 */
public final class DesktopMain {
    public static void main(String[] args) throws Exception {
        final File dataDir = new File(args.length > 0 ? args[0] : "data");
        final File cacheDir = new File(args.length > 1 ? args[1] : "android_cache");
        final File saveDir = new File(args.length > 2 ? args[2] : "save");
        int port = args.length > 3 ? Integer.parseInt(args[3]) : 8080;

        StorageBackend backend = new StorageBackend() {
            @Override
            public InputStream openBundled(String name) throws IOException {
                File f = new File(dataDir, name);
                return f.isFile() ? new FileInputStream(f) : null;
            }

            @Override
            public File getWritableSaveDir() {
                return saveDir;
            }

            @Override
            public List<File> getAssetCacheRoots() {
                return Collections.singletonList(cacheDir);
            }

            @Override
            public void clearLocalClientAuth() {
                System.out.println("[INFO] clearLocalClientAuth() requested (clear client LocalSave/PlayerPrefs on device if re-running onboarding)");
            }

            @Override
            public void logInfo(String msg) {
                System.out.println("[INFO] " + msg);
            }

            @Override
            public void logWarn(String msg) {
                System.err.println("[WARN] " + msg);
            }
        };

        IdolaHttpServer srv = new IdolaHttpServer(backend, "127.0.0.1", port);
        srv.start();
        srv.awaitReady();
        if (srv.getInitError() != null) {
            System.err.println("INIT_ERROR=" + srv.getInitError().getMessage());
            System.exit(1);
        }
        System.out.println("Idola Offline BYOA Server ready on http://127.0.0.1:" + port);
        Thread.sleep(Long.MAX_VALUE);
    }
}
