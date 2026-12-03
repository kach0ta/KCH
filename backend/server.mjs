import { createServer } from "node:http";
import { mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { randomBytes, randomUUID, createHash, pbkdf2, timingSafeEqual, createPublicKey, verify as verifySignature } from "node:crypto";
import { promisify } from "node:util";
import Database from "better-sqlite3";

const pbkdf2Async = promisify(pbkdf2);
const DB_PATH = process.env.KCH_DB_PATH || "/data/kch.sqlite";
mkdirSync(dirname(DB_PATH), { recursive: true });
const db = new Database(DB_PATH);
db.pragma("foreign_keys = ON");
db.pragma("journal_mode = WAL");
db.pragma("busy_timeout = 5000");
db.pragma("secure_delete = ON");

db.exec(`
CREATE TABLE IF NOT EXISTS users (
  id TEXT PRIMARY KEY NOT NULL,
  username TEXT NOT NULL UNIQUE COLLATE NOCASE,
  password_hash TEXT NOT NULL,
  password_salt TEXT NOT NULL,
  display_name TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'user' CHECK (role IN ('user','moderator','root_admin')),
  created_at INTEGER NOT NULL,
  last_active_at INTEGER,
  disabled_at INTEGER,
  avatar_ciphertext TEXT,
  avatar_mime TEXT,
  avatar_version INTEGER NOT NULL DEFAULT 0,
  avatar_updated_at INTEGER
);
CREATE TABLE IF NOT EXISTS registered_devices (
  device_id TEXT PRIMARY KEY NOT NULL,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  identity_public_key BLOB NOT NULL,
  identity_fingerprint TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL,
  revoked_at INTEGER
);
CREATE INDEX IF NOT EXISTS idx_registered_devices_user ON registered_devices(user_id, revoked_at);
CREATE TABLE IF NOT EXISTS signed_prekeys (
  device_id TEXT NOT NULL REFERENCES registered_devices(device_id) ON DELETE CASCADE,
  key_id TEXT NOT NULL,
  public_key BLOB NOT NULL,
  signature BLOB NOT NULL,
  expires_at INTEGER NOT NULL,
  published_at INTEGER NOT NULL,
  is_current INTEGER NOT NULL DEFAULT 1,
  PRIMARY KEY (device_id, key_id)
);
CREATE INDEX IF NOT EXISTS idx_signed_prekeys_current ON signed_prekeys(device_id, is_current, expires_at);
CREATE TABLE IF NOT EXISTS one_time_prekeys (
  device_id TEXT NOT NULL REFERENCES registered_devices(device_id) ON DELETE CASCADE,
  key_id TEXT NOT NULL,
  public_key BLOB NOT NULL,
  signature BLOB NOT NULL,
  status TEXT NOT NULL CHECK (status IN ('available','claimed')),
  published_at INTEGER NOT NULL,
  claimed_at INTEGER,
  PRIMARY KEY (device_id, key_id)
);
CREATE INDEX IF NOT EXISTS idx_one_time_prekeys_available ON one_time_prekeys(device_id, status, published_at);
CREATE TABLE IF NOT EXISTS prekey_claims (
  request_id TEXT PRIMARY KEY NOT NULL,
  claimant_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  claimant_device_id TEXT NOT NULL REFERENCES registered_devices(device_id) ON DELETE CASCADE,
  conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
  target_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  target_device_id TEXT NOT NULL REFERENCES registered_devices(device_id) ON DELETE CASCADE,
  signed_key_id TEXT NOT NULL,
  one_time_key_id TEXT,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_prekey_claims_target ON prekey_claims(target_device_id, created_at);
CREATE TABLE IF NOT EXISTS sessions (
  id TEXT PRIMARY KEY NOT NULL,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_user_expires ON sessions(user_id, expires_at);
CREATE TABLE IF NOT EXISTS conversations (
  id TEXT PRIMARY KEY NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('direct', 'group', 'channel')),
  title TEXT,
  owner_user_id TEXT NOT NULL REFERENCES users(id),
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS conversation_members (
  conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  role TEXT NOT NULL CHECK (role IN ('owner', 'admin', 'member')),
  joined_at INTEGER NOT NULL,
  PRIMARY KEY (conversation_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_conversation_members_user ON conversation_members(user_id, conversation_id);
CREATE TABLE IF NOT EXISTS avatar_key_envelopes (
  owner_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  recipient_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  avatar_version INTEGER NOT NULL,
  envelope_ciphertext TEXT NOT NULL CHECK (length(envelope_ciphertext) BETWEEN 16 AND 12000),
  created_at INTEGER NOT NULL,
  PRIMARY KEY (owner_user_id, recipient_user_id, avatar_version),
  CHECK (owner_user_id <> recipient_user_id)
);
CREATE INDEX IF NOT EXISTS idx_avatar_key_envelopes_recipient ON avatar_key_envelopes(recipient_user_id, owner_user_id);
CREATE TABLE IF NOT EXISTS avatar_key_device_envelopes (
  owner_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  recipient_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  recipient_device_id TEXT NOT NULL REFERENCES registered_devices(device_id) ON DELETE CASCADE,
  avatar_version INTEGER NOT NULL,
  envelope_ciphertext TEXT NOT NULL CHECK (length(envelope_ciphertext) BETWEEN 16 AND 12000),
  created_at INTEGER NOT NULL,
  PRIMARY KEY (owner_user_id, recipient_user_id, recipient_device_id, avatar_version),
  CHECK (owner_user_id <> recipient_user_id)
);
CREATE INDEX IF NOT EXISTS idx_avatar_device_envelopes_recipient
  ON avatar_key_device_envelopes(recipient_user_id, recipient_device_id, owner_user_id);
CREATE TABLE IF NOT EXISTS messages (
  id TEXT PRIMARY KEY NOT NULL,
  conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
  sender_user_id TEXT NOT NULL REFERENCES users(id),
  ciphertext TEXT NOT NULL CHECK (length(ciphertext) BETWEEN 16 AND 20000),
  created_at INTEGER NOT NULL,
  client_message_id TEXT
);
CREATE INDEX IF NOT EXISTS idx_messages_conversation_created ON messages(conversation_id, created_at);
CREATE TABLE IF NOT EXISTS moderator_applications (
  user_id TEXT PRIMARY KEY NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  reason TEXT NOT NULL CHECK (length(reason) BETWEEN 20 AND 2000),
  status TEXT NOT NULL CHECK (status IN ('pending','approved','rejected')),
  created_at INTEGER NOT NULL,
  reviewed_at INTEGER,
  reviewed_by TEXT REFERENCES users(id) ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS idx_moderator_applications_status ON moderator_applications(status, created_at);
CREATE TABLE IF NOT EXISTS root_bootstrap_state (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  consumed_at INTEGER
);
INSERT OR IGNORE INTO root_bootstrap_state(id, consumed_at) VALUES(1, NULL);
`);

const claimColumns = db.prepare("PRAGMA table_info(prekey_claims)").all().map(c => c.name);
if (!claimColumns.includes("signed_key_id")) {
  // Upgrade databases created by the first idempotent-claim draft.
  db.exec("ALTER TABLE prekey_claims ADD COLUMN signed_key_id TEXT");
}
const messageColumns = db.prepare("PRAGMA table_info(messages)").all().map(c => c.name);
if (!messageColumns.includes("client_message_id")) {
  db.exec("ALTER TABLE messages ADD COLUMN client_message_id TEXT");
}
db.exec("CREATE UNIQUE INDEX IF NOT EXISTS idx_messages_client_id ON messages(conversation_id, sender_user_id, client_message_id) WHERE client_message_id IS NOT NULL");
const userColumns = db.prepare("PRAGMA table_info(users)").all().map(c => c.name);
if (!userColumns.includes("role")) db.exec("ALTER TABLE users ADD COLUMN role TEXT NOT NULL DEFAULT 'user'");
if (!userColumns.includes("last_active_at")) db.exec("ALTER TABLE users ADD COLUMN last_active_at INTEGER");
if (!userColumns.includes("avatar_data")) db.exec("ALTER TABLE users ADD COLUMN avatar_data TEXT");
if (!userColumns.includes("avatar_ciphertext")) db.exec("ALTER TABLE users ADD COLUMN avatar_ciphertext TEXT");
if (!userColumns.includes("avatar_mime")) db.exec("ALTER TABLE users ADD COLUMN avatar_mime TEXT");
if (!userColumns.includes("avatar_version")) db.exec("ALTER TABLE users ADD COLUMN avatar_version INTEGER NOT NULL DEFAULT 0");
if (!userColumns.includes("avatar_updated_at")) db.exec("ALTER TABLE users ADD COLUMN avatar_updated_at INTEGER");
// Purge legacy plaintext profile images. New clients must upload encrypted envelopes only.
db.prepare("UPDATE users SET avatar_data = NULL WHERE avatar_data IS NOT NULL").run();
function checkpointStorage() {
  try { db.pragma("wal_checkpoint(TRUNCATE)"); } catch (e) {
    console.warn("KCH storage checkpoint deferred:", e?.message || e);
  }
}

const now = () => Math.floor(Date.now() / 1000);
const token = (n = 32) => randomBytes(n).toString("base64url");
const sha = (s) => createHash("sha256").update(s).digest("hex");
const passHash = async (password, salt) =>
  (await pbkdf2Async(password, salt, 310000, 32, "sha256")).toString("hex");

const headers = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store",
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET, POST, DELETE, OPTIONS",
  "access-control-allow-headers": "Content-Type, Authorization"
};
function reply(res, value, status = 200) {
  res.writeHead(status, headers);
  res.end(JSON.stringify(value));
}
function error(res, code, status = 400) {
  reply(res, { error: code }, status);
}
async function readJson(req, maxBytes = 65536) {
  let body = "";
  for await (const chunk of req) {
    body += chunk;
    if (body.length > maxBytes) throw new Error("body_too_large");
  }
  try { return JSON.parse(body || "null"); } catch { return null; }
}
function currentUser(req) {
  const raw = req.headers.authorization?.replace(/^Bearer\s+/i, "");
  if (!raw) return null;
  const user = db.prepare(`
    SELECT u.id, u.username, u.display_name, u.role, u.avatar_ciphertext, u.avatar_mime, u.avatar_version, u.avatar_updated_at
    FROM sessions s JOIN users u ON u.id = s.user_id
    WHERE s.token_hash = ? AND s.expires_at > ? AND u.disabled_at IS NULL
  `).get(sha(raw), now()) || null;
  if (user) db.prepare("UPDATE users SET last_active_at = ? WHERE id = ?").run(now(), user.id);
  return user;
}
function createSession(userId) {
  const value = token();
  db.prepare("INSERT INTO sessions(id,user_id,token_hash,created_at,expires_at) VALUES(?,?,?,?,?)")
    .run(randomUUID(), userId, sha(value), now(), now() + 2592000);
  return value;
}

const server = createServer(async (req, res) => {
  if (req.method === "OPTIONS") {
    res.writeHead(204, headers);
    return res.end();
  }
  const url = new URL(req.url || "/", "http://localhost");
  const path = url.pathname;
  try {
    if (req.method === "GET" && path === "/health") {
      return reply(res, { ok: true, service: "kch-api", public: true });
    }

    if (req.method === "POST" && path === "/v1/auth/register") {
      const d = await readJson(req);
      if (!d || typeof d.username !== "string" || typeof d.password !== "string") {
        return error(res, "credentials_required");
      }
      const rawUsername = d.username;
      const rawPassword = d.password;
      if (!rawUsername.length) return error(res, "username_required");
      if (rawUsername.length < 4) return error(res, "username_too_short");
      if (rawUsername.length > 24) return error(res, "username_too_long");
      if (!/^[A-Za-z0-9_]+$/.test(rawUsername)) return error(res, "username_invalid_characters");
      if (!rawPassword.length) return error(res, "password_required");
      if (rawPassword.length < 6) return error(res, "password_too_short");
      if (rawPassword.length > 8) return error(res, "password_too_long");
      if (!/^[A-Za-z0-9_]+$/.test(rawPassword)) return error(res, "password_invalid_characters");
      const username = rawUsername.toLowerCase();
      if (db.prepare("SELECT id FROM users WHERE username = ?").get(username)) {
        return error(res, "username_taken", 409);
      }
      const id = randomUUID();
      const salt = token(16);
      const hash = await passHash(d.password, salt);
      try {
        db.prepare("INSERT INTO users(id,username,password_hash,password_salt,display_name,created_at) VALUES(?,?,?,?,?,?)")
          .run(id, username, hash, salt, username, now());
      } catch {
        return error(res, "could_not_create_account", 409);
      }
      return reply(res, { token: createSession(id), user: { id, username, displayName: username } }, 201);
    }

    if (req.method === "POST" && path === "/v1/auth/login") {
      const d = await readJson(req);
      if (!d || typeof d.username !== "string" || typeof d.password !== "string") {
        return error(res, "credentials_required");
      }
      const user = db.prepare("SELECT id,username,display_name,password_hash,password_salt FROM users WHERE username = ? AND disabled_at IS NULL")
        .get(d.username.toLowerCase());
      if (!user) return error(res, "invalid_credentials", 401);
      const actual = Buffer.from(await passHash(d.password, user.password_salt), "hex");
      const expected = Buffer.from(user.password_hash, "hex");
      if (actual.length !== expected.length || !timingSafeEqual(actual, expected)) {
        return error(res, "invalid_credentials", 401);
      }
      return reply(res, {
        token: createSession(user.id),
        user: { id: user.id, username: user.username, displayName: user.display_name }
      });
    }

    if (req.method === "POST" && path === "/v1/auth/logout") {
      const raw = req.headers.authorization?.replace(/^Bearer\s+/i, "");
      if (!raw) return error(res, "unauthorized", 401);
      const result = db.prepare("DELETE FROM sessions WHERE token_hash = ?").run(sha(raw));
      return reply(res, { ok: true, revoked: result.changes > 0 });
    }

    const me = currentUser(req);
    if (!me) return error(res, "unauthorized", 401);

    if (req.method === "GET" && path === "/v1/moderation/status") {
      const application = db.prepare("SELECT reason,status,created_at,reviewed_at FROM moderator_applications WHERE user_id=?").get(me.id) || null;
      return reply(res, { role: me.role || "user", application });
    }

    if (req.method === "POST" && path === "/v1/moderation/applications") {
      if (me.role === "moderator" || me.role === "root_admin") return error(res, "already_moderator", 409);
      const d = await readJson(req, 8192);
      const reason = typeof d?.reason === "string" ? d.reason.trim() : "";
      if (reason.length < 20 || reason.length > 2000) return error(res, "application_reason_invalid");
      const existing = db.prepare("SELECT status FROM moderator_applications WHERE user_id=?").get(me.id);
      if (existing?.status === "pending") return error(res, "application_already_pending", 409);
      db.prepare("INSERT INTO moderator_applications(user_id,reason,status,created_at,reviewed_at,reviewed_by) VALUES(?,?,'pending',?,NULL,NULL) ON CONFLICT(user_id) DO UPDATE SET reason=excluded.reason,status='pending',created_at=excluded.created_at,reviewed_at=NULL,reviewed_by=NULL")
        .run(me.id, reason, now());
      return reply(res, { ok: true, status: "pending" }, 201);
    }

    if (req.method === "POST" && path === "/v1/root/bootstrap") {
      const d = await readJson(req, 8192);
      const configured = process.env.KCH_ROOT_BOOTSTRAP_TOKEN || "";
      const supplied = typeof d?.token === "string" ? d.token : "";
      if (configured.length < 32 || supplied.length !== configured.length ||
          !timingSafeEqual(Buffer.from(supplied), Buffer.from(configured))) {
        return error(res, "bootstrap_token_invalid", 403);
      }
      const claimed = db.transaction(() => {
        const state = db.prepare("SELECT consumed_at FROM root_bootstrap_state WHERE id=1").get();
        const root = db.prepare("SELECT id FROM users WHERE role='root_admin' LIMIT 1").get();
        if (!state || state.consumed_at !== null || root) return false;
        db.prepare("UPDATE users SET role='root_admin' WHERE id=?").run(me.id);
        db.prepare("UPDATE root_bootstrap_state SET consumed_at=? WHERE id=1 AND consumed_at IS NULL").run(now());
        return true;
      })();
      if (!claimed) return error(res, "root_bootstrap_already_used", 409);
      return reply(res, { ok: true, role: "root_admin" });
    }

    if (req.method === "GET" && path === "/v1/root/moderator-applications") {
      if (me.role !== "root_admin") return error(res, "forbidden", 403);
      const rows = db.prepare("SELECT a.user_id AS userId,u.username,u.display_name AS displayName,a.reason,a.status,a.created_at AS createdAt FROM moderator_applications a JOIN users u ON u.id=a.user_id WHERE a.status='pending' ORDER BY a.created_at")
        .all();
      return reply(res, { applications: rows });
    }

    const decisionPrefix = "/v1/root/moderator-applications/";
    const decisionSuffix = "/decision";
    if (req.method === "POST" && path.startsWith(decisionPrefix) && path.endsWith(decisionSuffix)) {
      if (me.role !== "root_admin") return error(res, "forbidden", 403);
      const targetId = path.slice(decisionPrefix.length, -decisionSuffix.length);
      if (!/^[0-9a-f-]{36}$/i.test(targetId)) return error(res, "application_not_found", 404);
      const d = await readJson(req, 8192);
      if (!d || !["approve","reject"].includes(d.decision)) return error(res, "decision_invalid");
      const application = db.prepare("SELECT status FROM moderator_applications WHERE user_id=?").get(targetId);
      if (!application || application.status !== "pending") return error(res, "application_not_pending", 404);
      const nextRole = d.decision === "approve" ? "moderator" : "user";
      db.transaction(() => {
        db.prepare("UPDATE users SET role=? WHERE id=? AND role<>'root_admin'").run(nextRole, targetId);
        db.prepare("UPDATE moderator_applications SET status=?,reviewed_at=?,reviewed_by=? WHERE user_id=? AND status='pending'")
          .run(d.decision === "approve" ? "approved" : "rejected", now(), me.id, targetId);
      })();
      return reply(res, { ok: true, decision: d.decision });
    }

    const revokePrefix = "/v1/root/moderators/";
    const revokeSuffix = "/revoke";
    if (req.method === "POST" && path.startsWith(revokePrefix) && path.endsWith(revokeSuffix)) {
      if (me.role !== "root_admin") return error(res, "forbidden", 403);
      const targetId = path.slice(revokePrefix.length, -revokeSuffix.length);
      if (!/^[0-9a-f-]{36}$/i.test(targetId)) return error(res, "moderator_not_found", 404);
      if (targetId === me.id) return error(res, "cannot_revoke_self", 409);
      const changed = db.prepare("UPDATE users SET role='user' WHERE id=? AND role='moderator'").run(targetId);
      if (!changed.changes) return error(res, "moderator_not_found", 404);
      db.prepare("UPDATE moderator_applications SET status='rejected',reviewed_at=?,reviewed_by=? WHERE user_id=? AND status='approved'")
        .run(now(), me.id, targetId);
      return reply(res, { ok: true, role: "user" });
    }

    if (req.method === "POST" && path === "/v1/devices/register") {
      const d = await readJson(req, 8192);
      if (!d || typeof d.deviceId !== "string" ||
          !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(d.deviceId) ||
          typeof d.identityPublicKey !== "string" || typeof d.signature !== "string") {
        return error(res, "device_registration_invalid");
      }
      const decodeCanonicalBase64 = (value, maxBytes) => {
        if (!/^[A-Za-z0-9+/]+={0,2}$/.test(value) || value.length > Math.ceil(maxBytes * 4 / 3) + 4) return null;
        const decoded = Buffer.from(value, "base64");
        if (!decoded.length || decoded.length > maxBytes || decoded.toString("base64") !== value) return null;
        return decoded;
      };
      const publicKeyBytes = decodeCanonicalBase64(d.identityPublicKey, 1024);
      const signature = decodeCanonicalBase64(d.signature, 128);
      if (!publicKeyBytes || !signature || signature.length < 8) return error(res, "device_registration_invalid");
      let publicKey;
      try {
        publicKey = createPublicKey({ key: publicKeyBytes, format: "der", type: "spki" });
        if (publicKey.asymmetricKeyType !== "ec" ||
            publicKey.asymmetricKeyDetails?.namedCurve !== "prime256v1") {
          return error(res, "device_identity_curve_invalid");
        }
      } catch {
        return error(res, "device_identity_key_invalid");
      }

      const accountBytes = Buffer.from(me.id, "utf8");
      const deviceBytes = Buffer.from(d.deviceId, "utf8");
      const int32 = (n) => { const b = Buffer.alloc(4); b.writeInt32BE(n); return b; };
      const transcript = Buffer.concat([
        Buffer.from("KCH-DEVICE-REGISTRATION\0", "ascii"),
        int32(1), int32(accountBytes.length), accountBytes,
        int32(deviceBytes.length), deviceBytes,
        int32(publicKeyBytes.length), publicKeyBytes
      ]);
      const signedBytes = Buffer.concat([
        Buffer.from("KCH-DEVICE-IDENTITY-V1\0DEVICE-REGISTRATION-V1\0", "utf8"),
        transcript
      ]);
      let valid = false;
      try { valid = verifySignature("sha256", signedBytes, publicKey, signature); } catch {}
      if (!valid) return error(res, "device_registration_signature_invalid", 401);

      const fingerprint = createHash("sha256").update(publicKeyBytes).digest("hex");
      const existing = db.prepare("SELECT user_id,identity_public_key,revoked_at FROM registered_devices WHERE device_id = ?").get(d.deviceId);
      if (existing) {
        const storedIdentity = Buffer.from(existing.identity_public_key);
        if (existing.user_id !== me.id || existing.revoked_at ||
            storedIdentity.length !== publicKeyBytes.length ||
            !timingSafeEqual(storedIdentity, publicKeyBytes)) {
          return error(res, "device_identity_conflict", 409);
        }
        db.prepare("UPDATE registered_devices SET last_seen_at = ? WHERE device_id = ?").run(now(), d.deviceId);
      } else {
        db.prepare("INSERT INTO registered_devices(device_id,user_id,identity_public_key,identity_fingerprint,created_at,last_seen_at) VALUES(?,?,?,?,?,?)")
          .run(d.deviceId, me.id, publicKeyBytes, fingerprint, now(), now());
      }
      return reply(res, { ok: true, deviceId: d.deviceId, identityFingerprint: fingerprint });
    }

    const devicePrekeyMatch = path.match(/^\/v1\/devices\/([0-9a-f-]+)\/prekeys$/i);
    if (devicePrekeyMatch && req.method === "POST") {
      const deviceId = devicePrekeyMatch[1];
      const device = db.prepare("SELECT user_id,identity_public_key,revoked_at FROM registered_devices WHERE device_id = ?").get(deviceId);
      if (!device || device.user_id !== me.id || device.revoked_at) return error(res, "device_not_found", 404);
      const d = await readJson(req, 256 * 1024);
      if (!d || !d.signedPreKey || !Array.isArray(d.oneTimePreKeys) ||
          d.oneTimePreKeys.length > 100) return error(res, "prekey_publication_invalid");
      const decode = (value, max) => {
        if (typeof value !== "string" || !/^[A-Za-z0-9+/]+={0,2}$/.test(value) ||
            value.length > Math.ceil(max * 4 / 3) + 4) return null;
        const b = Buffer.from(value, "base64");
        return b.length && b.length <= max && b.toString("base64") === value ? b : null;
      };
      const int32 = n => { const b=Buffer.alloc(4); b.writeInt32BE(n); return b; };
      const int64 = n => { const b=Buffer.alloc(8); b.writeBigInt64BE(BigInt(n)); return b; };
      const str = value => { const b=Buffer.from(value,"utf8"); return Buffer.concat([int32(b.length),b]); };
      const validId = value => typeof value === "string" && /^[A-Za-z0-9._-]{1,128}$/.test(value);
      let identity;
      try {
        identity = createPublicKey({key:Buffer.from(device.identity_public_key),format:"der",type:"spki"});
        if(identity.asymmetricKeyType!=="ec" || identity.asymmetricKeyDetails?.namedCurve!=="prime256v1")
          return error(res,"device_identity_key_invalid");
      } catch { return error(res,"device_identity_key_invalid"); }
      const verifyP256 = (purpose, transcript, signature) => {
        const signed=Buffer.concat([Buffer.from("KCH-DEVICE-IDENTITY-V1\0"+purpose+"\0","utf8"),transcript]);
        return verifySignature("sha256",signed,identity,signature);
      };

      const sp=d.signedPreKey;
      if(!validId(sp.keyId) || !Number.isSafeInteger(sp.expiresAt) ||
          sp.expiresAt <= now() || sp.expiresAt > now()+90*24*60*60) return error(res,"signed_prekey_metadata_invalid");
      const spPublic=decode(sp.publicKey,1024), spSignature=decode(sp.signature,128);
      if(!spPublic||!spSignature) return error(res,"signed_prekey_encoding_invalid");
      let spKey;
      try {
        spKey=createPublicKey({key:spPublic,format:"der",type:"spki"});
        if(spKey.asymmetricKeyType!=="ec" || spKey.asymmetricKeyDetails?.namedCurve!=="prime256v1")
          return error(res,"signed_prekey_curve_invalid");
      } catch { return error(res,"signed_prekey_key_invalid"); }
      const spTranscript=Buffer.concat([
        Buffer.from("KCH-SIGNED-PREKEY\0","ascii"),int32(1),
        str(me.id),str(deviceId),str(sp.keyId),int64(sp.expiresAt),
        int32(spPublic.length),spPublic
      ]);
      let spValid=false;
      try { spValid=verifyP256("SIGNED-PREKEY-V1",spTranscript,spSignature); } catch {}
      if(!spValid) return error(res,"signed_prekey_signature_invalid",401);

      const prepared=[];
      const seen=new Set();
      for(const item of d.oneTimePreKeys) {
        if(!item || !validId(item.keyId) || seen.has(item.keyId)) return error(res,"one_time_prekey_metadata_invalid");
        seen.add(item.keyId);
        const publicBytes=decode(item.publicKey,1024), signature=decode(item.signature,128);
        if(!publicBytes||!signature) return error(res,"one_time_prekey_encoding_invalid");
        try {
          const key=createPublicKey({key:publicBytes,format:"der",type:"spki"});
          if(key.asymmetricKeyType!=="ec" || key.asymmetricKeyDetails?.namedCurve!=="prime256v1")
            return error(res,"one_time_prekey_curve_invalid");
        } catch { return error(res,"one_time_prekey_key_invalid"); }
        const transcript=Buffer.concat([
          Buffer.from("KCH-ONE-TIME-PREKEY\0","ascii"),int32(1),
          str(me.id),str(deviceId),str(item.keyId),int32(publicBytes.length),publicBytes
        ]);
        let valid=false;
        try { valid=verifyP256("ONE-TIME-PREKEY-V1",transcript,signature); } catch {}
        if(!valid) return error(res,"one_time_prekey_signature_invalid",401);
        prepared.push({keyId:item.keyId,publicBytes,signature});
      }

      const publish=db.transaction(() => {
        const existingSigned=db.prepare("SELECT public_key,signature,expires_at FROM signed_prekeys WHERE device_id=? AND key_id=?").get(deviceId,sp.keyId);
        if(existingSigned) {
          if(!Buffer.from(existingSigned.public_key).equals(spPublic) ||
              !Buffer.from(existingSigned.signature).equals(spSignature) || existingSigned.expires_at!==sp.expiresAt)
            throw new Error("signed_prekey_id_conflict");
        } else {
          db.prepare("UPDATE signed_prekeys SET is_current=0 WHERE device_id=?").run(deviceId);
          db.prepare("INSERT INTO signed_prekeys(device_id,key_id,public_key,signature,expires_at,published_at,is_current) VALUES(?,?,?,?,?,?,1)")
            .run(deviceId,sp.keyId,spPublic,spSignature,sp.expiresAt,now());
        }
        const add=db.prepare("INSERT INTO one_time_prekeys(device_id,key_id,public_key,signature,status,published_at) VALUES(?,?,?,?, 'available', ?) ON CONFLICT(device_id,key_id) DO NOTHING");
        const check=db.prepare("SELECT public_key,signature FROM one_time_prekeys WHERE device_id=? AND key_id=?");
        for(const item of prepared) {
          add.run(deviceId,item.keyId,item.publicBytes,item.signature,now());
          const existing=check.get(deviceId,item.keyId);
          if(!existing || !Buffer.from(existing.public_key).equals(item.publicBytes) ||
              !Buffer.from(existing.signature).equals(item.signature))
            throw new Error("one_time_prekey_id_conflict");
        }
      });
      try { publish(); } catch(e) {
        if(e?.message==="signed_prekey_id_conflict" || e?.message==="one_time_prekey_id_conflict")
          return error(res,"prekey_id_conflict",409);
        throw e;
      }
      const available=db.prepare("SELECT COUNT(*) AS count FROM one_time_prekeys WHERE device_id=? AND status='available'").get(deviceId).count;
      return reply(res,{ok:true,signedPreKeyId:sp.keyId,publishedOneTimePreKeys:prepared.length,availableOneTimePreKeys:available});
    }

    const prekeyBundlesMatch = path.match(/^\/v1\/conversations\/([0-9a-f-]+)\/prekeys$/i);
    if (prekeyBundlesMatch && req.method === "GET") {
      const conversationId = prekeyBundlesMatch[1];
      const targetUserId = url.searchParams.get("userId") || "";
      const allowed = db.prepare("SELECT 1 FROM conversation_members WHERE conversation_id=? AND user_id=?")
        .get(conversationId, me.id);
      const targetMember = db.prepare("SELECT 1 FROM conversation_members WHERE conversation_id=? AND user_id=?")
        .get(conversationId, targetUserId);
      if (!allowed || !targetMember || targetUserId === me.id) return error(res, "not_found", 404);
      const devices = db.prepare(`
        SELECT d.device_id, d.identity_public_key, d.identity_fingerprint,
               s.key_id AS signed_key_id, s.public_key AS signed_public_key,
               s.signature AS signed_signature, s.expires_at AS signed_expires_at
        FROM registered_devices d
        JOIN signed_prekeys s ON s.device_id=d.device_id AND s.is_current=1 AND s.expires_at>?
        WHERE d.user_id=? AND d.revoked_at IS NULL
        ORDER BY d.created_at ASC
      `).all(now(), targetUserId);
      return reply(res, {
        userId: targetUserId,
        devices: devices.map(d => ({
          deviceId: d.device_id,
          identityPublicKey: Buffer.from(d.identity_public_key).toString("base64"),
          identityFingerprint: d.identity_fingerprint,
          signedPreKey: {
            keyId: d.signed_key_id,
            publicKey: Buffer.from(d.signed_public_key).toString("base64"),
            signature: Buffer.from(d.signed_signature).toString("base64"),
            expiresAt: d.signed_expires_at
          },
          availableOneTimePreKeys: db.prepare("SELECT COUNT(*) AS count FROM one_time_prekeys WHERE device_id=? AND status='available'").get(d.device_id).count
        }))
      });
    }

    const prekeyClaimMatch = path.match(/^\/v1\/conversations\/([0-9a-f-]+)\/prekeys\/claim$/i);
    if (prekeyClaimMatch && req.method === "POST") {
      const conversationId = prekeyClaimMatch[1];
      const d = await readJson(req, 8192);
      if (!d || typeof d.targetUserId !== "string" ||
          typeof d.targetDeviceId !== "string" ||
          typeof d.claimantDeviceId !== "string" ||
          typeof d.requestId !== "string" ||
          !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(d.requestId)) {
        return error(res, "prekey_claim_invalid");
      }
      const callerDevice = db.prepare("SELECT device_id FROM registered_devices WHERE device_id=? AND user_id=? AND revoked_at IS NULL")
        .get(d.claimantDeviceId, me.id);
      const targetDevice = db.prepare("SELECT device_id FROM registered_devices WHERE device_id=? AND user_id=? AND revoked_at IS NULL")
        .get(d.targetDeviceId, d.targetUserId);
      const callerMember = db.prepare("SELECT 1 FROM conversation_members WHERE conversation_id=? AND user_id=?")
        .get(conversationId, me.id);
      const targetMember = db.prepare("SELECT 1 FROM conversation_members WHERE conversation_id=? AND user_id=?")
        .get(conversationId, d.targetUserId);
      if (!callerDevice || !targetDevice || !callerMember || !targetMember || d.targetUserId===me.id) {
        return error(res, "not_found", 404);
      }

      const claim = db.transaction(() => {
        const previous = db.prepare("SELECT * FROM prekey_claims WHERE request_id=?").get(d.requestId);
        if (previous) {
          if (previous.claimant_user_id!==me.id ||
              previous.claimant_device_id!==d.claimantDeviceId ||
              previous.conversation_id!==conversationId ||
              previous.target_user_id!==d.targetUserId ||
              previous.target_device_id!==d.targetDeviceId) {
            return { conflict: true };
          }
          const priorKey = previous.one_time_key_id
            ? db.prepare("SELECT key_id,public_key,signature FROM one_time_prekeys WHERE device_id=? AND key_id=? AND status='claimed'")
                .get(d.targetDeviceId, previous.one_time_key_id)
            : null;
          const signed = db.prepare("SELECT key_id,public_key,signature,expires_at FROM signed_prekeys WHERE device_id=? AND key_id=?")
            .get(d.targetDeviceId, previous.signed_key_id);
          return { replay: true, signed, oneTime: priorKey || null };
        }
        const signed = db.prepare("SELECT key_id,public_key,signature,expires_at FROM signed_prekeys WHERE device_id=? AND is_current=1 AND expires_at>?")
          .get(d.targetDeviceId, now());
        if (!signed) return { missing: true };
        const oneTime = db.prepare("SELECT key_id,public_key,signature FROM one_time_prekeys WHERE device_id=? AND status='available' ORDER BY published_at,key_id LIMIT 1")
          .get(d.targetDeviceId);
        if (oneTime) {
          const changed = db.prepare("UPDATE one_time_prekeys SET status='claimed',claimed_at=? WHERE device_id=? AND key_id=? AND status='available'")
            .run(now(), d.targetDeviceId, oneTime.key_id);
          if (changed.changes!==1) throw new Error("prekey_claim_race");
        }
        db.prepare("INSERT INTO prekey_claims(request_id,claimant_user_id,claimant_device_id,conversation_id,target_user_id,target_device_id,signed_key_id,one_time_key_id,created_at) VALUES(?,?,?,?,?,?,?,?,?)")
          .run(d.requestId,me.id,d.claimantDeviceId,conversationId,d.targetUserId,d.targetDeviceId,signed.key_id,oneTime?.key_id||null,now());
        return { signed, oneTime: oneTime || null };
      });
      let result;
      try { result=claim(); } catch(e) {
        if(e?.message==="prekey_claim_race") return error(res,"prekey_claim_retry",409);
        throw e;
      }
      if(result.conflict) return error(res,"prekey_request_id_conflict",409);
      if(result.missing) return error(res,"signed_prekey_unavailable",404);
      if(!result.signed) return error(res,"signed_prekey_unavailable",404);
      return reply(res,{
        ok:true,
        replay:!!result.replay,
        targetUserId:d.targetUserId,
        targetDeviceId:d.targetDeviceId,
        signedPreKey:{
          keyId:result.signed.key_id,
          publicKey:Buffer.from(result.signed.public_key).toString("base64"),
          signature:Buffer.from(result.signed.signature).toString("base64"),
          expiresAt:result.signed.expires_at
        },
        oneTimePreKey:result.oneTime?{
          keyId:result.oneTime.key_id,
          publicKey:Buffer.from(result.oneTime.public_key).toString("base64"),
          signature:Buffer.from(result.oneTime.signature).toString("base64")
        }:null
      });
    }

    if (req.method === "GET" && path === "/v1/me") {
      return reply(res, { id: me.id, username: me.username, displayName: me.display_name, avatarCiphertext: me.avatar_ciphertext || "", avatarMime: me.avatar_mime || "", avatarVersion: me.avatar_version || 0, avatarUpdatedAt: me.avatar_updated_at || null });
    }

    if (req.method === "POST" && path === "/v1/me/profile") {
      const d = await readJson(req, 7 * 1024 * 1024);
      if (!d || typeof d !== "object") return error(res, "invalid_profile");
      let username = me.username;
      let displayName = me.display_name;
      if (d.username !== undefined) {
        if (typeof d.username !== "string" || d.username.length < 4 || d.username.length > 24 || !/^[A-Za-z0-9_]+$/.test(d.username)) {
          return error(res, "username_invalid");
        }
        username = d.username.toLowerCase();
        const exists = db.prepare("SELECT id FROM users WHERE username = ? AND id <> ?").get(username, me.id);
        if (exists) return error(res, "username_taken", 409);
      }
      if (d.displayName !== undefined) {
        if (typeof d.displayName !== "string" || !d.displayName.trim() || d.displayName.trim().length > 32) {
          return error(res, "display_name_invalid");
        }
        displayName = d.displayName.trim();
      }
      if (d.avatar !== undefined) return error(res, "plaintext_avatar_disabled");
      let avatarCiphertext = me.avatar_ciphertext || "";
      let avatarMime = me.avatar_mime || "";
      let avatarVersion = me.avatar_version || 0;
      let avatarUpdatedAt = me.avatar_updated_at || null;
      if (d.avatarCiphertext !== undefined) {
        if (typeof d.avatarCiphertext !== "string") return error(res, "avatar_ciphertext_invalid");
        if (d.avatarCiphertext.length > 7 * 1024 * 1024) return error(res, "avatar_too_large", 413);
        const raw = Buffer.from(d.avatarCiphertext, "base64");
        if (raw.length > 5 * 1024 * 1024 + 64 || raw.length < 28) return error(res, "avatar_ciphertext_invalid");
        if (!["image/jpeg", "image/png", "image/webp"].includes(d.avatarMime)) return error(res, "avatar_mime_invalid");
        avatarCiphertext = d.avatarCiphertext;
        avatarMime = d.avatarMime;
        avatarVersion += 1;
        avatarUpdatedAt = now();
      }
      if (d.clearAvatar === true) {
        avatarCiphertext = "";
        avatarMime = "";
        avatarVersion += 1;
        avatarUpdatedAt = now();
      }
      db.prepare("UPDATE users SET username = ?, display_name = ?, avatar_ciphertext = ?, avatar_mime = ?, avatar_version = ?, avatar_updated_at = ?, avatar_data = NULL WHERE id = ?")
        .run(username, displayName, avatarCiphertext || null, avatarMime || null, avatarVersion, avatarUpdatedAt, me.id);
      if (avatarVersion !== (me.avatar_version || 0)) {
        db.prepare("DELETE FROM avatar_key_envelopes WHERE owner_user_id = ?").run(me.id);
        db.prepare("DELETE FROM avatar_key_device_envelopes WHERE owner_user_id = ?").run(me.id);
      }
      checkpointStorage();
      return reply(res, { id: me.id, username, displayName, avatarCiphertext, avatarMime, avatarVersion, avatarUpdatedAt });
    }

    const avatarKeyMatch = path.match(/^\/v1\/me\/avatar-keys\/([0-9a-f-]+)\/([0-9a-f-]+)$/i);
    if (avatarKeyMatch && req.method === "POST") {
      const recipientId = avatarKeyMatch[1];
      const recipientDeviceId = avatarKeyMatch[2];
      if (recipientId === me.id) return error(res, "invalid_avatar_recipient");
      const shared = db.prepare("SELECT 1 FROM conversation_members a JOIN conversation_members b ON a.conversation_id = b.conversation_id WHERE a.user_id = ? AND b.user_id = ? LIMIT 1")
        .get(me.id, recipientId);
      const recipientDevice = db.prepare("SELECT device_id FROM registered_devices WHERE device_id = ? AND user_id = ? AND revoked_at IS NULL")
        .get(recipientDeviceId, recipientId);
      if (!shared || !recipientDevice) return error(res, "not_found", 404);
      const d = await readJson(req, 20000);
      if (!d || typeof d.envelopeCiphertext !== "string" || d.envelopeCiphertext.length < 16 || d.envelopeCiphertext.length > 12000) {
        return error(res, "avatar_key_envelope_invalid");
      }
      const current = db.prepare("SELECT avatar_version, avatar_ciphertext FROM users WHERE id = ?").get(me.id);
      if (!current?.avatar_ciphertext || d.avatarVersion !== current.avatar_version) return error(res, "avatar_version_mismatch", 409);
      db.prepare("INSERT INTO avatar_key_device_envelopes(owner_user_id,recipient_user_id,recipient_device_id,avatar_version,envelope_ciphertext,created_at) VALUES(?,?,?,?,?,?) ON CONFLICT(owner_user_id,recipient_user_id,recipient_device_id,avatar_version) DO UPDATE SET envelope_ciphertext = excluded.envelope_ciphertext, created_at = excluded.created_at")
        .run(me.id, recipientId, recipientDeviceId, current.avatar_version, d.envelopeCiphertext, now());
      return reply(res, { ok: true, avatarVersion: current.avatar_version, recipientDeviceId });
    }

    const profileMatch = path.match(/^\/v1\/users\/([0-9a-f-]+)\/profile$/i);
    if (profileMatch && req.method === "GET") {
      const ownerId = profileMatch[1];
      const deviceId = url.searchParams.get("deviceId") || "";
      const ownDevice = db.prepare("SELECT device_id FROM registered_devices WHERE device_id = ? AND user_id = ? AND revoked_at IS NULL")
        .get(deviceId, me.id);
      const shared = db.prepare("SELECT 1 FROM conversation_members a JOIN conversation_members b ON a.conversation_id = b.conversation_id WHERE a.user_id = ? AND b.user_id = ? LIMIT 1")
        .get(me.id, ownerId);
      if (!shared || !ownDevice) return error(res, "not_found", 404);
      const profile = db.prepare("SELECT id,username,display_name,avatar_ciphertext,avatar_mime,avatar_version,avatar_updated_at FROM users WHERE id = ? AND disabled_at IS NULL")
        .get(ownerId);
      if (!profile) return error(res, "not_found", 404);
      const key = db.prepare("SELECT envelope_ciphertext FROM avatar_key_device_envelopes WHERE owner_user_id = ? AND recipient_user_id = ? AND recipient_device_id = ? AND avatar_version = ?")
        .get(ownerId, me.id, deviceId, profile.avatar_version);
      return reply(res, {
        id: profile.id, username: profile.username, displayName: profile.display_name,
        avatarCiphertext: profile.avatar_ciphertext || "", avatarMime: profile.avatar_mime || "",
        avatarVersion: profile.avatar_version || 0, avatarUpdatedAt: profile.avatar_updated_at || null,
        avatarKeyEnvelope: key?.envelope_ciphertext || ""
      });
    }

    if (req.method === "GET" && path === "/v1/users/search") {
      const query = (url.searchParams.get("q") || "").trim().replace(/^@/, "").toLowerCase();
      if (query.length < 2 || query.length > 24 || !/^[a-z0-9_]+$/.test(query)) {
        return error(res, "search_query_invalid");
      }
      const rows = db.prepare("SELECT id,username,display_name FROM users WHERE disabled_at IS NULL AND username LIKE ? AND id <> ? ORDER BY username LIMIT 20")
        .all("%" + query + "%", me.id);
      return reply(res, { users: rows });
    }

    if (req.method === "GET" && path === "/v1/conversations") {
      const rows = db.prepare(`
        SELECT c.id,c.kind,
          CASE
            WHEN c.kind = 'direct' AND
              (SELECT COUNT(*) FROM conversation_members x WHERE x.conversation_id = c.id) = 1
              THEN 'Старое Избранное'
            WHEN c.kind = 'direct' THEN
              (SELECT '@' || u.username FROM conversation_members x
               JOIN users u ON u.id = x.user_id
               WHERE x.conversation_id = c.id AND x.user_id <> m.user_id LIMIT 1)
            ELSE c.title
          END AS title,
          c.created_at,m.role
        FROM conversation_members m JOIN conversations c ON c.id = m.conversation_id
        WHERE m.user_id = ? ORDER BY c.created_at DESC
      `).all(me.id);
      return reply(res, { conversations: rows });
    }

    if (req.method === "POST" && path === "/v1/conversations") {
      const d = await readJson(req);
      if (!d || !["direct", "group", "channel"].includes(d.kind)) return error(res, "invalid_kind");
      const raw = Array.isArray(d.members) ? d.members.filter(x => typeof x === "string").slice(0, 49) : [];
      const members = [...new Set([me.id, ...raw])];
      const selfChat = d.self === true && d.kind === "direct";
      if (selfChat) {
        const existing = db.prepare(`
          SELECT c.id FROM conversations c
          JOIN conversation_members m ON m.conversation_id = c.id
          WHERE c.kind = 'direct' AND m.user_id = ?
          GROUP BY c.id HAVING COUNT(*) = 1 LIMIT 1
        `).get(me.id);
        if (existing) return reply(res, { id: existing.id, kind: "direct", title: "Избранное", existing: true });
        members.splice(0, members.length, me.id);
      } else if (d.kind === "direct" && members.length !== 2) return error(res, "direct_chat_requires_two_members");
      if (d.kind === "direct" && !selfChat) {
        const otherId = members.find(id => id !== me.id);
        const existing = db.prepare(`
          SELECT c.id FROM conversations c
          JOIN conversation_members a ON a.conversation_id = c.id AND a.user_id = ?
          JOIN conversation_members b ON b.conversation_id = c.id AND b.user_id = ?
          WHERE c.kind = 'direct'
            AND (SELECT COUNT(*) FROM conversation_members x WHERE x.conversation_id = c.id) = 2
          LIMIT 1
        `).get(me.id, otherId);
        if (existing) return reply(res, { id: existing.id, kind: "direct", title: null, existing: true });
      }
      const placeholders = members.map(() => "?").join(",");
      const found = db.prepare(`SELECT id FROM users WHERE disabled_at IS NULL AND id IN (${placeholders})`).all(...members);
      if (found.length !== members.length) return error(res, "unknown_member", 404);
      const id = randomUUID();
      const title = typeof d.title === "string" ? d.title.slice(0, 80) : null;
      const create = db.transaction(() => {
        db.prepare("INSERT INTO conversations(id,kind,title,owner_user_id,created_at) VALUES(?,?,?,?,?)")
          .run(id, d.kind, title, me.id, now());
        const add = db.prepare("INSERT INTO conversation_members(conversation_id,user_id,role,joined_at) VALUES(?,?,?,?)");
        for (const uid of members) add.run(id, uid, uid === me.id ? "owner" : "member", now());
      });
      create();
      return reply(res, { id, kind: d.kind, title }, 201);
    }

    const conversationDeleteMatch = path.match(/^\/v1\/conversations\/([0-9a-f-]+)$/i);
    if (conversationDeleteMatch && req.method === "DELETE") {
      const conversationId = conversationDeleteMatch[1];
      const conversation = db.prepare("SELECT owner_user_id FROM conversations WHERE id = ?")
        .get(conversationId);
      const member = db.prepare("SELECT role FROM conversation_members WHERE conversation_id = ? AND user_id = ?")
        .get(conversationId, me.id);
      if (!conversation || !member) return error(res, "not_found", 404);
      const leave = db.transaction(() => {
        db.prepare("DELETE FROM conversation_members WHERE conversation_id = ? AND user_id = ?")
          .run(conversationId, me.id);
        const nextOwner = conversation.owner_user_id === me.id
          ? db.prepare("SELECT user_id FROM conversation_members WHERE conversation_id = ? ORDER BY joined_at, user_id LIMIT 1")
              .get(conversationId)
          : null;
        const remaining = db.prepare("SELECT COUNT(*) AS count FROM conversation_members WHERE conversation_id = ?")
          .get(conversationId).count;
        if (remaining === 0) {
          db.prepare("DELETE FROM conversations WHERE id = ?").run(conversationId);
          return { deleted: true, remainingMembers: 0 };
        }
        if (nextOwner) {
          db.prepare("UPDATE conversations SET owner_user_id = ? WHERE id = ?")
            .run(nextOwner.user_id, conversationId);
          db.prepare("UPDATE conversation_members SET role = 'owner' WHERE conversation_id = ? AND user_id = ?")
            .run(conversationId, nextOwner.user_id);
        }
        return { deleted: false, remainingMembers: remaining };
      });
      const result = leave();
      checkpointStorage();
      return reply(res, { ok: true, conversationId, removedForCurrentUser: true,
        conversationDeleted: result.deleted, remainingMembers: result.remainingMembers });
    }

    const conversationMembersMatch = path.match(/^\/v1\/conversations\/([0-9a-f-]+)\/members$/i);
    if (conversationMembersMatch && req.method === "GET") {
      const conversationId = conversationMembersMatch[1];
      const member = db.prepare("SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ?")
        .get(conversationId, me.id);
      if (!member) return error(res, "not_found", 404);
      const rows = db.prepare(`
        SELECT u.id AS userId,u.username,u.display_name AS displayName,m.role
        FROM conversation_members m JOIN users u ON u.id=m.user_id
        WHERE m.conversation_id=? AND u.disabled_at IS NULL
        ORDER BY m.joined_at,u.username
      `).all(conversationId);
      return reply(res, { conversationId, members: rows });
    }

    const match = path.match(/^\/v1\/conversations\/([0-9a-f-]+)\/messages(?:\/([0-9a-f-]+))?$/i);
    if (match) {
      const conversationId = match[1];
      const messageId = match[2] || null;
      const member = db.prepare("SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ?")
        .get(conversationId, me.id);
      if (!member) return error(res, "not_found", 404);
      if (req.method === "GET" && !messageId) {
        const rows = db.prepare("SELECT id,sender_user_id,ciphertext,created_at FROM messages WHERE conversation_id = ? ORDER BY created_at DESC LIMIT 100")
          .all(conversationId).reverse();
        return reply(res, { messages: rows });
      }
      if (req.method === "DELETE" && messageId) {
        const message = db.prepare("SELECT id,sender_user_id FROM messages WHERE id = ? AND conversation_id = ?")
          .get(messageId, conversationId);
        if (!message) return error(res, "message_not_found", 404);
        if (message.sender_user_id !== me.id) return error(res, "delete_forbidden", 403);
        db.prepare("DELETE FROM messages WHERE id = ? AND conversation_id = ?").run(messageId, conversationId);
        checkpointStorage();
        return reply(res, { ok: true, deleted: messageId });
      }
      if (req.method === "POST" && !messageId) {
        const d = await readJson(req, 65536);
        if (!d || typeof d.ciphertext !== "string" || d.ciphertext.length < 16 || d.ciphertext.length > 20000 ||
            typeof d.clientMessageId !== "string" ||
            !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(d.clientMessageId)) {
          return error(res, "ciphertext_or_client_id_invalid");
        }
        const existing = db.prepare("SELECT id,created_at AS createdAt FROM messages WHERE conversation_id=? AND sender_user_id=? AND client_message_id=?")
          .get(conversationId, me.id, d.clientMessageId);
        if (existing) return reply(res, { ...existing, duplicate: true });
        const id = randomUUID();
        const createdAt = now();
        db.prepare("INSERT INTO messages(id,conversation_id,sender_user_id,ciphertext,created_at,client_message_id) VALUES(?,?,?,?,?,?)")
          .run(id, conversationId, me.id, d.ciphertext, createdAt, d.clientMessageId);
        return reply(res, { id, createdAt, duplicate: false }, 201);
      }
    }
    return error(res, "not_found", 404);
  } catch (e) {
    if (e?.message === "body_too_large") return error(res, "request_too_large", 413);
    console.error("KCH API error:", e);
    return error(res, "server_error", 500);
  }
});

// Expired authentication sessions are pruned; chat history is retained until explicitly deleted.
const cleanupTimer = setInterval(() => {
  try {
    db.prepare("DELETE FROM sessions WHERE expires_at <= ?").run(now());
    checkpointStorage();
  } catch (e) {
    console.warn("KCH scheduled cleanup deferred:", e?.message || e);
  }
}, 6 * 60 * 60 * 1000);
cleanupTimer.unref();

const port = Number(process.env.PORT || 3000);
server.listen(port, "0.0.0.0", () => {
  console.log("K.C.H. API listening on 0.0.0.0:" + port + "; database: " + DB_PATH);
});
