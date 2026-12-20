# JC App Store

A lightweight APK download centre for Android TV, Google TV and phones, plus its website
and admin panel (https://jclicktv.com/jcappstore/, admin at `?admin`). Formerly *App Vault*. The package ID is
still `com.jclicktv.appvault`.

## Repository layout

| Path | What |
|---|---|
| `app/` | Native Android app: framework classes only, no AndroidX, minSdk 23 / targetSdk 34 |
| `web/` | Website for Hostinger shared hosting (PHP 8.1+, no database), served from `public_html/jcappstore/` |
| `web-tests/` | PHP tests for the logo artwork processing (`php web-tests/art_test.php`) |
| `web-legacy-apps1/` | Forwarder for the previous address `public_html/apps1/` → `/jcappstore/` (302/307, path and query kept) |
| `docs/` | Hostinger move/upgrade guides, signing and GitHub secrets guides, test report |
| `branding/` | JC logo sources (`mark.svg`), TV banner and the generator script for all icon sizes |
| `.github/workflows/build.yml` | Tests, lint, signed release build, certificate check |

## Android app

- Native grid that adapts to the screen: about 5–6 columns on TV, 2 on phone portrait,
  more on tablets. Full D-pad support with a gold focus ring, and focus memory across
  dialogs and app restarts.
- The catalogue comes from `?api=apps`. It is cached on disk, so the list appears
  immediately even when offline, and refreshed with ETag/304: when the app opens, when it
  comes back to the foreground, every minute while it is on screen (never in the background),
  and with the gold **Refresh** button in the top bar. New, changed and unpublished apps
  update in place; the selected app keeps focus and a running download is never touched.
  Logos go through a memory + disk cache, downsampled for low-RAM boxes.
- Its own resumable downloader (HTTP Range + If-Range, automatic retry with back-off,
  pause/resume, cancel), running in a foreground service. The progress screen shows
  %, MB, speed and time left.
- The APK is checked after download: exact size, and Android must parse it with
  `getPackageArchiveInfo`. Then the system installer opens with Install focused. The
  unknown-sources permission is requested through Android's own settings screen; no
  bypass.
- Statuses: Download / Update / Installed / Resume / Retry, based on the package and
  version code.

Build: `gradle :app:assembleDebug`. Release signing reads `JCAS_KEYSTORE_FILE`,
`JCAS_KEYSTORE_PASSWORD`, `JCAS_KEY_ALIAS` and `JCAS_KEY_PASSWORD` from the
environment; no keys or passwords are stored in this repository. In GitHub Actions they
come from the repository secrets `ANDROID_KEYSTORE_BASE64`, `JCAS_KEYSTORE_PASSWORD`,
`JCAS_KEY_ALIAS` and `JCAS_KEY_PASSWORD`. The workflow refuses an APK whose certificate
SHA-256 is not `b5d381d8…d62846fd`.

Tests: `gradle :app:testDebugUnitTest` (downloader tests against a real HTTP server, URL tests, and
Robolectric UI tests for the TV/phone/tablet flows). `-PsiteTest=<truststore.jks>` runs `SiteContractTest`
instead: the app's catalogue and download code against a test copy of the website at `Catalog.BASE`. Add `-PuiShots` to save UI
screenshots to `app/build/ui-screens/`.

## Website (`web/`)

The store is served from `public_html/jcappstore/`. To move an existing `apps1` install
(the data stays in `storage/` and is kept), see `docs/HOSTINGER-STEP-BY-STEP.md`: rename
`apps1` to `jcappstore`, extract the website ZIP, then extract the `apps1` forwarder.

- `index.php` is the front controller. `inc/` holds the code (not web-accessible) and
  `assets/` the CSS/JS/icons.
- APKs are served **directly by the web server** from `storage/` (Range/resume, no gzip,
  cached), not through PHP. A PHP `?download=` fallback with Range support remains for old
  links.
- `storage/` is private except for server-generated APK and logo file names. Nothing in
  it can execute.
- Admin (`?admin`): secure session cookie, CSRF tokens, login throttling. Chunked,
  resumable uploads that work within shared-hosting PHP limits. The browser reads the
  package, version and icon from the APK. A replacement APK only goes live after
  server-side validation. Every catalogue change is backed up to `storage/backups/`.
- Apps can be **published** or kept as **drafts**. Only published apps reach `?api=apps`
  and the store page. Open store pages and apps pick up changes on their own.
- **Artwork** (`inc/art.php`): the original logo is kept, and a square display copy (≤512 px,
  lossless WebP) is made for the rounded tile. Black or transparent padding around a solid
  picture is removed so it fills the tile. Logos on a black background get an even margin.
  Nothing is stretched, and a picture is only cut by at most ~4 % per side. The admin
  previews the result before saving.
- **Manual order** (2.2): each app has a permanent `sort_order` and an optional `category`;
  the admin list has ▲ ▼ buttons and a drag handle on every card (mouse, touch, keyboard); each
  change is saved automatically through `?api=order`, which refuses outdated saves (`409`) and
  the panel then reloads its list through `?api=list`. The store page, `?api=apps` and
  the Android app all use that order. New uploads go to the bottom. Tests:
  `php web-tests/order_test.php`.
- The admin panel is responsive down to 320 px wide: on phones the editor is a full-screen sheet
  with a fixed **Cancel / Publish** bar that follows the visible viewport (browser bars,
  on-screen keyboard).
- Push notifications: see `docs/PUSH-NOTIFICATIONS.md` (evaluated, not enabled: it needs a
  Firebase project).
