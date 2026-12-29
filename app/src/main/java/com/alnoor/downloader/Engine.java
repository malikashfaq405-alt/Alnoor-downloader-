package com.alnoor.downloader;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** The files of the yt-dlp engine: who may use or replace them, precompiling, stray processes. GPL-3.0. */
final class Engine {
    /** Runs take the read side, replacing the engine file takes the write side. */
    static final ReentrantReadWriteLock LOCK = new ReentrantReadWriteLock();

    /** Waits a while for a replacement to finish; never blocks a download for ever. */
    static boolean enter() throws InterruptedException {
        return LOCK.readLock().tryLock(20, TimeUnit.SECONDS);
    }

    static void leave(boolean entered) {
        if (entered) LOCK.readLock().unlock();
    }

    private static File base(Context c) {
        return new File(c.getNoBackupFilesDir(), "youtubedl-android");
    }

    static File library(Context c, String name) {
        return new File(c.getApplicationInfo().nativeLibraryDir, name);
    }

    /** Runs one of the bundled programs with the libraries it needs. */
    static int run(Context c, List<String> command) throws Exception {
        ProcessBuilder b = new ProcessBuilder(command).redirectErrorStream(true);
        File packages = new File(base(c), "packages");
        b.environment().put("LD_LIBRARY_PATH", new File(packages, "python/usr/lib").getPath() + ":"
                + new File(packages, "ffmpeg/usr/lib").getPath());
        b.environment().put("PYTHONHOME", new File(packages, "python/usr").getPath());
        b.environment().put("HOME", new File(packages, "python/usr").getPath());
        b.environment().put("TMPDIR", c.getCacheDir().getPath());
        c.getCacheDir().mkdirs();
        Process p = b.start();
        byte[] skip = new byte[4096];
        while (p.getInputStream().read(skip) >= 0) {
            // Drain the output so the program cannot stall.
        }
        return p.waitFor();
    }

    private static final String COMPILE =
            "import sys,zipfile,py_compile,os,tempfile\n"
            + "src,dst=sys.argv[1],sys.argv[2]\n"
            + "z=zipfile.ZipFile(src)\n"
            + "if any(n.endswith('.pyc') for n in z.namelist()): sys.exit(3)\n"
            + "tmp=tempfile.mkdtemp(); p=os.path.join(tmp,'m.py')\n"
            + "with zipfile.ZipFile(dst,'w') as o:\n"
            + "    for n in z.namelist():\n"
            + "        data=z.read(n); o.writestr(z.getinfo(n),data)\n"
            + "        if n.endswith('.py'):\n"
            + "            open(p,'wb').write(data)\n"
            + "            py_compile.compile(p,cfile=p+'c',dfile=n,doraise=True,\n"
            + "                invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH)\n"
            + "            o.write(p+'c',n+'c',compress_type=zipfile.ZIP_STORED)\n";

    /**
     * yt-dlp is shipped as a zip of source files, which Python compiles again on every single start.
     * This adds the compiled files once. The original stays in use unless the new copy runs.
     */
    static synchronized void compile(Context c) {
        File engine = new File(base(c), "yt-dlp/yt-dlp");
        File fresh = new File(c.getNoBackupFilesDir(), "yt-dlp.compiled");
        try {
            if (!engine.exists()) return;
            String state = engine.lastModified() + ":" + engine.length();
            if (state.equals(Task.prefs(c).getString("compiledFor", ""))) return;
            String python = library(c, "libpython.so").getPath();
            long before = engine.lastModified() ^ engine.length();
            List<String> command = new ArrayList<String>();
            command.add(python);
            command.add("-c");
            command.add(COMPILE);
            command.add(engine.getPath());
            command.add(fresh.getPath());
            int code = run(c, command);
            if (code == 3) Task.prefs(c).edit().putString("compiledFor", state).apply();   // already compiled
            if (code != 0) return;
            command.clear();
            command.add(python);
            command.add(fresh.getPath());
            command.add("--version");
            if (run(c, command) != 0) return;
            // Swap only while nothing is running, without making new downloads queue up behind us.
            for (int i = 0; i < 600; i++) {
                if (LOCK.writeLock().tryLock()) {
                    try {
                        if ((engine.lastModified() ^ engine.length()) == before) {
                            if (fresh.renameTo(engine)) {
                                android.util.Log.i("AlnoorTiming", "engine precompiled");
                                Task.prefs(c).edit().putString("compiledFor",
                                        engine.lastModified() + ":" + engine.length()).apply();
                            }
                        }
                    } finally {
                        LOCK.writeLock().unlock();
                    }
                    return;
                }
                Thread.sleep(500);
            }
        } catch (Exception e) {
            android.util.Log.w("AlnoorTiming", "engine not precompiled: " + e);
        } finally {
            fresh.delete();
        }
    }

    /**
     * Ends ffmpeg and other helpers of one download. The library looks for them with "pstree", which
     * Android normally does not have, so they could keep running after Pause or Cancel.
     */
    static void killHelpers(File work) {
        File[] processes = new File("/proc").listFiles();
        if (processes == null) return;
        String marker = "work/" + work.getName() + "/";
        for (File p : processes) {
            if (!p.getName().matches("\\d+")) continue;
            try {
                java.io.FileInputStream in = new java.io.FileInputStream(new File(p, "cmdline"));
                // ffmpeg's command line can be long, with the output file at its very end.
                byte[] b = new byte[131072];
                int n = 0, got;
                while (n < b.length && (got = in.read(b, n, b.length - n)) > 0) n += got;
                in.close();
                int pid = Integer.parseInt(p.getName());
                if (n > 0 && pid != android.os.Process.myPid() && new String(b, 0, n, "UTF-8").contains(marker)) {
                    android.os.Process.killProcess(pid);
                }
            } catch (Exception ignored) {
                // Belongs to someone else or has just ended.
            }
        }
    }
}
