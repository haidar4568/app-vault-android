# JC App Store 2.2.0 — Hostinger upgrade, move, backup and rollback (reference)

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
├── jcappstore/                ← JC-App-Store-website-2.2.0.zip (code) + your data
│   ├── index.php  .htaccess
│   ├── inc/                   code (blocked from the web)
│   ├── assets/                CSS, JS, icons
│   └── storage/               YOUR DATA: APKs, logos, apps.json, password.txt, stats.json, backups/
│                              2.1 adds: logo display files (*.webp/png), art.json (private)
│                              2.2 adds: categories.json (private, category order)
└── apps1/                     ← JC-App-Store-apps1-redirect.zip (forwarder only)
    ├── .htaccess              302/307 → https://jclicktv.com/jcappstore/<same path and query>
    └── index.php              same, for servers without mod_rewrite
```

The website code works in any folder: it uses only relative links, and the admin session
cookie is scoped to the folder it runs in. Only the Android app has the address built in
(`Catalog.BASE`).

## What 2.2 changes on the server

- **Program files only**, as before: extracting the 2.2.0 ZIP over `jcappstore/` replaces
  `index.php`, `inc/`, `assets/` and `storage/.htaccess` (unchanged rules).
- **Manual order.** Every entry in `storage/apps.json` gets `sort_order` (1…N, unique). The file
  is also stored in that order, so 2.1 and 2.0.1 (which use the file order) show the same order
  after a rollback. The first admin sign-in after the upgrade assigns the positions in today's
  order, under the catalogue lock, after a backup to `storage/backups/` (only if anything is
  missing or duplicated; afterwards it writes nothing). No app, file or download count is
  touched.
- **Categories (optional).** Entries may get `category` (up to 40 characters).
  `storage/categories.json` keeps the category order; uncategorised apps come last unless the
  administrator placed them. Like every file in `storage/`, it is blocked from the web.
- **Every catalogue write** (save, publish, delete, order) goes through one function that sorts
  by (category, sort_order) and renumbers 1…N, under an exclusive file lock, with an atomic
  write (temporary file + rename). Duplicate positions are therefore impossible, and the order
  survives restarts, updates and PHP version changes.
- **New admin endpoints** (session + CSRF): `?api=list` (the admin list, used to refresh the
  panel without reloading it) and `?api=order`: `{order:[ids], categories:[names],
  base}`. `base` is a fingerprint of the order the administrator started from; if anything
  changed since (another tab, another administrator, an upload or delete), the request gets
  `409` and nothing is saved. The id list must match the catalogue exactly (no missing apps,
  no duplicates).
- **Catalogue API.** Apps are listed in the manual order, each with `position` and `category`,
  plus a top-level `categories` list. Older apps ignore the new fields. Because the ETag is a
  hash of the response, an order change makes open stores and apps reload the list.
- **New uploads** get the last position (of their category); edits keep their position.
- **Admin layout.** The editor and dialogs size themselves to the visible screen
  (`100dvh` and the browser's visualViewport) with a fixed action bar that respects the
  safe areas; no server change.

## What 2.1 changed on the server

- **Program files only.** Extracting the 2.1.0 ZIP over `jcappstore/` replaces `index.php`,
  `inc/`, `assets/` and `storage/.htaccess` (unchanged rules). It adds `inc/art.php`.
- **Catalogue entries** (`storage/apps.json`) get two optional fields when an app is saved:
  `published` (true/false) and `art` (`auto`, `fill`, `fit` or `original`), plus
  `publishedAt`. An entry without `published` counts as published, so every existing app
  stays visible.
- **Logos.** The uploaded original is never changed (2.1 also stops shrinking new uploads).
  For each logo the server makes one display copy, `<app id>-<10 hex>.webp` (lossless WebP;
  PNG if WebP is unavailable), at most 512 px, on first use. `storage/art.json` remembers
  which copy belongs to which logo. Both are made with PHP GD, which Hostinger includes; without
  GD the original logo is shown, exactly as in 2.0.1. Replaced or deleted logos and their
  display copies go to the same 6-hour trash as APKs.
- **Catalogue API** (`?api=apps`). The JSON format is unchanged, so 2.0.x apps keep working.
  The ETag is now a hash of the exact response, and the server ignores the `-gzip` suffix and
  the `W/` prefix that compression layers add. Unchanged stores therefore always answer
  `304 Not Modified`, which takes a few hundred bytes. `updated` is the newest published
  change, so saving a draft does not make clients reload anything.
- **New admin endpoints** (session plus CSRF, like the others): `?api=publish` and
  `?api=art_preview` (returns a PNG, stores nothing).
- Without the `direct` setting (PHP fallback), logo links are `?logo=<id>&v=<file id>`.
  The link changes whenever the logo changes, because apps cache logos forever by address.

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

## Android app 2.2.0

- **2.0.x / 2.1.0 → 2.2.0:** installs as a normal update (same package
  `com.jclicktv.appvault`, same certificate `b5d381d8…d62846fd`, versionCode 5).
- It shows the apps in the server's order (2.1.0 already did) and also searches categories.
  Order changes arrive with the automatic check (about a minute) or the Refresh button; the
  selected app keeps the focus when it moves.

## Android app 2.1.0

- **2.0.x → 2.1.0:** installs as a normal update (same package `com.jclicktv.appvault`,
  same certificate `b5d381d8…d62846fd`, versionCode 4).
- The app works with a 2.0.1 website too. Live refresh works with both; the new artwork and
  drafts need the 2.1.0 website.

## Android app 2.0.1 (the move)

- Upgrade the website first: 2.0.1 only talks to `/jcappstore/`.
- **App Vault 1.0 → 2.0.1:** uninstall App Vault once. It was signed with a temporary key
  that no longer exists.
- **JC App Store 2.0.0 → 2.0.1:** installs as a normal update (same package
  `com.jclicktv.appvault`, same certificate `b5d381d8…d62846fd`).

## Rollback of 2.2 → 2.1.0

Extract your backup ZIP (or `JC-App-Store-website-2.1.0.zip`) over `jcappstore/` with
**Replace**. 2.1 keeps the manual order (file order) and ignores `sort_order`, `category` and
`categories.json`, which can stay.

## Rollback of 2.1 → 2.0.1

Extract your backup ZIP (or `JC-App-Store-website-2.0.1.zip`) over `jcappstore/` with
**Replace**. 2.0.1 ignores the new fields: drafts become visible again, and the original
logos are shown. Display copies and `art.json` can stay; they are harmless.

## Rollback of the move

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
