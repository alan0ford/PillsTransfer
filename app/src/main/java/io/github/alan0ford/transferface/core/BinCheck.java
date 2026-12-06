/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * The container layout comes from Pills Maker (pills/container.py, docs/bin-format.md).
 */
package io.github.alan0ford.transferface.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A minimal check of a watch face .bin before it goes to the band: is it a watch face,
 * is it whole, does every table and block stay inside the file. It does not judge what
 * the face draws: that is the job of the program that made it.
 *
 * <pre>
 * header (168 bytes): +0 5A A5 34 12, +16 u16 format (0x0800 / 0x0903), +24 zero,
 * +28 u16 faces, +30 u16 4 or 6 (settings menu), +40 id (ASCII), +104 name (UTF-8,
 * or FF FF FF FF + name table at +116/+120)
 * face headers: 8 + 8 x sections (+ 72 when they start with 00 00 00 80),
 * +4 preview offset, +8 + 8t: u16 count, u16 0, u32 table offset of section t
 * descriptor (16 bytes): +8 u32 data offset, +12 u32 length
 * </pre>
 */
public final class BinCheck {
    public static final long MAX_SIZE = 16L * 1024 * 1024;
    private static final int HEADER_SIZE = 168;

    public enum Problem {
        // errors: the file is not sent
        NOT_WATCHFACE, ZIP_FILE, TOO_SMALL, TOO_BIG, NO_FACES, TOO_MANY_FACES, NO_ID, BAD_ID,
        NAME_OUTSIDE, HEADERS_OUTSIDE, BAD_COUNT, TABLE_OUTSIDE, BLOCK_OUTSIDE, PREVIEW_OUTSIDE,
        // warnings: the file can be sent
        UNKNOWN_FORMAT, NOT_ZERO_AT_24, UNUSUAL_MENU, ID_NOT_NUMERIC, OFFICIAL_ID, EMPTY_AOD
    }

    public static final class Issue {
        public final Problem problem;
        public final boolean error;
        /** Language-neutral details (face, section, values), may be empty. */
        public final String detail;

        Issue(final Problem problem, final boolean error, final String detail) {
            this.problem = problem;
            this.error = error;
            this.detail = detail;
        }

        @Override
        public String toString() {
            return (error ? "ERROR " : "warning ") + problem + (detail.isEmpty() ? "" : " (" + detail + ")");
        }
    }

    public static final class Result {
        public final List<Issue> issues = new ArrayList<>();
        public long size;
        public String id = "";
        public String name = "";
        public boolean translatedName;
        public int format;
        public int faces;
        public int menu;

        public boolean ok() {
            for (final Issue i : issues) {
                if (i.error) {
                    return false;
                }
            }
            return true;
        }

        public List<Issue> issues() {
            return Collections.unmodifiableList(issues);
        }

        void error(final Problem p, final String detail) {
            issues.add(new Issue(p, true, detail));
        }

        void warning(final Problem p, final String detail) {
            issues.add(new Issue(p, false, detail));
        }
    }

    private BinCheck() {
    }

    public static Result check(final byte[] d) {
        final Result r = new Result();
        final long len = d.length;
        r.size = len;

        if (len >= 2 && d[0] == 'P' && d[1] == 'K') {
            r.error(Problem.ZIP_FILE, "");
            return r;
        }
        if (len < 4 || (d[0] & 0xff) != 0x5a || (d[1] & 0xff) != 0xa5 || (d[2] & 0xff) != 0x34 || (d[3] & 0xff) != 0x12) {
            r.error(Problem.NOT_WATCHFACE, "");
            return r;
        }
        if (len < HEADER_SIZE + 88) {
            r.error(Problem.TOO_SMALL, len + " B");
            return r;
        }
        if (len > MAX_SIZE) {
            r.error(Problem.TOO_BIG, len + " B");
            return r;
        }

        r.format = u16(d, 16);
        if (r.format != 0x0800 && r.format != 0x0903) {
            r.warning(Problem.UNKNOWN_FORMAT, String.format("0x%04X", r.format));
        }
        final int sections = r.format >= 0x0900 ? 12 : 10;
        if (u32(d, 24) != 0) {
            r.warning(Problem.NOT_ZERO_AT_24, String.format("0x%08X", u32(d, 24)));
        }
        r.faces = u16(d, 28);
        if (r.faces == 0) {
            r.error(Problem.NO_FACES, "");
            return r;
        }
        if (r.faces > 64) {
            r.error(Problem.TOO_MANY_FACES, String.valueOf(r.faces));
            return r;
        }
        r.menu = u16(d, 30);
        if (r.menu != 4 && r.menu != 6) {
            r.warning(Problem.UNUSUAL_MENU, String.valueOf(r.menu));
        }

        // id
        final int idEnd = zeroEnd(d, 40, 104);
        r.id = new String(d, 40, idEnd - 40, StandardCharsets.ISO_8859_1);
        if (r.id.isEmpty()) {
            r.error(Problem.NO_ID, "");
        } else {
            boolean printable = true;
            boolean digits = true;
            for (int i = 0; i < r.id.length(); i++) {
                final char c = r.id.charAt(i);
                printable &= c >= 0x20 && c < 0x7f;
                digits &= c >= '0' && c <= '9';
            }
            if (!printable) {
                r.error(Problem.BAD_ID, "");
            } else if (!digits) {
                r.warning(Problem.ID_NOT_NUMERIC, r.id);
            } else if (r.id.length() == 12 && r.id.startsWith("120917")) {
                r.warning(Problem.OFFICIAL_ID, r.id);
            }
        }

        // name
        if ((d[104] & 0xff) == 0xff && (d[105] & 0xff) == 0xff && (d[106] & 0xff) == 0xff && (d[107] & 0xff) == 0xff) {
            r.translatedName = true;
            if (u32(d, 116) + u32(d, 120) > len) {
                r.error(Problem.NAME_OUTSIDE, "");
            }
        } else {
            final int nameEnd = zeroEnd(d, 104, HEADER_SIZE);
            r.name = new String(d, 104, nameEnd - 104, StandardCharsets.UTF_8).trim();
        }

        // faces
        final boolean longHeaders = d[HEADER_SIZE] == 0 && d[HEADER_SIZE + 1] == 0
                && d[HEADER_SIZE + 2] == 0 && (d[HEADER_SIZE + 3] & 0xff) == 0x80;
        final int faceSize = 8 + 8 * sections + (longHeaders ? 72 : 0);
        if (HEADER_SIZE + (long) r.faces * faceSize > len) {
            r.error(Problem.HEADERS_OUTSIDE, "");
            return r;
        }
        for (int i = 0; i < r.faces; i++) {
            final int h = HEADER_SIZE + i * faceSize;
            final String face = String.valueOf(i + 1);
            final long preview = u32(d, h + 4);
            if (preview != 0 && (preview + 12 > len || preview + 12 + u32(d, (int) preview + 8) > len)) {
                r.error(Problem.PREVIEW_OUTSIDE, face);
            }
            boolean faceOk = true;
            for (int t = 0; t < sections && faceOk; t++) {
                final int count = u16(d, h + 8 + 8 * t);
                final long table = u32(d, h + 12 + 8 * t);
                if (u16(d, h + 10 + 8 * t) != 0) {
                    r.error(Problem.BAD_COUNT, face + "/" + t);
                    faceOk = false;
                    break;
                }
                if (count > 0 && table + 16L * count > len) {
                    r.error(Problem.TABLE_OUTSIDE, face + "/" + t);
                    faceOk = false;
                    break;
                }
                for (int j = 0; j < count; j++) {
                    final int p = (int) (table + 16L * j);
                    if (u32(d, p + 8) + u32(d, p + 12) > len) {
                        r.error(Problem.BLOCK_OUTSIDE, face + "/" + t + "/" + (j + 1));
                        faceOk = false;
                        break;
                    }
                }
            }
            // the always-on face must draw something (verified on both bands)
            final boolean aod = longHeaders ? u32(d, h + 76 + 8 * sections) != 0 : i == r.faces - 1;
            if (faceOk && aod && r.faces > 1 && u16(d, h + 8) == 0) {
                r.warning(Problem.EMPTY_AOD, face);
            }
        }
        return r;
    }

    private static int zeroEnd(final byte[] d, final int from, final int to) {
        int i = from;
        while (i < to && d[i] != 0) {
            i++;
        }
        return i;
    }

    private static int u16(final byte[] d, final int p) {
        return (d[p] & 0xff) | (d[p + 1] & 0xff) << 8;
    }

    private static long u32(final byte[] d, final int p) {
        return (d[p] & 0xffL) | (d[p + 1] & 0xffL) << 8 | (d[p + 2] & 0xffL) << 16 | (d[p + 3] & 0xffL) << 24;
    }
}
