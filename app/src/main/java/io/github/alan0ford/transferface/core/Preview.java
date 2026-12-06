/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * The image block layout and the compression come from Pills Maker (pills/images.py).
 */
package io.github.alan0ford.transferface.core;

/**
 * The preview picture stored in a watch face .bin (the one the band shows in its list).
 *
 * <pre>
 * header +32: u32 offset of the preview block of the first face (0 = none)
 * block: u8 format | u8 4 if compressed | 2 bytes | u16 width | u16 height | u32 length | body
 * body, compressed: E0 21 A5 5A | u32 (raw size << 4 | bytes per pixel) | RLE
 * formats: 0 BGRA, 16 palette of 256 BGRA + indices, 3 RGB565, 6 RGB565 + alpha
 * </pre>
 */
public final class Preview {
    public final int width;
    public final int height;
    /** ARGB pixels, row by row. */
    public final int[] argb;

    private Preview(final int width, final int height, final int[] argb) {
        this.width = width;
        this.height = height;
        this.argb = argb;
    }

    /** @return the preview, or null if the file has none or it cannot be read */
    public static Preview of(final byte[] bin) {
        try {
            if (bin.length < 168) {
                return null;
            }
            final long at = u32(bin, 32);
            if (at == 0 || at + 12 > bin.length) {
                return null;
            }
            return decode(bin, (int) at);
        } catch (final RuntimeException e) {
            return null;
        }
    }

    static Preview decode(final byte[] d, final int p) {
        final int fmt = d[p] & 0xff;
        final int w = u16(d, p + 4);
        final int h = u16(d, p + 6);
        final long len = u32(d, p + 8);
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048 || p + 12 + len > d.length) {
            return null;
        }
        final int start = p + 12;
        final int rawSize = rawSize(fmt, w, h);
        if (rawSize < 0) {
            return null;
        }
        final byte[] raw;
        if (len >= 8 && (d[start] & 0xff) == 0xe0 && (d[start + 1] & 0xff) == 0x21
                && (d[start + 2] & 0xff) == 0xa5 && (d[start + 3] & 0xff) == 0x5a) {
            final long meta = u32(d, start + 4);
            raw = rle(d, start + 8, (int) (start + len), (int) (meta >> 4), (int) (meta & 0x0f));
        } else {
            raw = new byte[rawSize];
            System.arraycopy(d, start, raw, 0, Math.min(rawSize, (int) len));
        }
        if (raw == null || raw.length < rawSize) {
            return null;
        }
        final int[] px = new int[w * h];
        switch (fmt) {
            case 16:
                for (int i = 0; i < px.length; i++) {
                    final int k = 4 * (raw[1024 + i] & 0xff);
                    px[i] = argb(raw[k + 3], raw[k + 2], raw[k + 1], raw[k]);
                }
                break;
            case 0:
                for (int i = 0; i < px.length; i++) {
                    px[i] = argb(raw[4 * i + 3], raw[4 * i + 2], raw[4 * i + 1], raw[4 * i]);
                }
                break;
            case 3:
            case 6: {
                final int step = fmt == 3 ? 2 : 3;
                for (int i = 0; i < px.length; i++) {
                    final int v = (raw[step * i] & 0xff) | (raw[step * i + 1] & 0xff) << 8;
                    final int r = (v >> 11) & 31;
                    final int g = (v >> 5) & 63;
                    final int b = v & 31;
                    final int a = step == 2 ? 255 : raw[step * i + 2] & 0xff;
                    px[i] = a << 24 | ((r << 3) | (r >> 2)) << 16 | ((g << 2) | (g >> 4)) << 8 | ((b << 3) | (b >> 2));
                }
                break;
            }
            default:
                return null;
        }
        return new Preview(w, h, px);
    }

    private static int rawSize(final int fmt, final int w, final int h) {
        switch (fmt) {
            case 16:
                return 1024 + w * h;
            case 0:
                return 4 * w * h;
            case 3:
                return 2 * w * h;
            case 6:
                return 3 * w * h;
            default:
                return -1;
        }
    }

    /** The run-length coding of Pills Maker / the reference compiler. */
    private static byte[] rle(final byte[] d, int i, final int end, final int size, final int bpp) {
        if (size <= 0 || size > 64 * 1024 * 1024) {
            return null;
        }
        final byte[] out = new byte[size];
        int o = 0;
        if (bpp == 1) {
            while (o < size && i < end) {
                final int c = d[i++] & 0xff;
                if ((c & 0x80) != 0) {
                    final int k = Math.min(c & 0x7f, Math.min(end - i, size - o));
                    System.arraycopy(d, i, out, o, k);
                    i += c & 0x7f;
                    o += k;
                } else {
                    if (i >= end) {
                        break;
                    }
                    final byte v = d[i++];
                    for (int k = 0; k < c && o < size; k++) {
                        out[o++] = v;
                    }
                }
            }
        } else {
            while (o < size && i + bpp <= end - 1 + 1 && i < end) {
                final int c = d[i] & 0xff;
                if (i + 1 + bpp > end) {
                    break;
                }
                final int n = (c & 0x80) != 0 ? (c & 0x7f) + 1 : Math.max(c, 1);
                for (int k = 0; k < n && o + bpp <= size; k++) {
                    System.arraycopy(d, i + 1, out, o, bpp);
                    o += bpp;
                }
                i += 1 + bpp;
            }
        }
        return o == size ? out : null;
    }

    private static int argb(final byte a, final byte r, final byte g, final byte b) {
        return (a & 0xff) << 24 | (r & 0xff) << 16 | (g & 0xff) << 8 | (b & 0xff);
    }

    private static int u16(final byte[] d, final int p) {
        return (d[p] & 0xff) | (d[p + 1] & 0xff) << 8;
    }

    private static long u32(final byte[] d, final int p) {
        return (d[p] & 0xffL) | (d[p + 1] & 0xffL) << 8 | (d[p + 2] & 0xffL) << 16 | (d[p + 3] & 0xffL) << 24;
    }
}
