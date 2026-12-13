/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The app's settings and band keys, in the app's private storage (never backed up). */
final class Store {
    /** A band key, with what the logs said about the band. */
    static final class KeyEntry {
        String label = "";
        String model = "";
        String did = "";
        /** Last bytes of the Bluetooth address as the logs show them, e.g. "2A:95". */
        String macTail = "";
        String key = "";

        String tail() {
            return key.length() >= 4 ? key.substring(key.length() - 4) : key;
        }
    }

    private static final String KEYS = "keys";
    private final SharedPreferences prefs;

    Store(final Context context) {
        prefs = context.getSharedPreferences("transferface", Context.MODE_PRIVATE);
    }

    List<KeyEntry> keys() {
        final List<KeyEntry> list = new ArrayList<>();
        try {
            final JSONArray a = new JSONArray(prefs.getString(KEYS, "[]"));
            for (int i = 0; i < a.length(); i++) {
                final JSONObject o = a.getJSONObject(i);
                final KeyEntry e = new KeyEntry();
                e.label = o.optString("label");
                e.model = o.optString("model");
                e.did = o.optString("did");
                e.macTail = o.optString("mac");
                e.key = o.optString("key");
                if (e.key.length() == 32) {
                    list.add(e);
                }
            }
        } catch (final JSONException ignored) {
            // unreadable: start again with no keys
        }
        return list;
    }

    private void saveKeys(final List<KeyEntry> list) {
        final JSONArray a = new JSONArray();
        try {
            for (final KeyEntry e : list) {
                a.put(new JSONObject()
                        .put("label", e.label)
                        .put("model", e.model)
                        .put("did", e.did)
                        .put("mac", e.macTail)
                        .put("key", e.key));
            }
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        prefs.edit().putString(KEYS, a.toString()).apply();
    }

    /**
     * Adds a key; replaces only the entry with the same key. Logs may hold an old key of the same
     * band next to the current one: both are kept and the sending tries them all.
     */
    void putKey(final KeyEntry entry) {
        final List<KeyEntry> list = keys();
        final List<KeyEntry> out = new ArrayList<>();
        for (final KeyEntry e : list) {
            if (!e.key.equals(entry.key)) {
                out.add(e);
            }
        }
        out.add(entry);
        saveKeys(out);
    }

    void removeKey(final String key) {
        final List<KeyEntry> out = new ArrayList<>();
        for (final KeyEntry e : keys()) {
            if (!e.key.equals(key)) {
                out.add(e);
            }
        }
        saveKeys(out);
    }

    /**
     * The key for a paired device: the one whose address ending matches, else the one whose
     * name starts the device name ("Xiaomi Smart Band 11" for "Xiaomi Smart Band 11 2A95"),
     * else the only key saved.
     */
    KeyEntry keyFor(final String deviceName, final String address) {
        final List<KeyEntry> list = keys();
        final String addr = address == null ? "" : address.toUpperCase(Locale.ROOT);
        final String good = prefs.getString("good_" + addr, "");
        for (final KeyEntry e : list) {
            if (!good.isEmpty() && e.key.equals(good)) {
                return e;   // the band accepted it last time
            }
        }
        for (final KeyEntry e : list) {
            if (e.macTail.length() >= 5 && addr.endsWith(e.macTail.toUpperCase(Locale.ROOT))) {
                return e;
            }
        }
        final String name = deviceName == null ? "" : deviceName.trim().toLowerCase(Locale.ROOT);
        KeyEntry byName = null;
        int matches = 0;
        for (final KeyEntry e : list) {
            final String label = e.label.trim().toLowerCase(Locale.ROOT);
            if (!label.isEmpty() && (name.equals(label) || name.startsWith(label + " "))) {
                byName = e;
                matches++;
            }
        }
        if (matches == 1) {
            return byName;
        }
        return list.size() == 1 ? list.get(0) : null;
    }

    /** All the saved keys, the one {@link #keyFor} picks first: the sending tries them in order. */
    List<KeyEntry> keysFor(final String deviceName, final String address) {
        final KeyEntry best = keyFor(deviceName, address);
        final List<KeyEntry> out = new ArrayList<>();
        if (best != null) {
            out.add(best);
        }
        for (final KeyEntry e : keys()) {
            if (best == null || !e.key.equals(best.key)) {
                out.add(e);
            }
        }
        return out;
    }

    /** Remembers the key the band accepted, so it comes first next time. */
    void setGoodKey(final String address, final String key) {
        prefs.edit().putString("good_" + address.toUpperCase(Locale.ROOT), key).apply();
    }

    String lastDevice() {
        return prefs.getString("device", "");
    }

    void setLastDevice(final String address) {
        prefs.edit().putString("device", address).apply();
    }

    String lastFile() {
        return prefs.getString("file", "");
    }

    void setLastFile(final String uri) {
        prefs.edit().putString("file", uri).apply();
    }

    boolean option(final String name, final boolean def) {
        return prefs.getBoolean("opt_" + name, def);
    }

    void setOption(final String name, final boolean value) {
        prefs.edit().putBoolean("opt_" + name, value).apply();
    }
}
