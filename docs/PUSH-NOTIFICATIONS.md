# Push notifications (Firebase Cloud Messaging): evaluation

**Status in 2.1.0: evaluated, not enabled.** FCM cannot work without a Firebase project that only
you can create with your Google account, plus a private server key. Following your instruction,
this page explains exactly what needs to be configured instead of shipping a workaround.

Without push, the app still shows new and updated apps by itself. It checks when it opens, when it
returns to the foreground, every minute while on screen, and when you press **Refresh**. The only
thing push would add is a notification while the app is **closed**.

## What FCM needs

| Part | Where | Notes |
|---|---|---|
| Firebase project | console.firebase.google.com (your Google account) | Free (Spark plan is enough) |
| Android app registered in it | Package `com.jclicktv.appvault` | Gives `google-services.json` |
| Firebase SDK in the app | `com.google.firebase:firebase-messaging` + the `com.google.gms.google-services` Gradle plugin | Adds Google Play services client libraries and AndroidX (the app currently uses none); about +1.5 MB APK |
| Google Play services on the device | The TV box or phone | **Missing on Amazon Fire TV and on many uncertified Android TV boxes.** FCM does not work there at all (Amazon uses its own ADM service) |
| A server key to send messages | Service account JSON (contains a private key) | Must live **outside** `public_html`, never in GitHub |
| Sending code on the website | PHP: signs a token with the key (OpenSSL, available on Hostinger), then calls the FCM HTTP v1 API | Outbound HTTPS from Hostinger to `oauth2.googleapis.com` and `fcm.googleapis.com` |
| Notification permission | Android 13+ asks the user | Must stay optional: the store works fully without it |

## Exact setup (when you want it)

1. Open **console.firebase.google.com** → **Add project** → name it `JC App Store` → you can
   turn **Google Analytics off** → **Create project**.
2. In the project: **Add app → Android**.
   - Package name: `com.jclicktv.appvault`
   - App nickname: `JC App Store`
   - SHA-1: leave empty (not needed for messaging)
   - **Register app** → **Download google-services.json**.
   - Do **not** add it to GitHub (the repository is public). Instead, add it as a repository
     secret `GOOGLE_SERVICES_JSON_BASE64` (same way as the signing secrets, see
     `GITHUB-SECRETS-STEP-BY-STEP.md`), and keep a copy for local builds.
3. **Project settings → Service accounts → Generate new private key** → **Generate key**. A JSON
   file downloads. It is a password-equivalent secret.
4. In Hostinger **File Manager**, go to your home folder (the level **above** `public_html`),
   create a folder `jcappstore-private`, and upload the JSON there, e.g.
   `/home/u123456789/jcappstore-private/fcm-service-account.json`. Nothing above `public_html`
   can be opened from the web.
5. **Project settings → Cloud Messaging**: check that **Firebase Cloud Messaging API (V1)** is
   **Enabled** (it is, by default, for new projects).
6. Send me the **project ID** (shown in Project settings) and the full path of the JSON from
   step 4 (only the path, never the file). Then the code below can be built and tested.

## Design if enabled

- **Opt-in.** A *Notifications* switch on the app's About screen, off by default. Only when
  the user turns it on does Android 13+ ask for the permission. Saying no changes nothing else.
- **Topics.** The app subscribes to `new-apps` and/or `app-updates`. No device list or tokens
  are stored on the website.
- **Sending.** When the admin publishes an app or publishes an update with a higher version
  code, the site sends one message to the topic. The message is data only:
  `{type, appId, versionCode, name}`. Each `(appId, versionCode)` pair is sent at most once;
  the site records it in `apps.json`.
- **No duplicates on the device.** The app ignores a pair it has already shown, and
  replaces, rather than stacks, a notification for the same app.
- **Tap.** It opens the store with that app selected (an intent extra carrying the app id),
  after a refresh.
- **Fire TV / boxes without Google Play services.** Nothing happens. The live refresh above
  still works. Amazon Device Messaging would be a separate integration with an Amazon
  developer account.

## Why no workaround

A background job that polls the website while the app is closed would work without
Firebase. But it runs when the system allows it (often hours late on TV boxes), and it uses
the network in the background, which you asked to avoid. It is therefore not included.
