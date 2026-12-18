# Move the store to /jcappstore/ in Hostinger hPanel: step by step

About 15 minutes.

| | Address |
|---|---|
| Old | https://jclicktv.com/apps1/ |
| **New** | **https://jclicktv.com/jcappstore/** (admin: https://jclicktv.com/jcappstore/?admin) |

Your apps, logos, app details, download counts and admin password all live in the
`storage` folder. The move **renames** the folder `apps1` to `jcappstore`, so all of it moves
in one step, nothing is copied and nothing can be left behind. The old address then gets a
small forwarding folder, so old links, bookmarks and the old App Vault app keep working.

You need these two files on your computer:

- `JC-App-Store-website-2.0.1.zip` (the store, extracts to `jcappstore/`)
- `JC-App-Store-apps1-redirect.zip` (the forwarder, extracts to `apps1/`)

This works the same whether `apps1` still runs the old App Vault site or already runs JC App
Store 2.0.0.

> ⚠️ Do the steps **in this order**. Never delete or empty a `storage` folder.

---

## Part A: Make a backup (do not skip)

1. Sign in at **hpanel.hostinger.com** → **Websites** → **Manage** next to **jclicktv.com**.
2. In the left menu, open **Files → File Manager**, then double-click **public_html**.
3. **Right-click apps1 → Compress** → **.zip** → name it `apps1-backup-2026-12-18` → **Compress**.
4. **Right-click `apps1-backup-2026-12-18.zip` → Download**, and keep it on your computer.

## Part B: Check the PHP settings (2 minutes)

**Advanced → PHP Configuration**:

- PHP version: **8.2** or **8.3** (8.1 minimum).
- `upload_max_filesize` and `post_max_size`: **64M** (at least 32M).
- `max_execution_time`: **60** or more.
- `memory_limit`: **128M** or more.

Then **Save**.

## Part C: Move the folder (rename it; this keeps all data)

1. In **File Manager → public_html**, check that there is **no** folder called
   `jcappstore` yet. If there is one from an earlier attempt, see "If something goes wrong"
   below first.
2. **Right-click apps1 → Rename**, type **jcappstore**, and confirm.
3. Double-click **jcappstore → storage**. Your APK and logo files, `apps.json` and
   `password.txt` are all there. Go back to **public_html**.

> From now until Part D is finished, the old address shows "Not Found". That is a couple of
> minutes, so pick a quiet time.

## Part D: Install the new website files

1. Stay in **public_html** (not inside jcappstore).
2. Click **Upload** → **File** → choose `JC-App-Store-website-2.0.1.zip`. Wait for 100 %.
3. **Right-click it → Extract**. Set the destination to **public_html** exactly. If a new folder
   name such as `JC-App-Store-website-2.0.1` is suggested, clear it. The ZIP already contains
   the `jcappstore` folder.
4. If asked about existing files, choose **Replace / Overwrite**. Only code is replaced: the
   ZIP contains no `apps.json`, `password.txt`, APKs or logos.
5. Check that **public_html/jcappstore** contains `assets`, `inc`, `storage`, `index.php`
   and `.htaccess`.

## Part E: Keep the old address working

1. In **public_html**, click **Upload** → choose `JC-App-Store-apps1-redirect.zip`.
2. **Right-click it → Extract** into **public_html** (same as before).
3. A new, small **apps1** folder appears, containing only `.htaccess` and `index.php`. It
   forwards every old address to the same page under `/jcappstore/`.
4. Delete the two uploaded ZIPs from `public_html`. Keep your backup ZIP until you have
   finished testing.

## Part F: Check it works (2 minutes)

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

## Part G: Install the Android app (each TV, box or phone)

- **Old App Vault 1.0 installed:** uninstall it once (**Settings → Apps → App Vault →
  Uninstall**). It was signed with a temporary key that no longer exists. Then install
  `JC-App-Store-2.0.1.apk`.
- **JC App Store 2.0.0 installed:** just install `JC-App-Store-2.0.1.apk` over it. It updates
  in place: same package, same certificate.
- The first time you install an app from the store, allow **Install unknown apps** for
  JC App Store, then press **Back**.

Version 2.0.1 loads everything from `https://jclicktv.com/jcappstore/`. A download that was
paused in 2.0.0 continues from the new address.

## If something goes wrong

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
