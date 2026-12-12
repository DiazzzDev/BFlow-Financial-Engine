# ADR-0013: HttpOnly refresh session for the BFlow web client

- **Status:** Proposed in code; requires backend and frontend deployment together
- **Date:** 2026-12-12
- **Related:** ADR-0001 (Cognito), ADR-0009 (MCP authorization boundary)

## Context

The web frontend previously persisted Cognito access, ID, and refresh tokens in
`localStorage`. Any same-origin script could read and exfiltrate the long-lived
refresh token. The Spring API is already a stateless Cognito resource server,
and `bflow-mcp` is a separate OAuth client with its own app client and
audience-bound access token.

## Decision

- The browser sends the freshly issued access token and ID token plus the opaque
  refresh token to `POST /api/v1/auth/session`. The API validates access-token
  type, ID-token audience/type, subject equality, and calls Cognito's
  `GetTokensFromRefreshToken` once to bind the opaque refresh token to the
  authenticated subject.
- The API stores the refresh token in a host-only `Secure; HttpOnly;
  SameSite=Lax` cookie scoped to `/api/v1/auth/session`. Its Max-Age follows
  the deployed web app client's five-day refresh-token validity.
- Short-lived access and ID token cookies are HttpOnly and scoped only to
  `/api/v1/auth/session/restore`. The restore endpoint returns those tokens to
  the frontend in memory while valid. After access-token expiry, it uses
  Cognito `GetTokensFromRefreshToken` and updates the short-lived cookies.
- If Cognito returns a rotated refresh token, replace the refresh cookie. If
  it does not (the current app client has rotation disabled), do not reset the
  cookie lifetime; this preserves Cognito's original refresh-token expiry.
- Browser cookie endpoints require an exact allowlisted `Origin`. Existing
  APIs remain stateless and continue receiving access JWTs in the Authorization
  header. No per-request proxy or server-side session database is added.
- Logout calls Cognito `RevokeToken` for this web client's refresh token and
  clears only these scoped cookies before the existing Cognito Hosted Logout.

## Refresh lifecycle and load

The deployed SPA client has a five-day refresh-token lifetime and does not
currently enable refresh-token rotation. A valid, short-lived access token is
restored from its scoped HttpOnly cookie without calling Cognito. Cognito is
called at login to bind the refresh token and again only when the access token
expires; ordinary API requests remain stateless JWT validation. `GetTokensFromRefreshToken`
works with Cognito rotation enabled or disabled. When rotation is enabled later,
the returned replacement token is saved, while requests are still serialized
within a tab and Cognito's configured grace period covers simultaneous tabs.

## MCP boundary

No MCP code or OAuth client configuration changes. MCP keeps its own Cognito
app client, OAuth proxy, refresh token, and resource audience. BFlow API's
shared JWT decoder now explicitly requires `token_use=access`, which is already
true for MCP access tokens; `bflow-mcp` continues to enforce its own `aud`
claim. Revoking the web app refresh token does not revoke an MCP refresh token.
The existing Hosted Logout may clear the shared Cognito browser SSO cookie,
which can require a new browser authorization, but does not transfer or revoke
MCP's issued token grant.

## Rollout requirements

1. Deploy backend routes and set `COGNITO_WEB_CLIENT_ID` to the public SPA
   app-client ID, `COGNITO_WEB_REFRESH_TOKEN_VALIDITY=5d`, and the exact
   `AUTH_SESSION_ALLOWED_ORIGINS` list before deploying the frontend.
2. Keep TLS enabled (`AUTH_SESSION_COOKIES_SECURE=true`) and CORS credentials
   restricted to explicit frontend origins.
3. Deploy frontend with the Vite `/api` proxy pointed at the deployed API for
   local testing on `localhost:5173`; production continues using `VITE_API_URL`.
4. Existing `bflow.oidc.tokens` entries are migrated once on the next app load
   and removed after successful session establishment.
5. Verify reload, access-token expiry refresh, logout/revocation, same-site
   production cookies, and that MCP authorization/API calls still work before
   considering rollout complete.
