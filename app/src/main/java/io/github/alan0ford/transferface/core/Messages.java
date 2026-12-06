/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * Message types and field numbers come from Gadgetbridge's protobuf definitions
 * (xiaomi.proto, wear_account.proto, wear_watch_face.proto, wear_mass.proto),
 * Copyright (C) Gadgetbridge contributors, GNU AGPL v3.0 or later.
 */
package io.github.alan0ford.transferface.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The protobuf commands exchanged with the band (only those needed to install a watch face). */
public final class Messages {
    // Command.type / Command.subtype
    public static final int TYPE_AUTH = 1;
    public static final int AUTH_SEND_USERID = 5;
    public static final int AUTH_NONCE = 26;
    public static final int AUTH_CONFIRM = 27;

    public static final int TYPE_WATCHFACE = 4;
    public static final int WF_LIST = 0;
    public static final int WF_SET = 1;
    public static final int WF_DELETE = 2;
    public static final int WF_INSTALL = 4;
    public static final int WF_INSTALL_FINISH = 5;

    public static final int TYPE_UPLOAD = 22;
    public static final int UPLOAD_START = 0;
    public static final int UPLOAD_KIND_WATCHFACE = 16;

    /** Chunk size used when the band does not say one (as Gadgetbridge does). */
    public static final int DEFAULT_CHUNK_SIZE = 2048;

    // Command fields
    private static final int F_TYPE = 1;
    private static final int F_SUBTYPE = 2;
    private static final int F_AUTH = 3;
    private static final int F_WATCHFACE = 6;
    private static final int F_DATA_UPLOAD = 24;
    private static final int F_STATUS = 100;

    private Messages() {
    }

    // ------------------------------------------------------------------ building

    private static ProtoWriter command(final int type, final int subtype) {
        return new ProtoWriter().uint(F_TYPE, type).uint(F_SUBTYPE, subtype);
    }

    public static byte[] simple(final int type, final int subtype) {
        return command(type, subtype).toByteArray();
    }

    /** Authentication, step 1: the phone's random nonce (Account.appVerify). */
    public static byte[] authNonce(final byte[] phoneNonce) {
        final ProtoWriter appVerify = new ProtoWriter().bytes(1, phoneNonce);
        final ProtoWriter account = new ProtoWriter().message(30, appVerify);
        return command(TYPE_AUTH, AUTH_NONCE).message(F_AUTH, account).toByteArray();
    }

    /** Authentication, step 2: the confirmation (Account.appConfirm). */
    public static byte[] authConfirm(final byte[] encryptedNonces, final byte[] encryptedDeviceInfo) {
        final ProtoWriter appConfirm = new ProtoWriter()
                .bytes(1, encryptedNonces)
                .bytes(2, encryptedDeviceInfo);
        final ProtoWriter account = new ProtoWriter().message(32, appConfirm);
        return command(TYPE_AUTH, AUTH_CONFIRM).message(F_AUTH, account).toByteArray();
    }

    /** The phone description sent, encrypted, with the confirmation (CompanionDevice). */
    public static byte[] companionDevice(final float apiLevel, final String phoneModel, final String region) {
        return new ProtoWriter()
                .uint(1, 0)              // device type, must be written even if 0
                .float32(2, apiLevel)
                .string(3, phoneModel)
                .uint(4, 224)            // value used by Gadgetbridge
                .string(5, region)
                .toByteArray();
    }

    public static byte[] watchfaceInstall(final String id, final int size) {
        final ProtoWriter start = new ProtoWriter().string(1, id).uint(2, size);
        final ProtoWriter wf = new ProtoWriter().message(6, start);
        return command(TYPE_WATCHFACE, WF_INSTALL).message(F_WATCHFACE, wf).toByteArray();
    }

    public static byte[] watchfaceSet(final String id) {
        final ProtoWriter wf = new ProtoWriter().string(2, id);
        return command(TYPE_WATCHFACE, WF_SET).message(F_WATCHFACE, wf).toByteArray();
    }

    public static byte[] watchfaceDelete(final String id) {
        final ProtoWriter wf = new ProtoWriter().string(2, id);
        return command(TYPE_WATCHFACE, WF_DELETE).message(F_WATCHFACE, wf).toByteArray();
    }

    public static byte[] uploadRequest(final int kind, final byte[] md5, final int size) {
        final ProtoWriter request = new ProtoWriter().uint(1, kind).bytes(2, md5).uint(3, size);
        final ProtoWriter upload = new ProtoWriter().message(1, request);
        return command(TYPE_UPLOAD, UPLOAD_START).message(F_DATA_UPLOAD, upload).toByteArray();
    }

    // ------------------------------------------------------------------ reading

    /** A watch face as listed by the band. */
    public static final class WatchfaceInfo {
        public final String id;
        public final String name;
        public final boolean active;
        public final boolean canDelete;

        public WatchfaceInfo(final String id, final String name, final boolean active, final boolean canDelete) {
            this.id = id;
            this.name = name;
            this.active = active;
            this.canDelete = canDelete;
        }

        @Override
        public String toString() {
            return id + " '" + name + "'" + (active ? " active" : "") + (canDelete ? "" : " system");
        }
    }

    /** A command received from the band, with the parts this app understands. */
    public static final class Command {
        public int type;
        public int subtype;
        public Long status;

        // auth
        public Long authStatus;
        public byte[] watchNonce;
        public byte[] watchHmac;

        // watch face
        public boolean hasWatchface;
        public List<WatchfaceInfo> faces = Collections.emptyList();
        public boolean hasFaceList;
        public long ack;
        /** 0 if the band did not send it (protobuf default, as Gadgetbridge reads it). */
        public long installStatus;
        public String installFinishId;

        // data upload
        public boolean hasUploadAck;
        public long uploadErrno;
        public long resumePosition;
        public int chunkSize = DEFAULT_CHUNK_SIZE;

        @Override
        public String toString() {
            return "command " + type + "/" + subtype + (status != null ? " status=" + status : "");
        }
    }

    public static Command parse(final byte[] bytes) throws ProtoReader.ProtoException {
        final ProtoReader r = ProtoReader.parse(bytes);
        final Command c = new Command();
        c.type = (int) r.uint(F_TYPE, -1);
        c.subtype = (int) r.uint(F_SUBTYPE, 0);
        if (r.has(F_STATUS)) {
            c.status = r.uint(F_STATUS, 0);
        }

        final ProtoReader account = r.message(F_AUTH);
        if (account != null) {
            if (account.has(8)) {
                c.authStatus = account.uint(8, 0);
            }
            final ProtoReader deviceVerify = account.message(31);
            if (deviceVerify != null) {
                c.watchNonce = deviceVerify.bytes(1);
                c.watchHmac = deviceVerify.bytes(2);
            }
        }

        final ProtoReader wf = r.message(F_WATCHFACE);
        if (wf != null) {
            c.hasWatchface = true;
            final ProtoReader list = wf.message(1);
            if (list != null) {
                c.hasFaceList = true;
                final List<WatchfaceInfo> faces = new ArrayList<>();
                for (final ProtoReader f : list.messages(1)) {
                    faces.add(new WatchfaceInfo(
                            nonNull(f.string(1)),
                            nonNull(f.string(2)),
                            f.bool(3),
                            f.bool(4)));
                }
                c.faces = faces;
            }
            c.ack = wf.uint(4, 0);
            c.installStatus = wf.uint(5, 0);
            final ProtoReader finish = wf.message(7);
            if (finish != null) {
                c.installFinishId = nonNull(finish.string(1));
            }
        }

        final ProtoReader upload = r.message(F_DATA_UPLOAD);
        if (upload != null) {
            final ProtoReader ack = upload.message(2);
            if (ack != null) {
                c.hasUploadAck = true;
                c.uploadErrno = ack.uint(2, 0);
                c.resumePosition = ack.uint(4, 0);
                if (ack.has(5)) {
                    c.chunkSize = (int) ack.uint(5, DEFAULT_CHUNK_SIZE);
                }
            }
        }
        return c;
    }

    private static String nonNull(final String s) {
        return s == null ? "" : s;
    }
}
