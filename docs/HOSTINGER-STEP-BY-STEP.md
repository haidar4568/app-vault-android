# Upgrade your website in Hostinger hPanel: step by step

About 15 minutes. Your uploaded apps, logos and admin password are kept. They live in
`public_html/apps1/storage/`, and the new ZIP contains no data files that could replace them.

You need `JC-App-Store-website-2.0.0.zip` on your computer.

---

## Part A: Make a backup (do not skip)

1. Sign in at **hpanel.hostinger.com**.
2. Go to **Websites**, then click **Manage** next to **jclicktv.com**.
3. In the left menu, open **Files → File Manager**.
4. Double-click **public_html**. You should see the **apps1** folder.
5. **Right-click apps1 → Compress**.
6. Choose **.zip**, name it `apps1-backup-2026-12-17`, then click **Compress**.
7. A file `apps1-backup-2026-12-17.zip` appears in `public_html`.
   **Right-click it → Download**, and keep it on your computer.

> This backup contains every APK, logo, the app list and your password hash. If anything
> goes wrong, it brings everything back.

## Part B: Check the PHP settings (2 minutes)

1. Go back to the hPanel menu: **Advanced → PHP Configuration**.
2. On the **PHP version** tab, choose **8.2** or **8.3** (anything 8.1 or newer works) and save.
3. On the **PHP options** tab, set:
   - `upload_max_filesize` = **64M** (or the highest offered, at least 32M)
   - `post_max_size` = **64M** (at least as large as the line above)
   - `max_execution_time` = **60** or more
   - `memory_limit` = **128M** or more
4. Click **Save**.

## Part C: Upload the new version

1. Go back to **File Manager → public_html**. Stay in `public_html`, not inside `apps1`.
2. Click the **Upload** icon (top-right). Choose **File**, then select
   `JC-App-Store-website-2.0.0.zip`. Wait until it reaches 100 %.
3. **Right-click `JC-App-Store-website-2.0.0.zip` → Extract**.
4. When asked where to extract, leave it as **public_html** (or type `/`, which means
   `public_html`). The ZIP already contains the `apps1` folder, so it merges into your
   existing one. If the box suggests a new folder name (for example
   `JC-App-Store-website-2.0.0`), clear it so the path is just `public_html`. Otherwise
   you would get `public_html/JC-App-Store-website-2.0.0/apps1`, which is the wrong place.
5. If File Manager asks about existing files, choose **Replace / Overwrite**. Only three
   existing files are replaced: `index.php`, `.htaccess` and `storage/.htaccess`.
   The folders `inc` and `assets` are new.
6. Check that **public_html/apps1** now contains `assets`, `inc`, `storage`, `index.php`
   and `.htaccess`.
7. Open **apps1/storage**. Your APK and logo files, `apps.json` and `password.txt`
   are still there.
8. Delete the uploaded `JC-App-Store-website-2.0.0.zip` from `public_html`
   (right-click → Delete). Keep the backup ZIP until you have finished testing.

> ⚠️ Never delete or empty **apps1/storage**. That folder holds your apps and password.

## Part D: Check it works (2 minutes)

Open each address in your browser:

| Address | You should see |
|---|---|
| https://jclicktv.com/apps1/ | The new black-and-gold store with your apps |
| https://jclicktv.com/apps1/?tv=1 | TV layout, with no Admin button |
| https://jclicktv.com/apps1/storage/password.txt | **403 Forbidden** (correct: it must be private) |
| https://jclicktv.com/apps1/storage/apps.json | **403 Forbidden** |
| https://jclicktv.com/apps1/?admin | Sign-in page: use your **existing** admin password |

After you sign in, look at the **Server check** card:

- **All good · Direct downloads with resume**: everything is set up.
- **Working · Direct downloads unavailable**: downloads still work through PHP. Send me a
  screenshot and I'll adjust the server rules.
- **Action needed**: a private file is reachable. Send me a screenshot and don't install
  the app until it is fixed.

Finally, for each app uploaded with the old site, click **Edit → Detect details from current
APK → Save app**. This adds the package name and version code, which the Android app
uses to show **Installed** and **Update** on each app.

## Part E: Install the new Android app (on each TV, box or phone)

1. Uninstall the old **App Vault** app once: **Settings → Apps → App Vault → Uninstall**.
   It was signed with a temporary key that no longer exists, so Android will not update
   it in place.
2. Install `JC-App-Store-2.0.0.apk` (for example with the Downloader app, "Send files to TV"
   or a USB stick).
3. Open **JC App Store**, choose an app and press **OK**. The first time, Android asks you to
   allow **Install unknown apps** for JC App Store. Turn it on, then press **Back**.

## If something goes wrong: roll back

1. **File Manager → public_html → apps1**: delete the folders **inc** and **assets**, and
   the file **index.php**.
2. Upload your backup `apps1-backup-2026-12-17.zip` to `public_html`.
3. Right-click it → **Extract** into `public_html` → choose **Replace / Overwrite**.

Your site is then exactly as it was before. Apps you uploaded with the new admin keep
working on the old site too.
