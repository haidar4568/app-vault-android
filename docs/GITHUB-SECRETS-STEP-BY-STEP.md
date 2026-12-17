# Set up the four GitHub signing secrets: step by step

This lets GitHub Actions sign every future APK with the same permanent JC App Store
certificate. Secrets are encrypted by GitHub. Nobody can read them back, not even you, and
they never appear in the code or the build logs.

Your repository is **public**, so never paste these values anywhere except the GitHub
**Secrets** form described below. Never put them in a file, issue or commit message.

You need the private signing package `JC-App-Store-signing-PRIVATE.zip`, extracted:

- `jc-app-store-release.jks.base64.txt`
- `signing-secrets.env` (contains `JCAS_KEYSTORE_PASSWORD`, `JCAS_KEY_ALIAS`, `JCAS_KEY_PASSWORD`)

A computer is easiest, because the base64 file is one long line of about 5,800 characters.

---

## 1. Open the secrets page

1. Go to **https://github.com/haidar4568/app-vault-android** and sign in.
2. Click **Settings** (the tab on the far right, under the repository name).
3. In the left menu, click **Secrets and variables → Actions**.
4. Stay on the **Secrets** tab. Under **Repository secrets**, click **New repository secret**.

## 2. Create the four secrets

Repeat **New repository secret** four times. The **Name** must be typed exactly as shown
(capital letters, underscores, no spaces).

| # | Name | Secret (value) | Where to copy it from |
|---|---|---|---|
| 1 | `ANDROID_KEYSTORE_BASE64` | the **whole** content of the file | open `jc-app-store-release.jks.base64.txt` in a text editor (Notepad / TextEdit), select all (Ctrl+A / ⌘A), copy |
| 2 | `JCAS_KEYSTORE_PASSWORD` | the text after `JCAS_KEYSTORE_PASSWORD=` | `signing-secrets.env` |
| 3 | `JCAS_KEY_ALIAS` | `jcappstore` | `signing-secrets.env` |
| 4 | `JCAS_KEY_PASSWORD` | the text after `JCAS_KEY_PASSWORD=` | `signing-secrets.env` |

For each one:

1. Type the **Name**.
2. Paste the value into **Secret**. Copy only the value: not the name, not the `=` sign, no
   quotes, and no extra spaces or blank lines.
3. Click **Add secret**.

When you are done, the page lists all four names.

## 3. Build a signed APK to check it works

1. Click the **Actions** tab of the repository.
2. On the left, click **Build JC App Store APK**.
3. Click the most recent run on branch **claude/jc-app-store-v2**, then
   **Re-run jobs → Re-run all jobs**.
   (Or click **Run workflow** (top right), choose branch `claude/jc-app-store-v2`, then
   click **Run workflow**.)
4. Wait about 3 minutes for a green tick ✓.
5. Open the run. Under **Artifacts**, download **JC-App-Store-APK**. It contains the signed
   APK.

The step **Verify signature and certificate** checks that the APK is signed with
certificate SHA-256 `b5d381d8742ff3c0f9d9bf8b947fa4811bb7e3595dda3993e32df510d62846fd`.
If anything else ever signs it, the build fails instead of producing an APK that cannot
update your devices.

## If the build fails

| Message in the failed step | Fix |
|---|---|
| *Release signing secrets are missing* | A secret name is misspelled or missing. Check the four names in step 2. |
| *keystore password was incorrect* / *Tag number over 30* / *Invalid keystore format* | The base64 or password was pasted with extra characters. Click the secret → **Update**, then paste it again. |
| *APK is signed with an unexpected certificate* | A different keystore was uploaded. Paste the base64 from **this** package again. |

## Keep the key safe

- Keep **two offline copies** of the private signing package, for example a USB stick and
  a password manager. Store its passphrase separately.
- If the key is lost, devices can only get future versions by uninstalling first. If it
  leaks, someone could publish fake updates of your app.
- The repository's `.gitignore` already blocks `.jks`, `.keystore`, `.p12`, `.pem` and
  the `signing/` folder from being committed.
