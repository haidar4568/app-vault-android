<?php
/* JSON API. Public: apps, hit. Admin (session + X-CSRF header): limits, upload_*, save, delete, direct. */
declare(strict_types=1);

$action = (string)$_GET['api'];
$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';

/* ---------- public ---------- */

if ($action === 'apps') {
    $mtime = is_file(JC_DB) ? filemtime(JC_DB) : 0;
    $etag = '"c' . dechex($mtime) . '-' . dechex(is_file(JC_DB) ? filesize(JC_DB) : 0) . (config()['direct'] ? 'd' : 'p') . '"';
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-cache');            // always revalidate; 304 keeps it to a few bytes
    header('ETag: ' . $etag);
    header('X-Content-Type-Options: nosniff');
    if (trim($_SERVER['HTTP_IF_NONE_MATCH'] ?? '') === $etag) { http_response_code(304); exit; }
    echo json_encode(['store' => JC_BRAND, 'apiVersion' => 1, 'updated' => $mtime, 'apps' => public_catalogue()], JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    exit;
}

if ($action === 'hit') {
    if ($method !== 'POST') json_out(['error' => 'POST required'], 405);
    $id = (string)($_POST['id'] ?? '');
    if (preg_match(JC_ID_RE, $id) && find_app(load_apps(), $id) !== null) stats_hit($id);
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

            // Validate the completed APK *before* touching the catalogue: the old APK stays live until this passes.
            $newApk = null;
            if ($token !== '') {
                clearstatcache();
                $m = read_json(upload_meta_path($token), []);
                $part = upload_part_path($token);
                if (!is_file($part) || filesize($part) !== (int)$m['size']) throw new RuntimeException('The APK upload is not complete yet.');
                if ($problem = apk_problem($part)) { @unlink($part); @unlink(upload_meta_path($token)); throw new RuntimeException($problem); }
            }
            $result = with_lock(function () use ($id, $name, $version, $vcode, $package, $token) {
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
                    if (!empty($a['logo'])) $oldFiles[] = $a['logo'];
                    $a['logo'] = $logo;
                    @chmod(JC_STORAGE . '/' . $logo, 0644);
                }
                $a['name'] = $name;
                $a['version'] = $version;
                if ($vcode !== '') $a['versionCode'] = (int)$vcode; else unset($a['versionCode']);
                if ($package !== '') $a['package'] = $package; else unset($a['package']);
                $a['updated'] = time();
                if ($index === null) $apps[] = $a; else $apps[$index] = $a;
                save_apps($apps);
                foreach ($oldFiles as $f) trash_file($f);
                return $a;
            });
            json_out(['ok' => true, 'app' => app_public($result)]);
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
            });
            json_out(['ok' => true]);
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
