/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * The sequence of messages follows Gadgetbridge's Xiaomi support (XiaomiSppSupport,
 * XiaomiSppProtocolV1/V2, XiaomiAuthService, XiaomiWatchfaceService,
 * XiaomiDataUploadService), Copyright (C) Gadgetbridge contributors,
 * GNU AGPL v3.0 or later.
 */
package io.github.alan0ford.transferface.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One connection to the band, from the first byte to the installed watch face.
 *
 * <p>The caller opens the Bluetooth serial socket and passes its streams; this class
 * knows nothing about Android. Steps:
 * <ol>
 * <li>version request (protocol 1 framing): an answer of 2 or more switches to protocol 2,
 *     which then opens a session;</li>
 * <li>authentication with the key;</li>
 * <li>list of the watch faces on the band; if the same id is there, it is removed first
 *     (if allowed), switching to another face if it is the active one;</li>
 * <li>install request, upload request, upload in chunks;</li>
 * <li>wait for the band to finish, make the new face the active one (if asked), list again.</li>
 * </ol>
 * With protocol 2 every data frame waits for the band's ACK before the next one goes out.
 */
public final class Session {

    public enum Step {
        CONNECTED, PROTOCOL, AUTHENTICATING, AUTHENTICATED, LISTING, REMOVING_OLD,
        INSTALLING, UPLOADING, WAITING_BAND, ACTIVATING, DONE
    }

    /** Callbacks, called on the session's own threads. */
    public interface Listener {
        /** @param detail language-neutral values (numbers, ids, names), may be empty */
        void onStep(Step step, String detail);

        void onProgress(int percent);

        void onFaces(List<Messages.WatchfaceInfo> faces);

        /** Technical details, in English, never keys. */
        void onDebug(String line);
    }

    public static final class Options {
        /** The band makes a new face the active one by itself: off by default. */
        public boolean activate = false;
        /** Remove a face with the same id first; off by default: the install fails instead. */
        public boolean replace = false;
    }

    /** What the phone says about itself in the handshake (as Gadgetbridge sends it). */
    public static final class PhoneInfo {
        public final float apiLevel;
        public final String model;
        public final String region;

        public PhoneInfo(final float apiLevel, final String model, final String region) {
            this.apiLevel = apiLevel;
            this.model = model;
            this.region = region;
        }
    }

    // timeouts (ms)
    static final long VERSION_TIMEOUT = 5_000;     // as Gadgetbridge: then protocol 1 is assumed
    static final long REPLY_TIMEOUT = 15_000;
    /** Install and upload requests: the band may first make room. */
    static final long PREPARE_TIMEOUT = 30_000;
    static final long FINISH_TIMEOUT = 60_000;
    /** As Gadgetbridge's resend timeout. */
    static final long ACK_TIMEOUT = 10_000;
    static final int MAX_ACK_TIMEOUTS = 3;
    static final int MAX_NACKS = 8;

    private final InputStream in;
    private final OutputStream out;
    private final List<byte[]> keys = new java.util.ArrayList<>();
    private volatile int keyUsed = -1;
    private final PhoneInfo phone;
    private final Options options;
    private final Listener listener;
    private final SecureRandom random;

    private final BlockingQueue<Event> events = new LinkedBlockingQueue<>();
    private final Object writeLock = new Object();
    private final Object ackLock = new Object();

    private volatile int protocol = 1;
    private volatile boolean closed;
    private volatile Auth auth;
    /** Session keys derived (protocol 2 decrypts from here, as Gadgetbridge does). */
    private volatile boolean keysReady;
    /** Authentication accepted by the band (protocol 1 decrypts from here, as Gadgetbridge does). */
    private volatile boolean encrypted;
    private Thread reader;

    // protocol 1
    private int v1Serial;
    private int v1Counter;

    // protocol 2
    private int v2Sequence;
    /** Frames sent and not yet acknowledged, oldest first: {sequence, frame}. */
    private final java.util.ArrayDeque<Object[]> unacked = new java.util.ArrayDeque<>();
    /** Frames the band accepts before acknowledging (its session answer, key 3). */
    private volatile int window = 1;
    private boolean resendAll;
    private boolean ackSeen;
    private boolean ackWaitingOff;
    static final int MAX_WINDOW = 8;

    public Session(final InputStream in, final OutputStream out, final byte[] key, final PhoneInfo phone,
                   final Options options, final Listener listener, final SecureRandom random) {
        this(in, out, java.util.Collections.singletonList(key), phone, options, listener, random);
    }

    /**
     * @param keys the keys to try, the most likely first: the band's answer to the phone nonce
     *             tells which one is right without asking again (logs may hold old keys too)
     */
    public Session(final InputStream in, final OutputStream out, final List<byte[]> keys, final PhoneInfo phone,
                   final Options options, final Listener listener, final SecureRandom random) {
        this.in = in;
        this.out = out;
        for (final byte[] k : keys) {
            this.keys.add(k.clone());
        }
        if (this.keys.isEmpty()) {
            throw new IllegalArgumentException("no key");
        }
        this.phone = phone;
        this.options = options;
        this.listener = listener;
        this.random = random;
    }

    /** Stops the session from another thread (the caller also closes the socket). */
    public void cancel() {
        closed = true;
        events.offer(Event.closed());
        synchronized (ackLock) {
            ackLock.notifyAll();
        }
    }

    /**
     * Installs a watch face.
     *
     * @param face the .bin, already checked with {@link BinCheck}
     * @param id   its id (header, offset 40)
     */
    public void install(final byte[] face, final String id) throws SessionException {
        startReader();
        try {
            listener.onStep(Step.CONNECTED, "");
            handshake();
            authenticate();

            List<Messages.WatchfaceInfo> faces = listFaces(false);
            if (faces != null) {
                removeIfPresent(faces, id);
            }

            listener.onStep(Step.INSTALLING, id);
            sendCommand(Messages.watchfaceInstall(id, face.length));
            final Messages.Command started = waitFor(Messages.TYPE_WATCHFACE, Messages.WF_INSTALL, PREPARE_TIMEOUT);
            if (started.installStatus != 0) {
                throw new SessionException(started.installStatus == 2
                        ? SessionException.Code.ALREADY_PRESENT
                        : SessionException.Code.INSTALL_REFUSED, String.valueOf(started.installStatus));
            }

            sendCommand(Messages.uploadRequest(Messages.UPLOAD_KIND_WATCHFACE, Upload.md5(face), face.length));
            final Messages.Command ready = waitFor(Messages.TYPE_UPLOAD, Messages.UPLOAD_START, PREPARE_TIMEOUT);
            if (!ready.hasUploadAck || ready.uploadErrno != 0) {
                throw new SessionException(SessionException.Code.UPLOAD_REFUSED, String.valueOf(ready.uploadErrno));
            }
            int chunkSize = ready.chunkSize;
            if (chunkSize < 64 || chunkSize > 65_000) {
                listener.onDebug("unusual chunk size " + chunkSize + ", using " + Messages.DEFAULT_CHUNK_SIZE);
                chunkSize = Messages.DEFAULT_CHUNK_SIZE;
            }
            final List<byte[]> chunks = Upload.chunks(face, Messages.UPLOAD_KIND_WATCHFACE,
                    (int) ready.resumePosition, chunkSize);
            listener.onStep(Step.UPLOADING, chunks.size() + " x " + chunkSize + " B");
            listener.onDebug("upload: " + face.length + " B, resume " + ready.resumePosition
                    + ", chunk " + chunkSize + ", " + chunks.size() + " chunks");
            for (int i = 0; i < chunks.size(); i++) {
                sendData(chunks.get(i));
                listener.onProgress((int) Math.round(100.0 * (i + 1) / chunks.size()));
            }

            drainV2();
            listener.onStep(Step.WAITING_BAND, "");
            final Messages.Command finish = waitForOptional(Messages.TYPE_WATCHFACE, Messages.WF_INSTALL_FINISH, FINISH_TIMEOUT);
            if (finish == null) {
                listener.onDebug("no 'install finished' message from the band within " + FINISH_TIMEOUT / 1000 + " s");
            } else {
                listener.onDebug("install finished: id " + finish.installFinishId);
            }

            if (options.activate) {
                listener.onStep(Step.ACTIVATING, id);
                sendCommand(Messages.watchfaceSet(id));
                if (waitForOptional(Messages.TYPE_WATCHFACE, Messages.WF_SET, REPLY_TIMEOUT) == null) {
                    listener.onDebug("no answer to 'set watch face'");
                }
            }
            faces = listFaces(true);
            if (faces != null && !contains(faces, id)) {
                throw new SessionException(SessionException.Code.NOT_IN_LIST, id);
            }
            listener.onStep(Step.DONE, id);
        } finally {
            closed = true;
            if (reader != null) {
                reader.interrupt();
            }
        }
    }

    // ------------------------------------------------------------------ steps

    private void handshake() throws SessionException {
        writeRaw(SppV1.versionRequest(), "version request");
        final Event version = poll(VERSION_TIMEOUT, Event.Kind.VERSION);
        if (version == null) {
            listener.onDebug("no protocol version answer: using protocol 1");
            protocol = 1;
        }
        // the reader switched to protocol 2 already if the band asked for it
        listener.onStep(Step.PROTOCOL, String.valueOf(protocol));
        if (protocol == 2) {
            writeRaw(SppV2.encodeFrame(SppV2.TYPE_SESSION_CONFIG, 0, SppV2.sessionStartPayload()), "session start");
            if (poll(REPLY_TIMEOUT, Event.Kind.SESSION) == null) {
                throw new SessionException(SessionException.Code.NO_SESSION, "");
            }
        }
    }

    private void authenticate() throws SessionException {
        listener.onStep(Step.AUTHENTICATING, "");
        final Auth first = new Auth(keys.get(0), random);
        auth = first;
        sendAuth(Messages.authNonce(first.phoneNonce()));
        final Messages.Command nonce = waitFor(Messages.TYPE_AUTH, -1, REPLY_TIMEOUT);
        if (nonce.subtype != Messages.AUTH_NONCE || nonce.watchNonce == null || nonce.watchHmac == null) {
            throw new SessionException(SessionException.Code.AUTH_REFUSED,
                    nonce.subtype + (nonce.authStatus != null ? "/" + nonce.authStatus : ""));
        }
        byte[] confirmation = null;
        try {
            final byte[] device = Messages.companionDevice(phone.apiLevel, phone.model, phone.region);
            for (int i = 0; i < keys.size() && confirmation == null; i++) {
                final Auth a = i == 0 ? first : new Auth(keys.get(i), first);
                confirmation = a.buildConfirmation(nonce.watchNonce, nonce.watchHmac, device);
                if (confirmation != null) {
                    auth = a;
                    keyUsed = i;
                }
            }
        } catch (final GeneralSecurityException e) {
            throw new SessionException(SessionException.Code.PROTOCOL, "crypto: " + e.getMessage());
        }
        if (confirmation == null) {
            throw new SessionException(SessionException.Code.WRONG_KEY, String.valueOf(keys.size()));
        }
        listener.onDebug("key " + (keyUsed + 1) + " of " + keys.size() + " is right");
        keysReady = true;
        sendAuth(confirmation);
        final Messages.Command result = waitFor(Messages.TYPE_AUTH, -1, REPLY_TIMEOUT);
        if (result.subtype != Messages.AUTH_CONFIRM) {
            throw new SessionException(SessionException.Code.AUTH_REFUSED,
                    result.subtype + (result.authStatus != null ? "/" + result.authStatus : ""));
        }
        encrypted = true;
        listener.onStep(Step.AUTHENTICATED, "");
    }

    /** @return the faces, or null if the band did not answer */
    private List<Messages.WatchfaceInfo> listFaces(final boolean last) throws SessionException {
        if (!last) {
            listener.onStep(Step.LISTING, "");
        }
        sendCommand(Messages.simple(Messages.TYPE_WATCHFACE, Messages.WF_LIST));
        final Messages.Command c = waitForOptional(Messages.TYPE_WATCHFACE, Messages.WF_LIST, REPLY_TIMEOUT);
        if (c == null || !c.hasFaceList) {
            listener.onDebug("no watch face list from the band");
            return null;
        }
        for (final Messages.WatchfaceInfo f : c.faces) {
            listener.onDebug("on the band: " + f);
        }
        listener.onFaces(c.faces);
        return c.faces;
    }

    private void removeIfPresent(final List<Messages.WatchfaceInfo> faces, final String id) throws SessionException {
        Messages.WatchfaceInfo present = null;
        for (final Messages.WatchfaceInfo f : faces) {
            if (f.id.equals(id)) {
                present = f;
            }
        }
        if (present == null) {
            return;
        }
        if (!options.replace) {
            throw new SessionException(SessionException.Code.ALREADY_PRESENT, id);
        }
        if (!present.canDelete) {
            throw new SessionException(SessionException.Code.NOT_REMOVABLE, id);
        }
        listener.onStep(Step.REMOVING_OLD, present.name.isEmpty() ? id : present.name);
        if (present.active) {
            // as Gadgetbridge: first a face that cannot be deleted (a system one), else any other
            String fallback = null;
            for (final Messages.WatchfaceInfo f : faces) {
                if (!f.id.equals(id) && !f.canDelete) {
                    fallback = f.id;
                    break;
                }
            }
            if (fallback == null) {
                for (final Messages.WatchfaceInfo f : faces) {
                    if (!f.id.equals(id)) {
                        fallback = f.id;
                        break;
                    }
                }
            }
            if (fallback == null) {
                throw new SessionException(SessionException.Code.NOT_REMOVABLE, id);
            }
            listener.onDebug("switching to " + fallback + " before removing " + id);
            sendCommand(Messages.watchfaceSet(fallback));
            waitFor(Messages.TYPE_WATCHFACE, Messages.WF_SET, REPLY_TIMEOUT);
        }
        sendCommand(Messages.watchfaceDelete(id));
        waitFor(Messages.TYPE_WATCHFACE, Messages.WF_DELETE, REPLY_TIMEOUT);
    }

    private static boolean contains(final List<Messages.WatchfaceInfo> faces, final String id) {
        for (final Messages.WatchfaceInfo f : faces) {
            if (f.id.equals(id)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ sending

    /** Authentication commands travel in clear. */
    private void sendAuth(final byte[] command) throws SessionException {
        listener.onDebug("-> auth command " + Hex.brief(command, 4));
        if (protocol == 2) {
            sendV2(SppV2.dataPayload(SppV2.CHANNEL_PROTOBUF, SppV2.OPCODE_PLAIN, command));
        } else {
            writeRaw(SppV1.encode(SppV1.CHANNEL_PROTO_TX, false, SppV1.OPCODE_SEND, nextV1Serial(),
                    SppV1.DATA_TYPE_AUTH, command), null);
        }
    }

    private void sendCommand(final byte[] command) throws SessionException {
        listener.onDebug("-> command " + Hex.brief(command, 8));
        try {
            if (protocol == 2) {
                sendV2(SppV2.dataPayload(SppV2.CHANNEL_PROTOBUF, SppV2.OPCODE_ENCRYPTED, auth.encryptV2(command)));
            } else {
                final int counter = ++v1Counter;
                final byte[] enc = auth.encryptV1(command, counter);
                final byte[] payload = new byte[enc.length + 2];
                payload[0] = (byte) counter;
                payload[1] = (byte) (counter >> 8);
                System.arraycopy(enc, 0, payload, 2, enc.length);
                writeRaw(SppV1.encode(SppV1.CHANNEL_PROTO_TX, false, SppV1.OPCODE_SEND, nextV1Serial(),
                        SppV1.DATA_TYPE_ENCRYPTED, payload), null);
            }
        } catch (final GeneralSecurityException e) {
            throw new SessionException(SessionException.Code.PROTOCOL, "crypto: " + e.getMessage());
        }
    }

    private void sendData(final byte[] chunk) throws SessionException {
        if (protocol == 2) {
            sendV2(SppV2.dataPayload(SppV2.CHANNEL_DATA, SppV2.OPCODE_PLAIN, chunk));
        } else {
            try {
                writeRaw(SppV1.encode(SppV1.CHANNEL_MASS, false, SppV1.OPCODE_SEND, nextV1Serial(),
                        SppV1.DATA_TYPE_ENCRYPTED, auth.encryptV1(chunk, 0)), null);
            } catch (final GeneralSecurityException e) {
                throw new SessionException(SessionException.Code.PROTOCOL, "crypto: " + e.getMessage());
            }
        }
    }

    private int nextV1Serial() {
        final int s = v1Serial;
        v1Serial = (v1Serial + 1) & 0xff;
        return s;
    }

    /**
     * Sends a protocol 2 data frame. Up to {@link #window} frames travel before an ACK is
     * needed; the band asks for that many in its session answer. Frames not acknowledged in
     * time, or refused with a NACK, are sent again.
     */
    private void sendV2(final byte[] payload) throws SessionException {
        final int seq = v2Sequence;
        v2Sequence = (v2Sequence + 1) & 0xff;
        final byte[] frame = SppV2.encodeFrame(SppV2.TYPE_DATA, seq, payload);
        waitForRoom(window - 1);
        synchronized (ackLock) {
            if (!ackWaitingOff) {
                unacked.addLast(new Object[]{seq, frame});
            }
        }
        writeRaw(frame, null);
    }

    /** Waits until all the frames sent are acknowledged. */
    private void drainV2() throws SessionException {
        if (protocol == 2) {
            waitForRoom(0);
        }
    }

    /** Waits until at most {@code max} frames are unacknowledged, resending when needed. */
    private void waitForRoom(final int max) throws SessionException {
        int timeouts = 0;
        int nacks = 0;
        while (true) {
            final List<byte[]> again = new java.util.ArrayList<>();
            synchronized (ackLock) {
                final long deadline = System.currentTimeMillis() + ACK_TIMEOUT;
                long left;
                while (unacked.size() > max && !resendAll && !closed
                        && (left = deadline - System.currentTimeMillis()) > 0) {
                    try {
                        ackLock.wait(left);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new SessionException(SessionException.Code.CANCELLED, "");
                    }
                }
                if (closed) {
                    throw lost();
                }
                if (unacked.size() <= max && !resendAll) {
                    return;
                }
                if (resendAll) {
                    resendAll = false;
                    nacks++;
                } else {
                    timeouts++;
                    if (!ackSeen) {
                        // the band never acknowledged anything: go on without waiting (old behaviour)
                        ackWaitingOff = true;
                        unacked.clear();
                        listener.onDebug("no ACK from the band: sending without waiting for ACKs");
                        return;
                    }
                }
                for (final Object[] f : unacked) {
                    again.add((byte[]) f[1]);
                }
                if (timeouts >= MAX_ACK_TIMEOUTS || nacks > MAX_NACKS) {
                    throw new SessionException(SessionException.Code.NO_ACK,
                            unacked.isEmpty() ? "" : String.valueOf(unacked.peekFirst()[0]));
                }
            }
            listener.onDebug("resending " + again.size() + " frame(s)" + (timeouts > 0 ? " (no ACK)" : " (NACK)"));
            for (final byte[] f : again) {
                writeRaw(f, null);
            }
        }
    }

    /** ACK of a sequence: that frame and the ones before it arrived. Called holding ackLock. */
    private void releaseThrough(final int seq) {
        boolean found = false;
        for (final Object[] f : unacked) {
            if ((Integer) f[0] == seq) {
                found = true;
                break;
            }
        }
        if (!found) {
            return;
        }
        while (!unacked.isEmpty()) {
            final int s = (Integer) unacked.pollFirst()[0];
            if (s == seq) {
                break;
            }
        }
    }

    private void writeRaw(final byte[] bytes, final String what) throws SessionException {
        if (closed) {
            throw lost();
        }
        if (what != null) {
            listener.onDebug("-> " + what + " " + Hex.brief(bytes, 12));
        }
        synchronized (writeLock) {
            try {
                out.write(bytes);
                out.flush();
            } catch (final IOException e) {
                closed = true;
                throw new SessionException(SessionException.Code.CONNECTION_LOST, String.valueOf(e.getMessage()));
            }
        }
    }

    // ------------------------------------------------------------------ waiting

    private Messages.Command waitFor(final int type, final int subtype, final long timeout) throws SessionException {
        final Messages.Command c = waitForOptional(type, subtype, timeout);
        if (c == null) {
            throw new SessionException(SessionException.Code.TIMEOUT, type + "/" + (subtype < 0 ? "*" : subtype));
        }
        return c;
    }

    /** @param subtype -1 for any */
    private Messages.Command waitForOptional(final int type, final int subtype, final long timeout) throws SessionException {
        final long deadline = System.currentTimeMillis() + timeout;
        while (true) {
            final long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return null;
            }
            final Event e = take(left);
            if (e == null) {
                return null;
            }
            if (e.kind == Event.Kind.COMMAND) {
                if (e.command.type == type && (subtype < 0 || e.command.subtype == subtype)) {
                    return e.command;
                }
                listener.onDebug("ignored " + e.command);
            }
        }
    }

    private Event poll(final long timeout, final Event.Kind kind) throws SessionException {
        final long deadline = System.currentTimeMillis() + timeout;
        while (true) {
            final long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return null;
            }
            final Event e = take(left);
            if (e == null) {
                return null;
            }
            if (e.kind == kind) {
                return e;
            }
            if (e.kind == Event.Kind.COMMAND) {
                listener.onDebug("ignored " + e.command);
            }
        }
    }

    private Event take(final long timeout) throws SessionException {
        final Event e;
        try {
            e = events.poll(timeout, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new SessionException(SessionException.Code.CANCELLED, "");
        }
        if (e != null && e.kind == Event.Kind.CLOSED) {
            events.offer(e);   // keep it for the next wait
            throw lost();
        }
        return e;
    }

    private SessionException lost() {
        return new SessionException(SessionException.Code.CONNECTION_LOST, "");
    }

    // ------------------------------------------------------------------ reading

    private void startReader() {
        reader = new Thread(this::readLoop, "PillsTransfer-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void readLoop() {
        final byte[] chunk = new byte[4096];
        final ByteArrayOutputStream acc = new ByteArrayOutputStream();
        try {
            int n;
            while (!closed && (n = in.read(chunk)) >= 0) {
                acc.write(chunk, 0, n);
                final byte[] buf = acc.toByteArray();
                final int used = process(buf);
                acc.reset();
                acc.write(buf, used, buf.length - used);
            }
        } catch (final IOException e) {
            if (!closed) {
                listener.onDebug("read: " + e.getMessage());
            }
        } finally {
            closed = true;
            events.offer(Event.closed());
            synchronized (ackLock) {
                ackLock.notifyAll();
            }
        }
    }

    /** Handles the complete frames at the start of the buffer; returns the bytes used. */
    private int process(final byte[] buf) {
        int pos = 0;
        while (pos < buf.length) {
            final byte[] rest = pos == 0 ? buf : java.util.Arrays.copyOfRange(buf, pos, buf.length);
            if (protocol == 1) {
                final SppV1.Result r = SppV1.parse(rest, rest.length);
                if (r.status == SppV1.Status.INCOMPLETE) {
                    break;
                }
                if (r.status == SppV1.Status.INVALID) {
                    final int next = SppV1.nextStart(rest, rest.length);
                    listener.onDebug("<- " + (next < 0 ? rest.length : next) + " unexpected bytes skipped");
                    pos += next < 0 ? rest.length : next;
                    continue;
                }
                pos += r.frame.size;
                onV1Frame(r.frame);
            } else {
                final SppV2.Result r = SppV2.parse(rest, rest.length);
                if (r.status == SppV2.Status.INCOMPLETE) {
                    break;
                }
                if (r.status == SppV2.Status.INVALID) {
                    final int next = SppV2.nextStart(rest, rest.length);
                    listener.onDebug("<- " + (next < 0 ? rest.length : next) + " unexpected bytes skipped");
                    pos += next < 0 ? rest.length : next;
                    continue;
                }
                pos += r.frame.size;
                onV2Frame(r.frame);
            }
        }
        return pos;
    }

    private void onV1Frame(final SppV1.Frame f) {
        listener.onDebug("<- v1 channel " + f.channel + " type " + f.dataType + " " + Hex.brief(f.payload, 8));
        if (f.channel == SppV1.CHANNEL_VERSION) {
            if (f.payload.length > 0 && (f.payload[0] & 0xff) >= 2) {
                protocol = 2;   // from now on the band speaks protocol 2
            }
            events.offer(Event.version(f.payload));
            return;
        }
        if (f.channel != SppV1.CHANNEL_PROTO_RX && f.channel != SppV1.CHANNEL_PROTO_TX) {
            return;
        }
        byte[] body = f.payload;
        if (f.dataType == SppV1.DATA_TYPE_ENCRYPTED && encrypted) {
            try {
                body = auth.decryptV1(body);
            } catch (final GeneralSecurityException e) {
                listener.onDebug("cannot decrypt: " + e.getMessage());
                return;
            }
        }
        offerCommand(body);
    }

    private void onV2Frame(final SppV2.Frame f) {
        if (!f.checksumOk) {
            listener.onDebug("<- v2 frame " + f.sequence + " with a wrong checksum, dropped");
            return;
        }
        switch (f.type) {
            case SppV2.TYPE_ACK:
                synchronized (ackLock) {
                    ackSeen = true;
                    releaseThrough(f.sequence);
                    ackLock.notifyAll();
                }
                return;
            case SppV2.TYPE_NACK:
                // the band says which frame it expects
                synchronized (ackLock) {
                    ackSeen = true;
                    releaseThrough((f.sequence - 1) & 0xff);
                    if (!unacked.isEmpty() && (Integer) unacked.peekFirst()[0] == f.sequence) {
                        resendAll = true;
                    }
                    ackLock.notifyAll();
                }
                listener.onDebug("<- NACK " + f.sequence);
                return;
            case SppV2.TYPE_SESSION_CONFIG:
                listener.onDebug("<- session config " + Hex.brief(f.payload, 24));
                final int w = sessionWindow(f.payload);
                if (w > 0) {
                    window = Math.min(w, MAX_WINDOW);
                }
                listener.onDebug("band window " + w + ", using " + window);
                events.offer(Event.session());
                return;
            case SppV2.TYPE_DATA:
                try {
                    synchronized (writeLock) {
                        out.write(SppV2.ack(f.sequence));
                        out.flush();
                    }
                } catch (final IOException e) {
                    listener.onDebug("cannot send ACK: " + e.getMessage());
                }
                final int channel = f.channel();
                final byte[] body = f.body();
                listener.onDebug("<- v2 data " + f.sequence + " channel " + channel + " op " + f.opCode()
                        + " " + body.length + " B");
                if (channel != SppV2.CHANNEL_PROTOBUF) {
                    return;
                }
                if (f.opCode() == SppV2.OPCODE_ENCRYPTED) {
                    if (!keysReady) {
                        listener.onDebug("encrypted message before authentication, ignored");
                        return;
                    }
                    try {
                        offerCommand(auth.decryptV2(body));
                    } catch (final GeneralSecurityException e) {
                        listener.onDebug("cannot decrypt: " + e.getMessage());
                    }
                } else {
                    offerCommand(body);
                }
                return;
            default:
                listener.onDebug("<- v2 frame of unknown type " + f.type);
        }
    }

    /** Which of the keys given was right (0 = the first), or -1 before the authentication. */
    public int keyUsed() {
        return keyUsed;
    }

    /** Value of key 3 (window) in a session configuration payload, or -1. */
    static int sessionWindow(final byte[] p) {
        int i = 1;
        while (i + 3 <= p.length) {
            final int key = p[i] & 0xff;
            final int len = (p[i + 1] & 0xff) | (p[i + 2] & 0xff) << 8;
            i += 3;
            if (i + len > p.length) {
                break;
            }
            if (key == 3 && len >= 1) {
                return len == 1 ? p[i] & 0xff : (p[i] & 0xff) | (p[i + 1] & 0xff) << 8;
            }
            i += len;
        }
        return -1;
    }

    private void offerCommand(final byte[] body) {
        try {
            final Messages.Command c = Messages.parse(body);
            listener.onDebug("<- " + c);
            events.offer(Event.command(c));
        } catch (final ProtoReader.ProtoException e) {
            listener.onDebug("not a command (" + e.getMessage() + "): " + Hex.brief(body, 16));
        }
    }

    // ------------------------------------------------------------------ events

    private static final class Event {
        enum Kind { VERSION, SESSION, COMMAND, CLOSED }

        final Kind kind;
        final byte[] payload;
        final Messages.Command command;

        private Event(final Kind kind, final byte[] payload, final Messages.Command command) {
            this.kind = kind;
            this.payload = payload;
            this.command = command;
        }

        static Event version(final byte[] p) {
            return new Event(Kind.VERSION, p, null);
        }

        static Event session() {
            return new Event(Kind.SESSION, null, null);
        }

        static Event command(final Messages.Command c) {
            return new Event(Kind.COMMAND, null, c);
        }

        static Event closed() {
            return new Event(Kind.CLOSED, null, null);
        }
    }
}
