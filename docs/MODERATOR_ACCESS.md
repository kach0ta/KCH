# K.C.H. Moderator access

## Roles

- `user`: ordinary K.C.H. account; may submit a moderator application.
- `moderator`: may use moderation tools when those tools are enabled. Cannot approve applications, appoint moderators, or revoke moderator roles.
- `root_admin`: can review moderator applications, approve or reject them, and revoke moderator roles. There is no self-service route to obtain this role.

All role checks are performed by the API using the authenticated account. Hiding controls in the Android client is not an authorization boundary.

## First Root Admin setup

1. Create the intended owner account in the normal K.C.H. app. Do not publish or share its password.
2. Generate a one-time secret locally in Termux: `openssl rand -hex 32`.
3. Add the result to the Netrun service environment as `KCH_ROOT_BOOTSTRAP_TOKEN` and deploy the backend containing the bootstrap endpoint.
4. While authenticated as the intended owner account, send `POST /v1/root/bootstrap` with `Authorization: Bearer <KCH session token>` and JSON body `{ "token": "<one-time secret>" }`. The future Moderator app will provide this setup flow; until then this is an API-only bootstrap step.
5. On success, immediately remove `KCH_ROOT_BOOTSTRAP_TOKEN` from the Netrun environment and redeploy. The database also permanently records that bootstrap was consumed, so the endpoint cannot create a second root admin.

The bootstrap secret must be at least 32 characters, must be kept private, and must not be committed to GitHub or placed in the Android source. The first authenticated account to successfully claim the one-time secret becomes `root_admin`; therefore configure the secret only when ready to claim it and remove it immediately after success.

## API foundation

- `GET /v1/moderation/status`: returns the current account role and its application status.
- `POST /v1/moderation/applications`: submits a 20-2000 character application reason.
- `POST /v1/root/bootstrap`: one-time root claim using the Netrun environment secret.
- `GET /v1/root/moderator-applications`: root-admin-only pending applications list.
- `POST /v1/root/moderator-applications/<userId>/decision`: root-admin-only `{ "decision": "approve" | "reject" }`.
- `POST /v1/root/moderators/<userId>/revoke`: root-admin-only moderator role revocation.

These endpoints are backend foundations. They do not mean the separate Android Moderator interface is already implemented or deployed.