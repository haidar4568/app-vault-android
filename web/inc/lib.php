<?php
/*
 * JC App Store — shared helpers.
 * Storage layout is unchanged from App Vault v1:
 *   storage/apps.json       catalogue (list of {id,name,version,logo,file,...})
 *   storage/password.txt    admin password hash (password_hash)
 *   storage/<id>-<rand>.apk  application packages
 *   storage/<id>-<rand>.png|jpeg|webp  logos
 * New (optional) files: stats.json, trash.json, config.json, categories.json (2.2), backups/, .uploads/
 * 2.2: each app has a permanent sort_order (1…N, display order) and an optional category.
 */
declare(strict_types=1);

const JC_VERSION = '2.2.0';
const JC_BRAND = 'JC App Store';
const JC_FILE_RE = '/^[a-f0-9]{24}-[a-f0-9]{10}\.(apk|png|jpe?g|webp)$/';
const JC_ID_RE = '/^[a-f0-9]{24}$/';
const JC_TRASH_GRACE = 6 * 3600;      // keep replaced/deleted files this long for in-flight downloads
const JC_UPLOAD_TTL = 48 * 3600;      // abandoned chunked uploads are purged after this

if (!defined('JC_ROOT')) define('JC_ROOT', dirname(__DIR__));   // tests point this at a temporary folder
define('JC_STORAGE', JC_ROOT . '/storage');
define('JC_DB', JC_STORAGE . '/apps.json');
define('JC_PASS', JC_STORAGE . '/password.txt');
define('JC_STATS', JC_STORAGE . '/stats.json');
define('JC_TRASH', JC_STORAGE . '/trash.json');
define('JC_CONFIG', JC_STORAGE . '/config.json');
define('JC_AUTH', JC_STORAGE . '/auth-throttle.json');
define('JC_UPLOADS', JC_STORAGE . '/.uploads');
define('JC_BACKUPS', JC_STORAGE . '/backups');
define('JC_CATS', JC_STORAGE . '/categories.json');   // manual category order (2.2)

function h($s): string { return htmlspecialchars((string)$s, ENT_QUOTES, 'UTF-8'); }

function size_label($n): string {
    $n = (float)$n;
    if ($n >= 1073741824) return round($n / 1073741824, 2) . ' GB';
    if ($n >= 1048576) return round($n / 1048576, $n >= 104857600 ? 0 : 1) . ' MB';
    return max(1, (int)round($n / 1024)) . ' KB';
}

function version_label($v): string {
    $v = trim((string)$v);
    if ($v === '') return '';
    return preg_match('/^v/i', $v) ? $v : 'v' . $v;
}

function is_https(): bool {
    return (!empty($_SERVER['HTTPS']) && $_SERVER['HTTPS'] !== 'off')
        || (($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https')
        || (($_SERVER['SERVER_PORT'] ?? '') === '443');
}

function read_json(string $path, $default) {
    if (!is_file($path)) return $default;
    $raw = @file_get_contents($path);
    if ($raw === false || $raw === '') return $default;
    $data = json_decode($raw, true);
    return is_array($data) ? $data : $default;
}

/** Write JSON atomically (temp file + rename) so readers never see a half-written file. */
function write_json(string $path, $data): void {
    $tmp = $path . '.tmp-' . bin2hex(random_bytes(4));
    $json = json_encode($data, JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    if ($json === false || @file_put_contents($tmp, $json, LOCK_EX) === false) {
        @unlink($tmp);
        throw new RuntimeException('Unable to write ' . basename($path) . '. Check storage space and permissions.');
    }
    if (!@rename($tmp, $path)) {
        @unlink($tmp);
        throw new RuntimeException('Unable to save ' . basename($path) . '.');
    }
}

/** Run $fn while holding the global catalogue lock. */
function with_lock(callable $fn) {
    $fh = fopen(JC_STORAGE . '/.lock', 'c');
    if (!$fh) throw new RuntimeException('Storage folder is not writable.');
    try {
        flock($fh, LOCK_EX);
        return $fn();
    } finally {
        flock($fh, LOCK_UN);
        fclose($fh);
    }
}

/** The catalogue in its manual order (categories in their order, then each app's sort_order). */
function load_apps(): array {
    return order_apps(load_apps_raw());
}

/* ---------- manual order (2.2) ----------
 * Every app has a persistent sort_order (1…N, unique, in display order) and an optional category. The category
 * order lives in storage/categories.json; "" stands for apps without a category. save_apps() is the only writer of
 * apps.json and always renumbers, so positions can never collide, and the array is stored in display order too
 * (older versions of the site, which ignore sort_order, show the same order). */

function clean_category($c): string {
    $c = trim((string)preg_replace('/\s+/u', ' ', (string)$c));
    return mb_substr($c, 0, 40);
}

function category_order(): array {
    $d = read_json(JC_CATS, []);
    $out = [];
    foreach (($d['order'] ?? []) as $c) if (is_string($c) && !in_array($c = clean_category($c), $out, true)) $out[] = $c;
    return $out;
}

/** Stable sort: category rank, then sort_order; apps without a sort_order (before 2.2) keep their file position. */
function order_apps(array $apps, ?array $cats = null): array {
    $cats ??= category_order();
    $rank = array_flip($cats);
    $extra = [];
    $keyed = [];
    foreach (array_values($apps) as $i => $a) {
        $c = clean_category($a['category'] ?? '');
        if (!isset($rank[$c])) {
            // Not listed yet: new categories after the listed ones, apps without a category at the very end.
            if ($c === '') $r = PHP_INT_MAX;
            else { if (!isset($extra[$c])) $extra[$c] = count($cats) + count($extra); $r = $extra[$c]; }
        } else $r = $rank[$c];
        $so = isset($a['sort_order']) && is_numeric($a['sort_order']) ? (float)$a['sort_order'] : INF;
        $keyed[] = [$r, $so, $i, $a];
    }
    usort($keyed, fn($x, $y) => [$x[0], $x[1], $x[2]] <=> [$y[0], $y[1], $y[2]]);
    return array_map(fn($k) => $k[3], $keyed);
}

/** Categories in display order, as used by $apps ("" only when some app has no category). */
function used_categories(array $apps): array {
    $out = [];
    foreach ($apps as $a) { $c = clean_category($a['category'] ?? ''); if (!in_array($c, $out, true)) $out[] = $c; }
    return $out;
}

/** Fingerprint of the current order: an order save based on anything else is refused (someone changed it). */
function order_fingerprint(array $orderedApps): string {
    return substr(sha1(json_encode([array_column($orderedApps, 'id'), used_categories($orderedApps)])), 0, 16);
}

function next_sort_order(array $apps): int {
    $m = 0;
    foreach ($apps as $a) $m = max($m, (int)($a['sort_order'] ?? 0));
    return max($m, count($apps)) + 1;
}

/** Writes the catalogue (normalised: display order, sort_order 1…N) and returns it as written. */
function save_apps(array $apps): array {
    $apps = order_apps($apps);
    foreach ($apps as $i => &$a) $a['sort_order'] = $i + 1;
    unset($a);
    $cats = used_categories($apps);
    $known = category_order();
    // keep the saved category order; unused names are dropped, "" is remembered wherever it was placed
    $keep = array_values(array_filter($known, fn($c) => $c === '' || in_array($c, $cats, true)));
    // New categories join the end; "" (no category) is only stored once placed by hand, otherwise it stays last.
    foreach ($cats as $c) if ($c !== '' && !in_array($c, $keep, true)) $keep[] = $c;
    if ($keep && end($keep) === '') array_pop($keep);   // last is where "" goes anyway, so new categories stay above it
    if ($keep !== $known) write_json(JC_CATS, ['order' => $keep]);

    if (!is_dir(JC_BACKUPS)) @mkdir(JC_BACKUPS, 0755, true);
    if (is_file(JC_DB) && is_dir(JC_BACKUPS)) {
        @copy(JC_DB, JC_BACKUPS . '/apps-' . date('Ymd-His') . '-' . bin2hex(random_bytes(2)) . '.json');
        $old = glob(JC_BACKUPS . '/apps-*.json') ?: [];
        sort($old);
        foreach (array_slice($old, 0, max(0, count($old) - 30)) as $f) @unlink($f);
    }
    write_json(JC_DB, array_values($apps));
    return $apps;
}

/** One-time upgrade to 2.2 (and repair): gives every app a unique sort_order without changing what is shown. */
function ensure_order(): void {
    if (order_is_normal(load_apps_raw())) return;
    with_lock(function () { if (!order_is_normal(load_apps_raw())) save_apps(load_apps()); });
}

/** True when the stored file already has sort_order 1…N in display order. */
function order_is_normal(array $raw): bool {
    foreach ($raw as $i => $a) if (($a['sort_order'] ?? null) !== $i + 1) return false;
    return array_column(order_apps($raw), 'id') === array_column($raw, 'id');
}

function load_apps_raw(): array {
    return array_values(array_filter(read_json(JC_DB, []), fn($a) => is_array($a) && isset($a['id'])));
}

/** Absolute path of a storage file, only if the name is a server-generated one. */
function storage_path(?string $name): ?string {
    if (!$name || !preg_match(JC_FILE_RE, $name)) return null;
    $p = JC_STORAGE . '/' . $name;
    return is_file($p) ? $p : null;
}

function find_app(array $apps, string $id): ?int {
    foreach ($apps as $i => $a) if (hash_equals((string)$a['id'], $id)) return $i;
    return null;
}

function config(): array {
    static $c = null;
    if ($c === null) $c = read_json(JC_CONFIG, []) + ['direct' => true];
    return $c;
}

function set_config(string $key, $value): void {
    $c = read_json(JC_CONFIG, []);
    $c[$key] = $value;
    write_json(JC_CONFIG, $c);
}

function safe_download_name(array $a): string {
    $base = preg_replace('/[^A-Za-z0-9._-]+/', '-', trim(($a['name'] ?? 'app') . ' ' . ($a['version'] ?? '')));
    $base = trim((string)$base, '-.') ?: 'app';
    return substr($base, 0, 80) . '.apk';
}

/** Apps without the flag (everything saved before 2.1) are published. */
function is_published(array $a): bool { return !array_key_exists('published', $a) || !empty($a['published']); }

/** Public view of one catalogue entry, or null when its APK is missing. */
function app_public(array $a, bool $generateArt = true): ?array {
    $apk = storage_path($a['file'] ?? '');
    if (!$apk) return null;
    $direct = !empty(config()['direct']);
    $art = art_display($a, $generateArt);
    $logo = null;
    if ($art) {
        // The fallback URL carries the file name too, so a replaced logo is a new URL (apps cache logos by URL).
        $logo = $direct ? 'storage/' . $art : '?logo=' . $a['id'] . '&v=' . substr($art, 25, 10);
    }
    return [
        'id' => $a['id'],
        'name' => (string)($a['name'] ?? ''),
        'version' => (string)($a['version'] ?? ''),
        'versionCode' => isset($a['versionCode']) && $a['versionCode'] !== '' ? (int)$a['versionCode'] : null,
        'package' => (string)($a['package'] ?? ''),
        'size' => filesize($apk),
        'apk' => $direct ? 'storage/' . $a['file'] : '?download=' . $a['id'],
        'logo' => $logo,
        'fileName' => safe_download_name($a),
        'updated' => (int)($a['updated'] ?? filemtime($apk)),
        'category' => clean_category($a['category'] ?? ''),
        'position' => (int)($a['sort_order'] ?? 0),
    ];
}

/** What the store and the apps show: published apps with an APK on disk. */
function public_catalogue(): array {
    $out = [];
    foreach (load_apps() as $a) if (is_published($a) && ($p = app_public($a))) $out[] = $p;
    return $out;
}

/** The public catalogue document and its ETag (a hash of the exact bytes, so it changes with every visible change). */
function catalogue_document(?array $apps = null): array {
    $apps ??= public_catalogue();
    // Newest visible change, so saving a hidden draft leaves the document (and its ETag) as it is.
    $updated = 0;
    foreach ($apps as $p) $updated = max($updated, (int)$p['updated']);
    // "apps" is in the manual display order; "categories" lists the category names in that order (2.2).
    $body = json_encode(['store' => JC_BRAND, 'apiVersion' => 1, 'updated' => $updated,
        'categories' => used_categories($apps), 'apps' => $apps], JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    return [$body, '"c' . substr(sha1($body), 0, 20) . '"'];
}

/** Administrator view of one app (dashboard list and API replies). */
function admin_app(array $a, ?array $stats = null): array {
    $apk = storage_path($a['file'] ?? '');
    $orig = storage_path($a['logo'] ?? '') ? $a['logo'] : '';
    $art = $orig ? art_display($a) : null;
    $st = $stats ?? stats();
    return [
        'id' => $a['id'], 'name' => $a['name'] ?? '', 'version' => $a['version'] ?? '',
        'versionCode' => $a['versionCode'] ?? '', 'package' => $a['package'] ?? '',
        'size' => $apk ? filesize($apk) : 0, 'missing' => !$apk,
        'apk' => $apk ? 'storage/' . $a['file'] : '',
        'logo' => $art ? 'storage/' . $art : '',
        'logoOriginal' => $orig ? 'storage/' . $orig : '',
        'art' => art_mode($a),
        'published' => is_published($a),
        'category' => clean_category($a['category'] ?? ''),
        'position' => (int)($a['sort_order'] ?? 0),
        'downloads' => (int)($st[$a['id']] ?? 0),
        'updated' => (int)($a['updated'] ?? ($apk ? filemtime($apk) : 0)),
    ];
}

/* ---------- download statistics (tiny file, updated under its own lock) ---------- */

function stats_hit(string $id): void {
    $fh = @fopen(JC_STATS, 'c+');
    if (!$fh) return;
    flock($fh, LOCK_EX);
    $raw = stream_get_contents($fh);
    $s = json_decode($raw ?: '{}', true);
    if (!is_array($s)) $s = [];
    $s[$id] = (int)($s[$id] ?? 0) + 1;
    ftruncate($fh, 0);
    rewind($fh);
    fwrite($fh, json_encode($s));
    fflush($fh);
    flock($fh, LOCK_UN);
    fclose($fh);
}

function stats(): array { return read_json(JC_STATS, []); }

/* ---------- deferred deletion of replaced files ---------- */

function trash_file(?string $name): void {
    if (!$name || !preg_match(JC_FILE_RE, $name)) return;
    $t = read_json(JC_TRASH, []);
    $t[] = ['file' => $name, 'at' => time()];
    write_json(JC_TRASH, $t);
}

function purge_trash(bool $force = false): void {
    $t = read_json(JC_TRASH, []);
    if (!$t) return;
    $inUse = [];
    foreach (load_apps() as $a) { $inUse[$a['file'] ?? ''] = 1; $inUse[$a['logo'] ?? ''] = 1; }
    $keep = [];
    foreach ($t as $e) {
        $name = $e['file'] ?? '';
        if (isset($inUse[$name])) continue;                     // re-used: never delete
        if ($force || time() - (int)($e['at'] ?? 0) > JC_TRASH_GRACE) {
            if ($p = storage_path($name)) @unlink($p);
        } else {
            $keep[] = $e;
        }
    }
    write_json(JC_TRASH, $keep);
}

function purge_uploads(): void {
    foreach (glob(JC_UPLOADS . '/*') ?: [] as $f) {
        if (basename($f) === '.htaccess') continue;
        if (is_file($f) && time() - filemtime($f) > JC_UPLOAD_TTL) @unlink($f);
    }
}

/* ---------- one-time safety backup when v2 first runs ---------- */

function ensure_storage(): void {
    if (!is_dir(JC_UPLOADS)) {
        @mkdir(JC_UPLOADS, 0755, true);
        @file_put_contents(JC_UPLOADS . '/.htaccess', "Require all denied\n");
    }
    if (!is_dir(JC_BACKUPS)) {
        @mkdir(JC_BACKUPS, 0755, true);
        @file_put_contents(JC_BACKUPS . '/.htaccess', "Require all denied\n");
    }
    $marker = JC_BACKUPS . '/.v2-initial-backup';
    if (!is_file($marker) && is_dir(JC_BACKUPS)) {
        if (is_file(JC_DB)) @copy(JC_DB, JC_BACKUPS . '/apps-before-v2-' . date('Ymd-His') . '.json');
        @file_put_contents($marker, date('c'));
    }
}

/* ---------- sessions, CSRF, authentication ---------- */

function start_admin_session(): void {
    if (session_status() === PHP_SESSION_ACTIVE) return;
    ini_set('session.use_strict_mode', '1');
    ini_set('session.use_only_cookies', '1');
    session_name('JCASADMIN');
    $path = rtrim(dirname($_SERVER['SCRIPT_NAME'] ?? '/'), '/') . '/';
    session_set_cookie_params(['lifetime' => 0, 'path' => $path, 'secure' => is_https(), 'httponly' => true, 'samesite' => 'Strict']);
    session_start();
    if (!empty($_SESSION['admin']) && time() - (int)($_SESSION['seen'] ?? 0) > 4 * 3600) {
        $_SESSION = [];
        session_regenerate_id(true);
    }
    $_SESSION['seen'] = time();
    if (empty($_SESSION['csrf'])) $_SESSION['csrf'] = bin2hex(random_bytes(32));
}

function is_admin(): bool { return !empty($_SESSION['admin']); }

function csrf_ok(?string $token): bool {
    return is_string($token) && !empty($_SESSION['csrf']) && hash_equals($_SESSION['csrf'], $token);
}

function client_key(): string { return hash('sha256', ($_SERVER['REMOTE_ADDR'] ?? '') . '|jcas'); }

function throttle_check(): void {
    $t = read_json(JC_AUTH, []);
    $e = $t[client_key()] ?? null;
    if ($e && ($e['until'] ?? 0) > time()) {
        $min = (int)ceil(($e['until'] - time()) / 60);
        throw new RuntimeException("Too many attempts. Try again in $min minute" . ($min === 1 ? '' : 's') . '.');
    }
}

function throttle_fail(): void {
    $t = read_json(JC_AUTH, []);
    foreach ($t as $k => $e) if (($e['at'] ?? 0) < time() - 86400) unset($t[$k]);
    $k = client_key();
    $n = (int)($t[$k]['n'] ?? 0) + 1;
    $t[$k] = ['n' => $n, 'at' => time(), 'until' => $n >= 5 ? time() + 60 * min(60, 5 * ($n - 4)) : 0];
    write_json(JC_AUTH, $t);
}

function throttle_clear(): void {
    $t = read_json(JC_AUTH, []);
    unset($t[client_key()]);
    write_json(JC_AUTH, $t);
}

/* ---------- HTTP helpers ---------- */

function security_headers(bool $html = true): void {
    header('X-Content-Type-Options: nosniff');
    header('Referrer-Policy: same-origin');
    if ($html) {
        header('X-Frame-Options: DENY');
        header("Content-Security-Policy: default-src 'self'; img-src 'self' data: blob:; style-src 'self'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'");
    }
    if (is_https()) header('Strict-Transport-Security: max-age=31536000');
}

function json_out($data, int $code = 200): never {
    http_response_code($code);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store');
    security_headers(false);
    echo json_encode($data, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    exit;
}

function ini_bytes(string $key): int {
    $v = trim((string)ini_get($key));
    if ($v === '' || $v === '-1' || $v === '0') return PHP_INT_MAX;
    $n = (int)$v;
    switch (strtolower(substr($v, -1))) {
        case 'g': $n *= 1024;
        case 'm': $n *= 1024;
        case 'k': $n *= 1024;
    }
    return $n;
}

/** Largest safe raw-body chunk for this server (raw bodies are bounded by post_max_size). */
function chunk_size(): int {
    $limit = min(ini_bytes('post_max_size'), ini_bytes('upload_max_filesize'));
    $c = min(16 * 1048576, (int)floor($limit * 0.8));
    return max(256 * 1024, $c);
}

/**
 * Stream a file with HTTP Range support, without loading it into memory.
 * Used by the legacy ?download= / ?logo= endpoints (direct web-server serving is preferred).
 */
function send_file(string $path, string $mime, ?string $downloadName, int $maxAge): never {
    $size = filesize($path);
    $mtime = filemtime($path);
    $etag = '"' . dechex($size) . '-' . dechex($mtime) . '"';
    header('Content-Type: ' . $mime);
    header('X-Content-Type-Options: nosniff');
    header('Accept-Ranges: bytes');
    header('ETag: ' . $etag);
    header('Last-Modified: ' . gmdate('D, d M Y H:i:s', $mtime) . ' GMT');
    header('Cache-Control: public, max-age=' . $maxAge);
    if ($downloadName) header('Content-Disposition: attachment; filename="' . $downloadName . '"');
    if (trim($_SERVER['HTTP_IF_NONE_MATCH'] ?? '') === $etag) { http_response_code(304); exit; }

    $start = 0; $end = $size - 1;
    $range = $_SERVER['HTTP_RANGE'] ?? '';
    $ifRange = trim($_SERVER['HTTP_IF_RANGE'] ?? '');
    if ($range !== '' && ($ifRange === '' || $ifRange === $etag)) {
        if (!preg_match('/^bytes=(\d*)-(\d*)$/', trim($range), $m) || ($m[1] === '' && $m[2] === '')) {
            http_response_code(416); header("Content-Range: bytes */$size"); exit;
        }
        if ($m[1] === '') { $start = max(0, $size - (int)$m[2]); }
        else { $start = (int)$m[1]; if ($m[2] !== '') $end = min($end, (int)$m[2]); }
        if ($start > $end || $start >= $size) { http_response_code(416); header("Content-Range: bytes */$size"); exit; }
        http_response_code(206);
        header("Content-Range: bytes $start-$end/$size");
    }
    $len = $end - $start + 1;
    header('Content-Length: ' . $len);
    if (($_SERVER['REQUEST_METHOD'] ?? 'GET') === 'HEAD') exit;

    @ini_set('zlib.output_compression', 'Off');
    if (function_exists('apache_setenv')) @apache_setenv('no-gzip', '1');
    while (ob_get_level() > 0) ob_end_clean();
    @set_time_limit(0);
    $fh = fopen($path, 'rb');
    fseek($fh, $start);
    while ($len > 0 && !feof($fh) && !connection_aborted()) {
        $buf = fread($fh, (int)min(1048576, $len));
        if ($buf === false || $buf === '') break;
        echo $buf;
        flush();
        $len -= strlen($buf);
    }
    fclose($fh);
    exit;
}

/* ---------- APK validation (no ZipArchive dependency required) ---------- */

/** Returns null when the file is a structurally valid APK, otherwise an error message. */
function apk_problem(string $path): ?string {
    $size = filesize($path);
    if ($size < 100) return 'The file is too small to be an APK.';
    $fh = fopen($path, 'rb');
    if (!$fh) return 'Unable to read the uploaded file.';
    try {
        if (fread($fh, 4) !== "PK\x03\x04") return 'This file is not an APK (ZIP signature missing).';
        if (class_exists('ZipArchive')) {
            $z = new ZipArchive();
            if ($z->open($path, ZipArchive::RDONLY) !== true) return 'The APK archive is damaged or incomplete.';
            $ok = $z->locateName('AndroidManifest.xml') !== false;
            $z->close();
            return $ok ? null : 'AndroidManifest.xml is missing — this is not an installable APK.';
        }
        $tailLen = (int)min($size, 65557);
        fseek($fh, $size - $tailLen);
        $tail = fread($fh, $tailLen);
        $p = strrpos($tail, "PK\x05\x06");
        if ($p === false) return 'The APK archive is damaged or incomplete (no central directory).';
        $eocd = unpack('vdisk/vcdDisk/ventriesDisk/ventries/VcdSize/VcdOffset', substr($tail, $p + 4, 16));
        if ($eocd['cdOffset'] === 0xFFFFFFFF) return null; // ZIP64: accept, installer will verify
        if ($eocd['cdOffset'] + $eocd['cdSize'] > $size) return 'The APK archive is truncated.';
        fseek($fh, $eocd['cdOffset']);
        $cd = fread($fh, (int)min($eocd['cdSize'], 64 * 1048576));
        $o = 0; $n = strlen($cd);
        while ($o + 46 <= $n && substr($cd, $o, 4) === "PK\x01\x02") {
            $f = unpack('vnameLen/vextraLen/vcommentLen', substr($cd, $o + 28, 6));
            if (substr($cd, $o + 46, $f['nameLen']) === 'AndroidManifest.xml') return null;
            $o += 46 + $f['nameLen'] + $f['extraLen'] + $f['commentLen'];
        }
        return 'AndroidManifest.xml is missing — this is not an installable APK.';
    } finally {
        fclose($fh);
    }
}

/** Validate an uploaded logo and store the original. Returns the stored file name. */
function store_logo(string $tmp, string $id): string {
    $mime = (new finfo(FILEINFO_MIME_TYPE))->file($tmp);
    $ext = ['image/png' => 'png', 'image/jpeg' => 'jpeg', 'image/webp' => 'webp'][$mime] ?? null;
    if (!$ext) throw new RuntimeException('Logos must be PNG, JPEG or WebP images.');
    if (filesize($tmp) > 8 * 1048576) throw new RuntimeException('Logo is larger than 8 MB.');
    $info = @getimagesize($tmp);
    if (!$info || $info[0] < 16 || $info[1] < 16) throw new RuntimeException('The logo image could not be read.');
    $name = $id . '-' . bin2hex(random_bytes(5));   // the original is kept untouched; art.php makes the display copy
    $file = $name . '.' . $ext;
    $ok = is_uploaded_file($tmp) ? move_uploaded_file($tmp, JC_STORAGE . '/' . $file) : copy($tmp, JC_STORAGE . '/' . $file);
    if (!$ok) throw new RuntimeException('Unable to save the logo. Check storage space.');
    return $file;
}

/** Cache-busting token for assets/ (they are cached for a year, so it changes whenever a file is updated). */
function asset_version(): string {
    $t = 0;
    foreach (['app.css', 'store.js', 'admin.js', 'logo-mark.svg'] as $f) {
        $p = JC_ROOT . '/assets/' . $f;
        if (is_file($p)) $t = max($t, (int)filemtime($p));
    }
    return JC_VERSION . '.' . base_convert((string)$t, 10, 36);
}

/**
 * True while this copy has no administrator password but the previous store folder (public_html/apps1) still holds
 * the real data. Setup is then refused, so nobody can claim a fresh admin account before storage/ is moved here.
 */
function legacy_storage_pending(): bool {
    if (is_file(JC_PASS)) return false;
    $old = dirname(JC_ROOT) . '/apps1/storage/password.txt';
    return basename(JC_ROOT) !== 'apps1' && @is_file($old);
}

require_once __DIR__ . '/art.php';
