# Upgrade the store to JC App Store 2.1 in Hostinger hPanel: step by step

About 10 minutes. Your store stays at **https://jclicktv.com/jcappstore/** (admin:
https://jclicktv.com/jcappstore/?admin).

The upgrade only replaces program files. Your apps, logos, app details, download counts and admin
password are in `jcappstore/storage`, and the ZIP contains nothing that could overwrite them.
Every app that is in the store today stays published.

You need: `JC-App-Store-website-2.1.0.zip`.

> ⚠️ Never delete or empty the `storage` folder.

---

## Step 1: Back up (do not skip)

1. Sign in at **hpanel.hostinger.com** → **Websites** → **Manage** next to **jclicktv.com**.
2. Open **Files → File Manager** and double-click **public_html**.
3. **Right-click jcappstore → Compress** → **.zip** → name it `jcappstore-backup-2.0.1` →
   **Compress**.
4. **Right-click `jcappstore-backup-2.0.1.zip` → Download**, and keep it on your computer.

## Step 2: Upload and extract the new files

1. Stay in **public_html** (not inside jcappstore).
2. Click **Upload → File** and choose `JC-App-Store-website-2.1.0.zip`. Wait for 100 %.
3. **Right-click it → Extract**. Set the destination to **public_html** exactly. If a new
   folder name such as `JC-App-Store-website-2.1.0` is suggested, clear it: the ZIP already
   contains the `jcappstore` folder.
4. When asked about existing files, choose **Replace / Overwrite all**.
5. Delete `JC-App-Store-website-2.1.0.zip` from public_html (keep your backup ZIP until you have
   finished testing).

## Step 3: Check it works (3 minutes)

| Open | You should see |
|---|---|
| https://jclicktv.com/jcappstore/ | All your apps. **Downloader** now fills its rounded tile (no black border) |
| https://jclicktv.com/jcappstore/?admin | Sign in with your **existing** password. Every app shows a green **Live** label |
| https://jclicktv.com/jcappstore/storage/password.txt | **403 Forbidden** (correct: it must be private) |
| https://jclicktv.com/apps1/ | Still forwards to /jcappstore/ |

The very first visit after the upgrade can take a second longer: the store prepares the
display version of each logo once (the original files are not changed).

The admin **Server check** card should still say **All good**.

## Step 4: Install the Android app

On each TV, box and phone, install `JC-App-Store-2.1.0.apk` over the current app. It updates in
place (same package, same certificate) and keeps your settings and any paused download.

## What is new in the admin

- **Publish / Unpublish.** Every app has a **Live** or **Draft** label and a
  **Publish / Unpublish** button. Unpublishing hides an app from the store and the Android app
  straight away; nothing is deleted, and you can publish it again at any time.
- **Upload app** now has a **Published** tick box. Untick it to save a hidden **draft** (the
  button changes to **Save draft**). Editing a live app shows **Publish update**.
- **Artwork.** The logo box shows exactly how the store will display it. The **Artwork** menu:
  - **Auto** (recommended) removes black or transparent padding when that is safe.
  - **Fill tile** always fills the rounded tile.
  - **Whole logo** always shows the whole logo with a margin.
  - **Original** shows the image exactly as uploaded.

  Click the logo to upload a replacement image. Your original upload is always kept.
- Open stores (Android app and browser) pick up changes on their own within about a minute,
  or straight away with the new **Refresh** button in the Android app.

## If something goes wrong: roll back

1. In **public_html**, delete the **jcappstore** folder *only after* checking that your
   backup ZIP downloaded completely, or simply extract the backup ZIP into **public_html** with
   **Replace / Overwrite all**.
2. Apps saved as **Draft** in 2.1 are shown again by 2.0.1, which has no drafts. Unpublishing
   is not undone by a rollback: delete such apps in the 2.0.1 admin if needed.
3. The extra logo display files in `storage` are harmless to 2.0.1 and can stay.

---

## Appendix: first-time move from /apps1/ to /jcappstore/

Only needed if the store still runs at `https://jclicktv.com/apps1/` (it was moved for 2.0.1).
You need `JC-App-Store-website-2.1.0.zip` and `JC-App-Store-apps1-redirect.zip`.

### Part A: Make a backup (do not skip)

1. Sign in at **hpanel.hostinger.com** → **Websites** → **Manage** next to **jclicktv.com**.
2. In the left menu, open **Files → File Manager**, then double-click **public_html**.
3. **Right-click apps1 → Compress** → **.zip** → name it `apps1-backup-2026-12-18` → **Compress**.
4. **Right-click `apps1-backup-2026-12-18.zip` → Download**, and keep it on your computer.

### Part B: Check the PHP settings (2 minutes)

**Advanced → PHP Configuration**:

- PHP version: **8.2** or **8.3** (8.1 minimum).
- `upload_max_filesize` and `post_max_size`: **64M** (at least 32M).
- `max_execution_time`: **60** or more.
- `memory_limit`: **128M** or more.

Then **Save**.

### Part C: Move the folder (rename it; this keeps all data)

1. In **File Manager → public_html**, check that there is **no** folder called
   `jcappstore` yet. If there is one from an earlier attempt, see "If something goes wrong"
   below first.
2. **Right-click apps1 → Rename**, type **jcappstore**, and confirm.
3. Double-click **jcappstore → storage**. Your APK and logo files, `apps.json` and
   `password.txt` are all there. Go back to **public_html**.

> From now until Part D is finished, the old address shows "Not Found". That is a couple of
> minutes, so pick a quiet time.

### Part D: Install the new website files

1. Stay in **public_html** (not inside jcappstore).
2. Click **Upload** → **File** → choose `JC-App-Store-website-2.1.0.zip`. Wait for 100 %.
3. **Right-click it → Extract**. Set the destination to **public_html** exactly. If a new folder
   name such as `JC-App-Store-website-2.0.1` is suggested, clear it. The ZIP already contains
   the `jcappstore` folder.
4. If asked about existing files, choose **Replace / Overwrite**. Only code is replaced: the
   ZIP contains no `apps.json`, `password.txt`, APKs or logos.
5. Check that **public_html/jcappstore** contains `assets`, `inc`, `storage`, `index.php`
   and `.htaccess`.

### Part E: Keep the old address working

1. In **public_html**, click **Upload** → choose `JC-App-Store-apps1-redirect.zip`.
2. **Right-click it → Extract** into **public_html** (same as before).
3. A new, small **apps1** folder appears, containing only `.htaccess` and `index.php`. It
   forwards every old address to the same page under `/jcappstore/`.
4. Delete the two uploaded ZIPs from `public_html`. Keep your backup ZIP until you have
   finished testing.

### Part F: Check it works (2 minutes)

| Open | You should see |
|---|---|
| https://jclicktv.com/jcappstore/ | The store with all your apps and logos |
| https://jclicktv.com/jcappstore/?tv=1 | TV layout, with no Admin button |
| https://jclicktv.com/jcappstore/?admin | Sign-in page: use your **existing** admin password |
| https://jclicktv.com/jcappstore/storage/password.txt | **403 Forbidden** (correct: it must be private) |
| https://jclicktv.com/apps1/ | Jumps to https://jclicktv.com/jcappstore/ |
| https://jclicktv.com/apps1/?tv=1 | Jumps to the TV store at /jcappstore/?tv=1 |

In the admin, the **Server check** card should say **All good · Direct downloads with
resume**. If it says anything else, send me a screenshot.

For apps uploaded with the old App Vault site, click **Edit → Detect details from current
APK → Save app** once. The Android app then shows **Installed** and **Update** for them.

### Part G: Install the Android app (each TV, box or phone)

- **Old App Vault 1.0 installed:** uninstall it once (**Settings → Apps → App Vault →
  Uninstall**). It was signed with a temporary key that no longer exists. Then install
  `JC-App-Store-2.1.0.apk`.
- **JC App Store 2.0.0 installed:** just install `JC-App-Store-2.1.0.apk` over it. It updates
  in place: same package, same certificate.
- The first time you install an app from the store, allow **Install unknown apps** for
  JC App Store, then press **Back**.

Version 2.0.1 loads everything from `https://jclicktv.com/jcappstore/`. A download that was
paused in 2.0.0 continues from the new address.

### If something goes wrong

**You extracted the website ZIP before renaming** (so you now have both `apps1` and a new
`jcappstore`): no harm is done. The new folder has no data, and its admin page says
*"Your apps and password are still in the old apps1 folder"*. It refuses to create a new
password, so nobody can take it over. To fix it:

1. Delete the new **jcappstore** folder. It contains only code. Make sure you are deleting
   `jcappstore`, **not** `apps1`.
2. Carry on from **Part C**.

**Roll back completely:**

1. Delete the small forwarding folder **apps1** (only `.htaccess` + `index.php` in it).
2. Rename **jcappstore** back to **apps1**.
3. To also restore the old code, extract your backup ZIP into `public_html` with **Replace**.

The forwarding uses temporary redirects (302/307), so browsers do not remember it, and a
rollback takes effect immediately.

Note: devices that already have JC App Store **2.0.1** load the store from `/jcappstore/`. After
a complete rollback they cannot reach it until you move it back, so roll back before you
install 2.0.1 on your devices.
