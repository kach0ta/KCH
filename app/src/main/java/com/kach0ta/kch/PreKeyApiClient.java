package com.kach0ta.kch;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Authenticated transport and verification helpers for remote device prekeys.
 *
 * IMPORTANT: A server-returned identity key is untrusted until the user has
 * compared its fingerprint through an authenticated out-of-band channel.
 * Call DeviceBundle.verify(expectedFingerprint, now) before claiming a key.
 * This class does not establish a messaging session or implement a ratchet.
 */
public final class PreKeyApiClient {
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private PreKeyApiClient() {}

    public static final class DeviceBundle {
        public final String accountId;
        public final String deviceId;
        public final String identityFingerprint;
        private final byte[] identityPublicKey;
        public final SignedPreKeyBundle signedPreKey;
        public final int availableOneTimePreKeys;

        private DeviceBundle(String accountId, String deviceId, String fingerprint,
                             byte[] identityKey, SignedPreKeyBundle signed, int available) {
            this.accountId = accountId;
            this.deviceId = deviceId;
            this.identityFingerprint = fingerprint;
            this.identityPublicKey = identityKey.clone();
            this.signedPreKey = signed;
            this.availableOneTimePreKeys = available;
        }

        public byte[] getIdentityPublicKey() { return identityPublicKey.clone(); }
        public String getIdentityFingerprint() { return identityFingerprint; }
        public SignedPreKeyBundle getSignedPreKey() { return signedPreKey; }

        /**
         * Verifies the server fingerprint, the caller-confirmed fingerprint,
         * and the identity signature over the signed prekey.
         */
        public boolean verify(String expectedFingerprint, long nowEpochSeconds)
                throws GeneralSecurityException {
            if (!isFingerprint(expectedFingerprint) ||
                    !isFingerprint(identityFingerprint)) return false;
            String calculated = DeviceIdentity.fingerprint(identityPublicKey);
            if (!constantTimeEquals(calculated, identityFingerprint) ||
                    !constantTimeEquals(calculated, expectedFingerprint)) return false;
            return signedPreKey.verify(identityPublicKey, nowEpochSeconds);
        }

        /** Returns a trust-gated handle only after fingerprint and signature checks pass. */
        public TrustedDeviceBundle verifyAndTrust(String expectedFingerprint,
                                                  long nowEpochSeconds)
                throws GeneralSecurityException {
            if (!verify(expectedFingerprint, nowEpochSeconds)) return null;
            return new TrustedDeviceBundle(this, expectedFingerprint);
        }
    }

    /** A device bundle whose identity fingerprint has been explicitly pinned. */
    public static final class TrustedDeviceBundle {
        private final DeviceBundle source;
        private final String pinnedFingerprint;

        private TrustedDeviceBundle(DeviceBundle source, String fingerprint) {
            this.source = source;
            this.pinnedFingerprint = fingerprint;
        }

        public String getAccountId() { return source.accountId; }
        public String getDeviceId() { return source.deviceId; }
        public String getIdentityFingerprint() { return pinnedFingerprint; }
        public byte[] getIdentityPublicKey() { return source.getIdentityPublicKey(); }
        public SignedPreKeyBundle getSignedPreKey() { return source.signedPreKey; }

        private boolean identityStillMatches() throws GeneralSecurityException {
            String calculated = DeviceIdentity.fingerprint(source.identityPublicKey);
            return constantTimeEquals(calculated, pinnedFingerprint) &&
                    constantTimeEquals(calculated, source.identityFingerprint);
        }
    }

    public static final class Claim {
        public final String targetUserId;
        public final String targetDeviceId;
        public final boolean replay;
        public final SignedPreKeyBundle signedPreKey;
        public final OneTimePreKeyBundle oneTimePreKey;

        private Claim(String userId, String deviceId, boolean wasReplay,
                      SignedPreKeyBundle signed, OneTimePreKeyBundle oneTime) {
            targetUserId = userId;
            targetDeviceId = deviceId;
            replay = wasReplay;
            signedPreKey = signed;
            oneTimePreKey = oneTime;
        }

        /**
         * Verifies a claim against a device whose identity fingerprint was
         * already confirmed by the user. A claim is not trusted merely because
         * it came from the authenticated API.
         */
        public boolean verifyAgainst(TrustedDeviceBundle trustedDevice, long nowEpochSeconds)
                throws GeneralSecurityException {
            if (trustedDevice == null ||
                    !targetUserId.equals(trustedDevice.source.accountId) ||
                    !targetDeviceId.equals(trustedDevice.source.deviceId) ||
                    !trustedDevice.identityStillMatches()) return false;
            byte[] trustedIdentity = trustedDevice.source.identityPublicKey;
            if (!signedPreKey.verify(trustedIdentity, nowEpochSeconds)) return false;
            if (oneTimePreKey == null) return true;
            if (!targetUserId.equals(oneTimePreKey.accountId) ||
                    !targetDeviceId.equals(oneTimePreKey.deviceId)) return false;
            return oneTimePreKey.verify(trustedIdentity);
        }
    }

    /** Lists the target user's active devices and their current signed prekeys. */
    public static List<DeviceBundle> fetchDeviceBundles(
            String apiBase, String conversationId, String targetUserId, String token)
            throws Exception {
        requireText(apiBase, "apiBase");
        requireText(conversationId, "conversationId");
        requireText(targetUserId, "targetUserId");
        requireText(token, "token");
        String path = "/v1/conversations/" + encode(conversationId) +
                "/prekeys?userId=" + encode(targetUserId);
        JSONObject response = request("GET", apiBase, path, null, token);
        if (!targetUserId.equals(response.optString("userId", ""))) {
            throw new GeneralSecurityException("Prekey response account mismatch");
        }
        JSONArray rows = response.optJSONArray("devices");
        if (rows == null || rows.length() > 64) {
            throw new GeneralSecurityException("Invalid prekey device list");
        }
        List<DeviceBundle> result = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) throw new GeneralSecurityException("Invalid prekey device record");
            String deviceId = requiredString(row, "deviceId");
            String fingerprint = requiredString(row, "identityFingerprint");
            byte[] identityKey = decodeCanonical(requiredString(row, "identityPublicKey"), 1024);
            JSONObject signedJson = row.optJSONObject("signedPreKey");
            if (signedJson == null) throw new GeneralSecurityException("Signed prekey missing");
            SignedPreKeyBundle signed = parseSignedPreKey(
                    targetUserId, deviceId, signedJson);
            int available = row.optInt("availableOneTimePreKeys", -1);
            if (available < 0 || available > 100000) {
                throw new GeneralSecurityException("Invalid one-time prekey count");
            }
            result.add(new DeviceBundle(targetUserId, deviceId, fingerprint,
                    identityKey, signed, available));
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Claims one one-time prekey, if available. The caller MUST persist and
     * reuse the same requestId when retrying after a timeout; generating a new
     * ID would consume another one-time key.
     */
    public static Claim claim(
            String apiBase, String conversationId, TrustedDeviceBundle trustedTargetDevice,
            String claimantDeviceId, String requestId, String token) throws Exception {
        requireText(apiBase, "apiBase");
        requireText(conversationId, "conversationId");
        requireText(claimantDeviceId, "claimantDeviceId");
        requireText(requestId, "requestId");
        requireText(token, "token");
        if (trustedTargetDevice == null || !trustedTargetDevice.identityStillMatches()) {
            throw new GeneralSecurityException("Target device identity is not trusted");
        }
        String targetUserId = trustedTargetDevice.source.accountId;
        String targetDeviceId = trustedTargetDevice.source.deviceId;
        JSONObject body = new JSONObject();
        body.put("targetUserId", targetUserId);
        body.put("targetDeviceId", targetDeviceId);
        body.put("claimantDeviceId", claimantDeviceId);
        body.put("requestId", requestId);
        String path = "/v1/conversations/" + encode(conversationId) + "/prekeys/claim";
        JSONObject response = request("POST", apiBase, path, body, token);
        if (!response.optBoolean("ok", false) ||
                !targetUserId.equals(response.optString("targetUserId", "")) ||
                !targetDeviceId.equals(response.optString("targetDeviceId", ""))) {
            throw new GeneralSecurityException("Prekey claim response mismatch");
        }
        JSONObject signedJson = response.optJSONObject("signedPreKey");
        if (signedJson == null) throw new GeneralSecurityException("Claimed signed prekey missing");
        SignedPreKeyBundle signed = parseSignedPreKey(targetUserId, targetDeviceId, signedJson);
        OneTimePreKeyBundle oneTime = null;
        JSONObject oneTimeJson = response.optJSONObject("oneTimePreKey");
        if (oneTimeJson != null) {
            String keyId = requiredString(oneTimeJson, "keyId");
            byte[] publicKey = decodeCanonical(requiredString(oneTimeJson, "publicKey"), 1024);
            byte[] signature = decodeCanonical(requiredString(oneTimeJson, "signature"), 128);
            oneTime = OneTimePreKeyBundle.restoreUntrusted(
                    targetUserId, targetDeviceId, keyId, publicKey, signature);
        }
        Claim claim = new Claim(targetUserId, targetDeviceId,
                response.optBoolean("replay", false), signed, oneTime);
        if (!claim.verifyAgainst(trustedTargetDevice, System.currentTimeMillis() / 1000L)) {
            throw new GeneralSecurityException("Claimed prekey signature or identity is invalid");
        }
        return claim;
    }

    private static SignedPreKeyBundle parseSignedPreKey(
            String accountId, String deviceId, JSONObject json) throws Exception {
        String keyId = requiredString(json, "keyId");
        long expiry = json.optLong("expiresAt", -1L);
        if (expiry <= 0) throw new GeneralSecurityException("Invalid signed prekey expiry");
        byte[] publicKey = decodeCanonical(requiredString(json, "publicKey"), 1024);
        byte[] signature = decodeCanonical(requiredString(json, "signature"), 128);
        return SignedPreKeyBundle.restoreUntrusted(accountId, deviceId, keyId, expiry,
                publicKey, signature);
    }

    private static JSONObject request(String method, String apiBase, String path,
                                      JSONObject body, String token) throws Exception {
        String base = apiBase.endsWith("/")
                ? apiBase.substring(0, apiBase.length() - 1) : apiBase;
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        try {
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            if (stream == null) throw new Exception("empty_server_response");
            byte[] bytes;
            try (InputStream in = stream) {
                bytes = readLimited(in, MAX_RESPONSE_BYTES);
            }
            JSONObject result = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            if (status < 200 || status >= 300) {
                throw new Exception(result.optString("error", "HTTP " + status));
            }
            return result;
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readLimited(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int count;
        while ((count = in.read(buffer)) != -1) {
            total += count;
            if (total > limit) throw new GeneralSecurityException("Prekey response too large");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    private static byte[] decodeCanonical(String value, int maxBytes)
            throws GeneralSecurityException {
        if (value == null || value.isEmpty() || value.length() > ((maxBytes + 2) / 3) * 4 + 4) {
            throw new GeneralSecurityException("Invalid prekey base64 length");
        }
        try {
            byte[] decoded = Base64.decode(value, Base64.NO_WRAP);
            if (decoded.length == 0 || decoded.length > maxBytes ||
                    !Base64.encodeToString(decoded, Base64.NO_WRAP).equals(value)) {
                throw new GeneralSecurityException("Non-canonical prekey base64");
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid prekey base64", e);
        }
    }

    private static String requiredString(JSONObject object, String key)
            throws GeneralSecurityException {
        String value = object.optString(key, "");
        if (value.isEmpty() || value.length() > 2048) {
            throw new GeneralSecurityException("Missing or invalid " + key);
        }
        return value;
    }

    private static void requireText(String value, String name) throws GeneralSecurityException {
        if (value == null || value.trim().isEmpty() || value.length() > 2048) {
            throw new GeneralSecurityException("Invalid " + name);
        }
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8");
    }

    private static boolean isFingerprint(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    private static boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) return false;
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.US_ASCII),
                right.getBytes(StandardCharsets.US_ASCII));
    }
}
