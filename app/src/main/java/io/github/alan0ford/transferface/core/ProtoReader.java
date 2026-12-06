/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A minimal protocol buffers decoder. A message is read into a map
 * field number -> values; a value is a Long (varint, fixed32, fixed64) or a byte[]
 * (length-delimited: bytes, strings and sub-messages). Unknown fields are kept and
 * simply never asked for.
 */
public final class ProtoReader {
    private final Map<Integer, List<Object>> fields = new HashMap<>();

    private ProtoReader() {
    }

    public static ProtoReader parse(final byte[] data) throws ProtoException {
        final ProtoReader r = new ProtoReader();
        int pos = 0;
        while (pos < data.length) {
            final long[] tag = readVarint(data, pos);
            pos = (int) tag[1];
            final int field = (int) (tag[0] >>> 3);
            final int wireType = (int) (tag[0] & 7);
            if (field <= 0) {
                throw new ProtoException("invalid field number " + field);
            }
            final Object value;
            switch (wireType) {
                case 0: {
                    final long[] v = readVarint(data, pos);
                    pos = (int) v[1];
                    value = v[0];
                    break;
                }
                case 1: {
                    need(data, pos, 8);
                    long v = 0;
                    for (int i = 7; i >= 0; i--) {
                        v = (v << 8) | (data[pos + i] & 0xffL);
                    }
                    pos += 8;
                    value = v;
                    break;
                }
                case 2: {
                    final long[] len = readVarint(data, pos);
                    pos = (int) len[1];
                    if (len[0] < 0 || len[0] > data.length - pos) {
                        throw new ProtoException("length-delimited field outside the message");
                    }
                    final byte[] b = new byte[(int) len[0]];
                    System.arraycopy(data, pos, b, 0, b.length);
                    pos += b.length;
                    value = b;
                    break;
                }
                case 5: {
                    need(data, pos, 4);
                    final long v = (data[pos] & 0xffL) | (data[pos + 1] & 0xffL) << 8
                            | (data[pos + 2] & 0xffL) << 16 | (data[pos + 3] & 0xffL) << 24;
                    pos += 4;
                    value = v;
                    break;
                }
                default:
                    throw new ProtoException("unsupported wire type " + wireType);
            }
            List<Object> list = r.fields.get(field);
            if (list == null) {
                list = new ArrayList<>();
                r.fields.put(field, list);
            }
            list.add(value);
        }
        return r;
    }

    public boolean has(final int field) {
        return fields.containsKey(field);
    }

    /** The last value of a numeric field (protobuf rule for repeated scalars), or the default. */
    public long uint(final int field, final long defaultValue) {
        final List<Object> list = fields.get(field);
        if (list == null) {
            return defaultValue;
        }
        final Object v = list.get(list.size() - 1);
        return v instanceof Long ? (Long) v : defaultValue;
    }

    public boolean bool(final int field) {
        return uint(field, 0) != 0;
    }

    public byte[] bytes(final int field) {
        final List<Object> list = fields.get(field);
        if (list == null) {
            return null;
        }
        final Object v = list.get(list.size() - 1);
        return v instanceof byte[] ? (byte[]) v : null;
    }

    public String string(final int field) {
        final byte[] b = bytes(field);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    public ProtoReader message(final int field) throws ProtoException {
        final byte[] b = bytes(field);
        return b == null ? null : parse(b);
    }

    public List<ProtoReader> messages(final int field) throws ProtoException {
        final List<Object> list = fields.get(field);
        if (list == null) {
            return Collections.emptyList();
        }
        final List<ProtoReader> out = new ArrayList<>(list.size());
        for (final Object v : list) {
            if (v instanceof byte[]) {
                out.add(parse((byte[]) v));
            }
        }
        return out;
    }

    private static void need(final byte[] data, final int pos, final int n) throws ProtoException {
        if (pos + n > data.length) {
            throw new ProtoException("truncated message");
        }
    }

    /** @return {value, new position} */
    private static long[] readVarint(final byte[] data, int pos) throws ProtoException {
        long result = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (pos >= data.length) {
                throw new ProtoException("truncated varint");
            }
            final int b = data[pos++] & 0xff;
            result |= (long) (b & 0x7f) << shift;
            if ((b & 0x80) == 0) {
                return new long[]{result, pos};
            }
        }
        throw new ProtoException("varint too long");
    }

    public static final class ProtoException extends Exception {
        private static final long serialVersionUID = 1L;

        public ProtoException(final String message) {
            super(message);
        }
    }
}
