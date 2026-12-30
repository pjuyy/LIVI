// SPDX-FileCopyrightText: 2025-2026 Lasse Heitgres
// SPDX-License-Identifier: GPL-3.0-or-later
// Additional terms: see NOTICE

package dev.fio.livi;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class LiviStorage {
    static final int TREE_REQUEST = 4;
    private static final String TAG = "livi";
    private static final String AUTHORITY = "com.android.externalstorage.documents";
    private static final String PRIMARY = "primary:";
    private static final String ASKED = "asked";
    private static final long SETTLE_MS = 5_000;
    private static final long GONE_MS = 30_000;
    private static final Map<String, long[]> seen = new HashMap<>();
    private static volatile Map<String, File> drives = Collections.emptyMap();

    private LiviStorage() {}

    static synchronized String[] roots(Activity activity) {
        if (plain()) {
            return drives(activity);
        }
        List<String> out = new ArrayList<>();
        Set<String> granted = grants(activity);
        for (String id : granted) {
            if (id.startsWith(PRIMARY)) {
                continue;
            }
            String name = name(activity, id);
            if (name != null) {
                out.add(root(id));
                out.add(name);
            }
        }
        offer(activity, granted);
        return out.toArray(new String[0]);
    }

    static String[] folders(Activity activity) {
        List<String> out = new ArrayList<>();
        for (String id : grants(activity)) {
            if (id.startsWith(PRIMARY)) {
                out.add(id.substring(PRIMARY.length()));
            }
        }
        return out.toArray(new String[0]);
    }

    private static Set<String> grants(Activity activity) {
        Set<String> ids = new TreeSet<>();
        for (UriPermission permission : activity.getContentResolver().getPersistedUriPermissions()) {
            Uri uri = permission.getUri();
            if (permission.isReadPermission()
                    && AUTHORITY.equals(uri.getAuthority())
                    && DocumentsContract.isTreeUri(uri)) {
                ids.add(DocumentsContract.getTreeDocumentId(uri));
            }
        }
        Set<String> out = new TreeSet<>();
        for (String id : ids) {
            boolean inside = false;
            for (String other : out) {
                inside |= id.startsWith(other.endsWith(":") ? other : other + "/");
            }
            if (!inside && id.indexOf(':') > 0) {
                out.add(id);
            }
        }
        return out;
    }

    private static String root(String id) {
        return id.endsWith(":") ? id.substring(0, id.length() - 1) : id.replace('/', ':');
    }

    private static String id(String root) {
        int volume = root.indexOf(':');
        return volume < 0 ? root + ":" : root.substring(0, volume + 1) + root.substring(volume + 1).replace(':', '/');
    }

    private static String inside(String id, String path) {
        return path.isEmpty() || id.endsWith(":") ? id + path : id + "/" + path;
    }

    /** Below Android 10 the storage permission is enough to read a drive, no folder picker needed. */
    private static boolean plain() {
        return LiviSdk.LEVEL < Build.VERSION_CODES.Q;
    }

    private static String[] drives(Activity activity) {
        StorageManager storage = activity.getSystemService(StorageManager.class);
        List<String> out = new ArrayList<>();
        if (storage == null) {
            return new String[0];
        }
        Map<String, File> found = new HashMap<>();
        for (StorageVolume volume : storage.getStorageVolumes()) {
            if (volume.isPrimary() || !mounted(volume)) {
                continue;
            }
            File dir = directory(volume);
            if (dir == null) {
                Log.w(TAG, "[storage] no path for " + volume);
                continue;
            }
            found.put(dir.getName(), dir);
            out.add(dir.getName());
            out.add(volume.getDescription(activity));
        }
        drives = found;
        return out.toArray(new String[0]);
    }

    private static File directory(StorageVolume volume) {
        try {
            Object path = StorageVolume.class.getMethod("getPath").invoke(volume);
            if (path != null) {
                return new File(path.toString());
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "[storage] " + e);
        }
        return volume.getUuid() == null ? null : new File("/storage", volume.getUuid());
    }

    private static File file(String root, String path) {
        File dir = drives.get(root);
        return dir == null ? null : new File(dir, path);
    }

    private static String[] files(String root, String path) {
        File dir = file(root, path);
        File[] entries = dir == null ? null : dir.listFiles();
        if (entries == null) {
            Log.w(TAG, "[storage] " + root + ":" + path + " unreadable");
            return null;
        }
        String[] out = new String[entries.length];
        for (int i = 0; i < entries.length; i++) {
            out[i] = (entries[i].isDirectory() ? "d" : "f") + entries[i].getName();
        }
        return out;
    }

    static String[] list(Activity activity, String root, String path) {
        if (plain()) {
            return files(root, path);
        }
        String id = id(root);
        Uri tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, id);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, inside(id, path));
        String[] columns = {Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        try (Cursor cursor = activity.getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) {
                return null;
            }
            List<String> out = new ArrayList<>();
            while (cursor.moveToNext()) {
                boolean folder = Document.MIME_TYPE_DIR.equals(cursor.getString(1));
                out.add((folder ? "d" : "f") + cursor.getString(0));
            }
            return out.toArray(new String[0]);
        } catch (RuntimeException e) {
            Log.w(TAG, "[storage] " + root + ":" + path + " unreadable: " + e);
            return null;
        }
    }

    static int open(Activity activity, String root, String path) {
        if (plain()) {
            File file = file(root, path);
            try {
                return file == null
                        ? -1
                        : ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd();
            } catch (IOException e) {
                Log.w(TAG, "[storage] " + root + ":" + path + " does not open: " + e);
                return -1;
            }
        }
        String id = id(root);
        Uri tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, id);
        Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, inside(id, path));
        try (ParcelFileDescriptor file = activity.getContentResolver().openFileDescriptor(document, "r")) {
            return file == null ? -1 : file.detachFd();
        } catch (Exception e) {
            Log.w(TAG, "[storage] " + root + ":" + path + " does not open: " + e);
            return -1;
        }
    }

    static void granted(Activity activity, Intent data) {
        Uri tree = data.getData();
        if (tree == null) {
            return;
        }
        activity.getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Log.i(TAG, "[storage] reads " + tree);
    }

    private static String name(Activity activity, String id) {
        Uri tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, id);
        Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        String[] columns = {Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = activity.getContentResolver().query(document, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) {
                return null;
            }
            String label = id.endsWith(":") ? label(activity, root(id)) : null;
            return label == null ? cursor.getString(0) : label;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String label(Activity activity, String root) {
        StorageManager storage = activity.getSystemService(StorageManager.class);
        if (storage != null) {
            for (StorageVolume volume : storage.getStorageVolumes()) {
                if (root.equals(volume.getUuid())) {
                    return volume.getDescription(activity);
                }
            }
        }
        return null;
    }

    private static void offer(Activity activity, Set<String> granted) {
        StorageManager storage = activity.getSystemService(StorageManager.class);
        if (storage == null) {
            return;
        }
        SharedPreferences prefs = activity.getSharedPreferences("storage", Context.MODE_PRIVATE);
        Set<String> asked = new HashSet<>(prefs.getStringSet(ASKED, Collections.emptySet()));
        long now = SystemClock.elapsedRealtime();
        StorageVolume wanted = null;
        for (StorageVolume volume : storage.getStorageVolumes()) {
            String uuid = volume.getUuid();
            if (uuid == null || !volume.isRemovable() || !mounted(volume)) {
                continue;
            }
            long[] times = seen.computeIfAbsent(uuid, k -> new long[] {now, now});
            times[1] = now;
            if (wanted == null
                    && now - times[0] >= SETTLE_MS
                    && !asked.contains(uuid)
                    && granted.stream().noneMatch(id -> id.startsWith(uuid + ":"))) {
                wanted = volume;
            }
        }
        boolean changed = seen.entrySet().removeIf(e -> now - e.getValue()[1] >= GONE_MS && forget(asked, e.getKey()));
        if (wanted != null) {
            changed |= asked.add(wanted.getUuid());
        }
        if (changed) {
            prefs.edit().putStringSet(ASKED, asked).apply();
        }
        if (wanted != null) {
            Intent picker = wanted.createOpenDocumentTreeIntent();
            Log.i(TAG, "[storage] asking for access to " + wanted.getUuid());
            activity.runOnUiThread(() -> {
                try {
                    activity.startActivityForResult(picker, TREE_REQUEST);
                } catch (RuntimeException e) {
                    Log.w(TAG, "[storage] no folder picker: " + e);
                }
            });
        }
    }

    private static boolean forget(Set<String> asked, String uuid) {
        asked.remove(uuid);
        return true;
    }

    private static boolean mounted(StorageVolume volume) {
        String state = volume.getState();
        return Environment.MEDIA_MOUNTED.equals(state) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state);
    }
}
