/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface.core;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-CCM (RFC 3610) as the band uses it: 12-byte nonce, 4-byte tag, no associated
 * data. Written on plain AES because Android has no CCM cipher; checked against the
 * "cryptography" Python library (selftest/ccm_vectors.txt).
 */
public final class AesCcm {
    public static final int TAG_LENGTH = 4;
    private static final int NONCE_LENGTH = 12;
    private static final int L = 15 - NONCE_LENGTH;  // bytes of the length field: 3

    private AesCcm() {
    }

    public static byte[] encrypt(final byte[] key, final byte[] nonce, final byte[] plain)
            throws GeneralSecurityException {
        final Cipher aes = aes(key, nonce);
        final byte[] tag = cbcMac(aes, nonce, plain);
        final byte[] out = new byte[plain.length + TAG_LENGTH];
        ctr(aes, nonce, plain, out);
        final byte[] s0 = aes.doFinal(counterBlock(nonce, 0));
        for (int i = 0; i < TAG_LENGTH; i++) {
            out[plain.length + i] = (byte) (tag[i] ^ s0[i]);
        }
        return out;
    }

    /**
     * @param checkTag false to skip the tag check (the tag is dropped anyway)
     * @throws GeneralSecurityException also when the tag does not match
     */
    public static byte[] decrypt(final byte[] key, final byte[] nonce, final byte[] data, final boolean checkTag)
            throws GeneralSecurityException {
        if (data.length < TAG_LENGTH) {
            throw new GeneralSecurityException("CCM: message shorter than the tag");
        }
        final Cipher aes = aes(key, nonce);
        final byte[] cipherText = new byte[data.length - TAG_LENGTH];
        System.arraycopy(data, 0, cipherText, 0, cipherText.length);
        final byte[] plain = new byte[cipherText.length];
        ctr(aes, nonce, cipherText, plain);
        if (checkTag) {
            final byte[] tag = cbcMac(aes, nonce, plain);
            final byte[] s0 = aes.doFinal(counterBlock(nonce, 0));
            final byte[] expected = new byte[TAG_LENGTH];
            final byte[] given = new byte[TAG_LENGTH];
            for (int i = 0; i < TAG_LENGTH; i++) {
                expected[i] = (byte) (tag[i] ^ s0[i]);
                given[i] = data[cipherText.length + i];
            }
            if (!MessageDigest.isEqual(expected, given)) {
                throw new GeneralSecurityException("CCM: tag mismatch");
            }
        }
        return plain;
    }

    private static Cipher aes(final byte[] key, final byte[] nonce) throws GeneralSecurityException {
        if (nonce.length != NONCE_LENGTH) {
            throw new GeneralSecurityException("CCM: nonce must be 12 bytes");
        }
        final Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        return aes;
    }

    private static byte[] cbcMac(final Cipher aes, final byte[] nonce, final byte[] plain)
            throws GeneralSecurityException {
        final byte[] b0 = new byte[16];
        b0[0] = (byte) ((((TAG_LENGTH - 2) / 2) << 3) | (L - 1));
        System.arraycopy(nonce, 0, b0, 1, NONCE_LENGTH);
        b0[13] = (byte) (plain.length >> 16);
        b0[14] = (byte) (plain.length >> 8);
        b0[15] = (byte) plain.length;
        byte[] x = aes.doFinal(b0);
        final byte[] block = new byte[16];
        for (int pos = 0; pos < plain.length; pos += 16) {
            final int n = Math.min(16, plain.length - pos);
            for (int i = 0; i < 16; i++) {
                block[i] = (byte) (x[i] ^ (i < n ? plain[pos + i] : 0));
            }
            x = aes.doFinal(block);
        }
        return x;
    }

    private static void ctr(final Cipher aes, final byte[] nonce, final byte[] in, final byte[] out)
            throws GeneralSecurityException {
        int counter = 1;
        for (int pos = 0; pos < in.length; pos += 16, counter++) {
            final byte[] s = aes.doFinal(counterBlock(nonce, counter));
            final int n = Math.min(16, in.length - pos);
            for (int i = 0; i < n; i++) {
                out[pos + i] = (byte) (in[pos + i] ^ s[i]);
            }
        }
    }

    private static byte[] counterBlock(final byte[] nonce, final int counter) {
        final byte[] a = new byte[16];
        a[0] = (byte) (L - 1);
        System.arraycopy(nonce, 0, a, 1, NONCE_LENGTH);
        a[13] = (byte) (counter >> 16);
        a[14] = (byte) (counter >> 8);
        a[15] = (byte) counter;
        return a;
    }
}
