/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A minimal protocol buffers encoder: only what the few messages of this app need
 * (varints, length-delimited fields, 32-bit floats). Fields are written in the order
 * of the calls, as the protobuf library does for proto2 messages.
 */
public final class ProtoWriter {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public ProtoWriter uint(final int field, final long value) {
        tag(field, 0);
        varint(value);
        return this;
    }

    public ProtoWriter bool(final int field, final boolean value) {
        return uint(field, value ? 1 : 0);
    }

    public ProtoWriter bytes(final int field, final byte[] value) {
        tag(field, 2);
        varint(value.length);
        out.write(value, 0, value.length);
        return this;
    }

    public ProtoWriter string(final int field, final String value) {
        return bytes(field, value.getBytes(StandardCharsets.UTF_8));
    }

    public ProtoWriter message(final int field, final ProtoWriter message) {
        return bytes(field, message.toByteArray());
    }

    public ProtoWriter float32(final int field, final float value) {
        tag(field, 5);
        final int bits = Float.floatToIntBits(value);
        out.write(bits & 0xff);
        out.write((bits >> 8) & 0xff);
        out.write((bits >> 16) & 0xff);
        out.write((bits >> 24) & 0xff);
        return this;
    }

    public byte[] toByteArray() {
        return out.toByteArray();
    }

    private void tag(final int field, final int wireType) {
        varint(((long) field << 3) | wireType);
    }

    private void varint(long value) {
        while ((value & ~0x7FL) != 0) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
    }
}
