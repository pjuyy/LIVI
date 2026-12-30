// SPDX-FileCopyrightText: 2025-2026 Lasse Heitgres
// SPDX-License-Identifier: GPL-3.0-or-later
// Additional terms: see NOTICE

package dev.fio.livi;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shows why LIVI stopped, for units without a computer attached. It has its own icon and process and
 * loads none of the native code, so it opens when LIVI does not.
 */
public class LiviLog extends Activity {
    private static final int CRASH_LINES = 60;
    private static final int LOG_LINES = 400;
    private static final int BUSES = 8;
    private static final String[] CRASHES = {"FATAL EXCEPTION", "Fatal signal", "*** ***", "panicked at"};

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(13);
        text.setTextColor(Color.WHITE);
        text.setPadding(16, 16, 16, 16);
        text.setTextIsSelectable(true);
        text.setText("Reading the log...");
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.addView(text);
        setContentView(scroll);
        new Thread(() -> {
            String report = report();
            runOnUiThread(() -> text.setText(report));
        }).start();
    }

    private static String report() {
        StringBuilder out = new StringBuilder();
        out.append("Android says ").append(Build.VERSION.RELEASE).append(" (").append(Build.VERSION.SDK_INT)
                .append("), really at most ").append(LiviSdk.LEVEL)
                .append(", ").append(Arrays.toString(Build.SUPPORTED_ABIS))
                .append(", apex ").append(new File("/apex").exists()).append('\n');
        out.append("i2c: ").append(buses()).append("\n\n");
        List<String> log = log();
        int crash = crash(log);
        if (crash < 0) {
            out.append("NO CRASH FOUND. Open LIVI, let it close, then open this again.\n");
        } else {
            out.append("CRASH\n");
            for (String line : log.subList(crash, Math.min(log.size(), crash + CRASH_LINES))) {
                out.append(line).append('\n');
            }
        }
        out.append("\nLOG, newest last\n");
        for (String line : log) {
            out.append(line).append('\n');
        }
        return out.toString();
    }

    /** Where the last crash starts. */
    private static int crash(List<String> log) {
        for (int i = log.size() - 1; i >= 0; i--) {
            for (String mark : CRASHES) {
                if (log.get(i).contains(mark)) {
                    int first = i;
                    for (int j = Math.max(0, i - CRASH_LINES / 2); j < i; j++) {
                        for (String earlier : CRASHES) {
                            if (first == i && log.get(j).contains(earlier)) {
                                first = j;
                            }
                        }
                    }
                    return first;
                }
            }
        }
        return -1;
    }

    private static List<String> log() {
        List<String> lines = new ArrayList<>();
        try {
            Process process = new ProcessBuilder(
                            "logcat", "-d", "-v", "tag", "-b", "main", "-b", "system", "-b", "crash",
                            "-t", Integer.toString(LOG_LINES))
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                }
            }
        } catch (IOException e) {
            lines.add("logcat: " + e);
        }
        return lines;
    }

    private static String buses() {
        StringBuilder out = new StringBuilder();
        for (int bus = 0; bus < BUSES; bus++) {
            File file = new File("/dev/i2c-" + bus);
            try (java.io.RandomAccessFile open = new java.io.RandomAccessFile(file, "rw")) {
                out.append(bus).append(" opens  ");
            } catch (IOException e) {
                String why = String.valueOf(e.getMessage());
                out.append(bus).append(why.contains("ENOENT") ? " none  " : why.contains("EACCES") ? " blocked  " : " " + why + "  ");
            }
        }
        return out.toString();
    }
}
