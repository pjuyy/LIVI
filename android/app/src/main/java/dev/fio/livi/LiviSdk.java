// SPDX-FileCopyrightText: 2025-2026 Lasse Heitgres
// SPDX-License-Identifier: GPL-3.0-or-later
// Additional terms: see NOTICE

package dev.fio.livi;

import android.os.Build;

/**
 * The Android version this unit really runs.
 *
 * <p>Some head units report a newer version than they have, e.g. Android 9 as 13. A class that
 * only exists from a version on cannot be faked that way, so its absence caps the claim.
 */
final class LiviSdk {
    static final int LEVEL = level();

    private LiviSdk() {}

    private static int level() {
        int level = Build.VERSION.SDK_INT;
        level = cap(level, Build.VERSION_CODES.TIRAMISU, "android.window.OnBackInvokedDispatcher");
        level = cap(level, Build.VERSION_CODES.S, "android.window.SplashScreen");
        level = cap(level, Build.VERSION_CODES.R, "android.view.WindowMetrics");
        level = cap(level, Build.VERSION_CODES.Q, "android.net.wifi.p2p.WifiP2pConfig$Builder");
        return level;
    }

    private static int cap(int level, int since, String type) {
        if (level < since) {
            return level;
        }
        try {
            Class.forName(type, false, LiviSdk.class.getClassLoader());
            return level;
        } catch (ClassNotFoundException e) {
            return since - 1;
        }
    }
}
