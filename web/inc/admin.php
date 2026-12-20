<?php
/* Administrator dashboard. Login/setup/logout are classic form posts; everything else uses inc/api.php. */
declare(strict_types=1);

start_admin_session();
security_headers();
header('Cache-Control: no-store');
header('X-Robots-Tag: noindex, nofollow');
$error = '';

if (($_SERVER['REQUEST_METHOD'] ?? 'GET') === 'POST') {
    try {
        if (!csrf_ok($_POST['csrf'] ?? null)) throw new RuntimeException('Your session expired. Please try again.');
        $action = (string)($_POST['action'] ?? '');
        if ($action === 'setup' && legacy_storage_pending()) {
            throw new RuntimeException('Move the storage folder from apps1 first.');
        } elseif ($action === 'setup' && !is_file(JC_PASS)) {
            $pw = (string)($_POST['password'] ?? '');
            if (strlen($pw) < 12) throw new RuntimeException('Use at least 12 characters.');
            if (!hash_equals($pw, (string)($_POST['password2'] ?? ''))) throw new RuntimeException('The passwords do not match.');
            $f = @fopen(JC_PASS, 'x');
            if (!$f) throw new RuntimeException('Setup has already been completed.');
            fwrite($f, password_hash($pw, PASSWORD_DEFAULT));
            fclose($f);
            session_regenerate_id(true);
            $_SESSION['admin'] = true;
        } elseif ($action === 'login' && is_file(JC_PASS)) {
            throttle_check();
            $hash = trim((string)file_get_contents(JC_PASS));
            $pw = (string)($_POST['password'] ?? '');
            if (!password_verify($pw, $hash)) {
                throttle_fail();
                usleep(random_int(200000, 450000));
                throw new RuntimeException('Incorrect password.');
            }
            throttle_clear();
            if (password_needs_rehash($hash, PASSWORD_DEFAULT)) @file_put_contents(JC_PASS, password_hash($pw, PASSWORD_DEFAULT), LOCK_EX);
            session_regenerate_id(true);
            $_SESSION['admin'] = true;
            $_SESSION['csrf'] = bin2hex(random_bytes(32));
        } elseif ($action === 'logout') {
            $_SESSION = [];
            session_regenerate_id(true);
        }
        header('Location: ?admin', true, 303);
        exit;
    } catch (Throwable $e) {
        $error = $e->getMessage();
    }
}

$v = asset_version();
$ok = is_admin();
$apps = [];
$totals = ['apps' => 0, 'bytes' => 0, 'downloads' => 0, 'folder' => 0];
if ($ok) {
    purge_trash();
    purge_uploads();
    ensure_order();   // 2.2: gives existing apps a permanent position (backed up first, nothing else changes)
    $st = stats();
    $ordered = load_apps();
    $orderBase = order_fingerprint($ordered);
    $categories = used_categories($ordered);
    foreach ($ordered as $a) {
        $row = admin_app($a, $st);
        $apps[] = $row;
        $size = $row['size'];
        $logo = storage_path($a['logo'] ?? '');
        $totals['apps']++;
        $totals['bytes'] += $size + ($logo ? filesize($logo) : 0);
        $totals['downloads'] += (int)($st[$a['id']] ?? 0);
    }
    foreach (glob(JC_STORAGE . '/*') ?: [] as $f) if (is_file($f)) $totals['folder'] += filesize($f);
    foreach (glob(JC_UPLOADS . '/*.part') ?: [] as $f) $totals['folder'] += filesize($f);
}
?><!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover,interactive-widget=resizes-content">
<meta name="robots" content="noindex,nofollow">
<meta name="theme-color" content="#0b0b0c">
<?php if ($ok): ?><meta name="csrf" content="<?= h($_SESSION['csrf']) ?>"><?php endif; ?>
<title>Admin · <?= h(JC_BRAND) ?></title>
<link rel="icon" href="assets/favicon.svg?v=<?= $v ?>" type="image/svg+xml">
<link rel="icon" href="assets/icon-192.png?v=<?= $v ?>" sizes="192x192" type="image/png">
<link rel="stylesheet" href="assets/app.css?v=<?= $v ?>">
<?php if ($ok): ?><script src="assets/admin.js?v=<?= $v ?>" defer></script><?php endif; ?>
</head>
<body class="adm">
<?php if (!$ok && legacy_storage_pending()): ?>
<main class="login">
  <div class="login-card">
    <img class="login-logo" src="assets/logo-mark.svg?v=<?= $v ?>" alt="" width="64" height="64">
    <h1>JC <b>App Store</b></h1>
    <p class="sub">Your apps and password are still in the old <b>apps1</b> folder.</p>
    <p class="alert" role="alert">Finish the move first: in Hostinger File Manager, delete this new <b>jcappstore</b> folder, rename <b>apps1</b> to <b>jcappstore</b>, then extract the website ZIP again. Nothing in apps1 has been changed.</p>
    <a class="back" href="./">← Back to store</a>
  </div>
</main>
<?php elseif (!$ok): $setup = !is_file(JC_PASS); ?>
<main class="login">
  <form class="login-card" method="post" autocomplete="on">
    <img class="login-logo" src="assets/logo-mark.svg?v=<?= $v ?>" alt="" width="64" height="64">
    <h1>JC <b>App Store</b></h1>
    <p class="sub"><?= $setup ? 'Create the administrator password' : 'Administrator sign in' ?></p>
    <?php if ($error): ?><p class="alert" role="alert"><?= h($error) ?></p><?php endif; ?>
    <input type="hidden" name="csrf" value="<?= h($_SESSION['csrf']) ?>">
    <input type="hidden" name="action" value="<?= $setup ? 'setup' : 'login' ?>">
    <label class="field"><span>Password</span><input type="password" name="password" required autofocus autocomplete="<?= $setup ? 'new-password' : 'current-password' ?>" minlength="<?= $setup ? 12 : 1 ?>"></label>
    <?php if ($setup): ?><label class="field"><span>Confirm password</span><input type="password" name="password2" required autocomplete="new-password" minlength="12"></label><?php endif; ?>
    <button class="btn gold wide" type="submit"><?= $setup ? 'Create password' : 'Sign in' ?></button>
    <a class="back" href="./">← Back to store</a>
  </form>
</main>
<?php else: ?>
<header class="bar adm-bar">
  <a class="brand" href="?admin"><img src="assets/logo-mark.svg?v=<?= $v ?>" alt="" width="34" height="34"><span class="word">JC <b>App Store</b></span><span class="tag">Admin</span></a>
  <nav class="adm-nav">
    <a class="btn ghost sm" href="./" target="_blank" rel="noopener">View store</a>
    <form method="post"><input type="hidden" name="csrf" value="<?= h($_SESSION['csrf']) ?>"><input type="hidden" name="action" value="logout"><button class="btn ghost sm" type="submit">Sign out</button></form>
  </nav>
</header>
<main class="adm-main">
  <section class="stats">
    <div class="stat"><span class="k">Apps</span><b id="st-apps"><?= $totals['apps'] ?></b></div>
    <div class="stat"><span class="k">Catalogue size</span><b id="st-size"><?= h(size_label($totals['bytes'])) ?></b><small>Storage folder: <?= h(size_label($totals['folder'])) ?></small></div>
    <div class="stat"><span class="k">Downloads</span><b><?= number_format($totals['downloads']) ?></b></div>
    <div class="stat" id="health"><span class="k">Server check</span><b class="muted" id="health-main">Checking…</b><small id="health-sub"></small></div>
  </section>

  <section class="toolbar">
    <label class="search adm-search"><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7"/><path d="m20 20-4.2-4.2"/></svg><input id="adm-q" type="search" placeholder="Search" aria-label="Search apps" autocomplete="off"></label>
    <span class="order-state" id="order-state" role="status" aria-live="polite"></span>
    <button class="btn gold" id="btn-new" type="button"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>Upload app</button>
  </section>

  <section class="list" id="list" data-base="<?= h($orderBase) ?>"></section>
  <p class="empty" id="adm-empty" hidden>No apps yet. Choose <b>Upload app</b> to add your first one.</p>
</main>

<dialog id="editor" class="sheet" aria-labelledby="ed-title">
  <form id="ed-form" method="dialog" novalidate>
    <header class="sheet-h"><h2 id="ed-title">Upload app</h2><button class="x" type="button" data-close aria-label="Close">×</button></header>
    <div class="sheet-b">
      <div class="drop" id="drop-apk" tabindex="0" role="button" aria-label="Choose APK file">
        <input type="file" id="f-apk" accept=".apk,application/vnd.android.package-archive" hidden>
        <div class="drop-ic"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 16V4m0 0L7.5 8.5M12 4l4.5 4.5M5 20h14"/></svg></div>
        <div class="drop-t"><b id="drop-title">Drop APK here or click to choose</b><span id="drop-sub">Package name, version and icon are detected automatically</span></div>
      </div>
      <div class="up" id="up" hidden>
        <div class="up-row"><b id="up-pct">0%</b><span id="up-state">Preparing…</span></div>
        <div class="bar-track"><div class="bar-fill" id="up-fill"></div></div>
        <div class="up-row small"><span id="up-bytes">0 MB of 0 MB</span><span id="up-speed"></span><span id="up-eta"></span></div>
        <div class="up-actions"><button class="btn ghost sm" type="button" id="up-cancel">Cancel upload</button><button class="btn gold sm" type="button" id="up-retry" hidden>Retry</button></div>
      </div>
      <div class="ed-grid">
        <div class="art-col">
          <div class="logo-pick" id="logo-pick" tabindex="0" role="button" aria-label="Choose logo">
            <input type="file" id="f-logo" accept="image/png,image/jpeg,image/webp" hidden>
            <img id="logo-img" alt="Store preview of the logo" hidden><span id="logo-ph">Logo</span><small>Replace image</small>
          </div>
          <label class="field art-field"><span>Artwork</span>
            <select id="f-art">
              <option value="auto" title="Recommended: removes black or transparent padding when it is safe">Auto</option>
              <option value="fill" title="Always fill the rounded tile">Fill tile</option>
              <option value="fit" title="Always show the whole logo with a margin">Whole logo</option>
              <option value="original" title="Show the image exactly as uploaded">Original</option>
            </select>
          </label>
          <small class="art-note" id="art-note" aria-live="polite"></small>
        </div>
        <div class="ed-fields">
          <label class="field"><span>App name</span><input id="f-name" maxlength="80" required></label>
          <div class="row2">
            <label class="field"><span>Version</span><input id="f-version" maxlength="40" placeholder="1.0.0"></label>
            <label class="field"><span>Version code</span><input id="f-vcode" inputmode="numeric" pattern="[0-9]*" placeholder="Optional"></label>
          </div>
          <label class="field"><span>Package name</span><input id="f-package" placeholder="Detected from APK" autocapitalize="off" spellcheck="false"></label>
          <label class="field"><span>Category</span><input id="f-cat" maxlength="40" list="cat-list" placeholder="Optional, e.g. Streaming" autocomplete="off"></label>
          <datalist id="cat-list"><?php foreach ($categories as $c) if ($c !== '') echo '<option value="' . h($c) . '">'; ?></datalist>
        </div>
      </div>
      <label class="pub" id="pub-row"><input type="checkbox" id="f-pub" checked><span><b>Published</b><small>Visible in the store and in the Android app. Untick to keep it as a hidden draft.</small></span></label>
      <p class="hint" id="ed-hint"></p>
      <p class="alert" id="ed-error" role="alert" hidden></p>
    </div>
    <footer class="sheet-f">
      <button class="btn ghost" type="button" data-close>Cancel</button>
      <button class="btn gold" type="submit" id="ed-save">Publish app</button>
    </footer>
  </form>
</dialog>

<dialog id="confirm" class="sheet small" aria-labelledby="cf-title">
  <form method="dialog">
    <header class="sheet-h"><h2 id="cf-title">Delete app?</h2></header>
    <div class="sheet-b"><p id="cf-text"></p></div>
    <footer class="sheet-f"><button class="btn ghost" value="no" autofocus>Keep</button><button class="btn danger" value="yes">Delete</button></footer>
  </form>
</dialog>
<script type="application/json" id="apps-data"><?= json_encode($apps, JSON_HEX_TAG | JSON_HEX_AMP | JSON_HEX_APOS | JSON_HEX_QUOT | JSON_UNESCAPED_SLASHES) ?></script>
<?php endif; ?>
</body>
</html>
