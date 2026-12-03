package com.kach0ta.kch;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Authenticated one-time-prekey message envelope for K.C.H.
 *
 * This is a transport primitive, not a complete messaging protocol:
 * callers must verify and pin the recipient identity before encrypting,
 * verify the sender identity against a previously trusted fingerprint
 * before decrypting, and consume/delete the local one-time prekey only
 * after successful authenticated decryption. It does not implement a
 * Double Ratchet, group sender keys, replay storage, or key rotation.
 *
 * A fresh ephemeral P-256 ECDH key and fresh salt/nonce are generated for
 * every envelope. The recipient private prekey never leaves the device.
 */
public final class KchMessageEnvelope {
    public static final int VERSION = 1;
    public static final int MAX_PLAINTEXT_BYTES = 8192;
    private static final int KEY_BYTES = 32;
    private static final int SALT_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SIGNATURE_PURPOSE = "MESSAGE-ENVELOPE-V1";

    private KchMessageEnvelope() {}

    /**
     * Encrypts one message to a recipient device's already-verified one-time
     * prekey. The returned JSON is safe to store on the server as ciphertext.
     */
    public static JSONObject encrypt(String plaintext, String conversationId,
                                     String senderUserId, String senderDeviceId,
                                     String recipientUserId, String recipientDeviceId, String recipientPreKeyId,
                                     byte[] recipientPreKeyPublic)
            throws GeneralSecurityException {
        if (plaintext == null) throw new GeneralSecurityException("Message is missing");
        byte[] plain = plaintext.getBytes(StandardCharsets.UTF_8);
        if (plain.length == 0 || plain.length > MAX_PLAINTEXT_BYTES) {
            throw new GeneralSecurityException("Message length is outside the allowed range");
        }
        validateId(conversationId, "conversation");
        validateId(senderUserId, "sender");
        validateId(senderDeviceId, "sender device");
        validateId(recipientUserId, "recipient");
        validateId(recipientDeviceId, "recipient device");
        validateId(recipientPreKeyId, "recipient prekey");
        PublicKey recipientKey = CryptoPrimitives.decodePublicKey(recipientPreKeyPublic);

        KeyPair ephemeral = CryptoPrimitives.newEphemeralKeyPair();
        byte[] ephemeralPublic = CryptoPrimitives.encodePublicKey(ephemeral.getPublic());
        byte[] salt = randomBytes(SALT_BYTES);
        byte[] nonce = randomBytes(NONCE_BYTES);
        byte[] header = header(conversationId, senderUserId, senderDeviceId,
                recipientUserId, recipientDeviceId, recipientPreKeyId, ephemeralPublic, salt);
        byte[] key = CryptoPrimitives.deriveKey(ephemeral.getPrivate(), recipientKey,
                salt, "KCH-MESSAGE-ECDH-HKDF-SHA256-V1", KEY_BYTES);
        byte[] ciphertext;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(header);
            ciphertext = cipher.doFinal(plain);
        } catch (Exception e) {
            throw new GeneralSecurityException("Message encryption failed", e);
        } finally {
            Arrays.fill(key, (byte) 0);
            Arrays.fill(plain, (byte) 0);
        }

        byte[] signed = signedPayload(header, nonce, ciphertext);
        byte[] signature = DeviceIdentity.sign(SIGNATURE_PURPOSE, signed);
        JSONObject out = new JSONObject();
        try {
            out.put("v", VERSION);
            out.put("alg", "P256-ECDH-HKDF-SHA256+A256GCM");
            out.put("conversationId", conversationId);
            out.put("senderUserId", senderUserId);
            out.put("senderDeviceId", senderDeviceId);
            out.put("recipientUserId", recipientUserId);
            out.put("recipientDeviceId", recipientDeviceId);
            out.put("recipientPreKeyId", recipientPreKeyId);
            out.put("ephemeralPublicKey", b64(ephemeralPublic));
            out.put("salt", b64(salt));
            out.put("nonce", b64(nonce));
            out.put("ciphertext", b64(ciphertext));
            out.put("signature", b64(signature));
        } catch (org.json.JSONException e) {
            throw new GeneralSecurityException("Unable to encode message envelope", e);
        }
        return out;
    }

    /**
     * Decrypts only after the caller has resolved senderIdentityPublic and
     * checked its fingerprint against the locally pinned identity.
     */
    public static String decrypt(JSONObject envelope, String expectedConversationId,
                                 String expectedSenderUserId, String expectedSenderDeviceId,
                                 String expectedRecipientUserId, String expectedRecipientDeviceId,
                                 String expectedPreKeyId, PrivateKey recipientPreKeyPrivate,
                                 byte[] senderIdentityPublic)
            throws GeneralSecurityException {
        if (envelope == null || recipientPreKeyPrivate == null ||
                senderIdentityPublic == null) {
            throw new GeneralSecurityException("Message decryption inputs are missing");
        }
        if (envelope.optInt("v", -1) != VERSION ||
                !"P256-ECDH-HKDF-SHA256+A256GCM".equals(envelope.optString("alg", ""))) {
            throw new GeneralSecurityException("Unsupported message envelope version");
        }
        String conversationId = required(envelope, "conversationId");
        String senderUserId = required(envelope, "senderUserId");
        String senderDeviceId = required(envelope, "senderDeviceId");
        String recipientUserId = required(envelope, "recipientUserId");
        String recipientDeviceId = required(envelope, "recipientDeviceId");
        String preKeyId = required(envelope, "recipientPreKeyId");
        if (!expectedConversationId.equals(conversationId) ||
                !expectedSenderUserId.equals(senderUserId) ||
                !expectedSenderDeviceId.equals(senderDeviceId) ||
                !expectedRecipientUserId.equals(recipientUserId) ||
                !expectedRecipientDeviceId.equals(recipientDeviceId) ||
                !expectedPreKeyId.equals(preKeyId)) {
            throw new GeneralSecurityException("Message envelope routing mismatch");
        }
        validateId(expectedRecipientUserId, "recipient");
        validateId(senderUserId, "sender");
        validateId(senderDeviceId, "sender device");

        byte[] ephemeralPublic = decode(envelope, "ephemeralPublicKey", 1024);
        byte[] salt = decodeExact(envelope, "salt", SALT_BYTES);
        byte[] nonce = decodeExact(envelope, "nonce", NONCE_BYTES);
        byte[] ciphertext = decode(envelope, "ciphertext", MAX_PLAINTEXT_BYTES + 16);
        byte[] signature = decode(envelope, "signature", 128);
        PublicKey ephemeralKey = CryptoPrimitives.decodePublicKey(ephemeralPublic);
        byte[] header = header(conversationId, senderUserId, senderDeviceId,
                recipientUserId, recipientDeviceId, preKeyId, ephemeralPublic, salt);
        byte[] signed = signedPayload(header, nonce, ciphertext);
        if (!DeviceIdentity.verify(senderIdentityPublic, SIGNATURE_PURPOSE, signed, signature)) {
            throw new GeneralSecurityException("Sender device signature is invalid");
        }

        byte[] key = CryptoPrimitives.deriveKey(recipientPreKeyPrivate, ephemeralKey,
                salt, "KCH-MESSAGE-ECDH-HKDF-SHA256-V1", KEY_BYTES);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(header);
            byte[] plain = cipher.doFinal(ciphertext);
            try {
                if (plain.length == 0 || plain.length > MAX_PLAINTEXT_BYTES) {
                    throw new GeneralSecurityException("Decrypted message size is invalid");
                }
                return new String(plain, StandardCharsets.UTF_8);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        } catch (GeneralSecurityException e) {
            throw e;
        } catch (Exception e) {
            throw new GeneralSecurityException("Message decryption failed", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] header(String conversationId, String senderUserId,
                                 String senderDeviceId, String recipientUserId, String recipientDeviceId,
                                 String preKeyId, byte[] ephemeralPublic, byte[] salt)
            throws GeneralSecurityException {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.write("KCH-MESSAGE-ENVELOPE".getBytes(StandardCharsets.US_ASCII));
            out.writeByte(0);
            out.writeInt(VERSION);
            write(out, conversationId);
            write(out, senderUserId);
            write(out, senderDeviceId);
            write(out, recipientUserId);
            write(out, recipientDeviceId);
            write(out, preKeyId);
            out.writeInt(ephemeralPublic.length);
            out.write(ephemeralPublic);
            out.writeInt(salt.length);
            out.write(salt);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new GeneralSecurityException("Unable to encode message header", e);
        }
    }

    private static byte[] signedPayload(byte[] header, byte[] nonce, byte[] ciphertext)
            throws GeneralSecurityException {
        if (header.length + nonce.length + ciphertext.length > 20000) {
            throw new GeneralSecurityException("Signed message envelope is too large");
        }
        byte[] result = new byte[header.length + nonce.length + ciphertext.length];
        System.arraycopy(header, 0, result, 0, header.length);
        System.arraycopy(nonce, 0, result, header.length, nonce.length);
        System.arraycopy(ciphertext, 0, result, header.length + nonce.length, ciphertext.length);
        return result;
    }

    private static void write(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] randomBytes(int length) {
        byte[] value = new byte[length];
        RANDOM.nextBytes(value);
        return value;
    }

    private static String b64(byte[] value) {
        return Base64.encodeToString(value, Base64.NO_WRAP);
    }

    private static byte[] decode(JSONObject object, String field, int max)
            throws GeneralSecurityException {
        String value = required(object, field);
        if (value.length() > ((max + 2) / 3) * 4 + 4) {
            throw new GeneralSecurityException("Message field is too large: " + field);
        }
        try {
            byte[] bytes = Base64.decode(value, Base64.NO_WRAP);
            if (bytes.length == 0 || bytes.length > max ||
                    !b64(bytes).equals(value)) {
                throw new GeneralSecurityException("Invalid message field: " + field);
            }
            return bytes;
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid message encoding: " + field, e);
        }
    }

    private static byte[] decodeExact(JSONObject object, String field, int exact)
            throws GeneralSecurityException {
        byte[] value = decode(object, field, exact);
        if (value.length != exact) throw new GeneralSecurityException("Invalid " + field + " length");
        return value;
    }

    private static String required(JSONObject object, String field)
            throws GeneralSecurityException {
        String value = object.optString(field, "");
        if (value.isEmpty() || value.length() > 2048) {
            throw new GeneralSecurityException("Missing message field: " + field);
        }
        return value;
    }

    private static void validateId(String value, String label)
            throws GeneralSecurityException {
        if (value == null || value.trim().isEmpty() || value.length() > 128) {
            throw new GeneralSecurityException("Invalid " + label + " identifier");
        }
    }
}
