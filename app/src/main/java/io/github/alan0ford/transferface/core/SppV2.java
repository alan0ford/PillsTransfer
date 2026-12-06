/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * Derived from Gadgetbridge's XiaomiSppPacketV2 and XiaomiSppProtocolV2,
 * Copyright (C) Gadgetbridge contributors, GNU AGPL v3.0 or later.
 */
package io.github.alan0ford.transferface.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Framing of the second Xiaomi serial-port protocol (Band 10 and 11 answer the version
 * request with 2 or more):
 *
 * <pre>
 * A5 A5 | type (low 4 bits) | sequence | u16 payload length | u16 payload checksum | payload
 * </pre>
 *
 * Types: 0 NACK, 1 ACK, 2 session configuration, 3 data. A data payload is
 * channel (low 4 bits) | opcode | bytes; opcode 2 means encrypted (AES-CTR). Every data
 * frame is acknowledged with an ACK carrying its sequence number.
 */
public final class SppV2 {
    static final byte[] PREAMBLE = {(byte) 0xa5, (byte) 0xa5};

    public static final int TYPE_NACK = 0;
    public static final int TYPE_ACK = 1;
    public static final int TYPE_SESSION_CONFIG = 2;
    public static final int TYPE_DATA = 3;

    public static final int CHANNEL_PROTOBUF = 1;   // commands, encrypted after authentication
    public static final int CHANNEL_DATA = 2;       // upload chunks, not encrypted
    public static final int CHANNEL_ACTIVITY = 5;

    public static final int OPCODE_PLAIN = 1;
    public static final int OPCODE_ENCRYPTED = 2;

    public static final int SESSION_START_REQUEST = 1;
    public static final int SESSION_START_RESPONSE = 2;

    private SppV2() {
    }

    public static final class Frame {
        public int type;
        public int sequence;
        public byte[] payload;
        public boolean checksumOk;
        public int size;

        /** Data frames only. */
        public int channel() {
            return payload.length > 0 ? payload[0] & 0x0f : -1;
        }

        public int opCode() {
            return payload.length > 1 ? payload[1] & 0xff : -1;
        }

        public byte[] body() {
            if (payload.length < 2) {
                return new byte[0];
            }
            final byte[] b = new byte[payload.length - 2];
            System.arraycopy(payload, 2, b, 0, b.length);
            return b;
        }
    }

    public static byte[] encodeFrame(final int type, final int sequence, final byte[] payload) {
        final ByteBuffer b = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put(PREAMBLE);
        b.put((byte) (type & 0x0f));
        b.put((byte) sequence);
        b.putShort((short) payload.length);
        b.putShort((short) checksum(payload));
        b.put(payload);
        return b.array();
    }

    public static byte[] dataPayload(final int channel, final int opCode, final byte[] body) {
        final byte[] p = new byte[2 + body.length];
        p[0] = (byte) (channel & 0x0f);
        p[1] = (byte) opCode;
        System.arraycopy(body, 0, p, 2, body.length);
        return p;
    }

    public static byte[] ack(final int sequence) {
        return encodeFrame(TYPE_ACK, sequence, new byte[0]);
    }

    /**
     * The phone's session start request, with the values Gadgetbridge sends: version 1.0.0,
     * maximum packet 64512, window 32, send timeout 10000 ms (each: key, u16 length, value).
     */
    public static byte[] sessionStartPayload() {
        return new byte[]{
                (byte) SESSION_START_REQUEST,
                1, 0x03, 0x00, 0x01, 0x00, 0x00,
                2, 0x02, 0x00, 0x00, (byte) 0xfc,
                3, 0x02, 0x00, 0x20, 0x00,
                4, 0x02, 0x00, 0x10, 0x27,
        };
    }

    /** CRC-16 of the payload, computed exactly as Gadgetbridge does (CRC-16/ARC). */
    public static int checksum(final byte[] payload) {
        int crc = 0;
        for (final byte b : payload) {
            for (int j = 0; j < 8; j++) {
                crc <<= 1;
                if ((((crc >> 16) & 1) ^ ((b >> j) & 1)) == 1) {
                    crc ^= 0x8005;
                }
            }
        }
        return Integer.reverse(crc) >>> 16;
    }

    public enum Status { INCOMPLETE, INVALID, COMPLETE }

    public static final class Result {
        public final Status status;
        public final Frame frame;

        Result(final Status status, final Frame frame) {
            this.status = status;
            this.frame = frame;
        }
    }

    public static Result parse(final byte[] buf, final int len) {
        if (len < 8) {
            return new Result(Status.INCOMPLETE, null);
        }
        if (buf[0] != PREAMBLE[0] || buf[1] != PREAMBLE[1]) {
            return new Result(Status.INVALID, null);
        }
        final int payloadLength = (buf[4] & 0xff) | (buf[5] & 0xff) << 8;
        final int size = 8 + payloadLength;
        if (len < size) {
            return new Result(Status.INCOMPLETE, null);
        }
        final Frame f = new Frame();
        f.type = buf[2] & 0x0f;
        f.sequence = buf[3] & 0xff;
        f.payload = new byte[payloadLength];
        System.arraycopy(buf, 8, f.payload, 0, payloadLength);
        final int given = (buf[6] & 0xff) | (buf[7] & 0xff) << 8;
        f.checksumOk = given == checksum(f.payload);
        f.size = size;
        return new Result(Status.COMPLETE, f);
    }

    public static int nextStart(final byte[] buf, final int len) {
        for (int i = 1; i < len; i++) {
            if (buf[i] == PREAMBLE[0]) {
                return i;
            }
        }
        return -1;
    }
}
