/*
 * PillsTransfer self test - a pretend band that speaks the same protocol, to test the
 * phone side without a real band. SPDX-License-Identifier: AGPL-3.0-or-later
 */
import io.github.alan0ford.transferface.core.AesCcm;
import io.github.alan0ford.transferface.core.Auth;
import io.github.alan0ford.transferface.core.Hex;
import io.github.alan0ford.transferface.core.ProtoReader;
import io.github.alan0ford.transferface.core.ProtoWriter;
import io.github.alan0ford.transferface.core.SppV1;
import io.github.alan0ford.transferface.core.SppV2;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class FakeBand implements Runnable {
    public static final class Face {
        String id, name;
        boolean active, canDelete;

        Face(String id, String name, boolean active, boolean canDelete) {
            this.id = id;
            this.name = name;
            this.active = active;
            this.canDelete = canDelete;
        }
    }

    // configuration
    int version = 2;
    boolean replyAuthEncrypted;          // protocol 2: send the auth success encrypted
    int dropAckEvery;                    // protocol 2: do not ack every n-th data frame (first time)
    int nackFrame = -1;                  // protocol 2: answer NACK to this data frame the first time
    boolean acks = true;                 // protocol 2: send ACKs at all
    int chunkSize = 4096;
    int window = 3;                      // protocol 2: frames the phone may send before an ACK
    int maxInFlightSeen;
    final List<Face> faces = new ArrayList<>();
    final List<String> log = new ArrayList<>();

    private final InputStream in;
    private final OutputStream out;
    private final byte[] secret;
    private int protocol = 1;
    private byte[] phoneNonce, watchNonce, keys;
    private boolean authOk;
    private int seq;
    private int dataFrames;
    private boolean nackDone;
    private final ByteArrayOutputStream upload = new ByteArrayOutputStream();
    private int uploadTotal = -1, uploadNext = 1;
    private int expectedSize;
    private byte[] expectedMd5;
    private String installingId;
    public volatile byte[] received;
    public volatile String error;

    public FakeBand(InputStream in, OutputStream out, byte[] secret) {
        this.in = in;
        this.out = out;
        this.secret = secret;
    }

    @Override
    public void run() {
        try {
            final byte[] chunk = new byte[8192];
            final ByteArrayOutputStream acc = new ByteArrayOutputStream();
            int n;
            while ((n = in.read(chunk)) >= 0) {
                acc.write(chunk, 0, n);
                byte[] buf = acc.toByteArray();
                int pos = 0;
                while (pos < buf.length) {
                    byte[] rest = Arrays.copyOfRange(buf, pos, buf.length);
                    if (protocol == 1) {
                        SppV1.Result r = SppV1.parse(rest, rest.length);
                        if (r.status == SppV1.Status.INCOMPLETE) break;
                        if (r.status == SppV1.Status.INVALID) throw new IllegalStateException("bad v1 frame");
                        pos += r.frame.size;
                        onV1(r.frame);
                    } else {
                        SppV2.Result r = SppV2.parse(rest, rest.length);
                        if (r.status == SppV2.Status.INCOMPLETE) break;
                        if (r.status == SppV2.Status.INVALID) throw new IllegalStateException("bad v2 frame");
                        pos += r.frame.size;
                        if (!r.frame.checksumOk) throw new IllegalStateException("bad checksum");
                        onV2(r.frame);
                    }
                }
                acc.reset();
                acc.write(buf, pos, buf.length - pos);
            }
        } catch (Exception e) {
            if (!(e instanceof IOException)) {
                error = e.toString();
                e.printStackTrace();
            }
        }
    }

    // ------------------------------------------------------------ protocol 1

    private int v1Serial;

    private void onV1(SppV1.Frame f) throws Exception {
        if (f.channel == SppV1.CHANNEL_VERSION) {
            log.add("version request");
            write(SppV1.encode(SppV1.CHANNEL_VERSION, false, SppV1.OPCODE_SEND, 0, SppV1.DATA_TYPE_PLAIN,
                    new byte[]{(byte) version, 0}));
            if (version >= 2) protocol = 2;
            return;
        }
        if (f.channel == SppV1.CHANNEL_PROTO_TX) {
            byte[] body = f.payload;
            if (f.dataType == SppV1.DATA_TYPE_ENCRYPTED) {
                // counter prefix + CCM with the phone's encryption key and counter
                int counter = (body[0] & 0xff) | (body[1] & 0xff) << 8;
                byte[] enc = Arrays.copyOfRange(body, 2, body.length);
                body = AesCcm.decrypt(phoneEncKey(), nonce(phoneEncNonce(), counter), enc, true);
            }
            onCommand(body);
            return;
        }
        if (f.channel == SppV1.CHANNEL_MASS) {
            byte[] chunk = AesCcm.decrypt(phoneEncKey(), nonce(phoneEncNonce(), 0), f.payload, true);
            onChunk(chunk);
        }
    }

    // ------------------------------------------------------------ protocol 2

    private void onV2(SppV2.Frame f) throws Exception {
        switch (f.type) {
            case SppV2.TYPE_SESSION_CONFIG:
                log.add("session start");
                write(SppV2.encodeFrame(SppV2.TYPE_SESSION_CONFIG, 0, new byte[]{2, 1, 3, 0, 3, 2, 18, 3, 2, 0, (byte) window, 0}));
                return;
            case SppV2.TYPE_ACK:
                return;
            case SppV2.TYPE_DATA:
                dataFrames++;
                if (f.sequence != expected) {
                    if (((expected - f.sequence) & 0xff) < 128) {
                        if (acks) write(SppV2.ack(f.sequence));   // a copy of a frame already taken
                    } else {
                        log.add("out of order " + f.sequence + ", NACK " + expected);
                        write(SppV2.encodeFrame(SppV2.TYPE_NACK, expected, new byte[0]));
                    }
                    return;
                }
                if (dataFrames == nackFrame && !nackDone) {
                    nackDone = true;
                    log.add("NACK " + f.sequence);
                    write(SppV2.encodeFrame(SppV2.TYPE_NACK, f.sequence, new byte[0]));
                    return;
                }
                if (acks && dropAckEvery > 0 && dataFrames % dropAckEvery == 0) {
                    log.add("lost " + f.sequence);
                    return;   // the frame is lost: the phone must send it again
                }
                expected = (expected + 1) & 0xff;
                if (acks) write(SppV2.ack(f.sequence));
                int channel = f.channel();
                byte[] body = f.body();
                if (channel == SppV2.CHANNEL_PROTOBUF) {
                    if (f.opCode() == SppV2.OPCODE_ENCRYPTED) body = ctr(phoneEncKey(), body);
                    onCommand(body);
                } else if (channel == SppV2.CHANNEL_DATA) {
                    onChunk(body);
                }
                return;
            default:
                throw new IllegalStateException("type " + f.type);
        }
    }

    private int expected;

    // ------------------------------------------------------------ commands

    private void onCommand(byte[] body) throws Exception {
        ProtoReader r = ProtoReader.parse(body);
        int type = (int) r.uint(1, -1), sub = (int) r.uint(2, 0);
        log.add("command " + type + "/" + sub);
        if (type == 1 && sub == 26) {
            phoneNonce = r.message(3).message(30).bytes(1);
            watchNonce = new byte[16];
            new SecureRandom().nextBytes(watchNonce);
            keys = Auth.deriveKeys(secret, phoneNonce, watchNonce);
            byte[] hmac = hmac(Arrays.copyOfRange(keys, 0, 16), cat(watchNonce, phoneNonce));
            ProtoWriter dv = new ProtoWriter().bytes(1, watchNonce).bytes(2, hmac);
            reply(cmd(1, 26).message(3, new ProtoWriter().message(31, dv)), false);
        } else if (type == 1 && sub == 27) {
            ProtoReader conf = r.message(3).message(32);
            byte[] expected = hmac(phoneEncKey(), cat(phoneNonce, watchNonce));
            if (!Arrays.equals(expected, conf.bytes(1))) throw new IllegalStateException("bad phone hmac");
            byte[] info = AesCcm.decrypt(phoneEncKey(), nonce(phoneEncNonce(), 0), conf.bytes(2), true);
            ProtoReader dev = ProtoReader.parse(info);
            log.add("phone " + dev.string(3) + " api " + Float.intBitsToFloat((int) dev.uint(2, 0)) + " " + dev.string(5));
            authOk = true;
            reply(cmd(1, 27).message(3, new ProtoWriter().message(33, new ProtoWriter().bool(1, true))),
                    replyAuthEncrypted);
        } else if (type == 4 && sub == 0) {
            ProtoWriter list = new ProtoWriter();
            for (Face f : faces) {
                list.message(1, new ProtoWriter().string(1, f.id).string(2, f.name).bool(3, f.active).bool(4, f.canDelete));
            }
            reply(cmd(4, 0).message(6, new ProtoWriter().message(1, list)), true);
        } else if (type == 4 && sub == 1) {
            String id = r.message(6).string(2);
            for (Face f : faces) f.active = f.id.equals(id);
            log.add("set " + id);
            reply(cmd(4, 1).message(6, new ProtoWriter().uint(4, 1)), true);
        } else if (type == 4 && sub == 2) {
            String id = r.message(6).string(2);
            faces.removeIf(f -> f.id.equals(id));
            log.add("delete " + id);
            reply(cmd(4, 2).message(6, new ProtoWriter().uint(4, 1)), true);
        } else if (type == 4 && sub == 4) {
            ProtoReader start = r.message(6).message(6);
            installingId = start.string(1);
            expectedSize = (int) start.uint(2, 0);
            boolean present = faces.stream().anyMatch(f -> f.id.equals(installingId));
            reply(cmd(4, 4).message(6, new ProtoWriter().uint(5, present ? 2 : 0)), true);
        } else if (type == 22 && sub == 0) {
            ProtoReader req = r.message(24).message(1);
            if (req.uint(1, 0) != 16) throw new IllegalStateException("kind");
            expectedMd5 = req.bytes(2);
            if (req.uint(3, 0) != expectedSize) throw new IllegalStateException("size");
            ProtoWriter ack = new ProtoWriter().uint(2, 0).uint(4, 0).uint(5, chunkSize);
            reply(cmd(22, 0).message(24, new ProtoWriter().message(2, ack)), true);
        } else {
            log.add("unknown command " + type + "/" + sub);
        }
    }

    private void onChunk(byte[] chunk) throws Exception {
        int total = (chunk[0] & 0xff) | (chunk[1] & 0xff) << 8;
        int index = (chunk[2] & 0xff) | (chunk[3] & 0xff) << 8;
        if (uploadTotal < 0) uploadTotal = total;
        if (index != uploadNext || total != uploadTotal) throw new IllegalStateException("chunk " + index + "/" + total + " expected " + uploadNext);
        upload.write(chunk, 4, chunk.length - 4);
        uploadNext++;
        if (index == total) {
            byte[] all = upload.toByteArray();
            ByteBuffer b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
            if (b.get() != 0 || b.get() != 16) throw new IllegalStateException("stream head");
            byte[] md5 = new byte[16];
            b.get(md5);
            int size = b.getInt();
            byte[] data = new byte[size];
            b.get(data);
            int crc = b.getInt();
            CRC32 c = new CRC32();
            c.update(all, 0, all.length - 4);
            if ((int) c.getValue() != crc) throw new IllegalStateException("crc");
            if (!Arrays.equals(md5, MessageDigest.getInstance("MD5").digest(data))) throw new IllegalStateException("md5");
            if (!Arrays.equals(md5, expectedMd5)) throw new IllegalStateException("md5 request");
            received = data;
            faces.add(new Face(installingId, "installed", false, true));
            log.add("upload complete " + size + " B in " + total + " chunks");
            reply(cmd(4, 5).message(6, new ProtoWriter().message(7, new ProtoWriter().string(1, installingId).uint(2, 2))), true);
        }
    }

    // ------------------------------------------------------------ helpers

    private static ProtoWriter cmd(int type, int sub) {
        return new ProtoWriter().uint(1, type).uint(2, sub);
    }

    private void reply(ProtoWriter command, boolean encrypted) throws Exception {
        byte[] body = command.toByteArray();
        if (protocol == 2) {
            byte[] payload = encrypted
                    ? SppV2.dataPayload(1, 2, ctr(phoneDecKey(), body))
                    : SppV2.dataPayload(1, 1, body);
            write(SppV2.encodeFrame(SppV2.TYPE_DATA, seq, payload));
            seq = (seq + 1) & 0xff;
        } else {
            if (encrypted) {
                byte[] enc = AesCcm.encrypt(phoneDecKey(), nonce(Arrays.copyOfRange(keys, 32, 36), 0), body);
                write(SppV1.encode(SppV1.CHANNEL_PROTO_RX, false, SppV1.OPCODE_SEND, v1Serial++, SppV1.DATA_TYPE_ENCRYPTED, enc));
            } else {
                write(SppV1.encode(SppV1.CHANNEL_PROTO_RX, false, SppV1.OPCODE_SEND, v1Serial++, SppV1.DATA_TYPE_AUTH, body));
            }
        }
    }

    private byte[] phoneEncKey() {
        return Arrays.copyOfRange(keys, 16, 32);
    }

    private byte[] phoneDecKey() {
        return Arrays.copyOfRange(keys, 0, 16);
    }

    private byte[] phoneEncNonce() {
        return Arrays.copyOfRange(keys, 36, 40);
    }

    private static byte[] nonce(byte[] four, int counter) {
        return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put(four).putInt(0).putInt(counter).array();
    }

    private static byte[] ctr(byte[] key, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        return c.doFinal(data);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    private static byte[] cat(byte[] a, byte[] b) {
        byte[] o = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    private synchronized void write(byte[] frame) throws IOException {
        out.write(frame);
        out.flush();
    }

    static String hex(byte[] b) {
        return Hex.of(b);
    }
}
