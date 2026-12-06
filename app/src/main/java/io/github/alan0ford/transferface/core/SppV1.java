/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * Derived from Gadgetbridge's XiaomiSppPacketV1 and XiaomiSppProtocolV1,
 * Copyright (C) Gadgetbridge contributors, GNU AGPL v3.0 or later.
 */
package io.github.alan0ford.transferface.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Framing of the first Xiaomi serial-port protocol. The very first message of every
 * connection (the version request) uses it; the answer says whether the band speaks
 * version 2.
 *
 * <pre>
 * BA DC FE | channel | flags | u16 length (payload + 3) | opcode | serial | data type | payload | EF
 * </pre>
 */
public final class SppV1 {
    static final byte[] PREAMBLE = {(byte) 0xba, (byte) 0xdc, (byte) 0xfe};
    static final byte EPILOGUE = (byte) 0xef;

    public static final int CHANNEL_VERSION = 0;
    public static final int CHANNEL_PROTO_RX = 1;
    public static final int CHANNEL_PROTO_TX = 2;
    public static final int CHANNEL_MASS = 5;

    public static final int DATA_TYPE_PLAIN = 0;
    public static final int DATA_TYPE_ENCRYPTED = 1;
    public static final int DATA_TYPE_AUTH = 2;

    public static final int OPCODE_READ = 0;
    public static final int OPCODE_SEND = 2;

    private SppV1() {
    }

    /** A decoded frame. */
    public static final class Frame {
        public int channel;
        public boolean needsResponse;
        public int opCode;
        public int serial;
        public int dataType;
        public byte[] payload;
        /** Bytes taken in the buffer. */
        public int size;
    }

    public static byte[] encode(final int channel, final boolean needsResponse, final int opCode,
                                final int serial, final int dataType, final byte[] payload) {
        final ByteBuffer b = ByteBuffer.allocate(11 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put(PREAMBLE);
        b.put((byte) (channel & 0x0f));
        b.put((byte) (0x80 | (needsResponse ? 0x40 : 0)));
        b.putShort((short) (payload.length + 3));
        b.put((byte) opCode);
        b.put((byte) serial);
        b.put((byte) dataType);
        b.put(payload);
        b.put(EPILOGUE);
        return b.array();
    }

    /** The first message of a connection: "which protocol version?". */
    public static byte[] versionRequest() {
        return encode(CHANNEL_VERSION, true, OPCODE_READ, 0, DATA_TYPE_PLAIN, new byte[0]);
    }

    /** Outcome of {@link #parse}. */
    public enum Status { INCOMPLETE, INVALID, COMPLETE }

    public static final class Result {
        public final Status status;
        public final Frame frame;

        Result(final Status status, final Frame frame) {
            this.status = status;
            this.frame = frame;
        }
    }

    /** Reads the frame at the start of the buffer. */
    public static Result parse(final byte[] buf, final int len) {
        if (len < 11) {
            return new Result(Status.INCOMPLETE, null);
        }
        if (buf[0] != PREAMBLE[0] || buf[1] != PREAMBLE[1] || buf[2] != PREAMBLE[2]) {
            return new Result(Status.INVALID, null);
        }
        final int payloadSize = (buf[5] & 0xff) | (buf[6] & 0xff) << 8;   // includes opcode, serial, type
        final int frameSize = payloadSize + 8;
        if (payloadSize < 3) {
            return new Result(Status.INVALID, null);
        }
        if (len < frameSize) {
            return new Result(Status.INCOMPLETE, null);
        }
        if (buf[frameSize - 1] != EPILOGUE) {
            return new Result(Status.INVALID, null);
        }
        final Frame f = new Frame();
        f.channel = (buf[3] & 0xf0) != 0 ? 0x0f : buf[3] & 0x0f;   // reserved bits set: unknown
        f.needsResponse = (buf[4] & 0x40) != 0;
        f.opCode = buf[7] & 0xff;
        f.serial = buf[8] & 0xff;
        f.dataType = buf[9] & 0xff;
        f.payload = new byte[payloadSize - 3];
        System.arraycopy(buf, 10, f.payload, 0, f.payload.length);
        f.size = frameSize;
        return new Result(Status.COMPLETE, f);
    }

    /** Where the next frame may start, after an invalid one: -1 if nowhere. */
    public static int nextStart(final byte[] buf, final int len) {
        for (int i = 1; i < len; i++) {
            if (buf[i] == PREAMBLE[0]) {
                return i;
            }
        }
        return -1;
    }
}
