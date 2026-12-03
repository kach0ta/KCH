package com.kach0ta.kch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Device-only cache of decrypted conversation messages.
 *
 * The server stores only recipient-specific ciphertext envelopes. Decrypted
 * text is retained locally under the Android Keystore key so one-time
 * prekeys can be destroyed after first successful decryption. There is no
 * cloud export or restore path.
 */
public final class LocalMessageCache {
    private static final String PREFS = "kch_local_message_cache_v1";
    private static final String PREFIX = "conversation.";
    private static final int MAX_MESSAGES = 100;

    private LocalMessageCache() {}

    public static synchronized JSONArray load(Context context, String conversationId)
            throws GeneralSecurityException {
        if (context == null || conversationId == null || conversationId.isEmpty()) {
            throw new GeneralSecurityException("Conversation cache identity is missing");
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String sealed = prefs.getString(PREFIX + conversationId, null);
        if (sealed == null || sealed.isEmpty()) return new JSONArray();
        String plain = Aes256Gcm.decrypt(sealed, aad(conversationId));
        try {
            JSONArray result = new JSONArray(plain);
            if (result.length() > MAX_MESSAGES) throw new GeneralSecurityException("Local message cache is oversized");
            return result;
        } catch (org.json.JSONException e) {
            throw new GeneralSecurityException("Local message cache is corrupted", e);
        }
    }

    public static synchronized void put(Context context, String conversationId,
                                         JSONObject message)
            throws GeneralSecurityException {
        if (message == null || message.optString("id", "").isEmpty() ||
                message.optString("text", "").isEmpty()) {
            throw new GeneralSecurityException("Cached message is incomplete");
        }
        JSONArray current = load(context, conversationId);
        JSONArray next = new JSONArray();
        boolean replaced = false;
        for (int i = 0; i < current.length(); i++) {
            JSONObject item = current.optJSONObject(i);
            if (item == null) continue;
            if (message.optString("id").equals(item.optString("id"))) {
                next.put(message);
                replaced = true;
            } else {
                next.put(item);
            }
        }
        if (!replaced) next.put(message);
        JSONArray bounded = new JSONArray();
        int start = Math.max(0, next.length() - MAX_MESSAGES);
        for (int i = start; i < next.length(); i++) bounded.put(next.opt(i));
        String sealed = Aes256Gcm.encrypt(bounded.toString(), aad(conversationId));
        boolean saved = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(PREFIX + conversationId, sealed).commit();
        if (!saved) throw new GeneralSecurityException("Unable to persist local message cache");
    }

    private static byte[] aad(String conversationId) {
        return ("KCH-LOCAL-MESSAGE-CACHE-V1:" + conversationId)
                .getBytes(StandardCharsets.UTF_8);
    }
}
