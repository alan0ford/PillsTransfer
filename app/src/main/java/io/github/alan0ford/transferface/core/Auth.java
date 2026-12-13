/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * Derived from Gadgetbridge's XiaomiAuthService,
 * Copyright (C) Gadgetbridge contributors, GNU AGPL v3.0 or later.
 */
package io.github.alan0ford.transferface.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The encrypted handshake with the band and the session keys that come out of it.
 *
 * <p>The 16-byte secret is the "encryptKey" Mi Fitness writes in its logs. Phone and
 * band exchange random nonces; HMAC-SHA256 ("miwear-auth") turns secret and nonces into
 * two AES keys and two 4-byte nonces. The band proves it knows the secret with an HMAC
 * of the nonces, the phone answers with its own HMAC and its description, encrypted.
 */
public final class Auth {
    private static final byte[] INFO = "miwear-auth".getBytes(StandardCharsets.US_ASCII);

    private final byte[] secret;
    private final byte[] phoneNonce = new byte[16];
    private final byte[] encryptionKey = new byte[16];
    private final byte[] decryptionKey = new byte[16];
    private final byte[] encryptionNonce = new byte[4];
    private final byte[] decryptionNonce = new byte[4];

    public Auth(final byte[] secret16, final SecureRandom random) {
        if (secret16 == null || secret16.length != 16) {
            throw new IllegalArgumentException("the key must be 16 bytes");
        }
        this.secret = secret16.clone();
        random.nextBytes(phoneNonce);
    }

    /** Another key tried against the same exchange: same phone nonce as {@code first}. */
    public Auth(final byte[] secret16, final Auth first) {
        if (secret16 == null || secret16.length != 16) {
            throw new IllegalArgumentException("the key must be 16 bytes");
        }
        this.secret = secret16.clone();
        System.arraycopy(first.phoneNonce, 0, phoneNonce, 0, 16);
    }

    public byte[] phoneNonce() {
        return phoneNonce.clone();
    }

    /** 64 bytes: decryption key, encryption key, decryption nonce, encryption nonce, 24 unused. */
    public static byte[] deriveKeys(final byte[] secret, final byte[] phoneNonce, final byte[] watchNonce)
            throws GeneralSecurityException {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(concat(phoneNonce, watchNonce), "HmacSHA256"));
        final byte[] prk = mac.doFinal(secret);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        final byte[] output = new byte[64];
        byte[] t = new byte[0];
        byte counter = 1;
        int i = 0;
        while (i < output.length) {
            mac.update(t);
            mac.update(INFO);
            mac.update(counter);
            t = mac.doFinal();
            for (int j = 0; j < t.length && i < output.length; j++, i++) {
                output[i] = t[j];
            }
            counter++;
        }
        return output;
    }

    /**
     * Reads the band's nonce and HMAC, derives the session keys and builds the answer.
     *
     * @param companionDevice the phone description ({@link Messages#companionDevice})
     * @return the confirmation command, or null if the band's HMAC is wrong: the key does not
     *         belong to this band
     */
    public byte[] buildConfirmation(final byte[] watchNonce, final byte[] watchHmac, final byte[] companionDevice)
            throws GeneralSecurityException {
        final byte[] keys = deriveKeys(secret, phoneNonce, watchNonce);
        System.arraycopy(keys, 0, decryptionKey, 0, 16);
        System.arraycopy(keys, 16, encryptionKey, 0, 16);
        System.arraycopy(keys, 32, decryptionNonce, 0, 4);
        System.arraycopy(keys, 36, encryptionNonce, 0, 4);

        final byte[] expected = hmac(decryptionKey, concat(watchNonce, phoneNonce));
        if (watchHmac == null || !MessageDigest.isEqual(expected, watchHmac)) {
            return null;
        }
        final byte[] encryptedNonces = hmac(encryptionKey, concat(phoneNonce, watchNonce));
        final byte[] encryptedDeviceInfo = encryptV1(companionDevice, 0);
        return Messages.authConfirm(encryptedNonces, encryptedDeviceInfo);
    }

    /** SPP protocol v1 (and the confirmation): AES-CCM, nonce = encryption nonce + 0 + counter. */
    public byte[] encryptV1(final byte[] plain, final int counter) throws GeneralSecurityException {
        final byte[] nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .put(encryptionNonce).putInt(0).putInt(counter).array();
        return AesCcm.encrypt(encryptionKey, nonce, plain);
    }

    public byte[] decryptV1(final byte[] data) throws GeneralSecurityException {
        final byte[] nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .put(decryptionNonce).putInt(0).putInt(0).array();
        return AesCcm.decrypt(decryptionKey, nonce, data, true);
    }

    /** SPP protocol v2: AES-CTR, with the key also used as the initial counter (as the band does). */
    public byte[] encryptV2(final byte[] plain) throws GeneralSecurityException {
        return ctr(encryptionKey, plain);
    }

    public byte[] decryptV2(final byte[] data) throws GeneralSecurityException {
        return ctr(decryptionKey, data);
    }

    private static byte[] ctr(final byte[] key, final byte[] data) throws GeneralSecurityException {
        final Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        return cipher.doFinal(data);
    }

    static byte[] hmac(final byte[] key, final byte[] data) throws GeneralSecurityException {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    static byte[] concat(final byte[] a, final byte[] b) {
        final byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
