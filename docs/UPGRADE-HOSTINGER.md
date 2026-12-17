# JC App Store 2.0 — Hostinger upgrade, backup and rollback

The upgrade replaces **code only**. Your uploaded APKs, logos, catalogue
(`storage/apps.json`) and administrator password (`storage/password.txt`) are left
exactly where they are and keep working. Your current admin password stays the same.

The ZIP contains **no** `apps.json` and **no** `password.txt`, so extracting it cannot
overwrite your data.

Requirements: PHP **8.1 or newer** (8.2/8.3 recommended). The `zip` and `gd` extensions
are optional but recommended; Hostinger enables both by default.

---

## 1. Back up (5 minutes, do not skip)

1. hPanel → **Files → File Manager** → open `public_html`.
2. Right-click the `apps1` folder → **Compress** → ZIP → name it
   `apps1-backup-YYYY-MM-DD.zip`.
3. Download that ZIP to your computer and keep it. It contains every APK, logo,
   the catalogue and the password hash.

The new site also makes its own copy automatically the first time it runs:
`storage/backups/apps-before-v2-<date>.json`. After that, it keeps a rolling copy of
the catalogue (the last 30 versions) every time you save or delete an app.

## 2. Recommended PHP settings (hPanel → Advanced → PHP Configuration)

| Setting | Recommended | Why |
|---|---|---|
| PHP version | 8.2 or 8.3 | 8.1 minimum |
| `upload_max_filesize` | 64M (32M minimum) | Size of each upload chunk |
| `post_max_size` | 64M (≥ upload_max_filesize) | Same |
| `max_execution_time` | 60 or more | Validating very large APKs |
| `memory_limit` | 128M or more | Images only; APKs are never loaded into memory |

Uploads of any APK size (tested with 250 MB) work even with the defaults, because the
admin panel sends files in chunks no larger than 80 % of these limits (at most 16 MB per
chunk). Raising the limits only makes uploads a little faster.

## 3. Upload the new version

1. File Manager → `public_html` → **Upload** `JC-App-Store-website-2.0.0.zip`.
2. Right-click it → **Extract** → extract into `public_html` (the ZIP already contains
   the `apps1/` folder). When asked about existing files, choose **overwrite / replace**.
   Only `index.php`, `.htaccess` and `storage/.htaccess` are replaced, and the new
   `inc/` and `assets/` folders are added.
3. Optional: delete the leftover `apps1/README.txt`. It is blocked from the web anyway.
4. Delete the uploaded ZIP from `public_html`.

**Do not delete anything inside `apps1/storage/`.**

## 4. Check it (2 minutes)

| Open | Expected |
|---|---|
| https://jclicktv.com/apps1/ | New black/gold store with your apps |
| https://jclicktv.com/apps1/?tv=1 | TV layout, first app focused, no Admin button |
| https://jclicktv.com/apps1/?api=apps | JSON list of your apps |
| https://jclicktv.com/apps1/storage/password.txt | **403 Forbidden** |
| https://jclicktv.com/apps1/storage/apps.json | **403 Forbidden** |
| https://jclicktv.com/apps1/?admin | Sign in with your **existing** password |

After you sign in, the **Server check** card should say **All good · Direct downloads
with resume**. If it says *Direct downloads unavailable — using PHP fallback*, downloads
still work (with resume), but through PHP. Send me the message shown and I'll adjust
`.htaccess` for your server.

For apps uploaded with the old site, open **Edit → Detect details from current APK** once.
This fills in the package name and version code, which the Android app uses to show
**Installed** and **Update** badges.

## 5. Then install the Android app

Upgrade the website **before** installing JC App Store 2.0 on devices, because the app
reads the new `?api=apps` catalogue. The old App Vault 1.0 app keeps working with the new
website (it loads `?tv=1`).

On each TV, box or phone:

1. **Uninstall the old "App Vault" app once.** It was signed with a temporary GitHub
   debug key that no longer exists, so Android refuses to install a signed update over it
   ("App not installed" / "package conflicts"). The package ID is unchanged
   (`com.jclicktv.appvault`). This is a one-time step; every future version is signed
   with the permanent JC App Store key and installs as a normal update.
2. Install `JC-App-Store-2.0.0.apk` (for example with "Downloader", "Send files to TV" or
   a USB stick).
3. The first time you install an app from the store, Android asks you to allow
   **Install unknown apps** for JC App Store. The app opens that settings screen for you.

## Rollback (if anything looks wrong)

Your data is never modified by the upgrade itself, so rolling back is code-only:

1. File Manager → `public_html/apps1` → delete `inc/`, `assets/` and `index.php`.
2. Extract your backup ZIP from step 1 (or just its `index.php`, `.htaccess` and
   `storage/.htaccess`) back into `public_html`, choosing overwrite.

Apps uploaded with 2.0 keep working on the old site. 2.0 only adds extra fields to
`apps.json` (`size`, `package`, `versionCode`, `updated`), which the old code ignores.
If a catalogue save ever goes wrong, copy the newest file from `storage/backups/`
back over `storage/apps.json`.

## Notes for this Hostinger setup

- Hostinger uses LiteSpeed, which reads the same `.htaccess` rules. The rules were tested
  on Apache 2.4 + PHP 8.3 (with Hostinger-like limits), not on LiteSpeed itself. The admin
  **Server check** verifies the live server for you.
- HTTPS is enforced. If Cloudflare or the Hostinger CDN is in front, the redirect honours
  `X-Forwarded-Proto` and cannot loop.
- Download counters are stored in `storage/stats.json`. A download that resumes is not
  counted twice.
- Deleted or replaced APKs are kept for 6 hours, so downloads already in progress can
  finish, then they are removed automatically. Unfinished uploads are removed after
  48 hours.
