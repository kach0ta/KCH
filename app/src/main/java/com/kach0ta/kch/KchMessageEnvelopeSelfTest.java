package com.kach0ta.kch;

import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;

/** On-device round-trip and tamper tests for K.C.H. recipient-specific envelopes. */
public final class KchMessageEnvelopeSelfTest {
    private KchMessageEnvelopeSelfTest() {}

    public static String run() throws Exception {
        String conversationId = "kch-envelope-self-test";
        String senderId = "self-test-sender";
        String senderDeviceId = "self-test-sender-device";
        String recipientId = "self-test-recipient";
        String recipientDeviceId = "self-test-recipient-device";
        String prekeyId = "self-test-prekey";
        String plaintext = "K.C.H. authenticated encryption self-test";

        byte[] senderIdentity = DeviceIdentity.getOrCreatePublicKey();
        KeyPair recipientPrekey = CryptoPrimitives.newEphemeralKeyPair();
        byte[] recipientPublic = CryptoPrimitives.encodePublicKey(recipientPrekey.getPublic());

        JSONObject envelope = KchMessageEnvelope.encrypt(
                plaintext, conversationId, senderId, senderDeviceId,
                recipientId, recipientDeviceId, prekeyId, recipientPublic);
        String decoded = KchMessageEnvelope.decrypt(
                envelope, conversationId, senderId, senderDeviceId,
                recipientId, recipientDeviceId, prekeyId,
                recipientPrekey.getPrivate(), senderIdentity);
        if (!plaintext.equals(decoded)) {
            throw new GeneralSecurityException("Envelope round-trip returned different plaintext");
        }

        JSONObject tampered = new JSONObject(envelope.toString());
        String ciphertext = tampered.optString("ciphertext", "");
        if (ciphertext.isEmpty()) throw new GeneralSecurityException("Envelope ciphertext is missing");
        char first = ciphertext.charAt(0);
        tampered.put("ciphertext", (first == 'A' ? "B" : "A") + ciphertext.substring(1));
        boolean tamperRejected = false;
        try {
            KchMessageEnvelope.decrypt(tampered, conversationId, senderId,
                    senderDeviceId, recipientId, recipientDeviceId, prekeyId,
                    recipientPrekey.getPrivate(), senderIdentity);
        } catch (GeneralSecurityException expected) {
            tamperRejected = true;
        }
        if (!tamperRejected) throw new GeneralSecurityException("Tampered envelope was accepted");

        boolean routeRejected = false;
        try {
            KchMessageEnvelope.decrypt(envelope, conversationId + "-changed", senderId,
                    senderDeviceId, recipientId, recipientDeviceId, prekeyId,
                    recipientPrekey.getPrivate(), senderIdentity);
        } catch (GeneralSecurityException expected) {
            routeRejected = true;
        }
        if (!routeRejected) throw new GeneralSecurityException("Changed conversation route was accepted");

        KeyPair wrongRecipient = CryptoPrimitives.newEphemeralKeyPair();
        boolean wrongKeyRejected = false;
        try {
            KchMessageEnvelope.decrypt(envelope, conversationId, senderId,
                    senderDeviceId, recipientId, recipientDeviceId, prekeyId,
                    wrongRecipient.getPrivate(), senderIdentity);
        } catch (GeneralSecurityException expected) {
            wrongKeyRejected = true;
        }
        if (!wrongKeyRejected) throw new GeneralSecurityException("Wrong recipient private key was accepted");

        return "УСПЕШНО: ECDH/HKDF/AES-GCM round-trip пройден; подмена ciphertext, маршрута и приватного ключа отклонена.";
    }
}
