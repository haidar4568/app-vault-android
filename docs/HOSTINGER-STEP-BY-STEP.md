# Upgrade the store to JC App Store 2.2 in Hostinger hPanel: step by step

About 10 minutes. Your store stays at **https://jclicktv.com/jcappstore/** (admin:
https://jclicktv.com/jcappstore/?admin). This works the same from 2.1.0 or 2.0.1.

The upgrade only replaces program files. Your apps, logos, app details, download counts and admin
password are in `jcappstore/storage`, and the ZIP contains nothing that could overwrite them.
Every app keeps its current place in the store. The first time you open the admin after the
upgrade, each app is given a permanent position (1, 2, 3…) in exactly today's order; a backup of
the catalogue is saved first in `storage/backups`.

You need: `JC-App-Store-website-2.2.0.zip`.

> ⚠️ Never delete or empty the `storage` folder.

---

## Step 1: Back up (do not skip)

1. Sign in at **hpanel.hostinger.com** → **Websites** → **Manage** next to **jclicktv.com**.
2. Open **Files → File Manager** and double-click **public_html**.
3. **Right-click jcappstore → Compress** → **.zip** → name it `jcappstore-backup-2.1` →
   **Compress**.
4. **Right-click `jcappstore-backup-2.1.zip` → Download**, and keep it on your computer.

## Step 2: Upload and extract the new files

1. Stay in **public_html** (not inside jcappstore).
2. Click **Upload → File** and choose `JC-App-Store-website-2.2.0.zip`. Wait for 100 %.
3. **Right-click it → Extract**. Set the destination to **public_html** exactly. If a new
   folder name such as `JC-App-Store-website-2.2.0` is suggested, clear it: the ZIP already
   contains the `jcappstore` folder.
4. When asked about existing files, choose **Replace / Overwrite all**.
5. Delete `JC-App-Store-website-2.2.0.zip` from public_html (keep your backup ZIP until you have
   finished testing).

If your phone's browser still shows the old admin layout, reload the page once (the new files
have new version numbers, so this is rarely needed).

## Step 3: Check it works (3 minutes)

| Open | You should see |
|---|---|
| https://jclicktv.com/jcappstore/ | All your apps, in the same order as before |
| https://jclicktv.com/jcappstore/?admin | Sign in with your **existing** password. Each app card has ▲ ▼ arrows on the left and a ⋮⋮ handle on the right |
| On your phone: admin → **Edit** on any app | **Cancel** and **Publish update** stay at the bottom of the screen while you scroll |
| https://jclicktv.com/jcappstore/storage/password.txt | **403 Forbidden** (correct: it must be private) |
| https://jclicktv.com/apps1/ | Still forwards to /jcappstore/ |

The admin **Server check** card should still say **All good**.

## Step 4: Install the Android app

On each TV, box and phone, install `JC-App-Store-2.2.0.apk` over the current app. It updates in
place (same package, same certificate) and keeps your settings and any paused download. The 2.1
app already shows the new order too; 2.2 adds category search.

## What is new in the admin (2.2)

- **Changing the order.** Every app has two small gold arrows on the left of its card and a
  ⋮⋮ handle on the right. There are no position numbers and no separate mode.
  - ▲ moves the app one place up and ▼ one place down. Press repeatedly to move it further. ▲ is
    greyed out on the first app and ▼ on the last.
  - Or drag the ⋮⋮ handle with the mouse or your finger. On a keyboard, focus the handle and
    press the ↑ / ↓ keys.
  - Each change is **saved automatically**: you briefly see *Saving order…* and then
    *Order saved ✓*. There is no Save button.
  - The website and the Android app show the new order within about a minute, without being
    restarted, or straight away with the Refresh button in the Android app.
  - If a save fails (no connection, session expired), the list goes back to the last saved
    order and says why. If someone else changed the catalogue at the same time, their change is
    kept and your list refreshes to the latest order; just repeat your move.
  - While you are searching, the arrows are paused (greyed out); clear the search to move apps.
- **Categories (optional).** Type a category in the editor (for example *Streaming*).
  The list then shows a header per category, with its own arrows and handle to move the
  whole category; apps move inside their category. Apps without a category are listed last unless you
  move **No category** elsewhere. Categories can also be searched, in the admin, the website and
  the Android app.
- **Positions are kept** when you replace an APK or change the version, logo, name or any other
  detail, and when you unpublish and publish an app again. **New uploads go to the bottom** (of
  their category, if they have one). Moving an app into another category puts it at the bottom
  of that category.
- **Phone layout.** The upload and edit screens fill the phone screen, the form scrolls, and
  **Cancel / Publish** stay in a bar at the bottom, above the browser's buttons and the
  keyboard. While an APK is uploading, the button shows **Saves after upload…** and saves by
  itself when the upload finishes.

From 2.1 (still there): Publish / Unpublish and drafts, the **Artwork** menu
(Auto / Fill tile / Whole logo / Original) and the live preview of the logo.

## If something goes wrong: roll back

1. Extract your backup ZIP into **public_html** with **Replace / Overwrite all**.
2. The order you set is kept by 2.1 too (the catalogue file is stored in display order).
   Categories are simply ignored by 2.1, and the extra `storage/categories.json` is harmless.

---

## Appendix: first-time move from /apps1/ to /jcappstore/

Only needed if the store still runs at `https://jclicktv.com/apps1/` (it was moved for 2.0.1).
You need `JC-App-Store-website-2.2.0.zip` and `JC-App-Store-apps1-redirect.zip`.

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
2. Click **Upload** → **File** → choose `JC-App-Store-website-2.2.0.zip`. Wait for 100 %.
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
  `JC-App-Store-2.2.0.apk`.
- **JC App Store 2.0.0 installed:** just install `JC-App-Store-2.2.0.apk` over it. It updates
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
