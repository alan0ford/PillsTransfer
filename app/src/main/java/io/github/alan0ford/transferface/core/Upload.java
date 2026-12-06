/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * Derived from Gadgetbridge's XiaomiDataUploadService,
 * Copyright (C) Gadgetbridge contributors, GNU AGPL v3.0 or later.
 */
package io.github.alan0ford.transferface.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * The bytes of an upload, cut into the chunks the band asked for.
 *
 * <pre>
 * stream = 00 | kind | MD5 (16) | u32 total size | file bytes from the resume position | u32 CRC32 of all before
 * chunk  = u16 number of chunks | u16 chunk number (from 1) | up to (chunk size - 4) bytes of the stream
 * </pre>
 */
public final class Upload {
    private Upload() {
    }

    public static byte[] md5(final byte[] data) {
        try {
            return MessageDigest.getInstance("MD5").digest(data);
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static List<byte[]> chunks(final byte[] file, final int kind, final int resumePosition, final int chunkSize) {
        if (chunkSize <= 4) {
            throw new IllegalArgumentException("chunk size too small: " + chunkSize);
        }
        final int resume = Math.max(0, Math.min(resumePosition, file.length));
        final ByteBuffer head = ByteBuffer.allocate(2 + 16 + 4 + file.length - resume).order(ByteOrder.LITTLE_ENDIAN);
        head.put((byte) 0);
        head.put((byte) kind);
        head.put(md5(file));
        head.putInt(file.length);
        head.put(file, resume, file.length - resume);
        final CRC32 crc = new CRC32();
        crc.update(head.array());
        final ByteBuffer stream = ByteBuffer.allocate(head.capacity() + 4).order(ByteOrder.LITTLE_ENDIAN);
        stream.put(head.array());
        stream.putInt((int) crc.getValue());
        final byte[] all = stream.array();

        final int part = chunkSize - 4;
        final int total = (all.length + part - 1) / part;
        final List<byte[]> out = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            final int start = i * part;
            final int end = Math.min(start + part, all.length);
            final byte[] chunk = new byte[4 + end - start];
            chunk[0] = (byte) total;
            chunk[1] = (byte) (total >> 8);
            chunk[2] = (byte) (i + 1);
            chunk[3] = (byte) ((i + 1) >> 8);
            System.arraycopy(all, start, chunk, 4, end - start);
            out.add(chunk);
        }
        return out;
    }
}
