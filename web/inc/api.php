<?php
/* JSON API. Public: apps, hit. Admin (session + X-CSRF header): limits, list, upload_*, save, order, publish, art_preview, delete, direct. */
declare(strict_types=1);

$action = (string)$_GET['api'];
$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';

/* ---------- public ---------- */

if ($action === 'apps') {
    // The ETag is a hash of the exact response, so any visible change (publish, new version, logo, size, address)
    // makes clients download the catalogue again, and nothing else does.
    [$body, $etag] = catalogue_document();
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-cache');            // always revalidate; 304 keeps it to a few bytes
    header('ETag: ' . $etag);
    header('X-Content-Type-Options: nosniff');
    // Compression modules may hand the tag back as W/"…" or "…-gzip" (Apache mod_deflate): both still match.
    foreach (explode(',', (string)($_SERVER['HTTP_IF_NONE_MATCH'] ?? '')) as $tag) {
        $tag = preg_replace(['/^W\//', '/-(gzip|br|deflate|zstd)"$/'], ['', '"'], trim($tag));
        if ($tag === $etag) { http_response_code(304); exit; }
    }
    echo $body;
    exit;
}

if ($action === 'hit') {
    if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
    $id = (string)($_POST['id'] ?? '');
    $apps = load_apps();
    if (preg_match(JC_ID_RE, $id) && ($i = find_app($apps, $id)) !== null && is_published($apps[$i])) stats_hit($id);
    http_response_code(204);
    exit;
}

/* ---------- administrator ---------- */

start_admin_session();
if (!is_admin()) json_out(['error' => 'Your session has expired. Please sign in again.', 'auth' => false], 401);
if ($method !== 'GET' && !csrf_ok($_SERVER['HTTP_X_CSRF'] ?? ($_POST['csrf'] ?? null))) {
    json_out(['error' => 'Security token expired. Refresh the page.'], 403);
}
session_write_close(); // release the session lock so parallel requests (chunks, polling) never queue

function upload_meta_path(string $t): string { return JC_UPLOADS . '/' . $t . '.json'; }
function upload_part_path(string $t): string { return JC_UPLOADS . '/' . $t . '.part'; }
function upload_token(): string {
    $t = (string)($_GET['upload'] ?? $_POST['upload'] ?? '');
    if (!preg_match('/^[a-f0-9]{32}$/', $t) || !is_file(upload_meta_path($t))) json_out(['error' => 'Upload not found or expired. Please start again.', 'gone' => true], 404);
    return $t;
}
/** The current order as the admin panel needs it after any change: apps (id, position, category) and the base. */
function order_state(): array {
    $apps = load_apps();
    return ['base' => order_fingerprint($apps),
        'positions' => array_map(fn($a) => ['id' => $a['id'], 'position' => (int)($a['sort_order'] ?? 0), 'category' => clean_category($a['category'] ?? '')], $apps)];
}
function body_json(): array {
    $d = json_decode((string)file_get_contents('php://input'), true);
    return is_array($d) ? $d : [];
}

try {
    switch ($action) {
        case 'limits':
            json_out([
                'chunk' => chunk_size(),
                'upload_max_filesize' => ini_get('upload_max_filesize'),
                'post_max_size' => ini_get('post_max_size'),
                'max_execution_time' => ini_get('max_execution_time'),
                'memory_limit' => ini_get('memory_limit'),
                'php' => PHP_VERSION,
                'zip' => class_exists('ZipArchive'),
                'gd' => function_exists('imagecreatefromstring'),
                'direct' => !empty(config()['direct']),
            ]);

        case 'upload_init': {
            $d = body_json();
            $size = (int)($d['size'] ?? 0);
            $name = (string)($d['name'] ?? '');
            if ($size <= 0 || $size > 4 * 1073741824) throw new RuntimeException('Invalid file size.');
            if (strtolower(pathinfo($name, PATHINFO_EXTENSION)) !== 'apk') throw new RuntimeException('Please choose an .apk file.');
            purge_uploads();
            $resume = (string)($d['resume'] ?? '');
            if (preg_match('/^[a-f0-9]{32}$/', $resume) && is_file(upload_meta_path($resume))) {
                $m = read_json(upload_meta_path($resume), []);
                if ((int)($m['size'] ?? -1) === $size && ($m['name'] ?? '') === $name && is_file(upload_part_path($resume))) {
                    clearstatcache();
                    json_out(['upload' => $resume, 'offset' => filesize(upload_part_path($resume)), 'chunk' => chunk_size(), 'resumed' => true]);
                }
            }
            $free = @disk_free_space(JC_STORAGE);
            if ($free !== false && $free < $size * 1.05) throw new RuntimeException('Not enough free storage on the server for this file.');
            $t = bin2hex(random_bytes(16));
            if (@file_put_contents(upload_part_path($t), '') === false) throw new RuntimeException('Upload folder is not writable.');
            write_json(upload_meta_path($t), ['size' => $size, 'name' => $name, 'created' => time()]);
            json_out(['upload' => $t, 'offset' => 0, 'chunk' => chunk_size()]);
        }

        case 'upload_status': {
            $t = upload_token();
            clearstatcache();
            $m = read_json(upload_meta_path($t), []);
            json_out(['upload' => $t, 'offset' => filesize(upload_part_path($t)), 'size' => (int)$m['size']]);
        }

        case 'upload_chunk': {
            if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
            $t = upload_token();
            $m = read_json(upload_meta_path($t), []);
            $total = (int)$m['size'];
            $offset = (int)($_GET['offset'] ?? -1);
            $out = fopen(upload_part_path($t), 'cb');
            if (!$out || !flock($out, LOCK_EX | LOCK_NB)) json_out(['error' => 'This upload is busy. Retrying…', 'busy' => true], 409);
            clearstatcache();
            $have = filesize(upload_part_path($t));
            if ($offset !== $have) { flock($out, LOCK_UN); fclose($out); json_out(['error' => 'Offset mismatch', 'offset' => $have], 409); }
            @set_time_limit(300);
            fseek($out, $have);
            $in = fopen('php://input', 'rb');
            $max = min($total - $have, chunk_size() + 1048576);
            $copied = stream_copy_to_stream($in, $out, $max);
            fflush($out);
            fclose($in);
            clearstatcache();
            $now = filesize(upload_part_path($t));
            if ($copied === false || ($copied === 0 && $have < $total && (int)($_SERVER['CONTENT_LENGTH'] ?? 0) > 0)) {
                ftruncate($out, $have);
                flock($out, LOCK_UN); fclose($out);
                throw new RuntimeException('The server could not store the data. Storage may be full.');
            }
            flock($out, LOCK_UN);
            fclose($out);
            touch(upload_meta_path($t));
            json_out(['offset' => $now, 'size' => $total]);
        }

        case 'upload_abort': {
            $t = upload_token();
            @unlink(upload_part_path($t));
            @unlink(upload_meta_path($t));
            json_out(['ok' => true]);
        }

        case 'save': {
            if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
            $name = trim((string)($_POST['name'] ?? ''));
            $version = trim((string)($_POST['version'] ?? ''));
            $vcode = trim((string)($_POST['versionCode'] ?? ''));
            $package = trim((string)($_POST['package'] ?? ''));
            if ($name === '' || mb_strlen($name) > 80) throw new RuntimeException('Enter an app name (up to 80 characters).');
            if (mb_strlen($version) > 40) throw new RuntimeException('Version is too long.');
            if ($vcode !== '' && !ctype_digit($vcode)) throw new RuntimeException('Version code must be a whole number.');
            if ($package !== '' && !preg_match('/^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$/', $package)) throw new RuntimeException('Package name looks invalid.');
            $token = (string)($_POST['upload'] ?? '');
            if ($token !== '' && (!preg_match('/^[a-f0-9]{32}$/', $token) || !is_file(upload_meta_path($token)))) throw new RuntimeException('The uploaded APK expired. Please upload it again.');
            $id = (string)($_POST['id'] ?? '');
            $publish = !isset($_POST['published']) || $_POST['published'] === '1';
            $artMode = (string)($_POST['art'] ?? 'auto');
            $category = isset($_POST['category']) ? clean_category($_POST['category']) : null;
            if (!in_array($artMode, JC_ART_MODES, true)) throw new RuntimeException('Unknown artwork mode.');

            // Validate the completed APK *before* touching the catalogue: the old APK stays live until this passes.
            $newApk = null;
            if ($token !== '') {
                clearstatcache();
                $m = read_json(upload_meta_path($token), []);
                $part = upload_part_path($token);
                if (!is_file($part) || filesize($part) !== (int)$m['size']) throw new RuntimeException('The APK upload is not complete yet.');
                if ($problem = apk_problem($part)) { @unlink($part); @unlink(upload_meta_path($token)); throw new RuntimeException($problem); }
            }
            $result = with_lock(function () use ($id, $name, $version, $vcode, $package, $token, $publish, $artMode, $category) {
                $apps = load_apps();
                $index = $id !== '' ? find_app($apps, $id) : null;
                if ($id !== '' && $index === null) throw new RuntimeException('This app no longer exists.');
                $a = $index === null ? ['id' => bin2hex(random_bytes(12)), 'logo' => '', 'file' => '', 'added' => time()] : $apps[$index];
                if ($index === null && $token === '') throw new RuntimeException('Choose an APK file to upload.');
                $oldFiles = [];
                if ($token !== '') {
                    $file = $a['id'] . '-' . bin2hex(random_bytes(5)) . '.apk';
                    if (!@rename(upload_part_path($token), JC_STORAGE . '/' . $file)) throw new RuntimeException('Unable to move the APK into storage.');
                    @unlink(upload_meta_path($token));
                    @chmod(JC_STORAGE . '/' . $file, 0644);
                    if (!empty($a['file'])) $oldFiles[] = $a['file'];
                    $a['file'] = $file;
                }
                $icon = $_FILES['icon'] ?? null;
                if ($icon && $icon['error'] !== UPLOAD_ERR_NO_FILE) {
                    if ($icon['error'] !== UPLOAD_ERR_OK) throw new RuntimeException('Logo upload failed (error ' . (int)$icon['error'] . ').');
                    $logo = store_logo($icon['tmp_name'], $a['id']);
                    if (!empty($a['logo'])) { $oldFiles[] = $a['logo']; array_push($oldFiles, ...art_files_of($a)); }
                    $a['logo'] = $logo;
                    @chmod(JC_STORAGE . '/' . $logo, 0644);
                }
                $a['name'] = $name;
                $a['version'] = $version;
                if ($vcode !== '') $a['versionCode'] = (int)$vcode; else unset($a['versionCode']);
                if ($package !== '') $a['package'] = $package; else unset($a['package']);
                $a['art'] = $artMode;
                $wasPublished = $index !== null && is_published($apps[$index]);
                $a['published'] = $publish;
                if ($publish && !$wasPublished) $a['publishedAt'] = time();
                $a['updated'] = time();
                // Position: an update keeps it; a new app (or one moved to another category) goes to the bottom.
                $oldCat = clean_category($a['category'] ?? '');
                if ($category !== null) { if ($category === '') unset($a['category']); else $a['category'] = $category; }
                if ($index === null || clean_category($a['category'] ?? '') !== $oldCat) $a['sort_order'] = next_sort_order($apps) + 0.5;
                if ($index === null) $apps[] = $a; else $apps[$index] = $a;
                $saved = save_apps($apps);
                $a = $saved[find_app($saved, $a['id'])];
                // Files still used by the new record (same logo, same art) are kept.
                $keep = array_merge([$a['file'], $a['logo']], art_files_of($a));
                foreach (array_unique($oldFiles) as $f) if (!in_array($f, $keep, true)) trash_file($f);
                return $a;
            });
            json_out(['ok' => true, 'app' => admin_app($result)] + order_state());
        }

        case 'list': {
            // The admin list as the dashboard shows it, so the panel can refresh itself without reloading the page.
            $st = stats();
            json_out(['apps' => array_map(fn($a) => admin_app($a, $st), load_apps())] + order_state());
        }

        case 'order': {
            // Saves the manual order: {order:[ids in display order], categories:[names in order], base:fingerprint}.
            // "base" is the order the administrator started from; if anyone changed the catalogue since, nothing is
            // saved and the panel reloads, so two people reordering at once can never mix their changes.
            if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
            $b = body_json();
            $ids = array_values(array_map('strval', is_array($b['order'] ?? null) ? $b['order'] : []));
            $cats = array_values(array_map('clean_category', is_array($b['categories'] ?? null) ? $b['categories'] : []));
            $base = (string)($b['base'] ?? '');
            $res = with_lock(function () use ($ids, $cats, $base) {
                $apps = load_apps();
                if (!hash_equals(order_fingerprint($apps), $base)) return null;
                $current = array_column($apps, 'id');
                $sortedA = $current; sort($sortedA);
                $sortedB = $ids; sort($sortedB);
                if ($sortedA !== $sortedB || count(array_unique($ids)) !== count($ids)) return null;
                if (count(array_unique($cats)) !== count($cats) || array_diff(used_categories($apps), $cats)) throw new RuntimeException('The category list is incomplete. Reload the page and try again.');
                $pos = array_flip($ids);
                foreach ($apps as &$a) $a['sort_order'] = $pos[$a['id']] + 1;
                unset($a);
                write_json(JC_CATS, ['order' => $cats]);
                save_apps($apps);
                return true;
            });
            if ($res === null) json_out(['error' => 'The catalogue was changed in another window or by another administrator. The latest order has been loaded; please make your changes again.', 'conflict' => true] + order_state(), 409);
            json_out(['ok' => true] + order_state());
        }

        case 'publish': {
            if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
            $b = body_json();
            $id = (string)($b['id'] ?? '');
            $on = !empty($b['on']);
            $result = with_lock(function () use ($id, $on) {
                $apps = load_apps();
                $i = find_app($apps, $id);
                if ($i === null) throw new RuntimeException('This app no longer exists.');
                if ($on && !storage_path($apps[$i]['file'] ?? '')) throw new RuntimeException('Upload an APK before publishing this app.');
                if (is_published($apps[$i]) !== $on) {
                    $apps[$i]['published'] = $on;
                    if ($on) $apps[$i]['publishedAt'] = time();
                    save_apps($apps);
                }
                return $apps[$i];
            });
            json_out(['ok' => true, 'app' => admin_app($result)] + order_state());
        }

        case 'art_preview': {
            // Shows the administrator exactly what the store will display, before saving. Nothing is stored.
            if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
            $mode = (string)($_POST['art'] ?? 'auto');
            if (!in_array($mode, JC_ART_MODES, true)) $mode = 'auto';
            if (!art_available()) json_out(['error' => 'Image processing (PHP GD) is not available on this server; logos are shown as uploaded.'], 501);
            $src = null;
            $img = $_FILES['image'] ?? null;
            if ($img && $img['error'] === UPLOAD_ERR_OK) {
                if ($img['size'] > 8 * 1048576) throw new RuntimeException('Logo is larger than 8 MB.');
                $mime = (new finfo(FILEINFO_MIME_TYPE))->file($img['tmp_name']);
                if (!in_array($mime, ['image/png', 'image/jpeg', 'image/webp'], true)) throw new RuntimeException('Logos must be PNG, JPEG or WebP images.');
                $src = $img['tmp_name'];
            } else {
                $apps = load_apps();
                $i = find_app($apps, (string)($_POST['id'] ?? ''));
                if ($i !== null) $src = storage_path($apps[$i]['logo'] ?? '');
            }
            if (!$src) throw new RuntimeException('No image to preview.');
            $p = art_preview($src, $mode);
            if (!$p) throw new RuntimeException('The image could not be read.');
            header('Content-Type: ' . $p[1]);
            header('Cache-Control: no-store');
            header('X-Art-Kind: ' . $p[2]);
            header('X-Content-Type-Options: nosniff');
            echo $p[0];
            exit;
        }

        case 'delete': {
            $id = (string)(body_json()['id'] ?? '');
            with_lock(function () use ($id) {
                $apps = load_apps();
                $i = find_app($apps, $id);
                if ($i === null) throw new RuntimeException('App not found.');
                $a = $apps[$i];
                unset($apps[$i]);
                save_apps($apps);
                trash_file($a['file'] ?? null);
                trash_file($a['logo'] ?? null);
                foreach (art_files_of($a) as $f) trash_file($f);
            });
            json_out(['ok' => true] + order_state());
        }

        case 'direct': {
            // Admin dashboard self-test result: can the web server serve storage/*.apk directly?
            $on = !empty(body_json()['on']);
            if ($on !== !empty(config()['direct'])) set_config('direct', $on);
            json_out(['ok' => true, 'direct' => $on]);
        }
    }
    json_out(['error' => 'Unknown action'], 404);
} catch (Throwable $e) {
    json_out(['error' => $e->getMessage()], 400);
}
