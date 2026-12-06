/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface.core;

/** Hexadecimal helpers. */
public final class Hex {
    private static final char[] DIGITS = "0123456789abcdef".toCharArray();

    private Hex() {
    }

    public static String of(final byte[] data) {
        return data == null ? "" : of(data, 0, data.length);
    }

    public static String of(final byte[] data, final int offset, final int length) {
        final StringBuilder sb = new StringBuilder(length * 2);
        for (int i = offset; i < offset + length; i++) {
            sb.append(DIGITS[(data[i] >> 4) & 0x0f]).append(DIGITS[data[i] & 0x0f]);
        }
        return sb.toString();
    }

    /** The first bytes of a buffer, for logs: "0a1b2c… (123 bytes)". */
    public static String brief(final byte[] data, final int max) {
        if (data == null) {
            return "null";
        }
        if (data.length <= max) {
            return of(data) + " (" + data.length + " B)";
        }
        return of(data, 0, max) + "… (" + data.length + " B)";
    }

    /**
     * Parses a hexadecimal string. Spaces, colons and a leading "0x" are ignored.
     *
     * @return the bytes, or null if the text is not valid hexadecimal
     */
    public static byte[] parse(final String text) {
        if (text == null) {
            return null;
        }
        String s = text.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) {
            s = s.substring(2);
        }
        s = s.replace(" ", "").replace(":", "");
        if (s.isEmpty() || (s.length() & 1) != 0) {
            return null;
        }
        final byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            final int hi = Character.digit(s.charAt(2 * i), 16);
            final int lo = Character.digit(s.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
