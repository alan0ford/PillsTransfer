/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface.core;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Finds the band key in the log archive Mi Fitness writes (or in a single log file).
 *
 * <p>Mi Fitness logs the device record as JSON, for example
 * {@code "detail": {"authKey": null, ..., "encryptKey": "<32 hex>", ..., "mac": "2A:95", ...},
 * "did": "...", ..., "model": "miwear.watch.q66gl", "name": "Xiaomi Smart Band 11"}.
 * The key is the 16-byte "encryptKey" (Gadgetbridge calls it auth key). Other spellings
 * are accepted too, in case a future version of Mi Fitness changes them.
 */
public final class KeyImport {
    private static final Pattern KEY = Pattern.compile(
            "\"(encryptKey|encrypt_key|authKey|auth_key|token)\"\\s*[:=]\\s*\"(?:0x)?([0-9a-fA-F]{32})\"");
    private static final Pattern DID = Pattern.compile("\"did\"\\s*:\\s*\"?([0-9]{3,20})");
    private static final Pattern MODEL = Pattern.compile("\"model\"\\s*:\\s*\"([^\"]{3,60})\"");
    private static final Pattern NAME = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]{1,60})\"");
    private static final Pattern MAC = Pattern.compile("\"mac\"\\s*:\\s*\"([0-9A-Fa-f:]{5,17})\"");

    /** Characters kept from the previous block, so that a record cut in two is still found. */
    private static final int OVERLAP = 4096;
    private static final int BLOCK = 256 * 1024;
    /** How far after a key the device fields are looked for. */
    private static final int CONTEXT = 3000;

    /** A key found in the logs, with what the logs say about its band. */
    public static final class Found {
        public final String key;     // 32 lowercase hex digits
        public String field = "";
        public String model = "";
        public String name = "";
        public String did = "";
        /** Last bytes of the band's Bluetooth address, as the logs show them (e.g. "2A:95"). */
        public String macTail = "";
        public int count;

        Found(final String key) {
            this.key = key;
        }

        /** "Xiaomi Smart Band 11" from the name, or from the model code when the name is missing. */
        public String label() {
            if (!name.isEmpty()) {
                return name;
            }
            final String m = model.toLowerCase(Locale.ROOT);
            if (m.contains("o66")) {
                return "Xiaomi Smart Band 10";
            }
            if (m.contains("q66")) {
                return "Xiaomi Smart Band 11";
            }
            return model.isEmpty() ? "?" : model;
        }

        private int rank() {
            return field.equals("token") ? 0 : 1;
        }
    }

    private KeyImport() {
    }

    /** Reads a zip archive of logs, or a plain text log, and returns the keys found (best first). */
    public static List<Found> scan(final InputStream input) throws IOException {
        final BufferedInputStream in = new BufferedInputStream(input, 64 * 1024);
        in.mark(4);
        final byte[] magic = new byte[4];
        final int n = readFully(in, magic);
        in.reset();
        final Map<String, Found> found = new LinkedHashMap<>();
        if (n == 4 && magic[0] == 'P' && magic[1] == 'K' && magic[2] == 3 && magic[3] == 4) {
            final ZipInputStream zip = new ZipInputStream(in);
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    scanText(zip, found);
                }
                zip.closeEntry();
            }
        } else {
            scanText(in, found);
        }
        // Keys found as "encryptKey" (or auth key): a "token" with the same value is the same
        // key. A bare "token" may be something else (logs have many tokens): it is kept only if
        // no real key was found and it sits in a device record (a model next to it).
        final List<Found> keys = new ArrayList<>();
        final List<Found> tokens = new ArrayList<>();
        for (final Found f : found.values()) {
            if (f.rank() > 0) {
                keys.add(f);
            } else if (!f.model.isEmpty()) {
                tokens.add(f);
            }
        }
        final List<Found> list = keys.isEmpty() ? tokens : keys;
        list.sort((a, b) -> b.count - a.count);
        return list;
    }

    private static void scanText(final InputStream in, final Map<String, Found> found) throws IOException {
        final byte[] buf = new byte[BLOCK];
        String carry = "";
        int n;
        while ((n = readFully(in, buf)) > 0) {
            // ISO-8859-1 keeps one char per byte: the JSON keys and hex digits are ASCII
            final String text = carry + new String(buf, 0, n, StandardCharsets.ISO_8859_1);
            final int searchEnd = n == BLOCK ? Math.max(0, text.length() - OVERLAP) : text.length();
            final Matcher m = KEY.matcher(text);
            while (m.find()) {
                if (m.start() >= searchEnd && n == BLOCK) {
                    break;   // found again in the next block, with its context
                }
                final String key = m.group(2).toLowerCase(Locale.ROOT);
                Found f = found.get(key);
                if (f == null) {
                    f = new Found(key);
                    found.put(key, f);
                }
                f.count++;
                final String field = m.group(1);
                if (f.field.isEmpty() || f.field.equals("token")) {
                    f.field = field;
                }
                final int from = Math.max(0, m.start() - CONTEXT);
                final int to = Math.min(text.length(), m.end() + CONTEXT);
                final String around = text.substring(m.end(), to);
                final String before = text.substring(from, m.start());
                fill(f, around, before);
            }
            carry = n == BLOCK ? text.substring(searchEnd) : "";
        }
    }

    /** Takes the band's fields from the record around the key (after it first, then before). */
    private static void fill(final Found f, final String after, final String before) {
        if (f.model.isEmpty()) {
            f.model = first(MODEL, after, before);
        }
        if (f.name.isEmpty()) {
            f.name = first(NAME, after, before).trim();
        }
        if (f.did.isEmpty()) {
            f.did = first(DID, after, before);
        }
        if (f.macTail.isEmpty()) {
            f.macTail = first(MAC, after, before).toUpperCase(Locale.ROOT);
        }
    }

    private static String first(final Pattern p, final String after, final String before) {
        Matcher m = p.matcher(after);
        if (m.find()) {
            return m.group(1);
        }
        m = p.matcher(before);
        String last = "";
        while (m.find()) {
            last = m.group(1);   // the closest one before the key
        }
        return last;
    }

    private static int readFully(final InputStream in, final byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            final int r = in.read(buf, total, buf.length - total);
            if (r < 0) {
                break;
            }
            total += r;
        }
        return total;
    }
}
