# Google Drive OAuth Production Setup (`com.batterytracker`)

BatteryTracker uses Android `AccountManager` / Google Play Services (`oauth2:https://www.googleapis.com/auth/drive.file`) as its primary Google Drive sign-in flow, with an optional external-browser RFC 7636 PKCE loopback fallback (`http://127.0.0.1:<port>/callback`). Google sign-in is explicitly blocked from running inside an embedded `WebView`.

## Required Google Cloud Console Configuration

To enable real Google Drive backup and restore on production-signed APKs (`v1.6.3+`), configure the following in Google Cloud Console:

1. **Enable APIs:**
   - Enable **Google Drive API** (`drive.googleapis.com`).
2. **Android OAuth 2.0 Client ID (Required for Google Play Services / `AccountManager`):**
   - **Application type:** `Android`
   - **Package name:** `com.batterytracker`
   - **SHA-1 certificate fingerprint (Production Keystore):**
     `11:76:C7:1D:7E:C1:44:0F:7B:4F:F3:BE:F7:62:E2:A6:43:42:07:DD`
3. **OAuth Consent Screen:**
   - **Publishing status:** **`In production`** (Testing mode blocks general users with `Error 403: access_denied`).
   - **Requested scope:** `https://www.googleapis.com/auth/drive.file`
   - Complete Google OAuth verification if prompted for external users.
4. **Optional System-Browser PKCE Fallback Client ID (`GDRIVE_CLIENT_ID`):**
   - Create an **Installed / Desktop** or native OAuth 2.0 Client ID supporting loopback `http://127.0.0.1:<port>` redirects if fallback outside Google Play Services is desired.
   - Pass `-PGDRIVE_CLIENT_ID=<client-id>` at build time or enter it inside the in-app Google Drive Sync sheet's Advanced Client ID field.

## Verification Status

- Because Google Cloud Console access and a test Google account with Drive permissions are external to the repository environment, live end-to-end Google Drive integration tests remain **BLOCKED** until the Android OAuth Client ID for the production SHA-1 above is verified in Google Cloud Console and tested with an authorized Google account.
