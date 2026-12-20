<?php
/* JC App Store 2.1 — front controller. Public URLs from App Vault 1.x keep working:
 *   ./  ./?tv=1  ./?admin  ./?download=<id>  ./?logo=<id>
 */
declare(strict_types=1);
require __DIR__ . '/inc/lib.php';

ensure_storage();

// Legacy / fallback file endpoints. No session is started, so they never block on session locks.
if (isset($_GET['download'])) {
    $id = (string)$_GET['download'];
    foreach (load_apps() as $a) {
        if (preg_match(JC_ID_RE, $id) && hash_equals($a['id'], $id) && ($p = storage_path($a['file'] ?? ''))) {
            if (empty($_SERVER['HTTP_RANGE']) && ($_SERVER['REQUEST_METHOD'] ?? 'GET') === 'GET') stats_hit($a['id']);
            send_file($p, 'application/vnd.android.package-archive', safe_download_name($a), 86400);
        }
    }
    http_response_code(404);
    exit('File not found');
}
if (isset($_GET['logo'])) {
    $id = (string)$_GET['logo'];
    foreach (load_apps() as $a) {
        if (hash_equals($a['id'], $id) && ($p = storage_path(art_display($a) ?? ''))) {
            $ext = strtolower(pathinfo($p, PATHINFO_EXTENSION));
            send_file($p, $ext === 'jpg' || $ext === 'jpeg' ? 'image/jpeg' : 'image/' . $ext, null, 604800);
        }
    }
    http_response_code(404);
    exit;
}

if (isset($_GET['api'])) {
    require __DIR__ . '/inc/api.php';
    exit;
}

if (isset($_GET['admin'])) {
    require __DIR__ . '/inc/admin.php';
    exit;
}

require __DIR__ . '/inc/store.php';
