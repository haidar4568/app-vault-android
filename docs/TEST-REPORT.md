# JC App Store — build and test report

Everything below was actually run. Nothing was tested on a physical TV, phone or emulator, and
the live Hostinger website was never contacted or changed. See "Not tested" in each section.

## 2.2.0: manual app order, categories, mobile admin layout (20 December 2026)

**Setup.** The same local Apache 2.4 + PHP 8.3 copy answering as `https://jclicktv.com`. The
starting point for every website run was a realistic upgrade path: the original App Vault data →
2.0.1 site → `JC-App-Store-website-2.1.0.zip` with six apps (four with logos reproducing your live
artwork) and download counts → `JC-App-Store-website-2.2.0.zip` extracted over it, as the
Hostinger guide describes. Browsers: Playwright Chromium.

### Upgrade and migration
- Extracting the 2.2.0 ZIP changed no file in `storage/` (SHA-256 of every file compared).
- First admin sign-in: every app kept, same order, `sort_order` 1…6 added, **no other field
  changed**, a byte-identical backup of `apps.json` written first, `stats.json`, APKs and logos
  unchanged (SHA-256). Signing in again writes nothing.
- The public catalogue order is the same before and after the upgrade.

### Manual order (Playwright, `order-test`): 96/96 PASS
- No position numbers; every card has ▲ ▼ on the left and a ⋮⋮ handle on the right, plus
  Publish/Unpublish, Edit and Delete. No reorder mode, no Save button.
- First ▲ and last ▼ disabled; desktop card height unchanged (78 px).
- ▲ / ▼, repeated presses (five quick presses → one save request), mouse drag, keyboard ↑/↓ on the
  handle: each moves immediately and is **saved automatically**; the server file, `?api=apps` and
  the store page have exactly that order; the ETag changes; it survives a page reload.
- Failed save (network failure, expired session): the list returns to the last saved order and
  the reason is shown; the server is unchanged.
- Two administrators: the outdated save is refused (409), the first one is kept, and the refused
  window shows the latest order **without a page reload**; its next move saves normally. Missing
  or duplicate ids are refused; two simultaneous requests: exactly one succeeds; positions stay
  1…N. Both endpoints refuse anonymous requests (401).
- Positions are kept when editing the version, replacing the APK, changing the logo and
  unpublishing/publishing. New uploads go to the bottom (of their category).
- Categories: headers with their own ▲ ▼ and handle; category order and order inside a category
  saved; an app cannot be dragged out of its category; store and admin search match categories.
- An open store page re-orders itself within a minute without reloading and keeps the focused
  card; arrow-key (TV remote) navigation follows the manual order.
- Phones (Galaxy S9+ 320 px, Pixel 7, iPhone 13 size): no sideways scrolling, arrows ≥ 40×44 px
  on the left, cards 110 px high, tap ▲ saves, touch drag on the handle (real touch events through
  Chrome DevTools) moves and saves; swiping a card elsewhere scrolls and never reorders.

### Admin panel on phones, tablets, desktop (Playwright, `mobile-test`): 175/175 PASS
Profiles: Samsung S23 with the Samsung Internet user agent, Samsung S23 Chrome with a bottom
toolbar (shorter visible area), Galaxy S9+ (320 px), Pixel 7, iPhone SE and iPhone 15 Pro Max
sizes, phone landscape (740×340), iPad Mini, desktop 1366 and 1920.
- On every profile: sign-in, dashboard, Edit, Upload (239 MB APK), Replace APK + logo, delete
  confirmation and order arrows: every button and field can be reached, the sheet stays inside
  the visible screen, **Cancel / Publish stay in the bottom bar**, the last field ends above it,
  no sideways scrolling.
- Edit and save from the phone; Publish/Unpublish; new upload with Save tapped during the upload
  (button disabled with a spinner, *Saves after upload…*, then saved on its own); APK and logo
  replaced; delete.
- Keyboard open (Android Chrome resizes the page): the field being typed in stays visible above
  the bar and the bar above the keyboard; back to full height when it closes.
- iPhone Safari keyboard: simulated by moving the browser's visual viewport the way Safari does;
  the sheet follows the visible area and Save stays visible.

**Cause of the reported bug.** The editor was a centred box limited to `100vh`. On Android Chrome
and Samsung Internet, `100vh` includes the space behind the browser's toolbars, so the bottom of
the box (with Publish) sat behind the toolbar, and the box itself was the only thing that could
scroll. Now the sheet is limited to the really visible area (`100dvh`, and `visualViewport` when
the keyboard is open), only the form scrolls, and the action bar is outside the scrolling part.

### Unchanged parts (re-run on 2.2)
- 2.1 suite 48/48, admin regression 26/26, store regression 26/26 (two expectations updated
  for 2.2: the APK's version, and the new *Saves after upload…* label).
- PHP: `order_test.php` 23/23 (migration, duplicates, categories, eight parallel writers under
  the lock), `art_test.php` 39/39, `php -l` clean. Both also run in CI.

### Android 2.2.0 (versionCode 5)
- StoreUi 11/11, including a new TV test: the server's order changes while the app is open → the
  grid follows on the automatic check and on Refresh, the selected app keeps the focus at its
  new place, no "new app" message; search finds apps by category.
- Downloader 10/10, catalogue URL 5/5; opt-in site test 2/2 against the real PHP site (also
  checks a server-side reorder reaching the TV grid). Lint: 0 errors (39 earlier warnings).
- Release signed with the same certificate
  `b5d381d8742ff3c0f9d9bf8b947fa4811bb7e3595dda3993e32df510d62846fd`, package
  `com.jclicktv.appvault`, so it installs over 2.0.x/2.1.0.

### GitHub Actions (run 50621737967, commit 6ea2e16)
Website checks (PHP syntax, artwork tests, order tests), unit and UI tests, and lint passed. The
run stops at "Prepare release signing key" because the four signing secrets are not set in the
repository yet (see GITHUB-SECRETS-STEP-BY-STEP.md); the signed APK above was built locally with
the same key.

### Not tested in 2.2
- Real phones, tablets and TVs. Samsung Internet and iPhone Safari were **emulated** (screen
  sizes, user agent, touch, viewport behaviour) in Chromium; no WebKit engine or Samsung device
  was available. Please check the editor on your phone once after the upgrade.
- LiteSpeed (Hostinger) itself: tested on Apache with the same `.htaccess` rules.
- There is no separate *Settings* page in the admin; the dashboard cards (server check) were
  covered by the dashboard checks.

## 2.1.0: live updates, auto-refresh, artwork (20 December 2026)

**Setup.** As for 2.0.1, a local Apache 2.4 + PHP 8.3 server (GD 2.3.3 with WebP, Hostinger-like
limits) answered as `https://jclicktv.com` through a hosts entry and a locally trusted
certificate. The starting point was the **2.0.1 site after its move**: the original App Vault
data migrated into `jcappstore/`, plus four apps whose logos reproduce your live artwork
(Just Click TV, JCTube, Downloader, NotFlix). Those test logos were cut from your screenshot,
so they only approximate the real files, and they are kept out of the public repository. That
site was then upgraded the way the guide says: `JC-App-Store-website-2.1.0.zip` extracted
over it.

### Upgrade and compatibility

| Check | Result |
|---|---|
| Every file in `storage/` after extracting the 2.1.0 ZIP | **byte-identical** (SHA-256 of all files) |
| Existing admin password | PASS |
| Existing apps after the upgrade | all still published, same order, no duplicates |
| JSON format of `?api=apps` | unchanged (2.0.x apps keep working); logos now point to display copies |
| 2.0.1 admin suite on the upgraded site (upload 250 MB with drops/resume, APK detection, replace, delete, CSRF/session) | **26/26 PASS** |
| 2.0.1 storefront suite on the upgraded site (TV D-pad, phone, tablet, desktop, downloads) | **26/26 PASS** |

### Website 2.1 features (Playwright, 48 checks): 48/48 PASS

- **Catalogue.** All six apps are published, and every display logo is served directly as
  `image/webp`. `storage/art.json` → 403. An unchanged catalogue → **304**, also for the
  `"…-gzip"` and `W/"…"` forms of the ETag that compression layers send back. That was a bug found
  during testing and fixed. Apache's compression appends `-gzip`, so a browser or Android client
  would never have received a 304.
- **Artwork in the store.** The Downloader tile is orange at all four corners and at the edge
  midpoints (no black padding). Logos on black (e.g. NotFlix) keep their black background.
  Every logo loads.
- **Unpublish.** The app becomes a Draft, leaves `?api=apps` and changes the ETag. A client
  holding the old ETag gets the new list (200). Its direct APK link still answers, so a running
  download finishes. An **open store page** drops the card within a minute without reloading,
  and logos that did not change are not reloaded.
- **Publish again.** The app comes back in the open page, in the same order.
- **New upload.** The APK icon is extracted and previewed as the store shows it. Unticking
  Published gives **Save draft**. Saving a draft leaves the public catalogue and its ETag
  untouched; that was a bug found during testing and fixed. After **Publish**, the new app
  appears in an open store page by itself, and the focused card stays focused.
- **Replace an app.** The editor shows **Publish update**. The new version and download link
  appear on the same card, the logo is kept, there are no duplicates, and every APK link works.
- **Artwork modes.** The preview for "Whole logo" shows a margin, and "Auto" fills the tile.
  Saving another mode publishes a new logo address. Going back to Auto reuses the same file.
- **Replacement image.** It is previewed with the transparent padding removed and gets a new
  address. The old logo and its display copy go to the 6-hour trash, and the uploaded original
  is stored byte-for-byte.
- **PHP fallback links** (direct downloads off): `?logo=<id>&v=<file id>` serves the display art.
- **Delete.** The app leaves the catalogue. The phone store also shows Downloader filling its
  tile, and there were no JavaScript errors.

### Artwork processing (`php web-tests/art_test.php`, also in CI): 39/39 PASS

Synthetic images:

- a solid tile on black, transparent, near-black (JPEG-like) and uneven padding: detected as a
  tile, no padding left, text near the bottom edge kept;
- a round logo on transparent: floating, enlarged to about 80 %, not cut, aspect kept;
- a wide play button: floating, not stretched into a tile, margin on both sides;
- a logo that already fills well: size unchanged;
- full-bleed square and wide pictures: nothing cut;
- a logo with a text line: fully inside the tile;
- a tiny icon, an all-black image, the explicit modes, file naming, the publish default.

A 2048 px logo is processed in about 80 ms. Mutation check: breaking the padding trim or the
margin rule makes the tests fail.

Your four logos, as reproduced (before → after):

| App | Detected | Result |
|---|---|---|
| Downloader (orange tile with black or transparent padding, also off-centre) | tile | fills the rounded tile, no black edges |
| Just Click TV | logo on black, already well sized | unchanged |
| JCTube, NotFlix | logo on black with wide padding | slightly larger, centred, about 10 % margin |

### Android 2.1.0 (versionCode 4)

| Check | Result |
|---|---|
| `StoreUiTest` (Robolectric; the app talks to a local HTTP test server with ETag/304) | **10/10 PASS** |
| · new app published while the app is open | appears on the next automatic check (60 s). Count updated, "1 new app" note, no duplicates, the selected app keeps focus although a card was inserted before it |
| · app replaced on the server | new version on its card and new download link |
| · app unpublished | card removed |
| · unchanged store | conditional request with `If-None-Match` and `Cache-Control: no-cache` → 304, nothing redrawn |
| · Refresh button (D-pad and touch) | real request (304) → "✓ Up to date". Focus stays on the button. While a request runs, extra presses never start a parallel one; the icon spins, and one follow-up request runs. Result "Updated · 1 new app" |
| · server error / no network | "Couldn't refresh. The store is unavailable right now (HTTP 503)." / "…Check the internet connection." Saved apps stay |
| · reopen | no request in 10 minutes in the background; one request on return, new app shown |
| · refresh during an active download | download screen stays open, Pause keeps focus, same task still downloading from its original address, grid behind it updated |
| · phone search | the search field now fits the bar. It fixes a 2.0.x issue where About was pushed off-screen |
| `SiteContractTest` (opt-in) against the upgraded local site | **2/2 PASS** |
| · existing contract | catalogue 200 → **304** → APK 200 (byte-identical) → resume 206 → `/apps1/` link → stats |
| · new: real TV screen with real server logos | Downloader tile pixels orange on all edges, corners clipped round. The art is unpublished and republished on the server while the app is open; the card disappears and comes back |
| `HttpDownloaderTest` / `CatalogUrlTest` | 10/10 / 5/5 PASS |
| Lint (release) | 0 errors (same cosmetic warnings as 2.0.1) |
| Release APK | signed with the **same certificate** `b5d381d8…d62846fd` (v1+v2+v3), package `com.jclicktv.appvault`, 471 KB (2.0.1: 468 KB) |

**Measured on the local server:**

- `?api=apps` → 200 with 1.8 KB in about 4 ms, or **304 with no body (187 B of headers)** in
  about 3 ms.
- The first request after the upgrade made the 6 display logos in 0.46 s, once.
- Display logos are 2–70 KB, versus 6–121 KB for the originals; JPEG originals use WebP q92,
  the others lossless.

**GitHub Actions** run 50614542051 on branch `claude/jc-app-store-v2` (commit 003f13f): SDK step ✓, the new
website checks (PHP syntax + artwork tests) ✓, unit and UI tests ✓, lint ✓. It then stopped at
**Prepare release signing key**, as expected until the four signing secrets are added (see
`GITHUB-SECRETS-STEP-BY-STEP.md`). The release APK above was built and signed locally with the same key.

### Not tested in 2.1

- **Physical devices:** installing over 2.0.1, the gold Refresh button on a real remote, and
  speed on a low-power TV box. The performance design: the catalogue check is one small 304
  per minute, only while the store is on screen. Logos are decoded once and kept in memory, and
  an unchanged logo is never re-set or reloaded. Rounded corners are drawn by the logo itself,
  so they do not depend on hardware rendering.
- **LiteSpeed**, Hostinger's web server: tested on Apache. Without GD, the original logos are
  shown, as in 2.0.1.
- **Push notifications:** not implemented, because they need a Firebase project; see
  `PUSH-NOTIFICATIONS.md`.
- **Your real logo files:** the test logos were cut from your screenshot. After upgrading, check
  the store once. If any logo looks wrong, choose **Artwork → Whole logo** or **Original** for
  that app in the admin.


## 2.0.1: store moved to https://jclicktv.com/jcappstore/ (18 December 2026)

**Setup.** The local test server answered as `https://jclicktv.com` itself, using a hosts-file
entry and a locally trusted certificate. So every test below used the exact production
addresses, `https://jclicktv.com/jcappstore/` and `https://jclicktv.com/apps1/`, but served
from the test machine. **The live Hostinger site was not contacted or changed.**

The start was a copy of the **original live site**: the old App Vault code in `apps1/`, with
an admin password and two apps created through its own admin. The migration then followed
the guide exactly: rename `apps1` → `jcappstore`, extract
`JC-App-Store-website-2.0.1.zip`, extract `JC-App-Store-apps1-redirect.zip`.

| Check | Result |
|---|---|
| APKs, logos, `apps.json`, `password.txt` after the move | **byte-identical** (SHA-256) |
| Old admin password at `https://jclicktv.com/jcappstore/?admin` | PASS |
| Private files under `/jcappstore/storage/` (`password.txt`, `apps.json`, `backups/`) and `/jcappstore/inc/` | 403 |
| Catalogue `?api=apps`: links are relative (`storage/…`), so they work in the new folder | PASS |
| Wrong order (new ZIP extracted before renaming) | old site untouched; new admin refuses to create a password and explains the fix |
| `/apps1/`, `?tv=1`, `?admin`, `?api=apps`, `?download=<id>`, `storage/<file>.apk` | 302 → same path and query under `/jcappstore/` |
| `POST /apps1/?api=hit` | 307 (method kept) → 204, counted |
| `http://jclicktv.com/apps1/?tv=1` | 1 hop to `https://jclicktv.com/jcappstore/?tv=1` |
| Old direct APK link, followed | 200, byte-identical; with Range → 206 |
| Admin browser suite at the new URL (upload 250 MB with drops + reload, detection, replace, delete, CSRF/session) | **26/26 PASS** |
| Storefront browser suite at the new URL (TV D-pad, phone, tablet, desktop, downloads) | **26/26 PASS** |

**Android 2.0.1** (versionCode 3):

| Check | Result |
|---|---|
| URLs compiled into the release APK | only `https://jclicktv.com/jcappstore/`, `…/?api=apps`, `…/?api=hit` |
| `CatalogUrlTest` (new base, relative links, `/apps1/` links mapped to `/jcappstore/`, a 2.0.0 paused download restored with the new address, untrusted links rejected) | 5/5 PASS |
| `SiteContractTest`: the app's real `Catalog` and `HttpDownloader` code against `https://jclicktv.com/jcappstore/` | PASS. Server log: catalogue 200 → refresh **304** → APK 200 (byte-identical) → resume **206** → old `/apps1/` APK link 302 → 200 (identical) → `POST ?api=hit` 204 (counted once) |
| `HttpDownloaderTest` / Robolectric `StoreUiTest` | 10/10 / 5/5 PASS |
| Lint (release) | 0 errors |
| Signature | v1 + v2 + v3, certificate SHA-256 `b5d381d8…d62846fd` (**unchanged**) |
| Badging | `com.jclicktv.appvault` (unchanged), versionCode 3, versionName 2.0.1 |

**Found and fixed:** in GitHub Actions, the UI tests briefly reached the real
`https://jclicktv.com/jcappstore/` and loaded its catalogue instead of their own test data.
They are now fully offline. This was re-checked with a reachable copy of the site, and the
server log shows no catalogue request from the UI tests. GitHub Actions run 50201079193
(commit de9123c): unit and UI tests ✓, lint ✓. It then stopped at the signing step only
because the four signing secrets are not added yet.

**Installation:** the handoff to Android's package installer cannot run without a real
device or emulator, so it was **not tested**. It is unchanged from 2.0.0. Please check it on
your TV (list below). Because the package and certificate are unchanged, 2.0.1 installs as an
update over 2.0.0.

---

# 2.0.0 results

## Test environment

- **Website:** Apache 2.4.58 + PHP 8.3.6 (mod_php) over HTTPS, with Hostinger-like limits
  (`upload_max_filesize`/`post_max_size` 64M, `memory_limit` 128M,
  `max_execution_time` 30). The `.htaccess` files were active, exactly as shipped.
- **Real legacy data:** the **current live code** (App Vault TV update) was installed first.
  An admin password was created with its setup form, and two apps with logos (PNG and
  JPEG) were uploaded through the old admin. The 2.0 files were then copied over it, the
  same way as the Hostinger upgrade.
- **Browsers:** Chromium (Playwright) emulating TV 960×540 @2x with a Google TV user
  agent, TV 1920×1080, desktop 1440×900, Galaxy Tab S4 and Pixel 7.

## Website — upgrade and security (curl)

| Check | Result |
|---|---|
| Existing apps, logos and catalogue shown unchanged after upgrade | PASS |
| Old admin password works, no reset needed | PASS |
| Automatic backup `storage/backups/apps-before-v2-<date>.json` created once | PASS |
| `storage/password.txt`, `apps.json`, `trash.json`, `auth-throttle.json`, `backups/`, `.uploads/`, `storage/` listing, `inc/` | all **403** |
| PHP file planted in `storage/` | **403**, never executed |
| PHP code inside a `.png` in storage | served as `image/png`, not executed |
| http:// → https:// | 301, single hop |
| Security headers on pages | CSP (no inline script/style), HSTS, X-Frame-Options DENY, nosniff, Referrer-Policy |
| Admin cookie | `Secure`, `HttpOnly`, `SameSite=Strict`, regenerated on login |
| Login with wrong CSRF token | rejected |
| Admin API without a session | **401** |
| Admin API without the CSRF header | **403** |
| 5 wrong passwords | locked for 5 minutes (even the right password is refused during the lockout) |
| Download with a bad id (`?download=../storage/password`) | 404 |

## Website — downloads (curl, 239 MB APK)

| Check | Result |
|---|---|
| Store links point straight at `storage/<file>.apk` (no PHP, no redirect) | PASS |
| `Accept-Ranges: bytes`, exact `Content-Length`, `Content-Type: application/vnd.android.package-archive`, `Content-Disposition: attachment` | PASS |
| `Accept-Encoding: gzip, br` request → APK still sent **uncompressed** | PASS |
| `Range: bytes=100-199` → `206`, correct `Content-Range` | PASS |
| Interrupted at 21 MB, resumed with `curl -C -` → 206, file byte-identical | PASS |
| PHP fallback `?download=` supports Range / 206 | PASS, file byte-identical |
| PHP fallback memory while streaming 239 MB | Apache worker ~36 MB RSS with `memory_limit` 128M, so the file is streamed, not loaded |
| Catalogue API ETag → `If-None-Match` → **304** | PASS |

**Speed measured on localhost:** static 0.27–0.38 s and PHP 0.19–0.23 s for 239 MB.
These figures only show that neither path adds overhead locally; **they do not predict
Hostinger speeds**. On shared hosting, the benefit of static serving is that a download
does not hold a PHP worker (Hostinger limits PHP processes) and is not subject to the
PHP execution time limit. Real-world speed depends on Hostinger and your connection and
has not been measured.

## Website — admin panel (Playwright): 26/26 PASS

| Test | Result | Detail |
|---|---|---|
| Old administrator password signs in to the new admin | PASS | |
| Server check reports healthy | PASS | Direct downloads with resume · chunk 16 MB |
| Legacy apps listed | PASS | |
| Detects name/version/code/package/icon from an aapt2-built APK (PNG icons, translated label) | PASS | Sky Weather · 4.1.7-beta · 417 · org.example.weather |
| Detects details from the debug APK (adaptive icon) | PASS | |
| Detects details from the release APK (R8-shrunk, obfuscated resource names) | PASS | |
| Rejects PHP code renamed to `.apk` | PASS | "The file is too small to be an APK." |
| Rejects a ZIP without AndroidManifest.xml | PASS | |
| No stray files after rejected uploads | PASS | |
| 250 MB upload: 2 forced connection drops recover automatically | PASS | "Connection interrupted — retrying in 2s" |
| Page reloaded at ~50 %: same file resumes from the server offset | PASS | resumed at ~150 MB |
| Pressing Save during the upload saves automatically when it finishes | PASS | |
| 250 MB APK uploaded, validated and saved | PASS | ~9 s on localhost |
| Stored file byte-identical to the original | PASS | |
| Temporary upload files cleaned up | PASS | |
| Legacy app: "Detect details from current APK" (reads the live file over HTTP Range) | PASS | |
| Old APK still downloadable while its replacement uploads | PASS | |
| Replacement keeps app id, name and the administrator's logo | PASS | |
| Replaced file kept 6 h for in-progress downloads, then purged | PASS | purge verified by back-dating |
| Delete asks for confirmation; Cancel keeps the app; confirm removes it | PASS | |
| Admin search | PASS | |
| No JavaScript errors | PASS | |

## Website — storefront (Playwright): 26/26 PASS

| Test | Result | Detail |
|---|---|---|
| TV: first app focused on load | PASS | ~80 ms on localhost |
| TV: 4–6 cards per row | PASS | 5 at 960 dp, 6 at 1920 px |
| TV: no Admin button, slogan, heading or footer | PASS | |
| TV: Right / Down move to the correct card; Left at the edge stays put | PASS | |
| TV: focused card auto-scrolls into view | PASS | |
| TV: Up from the top row → search; Down from search → results | PASS | |
| TV: search filters instantly; a single result is not stretched | PASS | 169 px card |
| TV: one OK press = one download; an accidental double press is ignored; counted once | PASS | |
| TV: focus stays on the card; last focused app restored after reload | PASS | |
| TV: gold 3 px focus ring + 1.045× zoom | PASS | |
| Desktop 6 columns, tablet 6, phone portrait 2, no horizontal scroll | PASS | |
| Real APK file sizes shown | PASS | |
| Empty-search message | PASS | |
| Page weight, first visit with 14 apps | PASS | 18 requests, ~26 KB; server time ~5 ms |
| No JavaScript errors | PASS | |

Bugs found and fixed during testing, all re-tested above: on the website, the TV focus ring could be missing when
focus was set by script; "Detect from current APK" replaced a custom logo; completed but unsaved
uploads waited 48 h for cleanup; the catalogue-size stat did not refresh. In the app, downloads were not
counted in the admin statistics, the progress % was not clamped, and the bar eased instead of jumping on
Ready/Failed. The grid is now also the default focus target, for boxes that start in touch mode.

## Android app

| Check | Result |
|---|---|
| `gradle :app:assembleDebug` / `:app:assembleRelease` (R8 + resource shrinking) | PASS |
| Release APK size | 468 KB, no third-party libraries |
| `lintRelease` | 0 errors (cosmetic warnings only) |
| Signature (apksigner) | v1 + v2 + v3, 1 signer, SHA-256 `b5d381d8…d62846fd` |
| aapt2 badging (2.0.0) | `com.jclicktv.appvault`, versionCode 2, versionName 2.0.0, minSdk 23, targetSdk 34, label "JC App Store", launcher + **leanback launcher**, TV banner, leanback and touchscreen not required (phones and TVs) |
| Downloader unit tests (real HTTP server) | **10/10 PASS**: full download, resume after 2 connection drops, pause/resume, If-Range mismatch → restart, server ignoring Range, already-complete (416), 404, unreachable server, prompt cancel, Content-Range parsing |
| Robolectric UI tests (TV D-pad flow, initial focus, edges, top bar, OK opens the download screen with a button focused, focus held inside dialogs, Back asks before cancelling, Install button focused when ready, error + Try again, focus restored to the same app, search, phone 2 columns, tablet ≥ 6, single app not stretched) | **5/5 PASS**, with screenshots of every state in `screenshots/android-app/`. These are rendered by Robolectric's native graphics on a simulated 1080p TV, phone and tablet, not on a device. In them, the 'Storage is low (1 KB free)' line and the 'Offline' badge are simulator artefacts (no storage or network in the test sandbox). |

## GitHub Actions

Run 50072890421 on branch `claude/jc-app-store-v2`: preinstalled-SDK step ✓, unit and UI tests ✓, lint ✓.
It then stopped at **Prepare release signing key**, as designed, because the four signing secrets are not set
in the repository yet (see SIGNING.md). Once they are added, the same workflow builds the signed APK, checks its
certificate fingerprint and uploads it as the `JC-App-Store-APK` artifact. The APK delivered here was built and
signed locally with the same key and the same Gradle configuration.

## Not tested (needs your devices)

No emulator could run here (no hardware virtualisation), and no physical device was
available. Please check the following on a real Android TV/Google TV box and a phone:

1. Uninstall App Vault 1.0 (if present), install `JC-App-Store-2.0.1.apk`; launcher icon and the TV
   banner appear on the TV home screen.
2. Cold start: the app list appears immediately (from cache on the second launch).
3. Remote: Up/Down/Left/Right/OK/Back, the gold focus ring, auto-scroll, the search button.
4. OK on an app → progress screen (%, MB, speed, time left) → Pause/Resume → Back asks to
   confirm cancelling.
5. First install: the "Install unknown apps" permission screen opens. After allowing it
   and pressing Back, the installer appears without restarting.
6. After installing, the store shows **Installed**, and focus is back on the same app.
7. Wi-Fi off during a download → "Retrying"; Wi-Fi back on → it continues.
8. A large (200 MB+) APK on a low-power box: smooth progress, no freezes.
9. Phone: touch scrolling, 2 columns, notification permission prompt (Android 13+),
   download notification.
10. On Hostinger: the admin **Server check** says "All good", and a real large upload
    completes.
11. After the move: `https://jclicktv.com/jcappstore/` shows all your apps, the old
    `https://jclicktv.com/apps1/?tv=1` jumps to the new store, and installing 2.0.1 over 2.0.0
    keeps the app's settings (no uninstall needed).
