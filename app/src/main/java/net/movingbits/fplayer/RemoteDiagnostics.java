package net.movingbits.fplayer;

import android.content.Context;
import android.text.TextUtils;
import android.util.AtomicFile;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Temporary: the most recent requests of external controllers (e.g. a car radio) and playback events
 * (see {@link PlaybackDiagnostics}), shown in the about popup, for devices where logcat is not
 * available. Kept in a file, so that the log can still be read after the process was killed.
 */
final class RemoteDiagnostics {

    private static final String TAG = "RemoteDiagnostics";
    private static final String FILE_NAME = "diagnostics.txt";
    private static final int MAX_LINES = 500;
    private static final long WRITE_DELAY_MS = 1_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS");
    private static final Deque<String> LINES = new ArrayDeque<>();
    private static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor();

    private static AtomicFile file;
    private static boolean writePending;

    private RemoteDiagnostics() {
    }

    /** Loads the log of earlier processes; only the first call has an effect. */
    static synchronized void init(final Context context) {
        if (file != null) {
            return;
        }
        file = new AtomicFile(new File(context.getFilesDir(), FILE_NAME));
        if (file.getBaseFile().exists()) {
            try {
                for (String line : new String(file.readFully(), StandardCharsets.UTF_8).split("\n")) {
                    append(line);
                }
            } catch (IOException e) {
                Log.w(TAG, "Cannot read the diagnostics", e);
            }
        }
        add("process started, build " + BuildConfig.COMMIT_ID);
    }

    static synchronized void add(final String message) {
        append(LocalDateTime.now().format(TIME) + " " + message);
        if (file != null && !writePending) {
            writePending = true;
            WRITER.schedule(RemoteDiagnostics::write, WRITE_DELAY_MS, TimeUnit.MILLISECONDS);
        }
    }

    static synchronized String dump() {
        return TextUtils.join("\n", LINES);
    }

    private static void append(final String line) {
        if (LINES.size() == MAX_LINES) {
            LINES.removeFirst();
        }
        LINES.addLast(line);
    }

    private static synchronized String takeForWriting() {
        writePending = false;
        return dump();
    }

    /** Runs on the writer thread only. */
    private static void write() {
        final byte[] data = takeForWriting().getBytes(StandardCharsets.UTF_8);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(data);
            file.finishWrite(out);
        } catch (IOException e) {
            Log.w(TAG, "Cannot write the diagnostics", e);
            file.failWrite(out);
        }
    }
}
