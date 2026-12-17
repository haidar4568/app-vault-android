# JC App Store — release signing

## What happened to the old key

App Vault 1.0 was built by GitHub Actions as a **debug** build. GitHub runners create a
new, random debug key for every build and throw it away afterwards, so the key that
signed the installed App Vault 1.0 **no longer exists anywhere and cannot be recovered**.

As a result, each device needs the old App Vault uninstalled **once** before installing
JC App Store 2.0. The package ID (`com.jclicktv.appvault`) is unchanged.

## The new permanent key

A new release key was created for JC App Store (RSA 4096, valid until 2056):

| | |
|---|---|
| File | `signing/jc-app-store-release.jks` (PKCS12) |
| Alias | `jcappstore` |
| Certificate | CN=JC App Store, OU=Android, O=Just Click TV |
| SHA-256 | `B5:D3:81:D8:74:2F:F3:C0:F9:D9:BF:8B:94:7F:A4:81:1B:B7:E3:59:5D:DA:39:93:E3:2D:F5:10:D6:28:46:FD` |
| Passwords | in `signing/signing-secrets.env` |

**Keep the `.jks` file and its password safe and private, with at least two offline
copies** (for example a USB stick and a password manager). If they are lost, no device can
ever be updated again without an uninstall. They are **not** in GitHub; `.gitignore`
blocks keystores.

The GitHub workflow checks the SHA-256 above and refuses to publish an APK signed with any
other key, so the key cannot change silently.

## Add the key to GitHub (one time, about 3 minutes)

GitHub → `haidar4568/app-vault-android` → **Settings → Secrets and variables → Actions →
New repository secret**. Create these four secrets:

| Secret name | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | the whole content of `signing/jc-app-store-release.jks.base64.txt` |
| `JCAS_KEYSTORE_PASSWORD` | `JCAS_KEYSTORE_PASSWORD` value from `signing/signing-secrets.env` |
| `JCAS_KEY_ALIAS` | `jcappstore` |
| `JCAS_KEY_PASSWORD` | `JCAS_KEY_PASSWORD` value from `signing/signing-secrets.env` |

Then go to **Actions → Build JC App Store APK → Run workflow**. The signed APK appears
under the run as the artifact **JC-App-Store-APK**, and the test reports and UI
screenshots as **test-reports-and-ui-screenshots**.

Until the secrets are added, the workflow still runs all tests and lint, then stops at
"Prepare release signing key" with a clear message.

## Releasing an update later

1. Increase `versionCode` (by 1) and `versionName` in `app/build.gradle`.
2. Push to `main` (or run the workflow by hand).
3. Upload the new APK in the JC App Store admin. Devices with JC App Store show
   **Update**, and it installs over the existing app.

To build locally instead:

```
set -a; . signing/signing-secrets.env; set +a
export JCAS_KEYSTORE_FILE=/path/to/jc-app-store-release.jks
gradle :app:assembleRelease
```
