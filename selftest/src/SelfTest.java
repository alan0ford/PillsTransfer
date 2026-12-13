/*
 * PillsTransfer self test: runs the protocol code of the app against FakeBand and checks
 * the helpers. Plain Java, no Android: see selftest/README.md.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
import io.github.alan0ford.transferface.core.AesCcm;
import io.github.alan0ford.transferface.core.BinCheck;
import io.github.alan0ford.transferface.core.Hex;
import io.github.alan0ford.transferface.core.KeyImport;
import io.github.alan0ford.transferface.core.Messages;
import io.github.alan0ford.transferface.core.ProtoReader;
import io.github.alan0ford.transferface.core.ProtoWriter;
import io.github.alan0ford.transferface.core.Session;
import io.github.alan0ford.transferface.core.SessionException;
import io.github.alan0ford.transferface.core.SppV2;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class SelfTest {
    static int failures;

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ".";
        ccm(dir + "/ccm_vectors.txt");
        crc();
        proto();
        if (args.length > 1) bin(args[1]);
        keys();
        sessions(args.length > 1 ? Files.readAllBytes(Paths.get(args[1])) : syntheticBin());
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILURE(S)");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) failures++;
    }

    // ------------------------------------------------------------------ helpers

    static void ccm(String file) throws Exception {
        System.out.println("AES-CCM against the 'cryptography' library");
        for (String line : Files.readAllLines(Paths.get(file))) {
            if (line.isBlank()) continue;
            String[] p = line.split(" ");
            byte[] k = Hex.parse(p[0]), n = Hex.parse(p[1]);
            byte[] plain = p[2].equals("-") ? new byte[0] : Hex.parse(p[2]);
            byte[] c = Hex.parse(p[3]);
            byte[] mine = AesCcm.encrypt(k, n, plain);
            boolean ok = Arrays.equals(mine, c) && Arrays.equals(AesCcm.decrypt(k, n, c, true), plain);
            check(ok, "vector of " + plain.length + " bytes");
        }
        byte[] k = new byte[16], n = new byte[12];
        byte[] c = AesCcm.encrypt(k, n, "hello".getBytes());
        c[0] ^= 1;
        boolean refused = false;
        try {
            AesCcm.decrypt(k, n, c, true);
        } catch (java.security.GeneralSecurityException e) {
            refused = true;
        }
        check(refused, "a changed message is refused");
    }

    static void crc() {
        System.out.println("protocol 2 checksum");
        check(SppV2.checksum("123456789".getBytes(StandardCharsets.US_ASCII)) == 0xBB3D, "CRC-16/ARC check value 0xBB3D");
        byte[] f = SppV2.encodeFrame(SppV2.TYPE_DATA, 7, new byte[]{1, 2, 3});
        SppV2.Result r = SppV2.parse(f, f.length);
        check(r.status == SppV2.Status.COMPLETE && r.frame.checksumOk && r.frame.sequence == 7, "frame round trip");
    }

    static void proto() throws Exception {
        System.out.println("protobuf");
        byte[] b = new ProtoWriter().uint(1, 300).string(2, "àbc").float32(3, 36f)
                .message(4, new ProtoWriter().bool(1, true)).uint(5, 0xFFFFFFFFL).toByteArray();
        ProtoReader r = ProtoReader.parse(b);
        check(r.uint(1, 0) == 300 && "àbc".equals(r.string(2)) && Float.intBitsToFloat((int) r.uint(3, 0)) == 36f
                && r.message(4).bool(1) && r.uint(5, 0) == 0xFFFFFFFFL, "round trip");
        boolean bad = false;
        try {
            ProtoReader.parse(new byte[]{0x0a, 0x05, 1});
        } catch (ProtoReader.ProtoException e) {
            bad = true;
        }
        check(bad, "a truncated message is refused");
        Messages.Command c = Messages.parse(Messages.watchfaceInstall("606332814", 1234));
        check(c.type == 4 && c.subtype == 4, "install command");
    }

    static void bin(String path) throws Exception {
        System.out.println("watch face check (" + path + ")");
        byte[] d = Files.readAllBytes(Paths.get(path));
        BinCheck.Result r = BinCheck.check(d);
        check(r.ok() && r.issues.isEmpty(), "Pills Maker file accepted: id " + r.id + ", '" + r.name + "', "
                + r.faces + " faces, format " + Integer.toHexString(r.format) + " " + r.issues);
        check(!BinCheck.check(Arrays.copyOf(d, d.length / 2)).ok(), "truncated file refused: "
                + BinCheck.check(Arrays.copyOf(d, d.length / 2)).issues);
        byte[] x = d.clone();
        x[0] = 0;
        check(!BinCheck.check(x).ok(), "wrong signature refused");
        check(!BinCheck.check("PK\u0003\u0004 zip".getBytes()).ok(), "zip refused");
        x = d.clone();
        Arrays.fill(x, 40, 104, (byte) 0);
        check(!BinCheck.check(x).ok(), "missing id refused");
        x = d.clone();
        byte[] id = "120917429555".getBytes();
        Arrays.fill(x, 40, 104, (byte) 0);
        System.arraycopy(id, 0, x, 40, id.length);
        BinCheck.Result o = BinCheck.check(x);
        check(o.ok() && o.issues.size() == 1 && o.issues.get(0).problem == BinCheck.Problem.OFFICIAL_ID, "official id: warning only");
    }

    static void keys() throws Exception {
        System.out.println("key import");
        String key = "00112233445566778899aabbccddeeff";
        String line = "2026-12-06 18:44:00|3.60.0i|I|X|{\"alias\": null, \"deviceInfo\": {\"battery\": 100}, \"device\": "
                + "{\"alias\": \"\", \"detail\": {\"authKey\": null, \"beaconKey\": \"ffffffffffffffffffffffffffffffff\", "
                + "\"deviceId\": null, \"encryptKey\": \"" + key + "\", \"irqKey\": \"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee\", "
                + "\"mac\": \"2A:95\", \"sn\": \"90254/DY**66\", \"token\": \"" + key + "\"}, \"did\": \"2273809525\", "
                + "\"extraValues\": {}, \"model\": \"miwear.watch.q66gl\", \"name\": \"Xiaomi Smart Band 11   \", \"status\": 1}}\n";
        ByteArrayOutputStream filler = new ByteArrayOutputStream();
        for (int i = 0; i < 40000; i++) filler.write(("line " + i + " nothing here\n").getBytes());
        ByteArrayOutputStream zipBytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(zipBytes)) {
            z.putNextEntry(new ZipEntry("XiaomiFit.main.log"));
            z.write(filler.toByteArray());
            z.write(line.getBytes(StandardCharsets.UTF_8));
            z.write(filler.toByteArray());
            z.closeEntry();
            z.putNextEntry(new ZipEntry("XiaomiFit.device.log"));
            z.write(line.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("XiaomiFit.pushservice.log"));
            z.write("push {\"token\": \"abcdefabcdefabcdefabcdefabcdefab\", \"type\": 2}\n".getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        List<KeyImport.Found> f = KeyImport.scan(new ByteArrayInputStream(zipBytes.toByteArray()));
        check(f.size() == 1 && f.get(0).key.equals(key) && f.get(0).field.equals("encryptKey"), "key found in the zip, unrelated token ignored: " + (f.isEmpty() ? "-" : f.get(0).field));
        check(!f.isEmpty() && f.get(0).label().equals("Xiaomi Smart Band 11") && f.get(0).did.equals("2273809525")
                && f.get(0).macTail.equals("2A:95") && f.get(0).model.equals("miwear.watch.q66gl") && f.get(0).count == 4,
                "band fields: " + (f.isEmpty() ? "-" : f.get(0).label() + " " + f.get(0).did + " " + f.get(0).macTail + " x" + f.get(0).count));
        // a record cut by the block border: put it right across 256 KiB
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        byte[] pad = new byte[256 * 1024 - 100];
        Arrays.fill(pad, (byte) 'x');
        plain.write(pad);
        plain.write(line.getBytes(StandardCharsets.UTF_8));
        f = KeyImport.scan(new ByteArrayInputStream(plain.toByteArray()));
        check(f.size() == 1 && f.get(0).key.equals(key) && f.get(0).label().equals("Xiaomi Smart Band 11"), "key across a block border, plain text");
        f = KeyImport.scan(new ByteArrayInputStream("nothing".getBytes()));
        check(f.isEmpty(), "no key in an unrelated file");
    }

    // ------------------------------------------------------------------ sessions

    static byte[] syntheticBin() {
        byte[] d = new byte[20000];
        d[0] = 0x5a; d[1] = (byte) 0xa5; d[2] = 0x34; d[3] = 0x12;
        return d;
    }

    static String idOf(byte[] bin) {
        int e = 40;
        while (bin[e] != 0) e++;
        return new String(bin, 40, e - 40, StandardCharsets.US_ASCII);
    }

    interface Setup {
        void apply(FakeBand band);
    }

    static Object run(byte[] bin, byte[] phoneKey, byte[] bandKey, Session.Options opt, Setup setup, List<String> steps) throws Exception {
        return run(bin, java.util.Collections.singletonList(phoneKey), bandKey, opt, setup, steps);
    }

    static Object run(byte[] bin, List<byte[]> phoneKeys, byte[] bandKey, Session.Options opt, Setup setup, List<String> steps) throws Exception {
        Pipe toBand = new Pipe(), toPhone = new Pipe();
        FakeBand band = new FakeBand(toBand.in, toPhone.out, bandKey);
        setup.apply(band);
        Thread bt = new Thread(band, "band");
        bt.setDaemon(true);
        bt.start();
        Session.Listener l = new Session.Listener() {
            public void onStep(Session.Step step, String detail) {
                steps.add(step.name());
            }

            public void onProgress(int percent) {
            }

            public void onFaces(List<Messages.WatchfaceInfo> faces) {
            }

            public void onDebug(String line) {
                if (System.getenv("TF_DEBUG") != null) System.out.println("      | " + line);
            }
        };
        Session s = new Session(toPhone.in, toBand.out, phoneKeys, new Session.PhoneInfo(36f, "Pixel Test", "IT"), opt, l, new SecureRandom());
        Object result;
        long t0 = System.currentTimeMillis();
        try {
            s.install(bin, idOf(bin));
            result = band;
        } catch (SessionException e) {
            result = e;
        } finally {
            toBand.close();
            toPhone.close();
        }
        bt.join(2000);
        if (band.error != null) result = new IllegalStateException("band: " + band.error);
        System.out.println("      (" + (System.currentTimeMillis() - t0) + " ms) band log: " + band.log);
        return result;
    }

    static Session.Options opts() {
        Session.Options o = new Session.Options();
        o.activate = true;
        o.replace = true;
        return o;
    }

    static void sessions(byte[] bin) throws Exception {
        System.out.println("sessions against the pretend band");
        byte[] key = Hex.parse("00112233445566778899aabbccddeeff");
        String id = idOf(bin);

        List<String> steps = new ArrayList<>();
        Object r = run(bin, key, key, opts(), b -> b.faces.add(new FakeBand.Face("120917429899", "", true, false)), steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin)
                && ((FakeBand) r).faces.stream().anyMatch(f -> f.id.equals(id) && f.active), "protocol 2: installed and active " + steps);

        steps.clear();
        r = run(bin, key, key, opts(), b -> {
            b.faces.add(new FakeBand.Face("120917429899", "", false, false));
            b.faces.add(new FakeBand.Face(id, "old", true, true));
            b.chunkSize = 1000;
        }, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin)
                && ((FakeBand) r).log.contains("delete " + id) && ((FakeBand) r).log.contains("set 120917429899")
                && ((FakeBand) r).log.contains("set " + id), "protocol 2: old copy replaced (switch, delete, install, set) " + steps);

        steps.clear();
        Session.Options keep = new Session.Options();   // the app's defaults
        r = run(bin, key, key, keep, b -> b.faces.add(new FakeBand.Face(id, "old", false, true)), steps);
        check(r instanceof SessionException && ((SessionException) r).code == SessionException.Code.ALREADY_PRESENT, "replace off: 'already present' " + r);

        steps.clear();
        r = run(bin, key, Hex.parse("ffeeddccbbaa99887766554433221100"), opts(), b -> {
        }, steps);
        check(r instanceof SessionException && ((SessionException) r).code == SessionException.Code.WRONG_KEY, "wrong key detected " + r);

        steps.clear();
        byte[] old = Hex.parse("ffeeddccbbaa99887766554433221100");
        r = run(bin, Arrays.asList(old, key), key, opts(), b -> {
        }, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin), "old key first, right key second: installed " + steps);

        steps.clear();
        r = run(bin, Arrays.asList(old, Hex.parse("0f0e0d0c0b0a09080706050403020100")), key, opts(), b -> {
        }, steps);
        check(r instanceof SessionException && ((SessionException) r).code == SessionException.Code.WRONG_KEY
                && "2".equals(((SessionException) r).detail), "two wrong keys: 'none of 2' " + r);

        steps.clear();
        r = run(bin, key, key, opts(), b -> {
            b.replyAuthEncrypted = true;
            b.nackFrame = 6;
            b.chunkSize = 4096;
        }, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin), "encrypted auth answer and a NACK " + steps);

        steps.clear();
        r = run(bin, key, key, opts(), b -> b.dropAckEvery = 9, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin), "lost frames sent again " + steps);

        steps.clear();
        r = run(bin, key, key, opts(), b -> b.acks = false, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin), "band without ACKs: goes on without waiting " + steps);

        steps.clear();
        r = run(bin, key, key, opts(), b -> {
            b.window = 1;
            b.chunkSize = 1500;
        }, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin), "band window 1 " + steps);

        steps.clear();
        r = run(bin, key, key, opts(), b -> {
            b.version = 1;
            b.chunkSize = 2048;
        }, steps);
        check(r instanceof FakeBand && Arrays.equals(((FakeBand) r).received, bin), "protocol 1: installed " + steps);
    }

    /** A blocking in-memory pipe that any thread may write to. */
    static final class Pipe {
        private final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>();
        private volatile boolean closed;
        final InputStream in = new InputStream() {
            private byte[] cur = new byte[0];
            private int pos;

            @Override
            public int read() throws IOException {
                byte[] b = new byte[1];
                return read(b, 0, 1) < 0 ? -1 : b[0] & 0xff;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                while (pos >= cur.length) {
                    try {
                        cur = q.take();
                    } catch (InterruptedException e) {
                        throw new IOException("interrupted");
                    }
                    pos = 0;
                    if (cur.length == 0) {
                        q.offer(cur);
                        return -1;
                    }
                }
                int n = Math.min(len, cur.length - pos);
                System.arraycopy(cur, pos, b, off, n);
                pos += n;
                return n;
            }
        };
        final OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (closed) throw new IOException("closed");
                if (len > 0) q.offer(Arrays.copyOfRange(b, off, off + len));
            }
        };

        void close() {
            closed = true;
            q.offer(new byte[0]);
        }
    }
}
