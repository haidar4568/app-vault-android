# JC App Store 2.0.1 — Hostinger move, upgrade, backup and rollback (reference)

For the click-by-click version, see **HOSTINGER-STEP-BY-STEP.md**.

| | |
|---|---|
| Store | https://jclicktv.com/jcappstore/ (TV: `?tv=1`) |
| Admin | https://jclicktv.com/jcappstore/?admin |
| Catalogue API (used by the Android app) | https://jclicktv.com/jcappstore/?api=apps |
| Server folder | `public_html/jcappstore/` |
| Previous address | https://jclicktv.com/apps1/ → forwards to the new one |

## What is where

```
public_html/
├── jcappstore/                ← JC-App-Store-website-2.0.1.zip (code) + your data
│   ├── index.php  .htaccess
│   ├── inc/                   code (blocked from the web)
│   ├── assets/                CSS, JS, icons
│   └── storage/               YOUR DATA: APKs, logos, apps.json, password.txt, stats.json, backups/
└── apps1/                     ← JC-App-Store-apps1-redirect.zip (forwarder only)
    ├── .htaccess              302/307 → https://jclicktv.com/jcappstore/<same path and query>
    └── index.php              same, for servers without mod_rewrite
```

The website code works in any folder: it uses only relative links, and the admin session
cookie is scoped to the folder it runs in. Only the Android app has the address built in
(`Catalog.BASE`).

## How data is preserved

- The move is a **folder rename** (`apps1` → `jcappstore`), so every file in `storage/`
  keeps its exact name, contents and dates. On a copy of the original live site, the
  APKs, logos, `apps.json` and `password.txt` were byte-identical afterwards (SHA-256
  checked).
- The website ZIP contains **no** data files, so it cannot overwrite them.
- 2.0.x makes its own catalogue backups in `storage/backups/` (a one-time
  `apps-before-v2-*.json`, then the last 30 versions).
- If the new folder is extracted **before** the old one is renamed, its admin page refuses
  to create a new password while `apps1/storage/password.txt` still exists, and explains
  what to do instead. The old site is untouched in that case.

## Compatibility with the old address

| Old request | Result |
|---|---|
| `/apps1/`, `/apps1/?tv=1`, `/apps1/?admin`, `/apps1/?api=apps` | 302 to the same page under `/jcappstore/` |
| `/apps1/?download=<id>` (legacy download links) | 302 → `/jcappstore/?download=<id>` |
| `/apps1/storage/<file>.apk` (direct links) | 302 → `/jcappstore/storage/<file>.apk`; Range/resume works after the redirect |
| `POST /apps1/?api=hit` (download counter from app 2.0.0) | 307, which keeps the POST |
| `http://` on the old address | one hop straight to `https://…/jcappstore/` |
| `/apps1/storage/password.txt` | forwarded, then **403** at the new location |

- **Old App Vault 1.0 app:** loads `apps1/?tv=1` and is forwarded to the new store. Its
  downloads keep working.
- **JC App Store 2.0.0 app:** follows the redirects. Version 2.0.1 also rewrites any saved
  `/apps1/` link (for example a paused download) to `/jcappstore/`, so the download
  resumes instead of restarting.

The redirects are deliberately temporary. Browsers don't cache them, so a rollback works
immediately. After a few months you can change `R=302` to `R=301` in `apps1/.htaccess`
if you want to make it permanent.

## PHP settings (hPanel → Advanced → PHP Configuration)

| Setting | Recommended |
|---|---|
| PHP version | 8.2 or 8.3 (8.1 minimum) |
| `upload_max_filesize` | 64M (32M minimum) |
| `post_max_size` | 64M (at least `upload_max_filesize`) |
| `max_execution_time` | 60+ |
| `memory_limit` | 128M+ |

Uploads of any APK size work with the defaults, because the admin sends chunks no larger
than 80 % of these limits (at most 16 MB per chunk).

## Checks after the move

- `https://jclicktv.com/jcappstore/` shows your apps.
- `…/jcappstore/storage/password.txt` and `…/jcappstore/storage/apps.json` return **403**.
- `https://jclicktv.com/apps1/` jumps to `/jcappstore/`.
- **Admin → Server check** shows **All good · Direct downloads with resume**.

## Android app 2.0.1

- Upgrade the website first: 2.0.1 only talks to `/jcappstore/`.
- **App Vault 1.0 → 2.0.1:** uninstall App Vault once. It was signed with a temporary key
  that no longer exists.
- **JC App Store 2.0.0 → 2.0.1:** installs as a normal update (same package
  `com.jclicktv.appvault`, same certificate `b5d381d8…d62846fd`).

## Rollback

1. Delete the small `apps1` forwarding folder.
2. Rename `jcappstore` back to `apps1`.
3. Optional: extract your backup ZIP over it to restore the previous code.

Devices running 2.0.1 need `/jcappstore/`, so roll back before installing 2.0.1 on them.
If a catalogue save ever goes wrong, copy the newest file from `storage/backups/` over
`storage/apps.json`.

## Notes for this Hostinger setup

- Hostinger uses LiteSpeed, which reads the same `.htaccess` rules. Testing was done on
  Apache 2.4 + PHP 8.3 with Hostinger-like limits, not on LiteSpeed itself. The admin
  **Server check** verifies the live server.
- HTTPS is enforced, and the redirect honours `X-Forwarded-Proto` (CDN/Cloudflare safe).
- Deleted or replaced APKs are kept for 6 hours, so downloads in progress can finish.
  Unfinished uploads are removed after 48 hours.
