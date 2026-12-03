# K.C.H. end-to-end encryption implementation plan

## Security boundary

The API and database are untrusted storage and transport. They may see account identifiers, routing metadata, ciphertext sizes and timing. They must never receive message plaintext, blob plaintext, content keys, private identity keys, or unwrapped avatar keys.

The existing Aes256Gcm helper protects one installation's session token with Android Keystore. It is not user-to-user encryption. Message fields named ciphertext are not proof that their contents are encrypted.

## Project constraints

- No libsignal dependency and no third-party cryptography library in the current prototype.
- Use Android/JCA cryptographic providers available on the app's API 23 baseline.
- Keep private identity and session keys on user devices; the server stores public key material and opaque ciphertext only.
- No cloud backup or cloud restore of chat history.
- Do not silently fall back to plaintext if encryption setup or decryption fails.
- Do not describe the app as E2EE until the full protocol is implemented, tested and independently reviewed.

A custom protocol is substantially harder to secure than using a maintained, audited implementation. Passing primitive tests does not make a custom protocol equivalent to Signal. If we cannot implement and independently review the protocol correctly, the safe choice is not to ship custom E2EE.

## Current cryptographic building blocks

The app targets Android API 23. The first compatibility prototype uses:
- ECDH over NIST P-256 (secp256r1);
- HKDF-SHA-256 (RFC 5869);
- AES-256-GCM for blob encryption.

CryptoPrimitives.java currently provides ephemeral P-256 key generation, X.509 public-key encoding/decoding, ECDH and HKDF-SHA-256. DeviceIdentity.java adds a per-installation P-256 ECDSA signing identity backed by Android Keystore, with public-key export, domain-separated signatures, signature verification and SHA-256 fingerprints. EncryptedBlob.java provides a versioned AES-GCM envelope with a random 96-bit nonce, 128-bit authentication tag and context-bound AAD.

The standalone JVM tests were run by the project owner in Termux and passed:
- RFC 5869 HKDF test case 1;
- ECDH shared-key agreement;
- P-256 public-key encode/decode;
- rejection of a non-P-256 curve.

These are primitive-level tests only. They do not validate a session protocol, identity authentication, replay protection, ratcheting, multi-device behavior or group security.

## Protocol design required before live messaging

The following is a design target, not implemented functionality.

### Device identity and trust

- Each installation generates its own long-term identity key pair.
- The private identity key is protected by Android Keystore and is never uploaded.
- The server stores only the public identity key and its version.
- Each device has a visible identity fingerprint. Contacts must be able to compare/verify it; an unverified server-provided key is vulnerable to server substitution.
- Each device is a separate cryptographic endpoint. Adding or removing a device must be an explicit, visible account event.

The exact signing algorithm and Android Keystore compatibility must be validated on the minimum supported Android version before committing to a wire format.

### Asynchronous session setup

A future session setup needs:
- a device identity key;
- a signed prekey authenticated by that identity;
- a bounded pool of one-time prekeys;
- server endpoints that publish and consume public prekeys without ever receiving private keys;
- signatures and transcript binding that cover protocol version, sender device, recipient device, public keys and relevant context;
- replay protection, duplicate-request handling and prekey replenishment.

The exact handshake transcript, key schedule, failure handling and test vectors must be specified before implementation. Never trust an uploaded prekey merely because it came from the API.


### Device registration proof prototype

`DeviceRegistrationProof.java` creates a domain-separated identity signature over a canonical, length-prefixed transcript binding protocol version, authenticated account ID, stable device ID and exact encoded identity public-key bytes. The proof is intended for a future authenticated device-registration endpoint. Its local diagnostic checks valid signatures, device-ID substitution and a foreign identity key.

This is not server registration: no device ID is persisted or registered by the app yet, and the API does not yet expose device/prekey endpoints. The server must derive the account ID from the authenticated session rather than trusting a client-supplied account ID, reproduce the transcript exactly, validate P-256 key encoding and verify the signature before storing the device.

### Signed prekey bundle primitive (prototype)

`SignedPreKeyBundle.java` adds an isolated building block for asynchronous session setup:
- a P-256 public prekey is encoded in X.509 form;
- a canonical, length-prefixed transcript binds protocol version, account ID, device ID, key ID, expiry and the exact public-key bytes;
- the device identity key signs that transcript with the dedicated `SIGNED-PREKEY-V1` purpose;
- verification checks expiry, P-256 encoding and the signature against a caller-supplied trusted identity public key.

This does **not** provide a usable asynchronous handshake. The matching private prekey is not persisted by this class, the server has no prekey publication/consumption endpoints, no one-time prekeys are implemented, and identity trust still requires fingerprint verification. Do not upload or rely on these bundles in live chats yet. Before use, the API must enforce uniqueness, expiry, replacement and atomic one-time-prekey consumption.


### Local signed-prekey persistence prototype

`LocalPreKeyStore.java` now creates or reloads one P-256 signed prekey per caller-supplied key ID. The private PKCS#8 bytes are encrypted with the device-local AES-GCM key held by Android Keystore, with associated data binding the account ID, device ID, key ID, expiry and public key. The encrypted record is committed to private app storage; a reused key ID with changed metadata is rejected rather than silently overwritten. The class verifies the stored identity signature and checks that the restored private/public key pair matches.

Limitations: for API 23 compatibility this prototype generates the ECDH pair in app process memory and encrypts its private encoding at rest; it is not a non-exportable hardware-backed ECDH key. Key bytes necessarily exist briefly in process memory when loaded. There is no secure deletion guarantee for flash storage, no rotation scheduler, no server publication, and no one-time-prekey pool. Do not use this as a production session protocol.

The Settings diagnostic uses a dedicated local-only test key ID and a far-future expiry so repeated tests verify persistence rather than generating a new key each time. It does not publish this test key.


### Asynchronous/offline delivery design draft

See [E2EE_ASYNC_PROTOCOL_DRAFT.md](E2EE_ASYNC_PROTOCOL_DRAFT.md). It defines the intended multi-device model, public/private key boundary, device registration and prekey API contracts, atomic one-time-prekey claims with idempotent retries, offline ciphertext queuing, revocation, and security gates.

This is a design document only. Device registration, one-time-prekey generation, publication, atomic server claims, handshake and offline message delivery are still not implemented. The recipient must have published a valid signed prekey before going offline; if no valid bundle is available, the sender must not fall back to plaintext.

### Per-message protection

A live messaging protocol still needs a reviewed state machine for:
- sending and receiving chain keys;
- message counters and skipped-message limits;
- authenticated associated data binding conversation, sender device, message type and protocol version;
- replay and out-of-order handling;
- ratchet key rotation and deletion of obsolete secrets;
- session reset and identity-key-change handling;
- concurrent sends and crash-safe state persistence.

Do not improvise a Double Ratchet implementation directly inside the message UI. First write the state-machine specification and deterministic test vectors, then implement it as an isolated module with tamper, replay, reordering, restart and interoperability tests.

### Groups and channels

Group and channel encryption requires explicit membership epochs and key rotation. When a member is removed, future content must use a new key that is not available to that member. Device additions/removals, role changes, channel membership changes and message history access all need defined behavior. A single shared group key that never rotates is not acceptable.

### Avatars and attachments

- Encrypt each image/file on the sender's device with a fresh random content key using AES-256-GCM.
- Upload ciphertext only.
- Distribute the content key to each authorized device only through an authenticated E2EE session.
- Bind stable object metadata (object type, owner/conversation, version) as authenticated context.
- On replacement or membership changes, update key envelopes and access policy.
- Never upload a raw content key or plaintext thumbnail.
- The server may store ciphertext, version, size and non-secret MIME hints, but cannot decrypt or generate plaintext previews.

EncryptedBlob.java is only the local encryption primitive. Key distribution and recipient authorization are not implemented.

## Data and recovery implications

The server can still observe account identifiers, conversation membership, timestamps, message sizes and network metadata. E2EE does not hide this routing metadata.

There is no cloud chat-history restore. If a user loses every device holding the relevant private keys, old encrypted history and blob keys may become permanently inaccessible. Account password reset must not silently recreate old cryptographic identity or pretend to recover old messages. Any future encrypted export/recovery feature requires a separate explicit design and user-controlled secret.

See DATA_RETENTION.md for server-side deletion behavior and its limitations.

## Rollout order

1. Freeze protocol requirements, threat model, key lifecycle, identity verification UX and versioned wire format.
2. Run the Settings device-identity diagnostic on a real Android device; then validate Android Keystore key-generation/signature capabilities on the minimum supported API and add automated device identity storage tests.
3. Specify the asynchronous handshake in detail; publish only public identity/prekey material on the server.
4. Implement the handshake as an isolated module with deterministic test vectors, signature/tamper/replay tests and independent review.
5. Specify and implement the per-message ratchet and crash-safe state persistence; test reordering, replay, skipped messages, restarts and key changes.
6. Integrate encrypted direct messages. Fail closed: never send plaintext when crypto is unavailable.
7. Integrate encrypted avatars and attachments with per-object keys and authenticated recipient envelopes.
8. Add group/channel membership epochs and key rotation.
9. Perform independent security review and only then consider enabling E2EE for real users.

## Current implementation status

Implemented in this branch:
- AES-256-GCM binary blob primitive;
- P-256 ECDH and HKDF-SHA-256 platform primitives;
- local P-256 ECDSA device identity key generation/signing through Android Keystore;
- canonical identity-signed P-256 prekey bundle creation and verification;
- experimental local signed-prekey persistence, with private key material encrypted at rest using the device-local Android Keystore AES-GCM key;
- Settings diagnostics for device identity, signed-prekey tamper/expiry checks and local prekey persistence; these must be run on a real device and are not substitutes for protocol tests;
- standalone primitive self-tests, successfully run in the owner's Termux environment;
- server-side groundwork for opaque encrypted avatar ciphertext and recipient key-envelope records;
- data-retention documentation and legacy plaintext-avatar rejection.

Not implemented:
- contact identity verification UX or a trusted key directory;
- signed/one-time prekeys or handshake endpoints;
- authenticated sessions or a message ratchet;
- encrypted chat UI or message send/receive integration;
- avatar key wrapping/unwrapping in the client;
- encrypted attachment upload/download;
- group/channel key management.

**K.C.H. is not currently an end-to-end encrypted messenger. Do not use this build for sensitive communications.**


## Implementation status update — 2026-12-03

The following items are now wired in the `feature/e2ee-foundation` branch. This update supersedes older status statements above where they say that device registration, prekey APIs, or encrypted direct-message integration are not implemented.

### Implemented in code

- Authenticated device registration with a device identity proof.
- Publication of signed P-256 prekeys and a bounded pool of identity-signed one-time prekeys.
- Atomic server-side one-time-prekey claims with idempotent request IDs.
- Device fingerprint display and manual trust pinning. A changed fingerprint is shown as a security warning.
- Direct-message encryption to each trusted recipient device using a fresh ephemeral P-256 ECDH key, HKDF-SHA-256, AES-256-GCM, and a sender-device signature.
- Incoming direct-message decryption only for the current device's matching one-time prekey. After successful decryption, plaintext is cached locally under Android Keystore encryption and the consumed one-time private key is retired.
- Crash/network retry support for message submission through a persisted client message ID and server-side deduplication.
- Direct-message history retrieval and manual refresh. The server stores only the serialized encrypted envelope packet.
- Avatar image encryption with a random content key. The content key is wrapped separately for each trusted recipient device and stored by the server as an opaque envelope. A recipient decrypts the envelope with its local signed prekey and then decrypts the avatar image.
- An on-device envelope self-test covering successful round-trip, tampered ciphertext, wrong routing context, and wrong recipient private key.

### Explicit limitations

- This is a custom per-message envelope protocol, **not** a complete Signal protocol. It does not implement X3DH, Double Ratchet, post-compromise security, robust out-of-order delivery, or a complete replay-resistant session state machine.
- Direct messaging is enabled only for 1:1 conversations. Group and channel message encryption is not enabled.
- Messages are limited to 2,500 UTF-8 bytes and at most three recipient devices per direct conversation under the current server ciphertext-size limit.
- The sender's current installation caches its own outgoing plaintext locally. Other installations belonging to the same sender do not receive a self-copy; there is no cloud history restore.
- The local decrypted-message cache is bounded to the most recent 100 messages. Losing app data or the Android Keystore key can make uncached history inaccessible.
- Avatar key envelopes currently use the recipient's signed prekey rather than a one-time prekey. Avatar key sharing is attempted when a conversation's device list is refreshed, and only for recipient devices whose fingerprints have been pinned.
- Avatar and message transport metadata (account/device IDs, membership, timing and ciphertext size) remains visible to the server.
- Photos/files other than profile avatars, group sender keys, read receipts, edits, replies, and deletion synchronization are not part of this implementation.

### Verification state

The code includes an on-device E2EE envelope self-test in Settings → Проверка устройства. It has **not yet been run against a freshly built APK in this work session**. The latest Android changes have not been compiled or tested on two real accounts. The backend changes have not been deployed to Netrun from this branch. Do not describe this build as independently audited or production-ready.
