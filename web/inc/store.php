<?php
/* Public storefront. No PHP session is started here: the page is cheap to render and never blocks. */
declare(strict_types=1);

$tv = isset($_GET['tv']);
$apps = public_catalogue();
$etag = catalogue_document($apps)[1];
$count = count($apps);
$v = asset_version();
security_headers();
header('Cache-Control: no-cache');
?><!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title><?= h(JC_BRAND) ?></title>
<meta name="description" content="Download apps for Android TV, Google TV and Android phones.">
<meta name="theme-color" content="#0b0b0c">
<link rel="icon" href="assets/favicon.svg?v=<?= $v ?>" type="image/svg+xml">
<link rel="icon" href="assets/icon-192.png?v=<?= $v ?>" sizes="192x192" type="image/png">
<link rel="apple-touch-icon" href="assets/icon-180.png?v=<?= $v ?>">
<link rel="stylesheet" href="assets/app.css?v=<?= $v ?>">
<script src="assets/store.js?v=<?= $v ?>" defer></script>
</head>
<body class="store<?= $tv ? ' tv' : '' ?>" data-etag="<?= h($etag) ?>">
<header class="bar">
  <a class="brand" href="./<?= $tv ? '?tv=1' : '' ?>" tabindex="-1" aria-label="<?= h(JC_BRAND) ?> home">
    <img src="assets/logo-mark.svg?v=<?= $v ?>" alt="" width="34" height="34">
    <span class="word">JC <b>App Store</b></span>
  </a>
  <label class="search" title="Search apps">
    <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7"/><path d="m20 20-4.2-4.2"/></svg>
    <input id="q" type="search" placeholder="Search apps" autocomplete="off" enterkeyhint="search" aria-label="Search apps">
  </label>
  <?php if (!$tv): ?><a class="admin-link" href="?admin" tabindex="-1">Admin</a><?php endif; ?>
</header>
<main class="wrap">
  <div class="grid" id="grid">
<?php foreach ($apps as $a): ?>
    <a class="card" href="<?= h($a['apk']) ?>" download="<?= h($a['fileName']) ?>" data-id="<?= h($a['id']) ?>" data-name="<?= h(mb_strtolower(trim($a['name'] . ' ' . $a['package'] . ' ' . $a['category']))) ?>">
      <span class="ic"><?php if ($a['logo']): ?><img src="<?= h($a['logo']) ?>" alt="" width="256" height="256" decoding="async"<?= $count > 12 ? ' loading="lazy"' : '' ?>><?php else: ?><span class="ph"><?= h(mb_strtoupper(mb_substr($a['name'], 0, 1))) ?></span><?php endif; ?></span>
      <span class="nm"><?= h($a['name']) ?></span>
      <span class="mt"><?php if ($a['version'] !== ''): ?><span><?= h(version_label($a['version'])) ?></span><?php endif; ?><span><?= h(size_label($a['size'])) ?></span></span>
      <span class="dl"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 4v11m0 0-4.5-4.5M12 15l4.5-4.5M5 19h14"/></svg>Download</span>
    </a>
<?php endforeach; ?>
  </div>
  <p class="empty" id="empty"<?= $count ? ' hidden' : '' ?>><?= $count ? 'No apps match your search.' : 'No apps are available yet.' ?></p>
</main>
</body>
</html>
