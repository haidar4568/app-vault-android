<?php
/*
 * App artwork: turns any uploaded or APK-extracted logo into a square display image that fills the rounded logo tile.
 *
 * The original upload is never modified. A separate display file (<app id>-<10 hex>.webp|png, 512 px max) is made
 * from it once and reused; its name is derived from the original's name, the processing version and the mode, so it
 * changes whenever the logo or the mode changes (clients cache logos permanently by URL).
 *
 * "auto" analyses the picture:
 *   - tile     a solid, nearly square picture surrounded by black / transparent padding (e.g. an orange square on
 *              black): the padding is removed and the picture fills the tile; the card's rounded corners clip it.
 *   - floating a logo drawn on a black / transparent background: padding is trimmed to a ~10% margin, the logo is
 *              centred and never made smaller than it was.
 *   - full     no uniform padding: near-square pictures fill the tile, others are fitted whole (nothing is cut).
 * "fill" forces tile treatment, "fit" always shows the whole logo with a margin, "original" turns processing off.
 */
declare(strict_types=1);

const JC_ART_VERSION = 1;
const JC_ART_MODES = ['auto', 'fill', 'fit', 'original'];
const JC_ART_SIZE = 512;
define('JC_ART_MAP', JC_STORAGE . '/art.json');

function art_available(): bool {
    return function_exists('imagecreatefromstring') && function_exists('imagecopyresampled') && function_exists('imagecolorat');
}

function art_mode(array $a): string {
    $m = (string)($a['art'] ?? 'auto');
    return in_array($m, JC_ART_MODES, true) ? $m : 'auto';
}

/** Deterministic display file name for a stored logo + mode (extension chosen when written). */
function art_base_name(string $logo, string $mode): string {
    return substr($logo, 0, 24) . '-' . substr(sha1($logo . '|' . JC_ART_VERSION . '|' . $mode), 0, 10);
}

/**
 * Display file for an app (stored name, relative to storage/), generating it on first use. Falls back to the original
 * logo when processing is off, unavailable or failed. Returns null when the app has no logo.
 */
function art_display(array $a, bool $generate = true): ?string {
    $logo = (string)($a['logo'] ?? '');
    if (!storage_path($logo)) return null;
    $mode = art_mode($a);
    if ($mode === 'original' || !art_available()) return $logo;
    $key = $logo . '|' . $mode;
    $map = art_map();
    if (isset($map[$key]) && is_array($map[$key])) {
        $f = $map[$key]['file'] ?? null;
        if ($f === null && ($map[$key]['v'] ?? 0) === JC_ART_VERSION) return $logo;   // processing failed before
        if (is_string($f) && storage_path($f)) return $f;
    }
    if (!$generate) return $logo;
    return art_lock(function () use ($logo, $mode, $key) {
        $map = read_json(JC_ART_MAP, []);
        $f = $map[$key]['file'] ?? null;
        if (is_string($f) && storage_path($f)) return $f;          // made by a parallel request meanwhile
        $res = null;
        try { $res = art_write(JC_STORAGE . '/' . $logo, art_base_name($logo, $mode), $mode); } catch (Throwable $e) { $res = null; }
        $map[$key] = ['file' => $res['file'] ?? null, 'kind' => $res['kind'] ?? 'failed', 'v' => JC_ART_VERSION];
        // forget entries for logos that are gone
        foreach ($map as $k => $_) if (!storage_path(explode('|', (string)$k)[0])) unset($map[$k]);
        write_json(JC_ART_MAP, $map);
        art_map($map);
        return $res['file'] ?? $logo;
    });
}

/** storage/art.json, read once per request. */
function art_map(?array $set = null): array {
    static $map = null;
    if ($set !== null) $map = $set;
    elseif ($map === null) $map = read_json(JC_ART_MAP, []);
    return $map;
}

/** Separate lock from the catalogue lock: image work must never hold up saves or downloads. */
function art_lock(callable $fn) {
    $fh = fopen(JC_STORAGE . '/.art.lock', 'c');
    if ($fh) flock($fh, LOCK_EX);
    try { return $fn(); } finally { if ($fh) { flock($fh, LOCK_UN); fclose($fh); } }
}

/** Display files belonging to an app record (to move them to the trash with a replaced or deleted logo). */
function art_files_of(array $a): array {
    $logo = (string)($a['logo'] ?? '');
    if ($logo === '') return [];
    $out = [];
    foreach (JC_ART_MODES as $m) {
        $b = art_base_name($logo, $m);
        foreach (['webp', 'png'] as $ext) if (is_file(JC_STORAGE . "/$b.$ext")) $out[] = "$b.$ext";
    }
    return $out;
}

/* ---------------------------------------------------------------------------------------------------------------- */

function art_load(string $path) {
    $data = @file_get_contents($path);
    if ($data === false || $data === '') return null;
    $im = @imagecreatefromstring($data);
    if (!$im) return null;
    if (!imageistruecolor($im)) imagepalettetotruecolor($im);
    imagealphablending($im, false);
    imagesavealpha($im, true);
    return $im;
}

/** Processes $src into storage/$base.(webp|png). Returns ['file'=>..., 'kind'=>...] or null. */
function art_write(string $src, string $base, string $mode): ?array {
    $im = art_load($src);
    if (!$im) return null;
    [$out, $kind] = art_render($im, $mode);
    imagedestroy($im);
    // A JPEG original is already lossy: high-quality lossy WebP keeps it as it is, at a fraction of lossless size.
    $jpeg = (@getimagesize($src)[2] ?? 0) === IMAGETYPE_JPEG;
    $file = art_save($out, JC_STORAGE . '/' . $base, $jpeg ? 92 : null);
    imagedestroy($out);
    if (!$file) return null;
    @chmod(JC_STORAGE . '/' . $file, 0644);
    return ['file' => $file, 'kind' => $kind];
}

/** Writes WebP when supported (lossless, or $quality for lossy sources), else PNG. Returns the file name. */
function art_save($img, string $pathNoExt, ?int $quality = null): ?string {
    $tmp = $pathNoExt . '.tmp' . bin2hex(random_bytes(3));
    $ext = 'png';
    $ok = false;
    if (function_exists('imagewebp') && defined('IMG_WEBP_LOSSLESS') && (imagetypes() & IMG_WEBP)) {
        $ok = @imagewebp($img, $tmp, $quality ?? IMG_WEBP_LOSSLESS);
        if ($ok && (filesize($tmp) ?: 0) > 0) $ext = 'webp'; else $ok = false;
    }
    if (!$ok) $ok = @imagepng($img, $tmp, 9);
    if (!$ok || !is_file($tmp) || filesize($tmp) === 0) { @unlink($tmp); return null; }
    if (!@rename($tmp, "$pathNoExt.$ext")) { @unlink($tmp); return null; }
    return basename($pathNoExt) . ".$ext";
}

/** Preview for the admin editor: processes an image file and returns [bytes, mime, kind] without storing anything. */
function art_preview(string $path, string $mode): ?array {
    $im = art_load($path);
    if (!$im) return null;
    if ($mode === 'original') { [$out, $kind] = [art_square_copy($im), 'original']; }
    else [$out, $kind] = art_render($im, $mode);
    imagedestroy($im);
    ob_start();
    imagepng($out, null, 6);
    imagedestroy($out);
    return [(string)ob_get_clean(), 'image/png', $kind];
}

function art_square_copy($im) {
    $w = imagesx($im); $h = imagesy($im);
    $s = min(JC_ART_SIZE, max($w, $h));
    $c = min($w, $h);
    return art_compose($im, ($w - $c) / 2, ($h - $c) / 2, $c, $s, null);
}

/* ---------------------------------------------------------------------------------------------------------------- */

/**
 * Pure analysis + composition. Returns [GdImage $square, string $kind].
 * All geometry is measured on a ≤256 px copy (fast on shared hosting), then applied to the full-size original.
 */
function art_render($im, string $mode): array {
    $W = imagesx($im); $H = imagesy($im);
    $a = art_analyse($im);
    $kind = $a['kind'];
    if ($mode === 'fill') $kind = $a['bg'] === 'none' ? 'full-fill' : 'tile';
    if ($mode === 'fit') $kind = 'fit';

    $bx = $a['bbox'];   // in original pixels: [x0, y0, x1, y1] (exclusive end)
    $bw = $bx[2] - $bx[0]; $bh = $bx[3] - $bx[1];
    $bgColor = $a['bg'] === 'transparent' ? null : $a['bgColor'];

    switch ($kind) {
        case 'tile': {
            // Remove the padding and the tile's own anti-aliased rim, then fill the square.
            $in = min($bw, $bh) * 0.015;
            $x0 = $bx[0] + $in; $y0 = $bx[1] + $in; $w = $bw - 2 * $in; $h = $bh - 2 * $in;
            $c = min($w, $h);   // auto only picks tiles that are nearly square, so this trims at most ~4% per side
            return [art_compose($im, $x0 + ($w - $c) / 2, $y0 + ($h - $c) / 2, $c, art_out_size($c), null), 'tile'];
        }
        case 'floating': {
            $sc = max($bw, $bh);
            $visible = min($W, $H);                // side shown before (the tile shows a centred square)
            $occ = $sc / $visible;
            if ($occ < 0.80) $c = $sc / 0.80;      // too much padding: enlarge to ~10% margin per side
            elseif ($occ <= 1.0) $c = $visible;    // already well sized: keep the size, just centre it
            else $c = $sc / 0.96;                  // content was being cut off: show it whole
            $cx = $bx[0] + $bw / 2; $cy = $bx[1] + $bh / 2;
            return [art_compose($im, $cx - $c / 2, $cy - $c / 2, $c, art_out_size($c), $bgColor, [0, 0, $W, $H]), 'floating'];
        }
        case 'fit': {
            $sc = max($bw, $bh);
            $c = $sc / 0.84;
            $cx = $bx[0] + $bw / 2; $cy = $bx[1] + $bh / 2;
            return [art_compose($im, $cx - $c / 2, $cy - $c / 2, $c, art_out_size($c), $a['bg'] === 'none' ? [12, 12, 13] : $bgColor, [0, 0, $W, $H]), 'fit'];
        }
        case 'full-fill': {
            $c = min($W, $H);
            return [art_compose($im, ($W - $c) / 2, ($H - $c) / 2, $c, art_out_size($c), null), 'tile'];
        }
        default: { // 'full'
            $ratio = $W / $H;
            if ($ratio >= 0.9 && $ratio <= 1 / 0.9) {
                $c = min($W, $H);
                return [art_compose($im, ($W - $c) / 2, ($H - $c) / 2, $c, art_out_size($c), null), 'full'];
            }
            $c = max($W, $H);
            $edge = art_edge_color($im, 0, 0, $W, $H) ?? [12, 12, 13];
            return [art_compose($im, ($W - $c) / 2, ($H - $c) / 2, $c, art_out_size($c), $edge, [0, 0, $W, $H]), 'full-fit'];
        }
    }
}

function art_out_size(float $srcSide): int { return (int)max(96, min(JC_ART_SIZE, round($srcSide))); }

/**
 * Copies the square [sx, sy, side] of $im to a new $out×$out image. Areas outside $clip (default: the whole image)
 * are filled with $fill (rgb array) or left transparent (null).
 */
function art_compose($im, float $sx, float $sy, float $side, int $out, ?array $fill, ?array $clip = null) {
    $W = imagesx($im); $H = imagesy($im);
    $dst = imagecreatetruecolor($out, $out);
    imagealphablending($dst, false);
    imagesavealpha($dst, true);
    $bg = $fill ? imagecolorallocatealpha($dst, $fill[0], $fill[1], $fill[2], 0) : imagecolorallocatealpha($dst, 0, 0, 0, 127);
    imagefilledrectangle($dst, 0, 0, $out - 1, $out - 1, $bg);
    [$cx, $cy, $cw, $ch] = $clip ?? [0, 0, $W, $H];
    // intersect the requested square with the clip rectangle
    $ix0 = max($sx, $cx); $iy0 = max($sy, $cy);
    $ix1 = min($sx + $side, $cx + $cw, $W); $iy1 = min($sy + $side, $cy + $ch, $H);
    if ($ix1 - $ix0 >= 1 && $iy1 - $iy0 >= 1) {
        $k = $out / $side;
        $dx = (int)round(($ix0 - $sx) * $k); $dy = (int)round(($iy0 - $sy) * $k);
        $dw = max(1, (int)round(($ix1 - $sx) * $k) - $dx); $dh = max(1, (int)round(($iy1 - $sy) * $k) - $dy);
        imagealphablending($dst, $fill !== null);   // blend semi-transparent edges onto the fill colour
        imagecopyresampled($dst, $im, $dx, $dy, (int)round($ix0), (int)round($iy0), $dw, $dh, (int)round($ix1 - $ix0), (int)round($iy1 - $iy0));
        imagealphablending($dst, false);
    }
    return $dst;
}

/** Median-ish colour of the rectangle's outer rim when it is uniform (stdev small), else null. */
function art_edge_color($im, int $x, int $y, int $w, int $h): ?array {
    $pts = [];
    $n = 48;
    for ($i = 0; $i < $n; $i++) {
        $t = ($i + 0.5) / $n;
        $pts[] = [$x + (int)($t * ($w - 1)), $y + 1];
        $pts[] = [$x + (int)($t * ($w - 1)), $y + $h - 2];
        $pts[] = [$x + 1, $y + (int)($t * ($h - 1))];
        $pts[] = [$x + $w - 2, $y + (int)($t * ($h - 1))];
    }
    $s = [0, 0, 0]; $q = [0, 0, 0]; $c = 0;
    foreach ($pts as [$px, $py]) {
        $px = max(0, min(imagesx($im) - 1, $px)); $py = max(0, min(imagesy($im) - 1, $py));
        $v = imagecolorat($im, $px, $py);
        if ((($v >> 24) & 0x7F) > 64) continue;
        $rgb = [($v >> 16) & 255, ($v >> 8) & 255, $v & 255];
        for ($k = 0; $k < 3; $k++) { $s[$k] += $rgb[$k]; $q[$k] += $rgb[$k] ** 2; }
        $c++;
    }
    if ($c < count($pts) * 0.8) return null;
    $mean = []; $var = 0;
    for ($k = 0; $k < 3; $k++) { $mean[$k] = $s[$k] / $c; $var += $q[$k] / $c - $mean[$k] ** 2; }
    if (sqrt(max(0, $var)) > 18) return null;
    return array_map(fn($m) => (int)round($m), $mean);
}

/**
 * Measures background kind ('transparent' | 'dark' | 'none'), its colour, the content bounding box (in original
 * pixels) and whether the content is a solid tile or a floating logo.
 */
function art_analyse($im): array {
    $W = imagesx($im); $H = imagesy($im);
    $s = min(1.0, 256 / max($W, $H));
    $w = max(1, (int)round($W * $s)); $h = max(1, (int)round($H * $s));
    $sm = imagecreatetruecolor($w, $h);
    imagealphablending($sm, false); imagesavealpha($sm, true);
    imagefilledrectangle($sm, 0, 0, $w - 1, $h - 1, imagecolorallocatealpha($sm, 0, 0, 0, 127));
    imagecopyresampled($sm, $im, 0, 0, 0, 0, $w, $h, $W, $H);

    // Per pixel: opacity 0..1 and brightness (max channel × opacity).
    $op = []; $br = [];
    for ($y = 0; $y < $h; $y++) for ($x = 0; $x < $w; $x++) {
        $v = imagecolorat($sm, $x, $y);
        $o = (127 - (($v >> 24) & 0x7F)) / 127;
        $op[] = $o;
        $br[] = max(($v >> 16) & 255, ($v >> 8) & 255, $v & 255) * $o;
    }

    // Border ring (≈1.5% thick) decides the background kind.
    $t = max(1, (int)round(min($w, $h) * 0.015));
    $nT = 0; $nD = 0; $n = 0; $sum = [0, 0, 0]; $nc = 0;
    for ($y = 0; $y < $h; $y++) for ($x = 0; $x < $w; $x++) {
        if ($x >= $t && $x < $w - $t && $y >= $t && $y < $h - $t) continue;
        $i = $y * $w + $x; $n++;
        if ($op[$i] < 0.1) $nT++;
        if ($op[$i] < 0.1 || $br[$i] <= 34) {
            $nD++;
            if ($op[$i] >= 0.5) { $v = imagecolorat($sm, $x, $y); $sum[0] += ($v >> 16) & 255; $sum[1] += ($v >> 8) & 255; $sum[2] += $v & 255; $nc++; }
        }
    }
    $bg = $nT >= 0.9 * $n ? 'transparent' : ($nD >= 0.9 * $n ? 'dark' : 'none');
    $bgColor = $nc ? array_map(fn($v) => (int)round($v / $nc), $sum) : [0, 0, 0];

    $full = ['kind' => 'full', 'bg' => 'none', 'bgColor' => [12, 12, 13], 'bbox' => [0, 0, $W, $H]];
    if ($bg === 'none') { imagedestroy($sm); return $full; }

    $isContent = $bg === 'transparent'
        ? fn($i) => $op[$i] > 0.16
        : fn($i) => $op[$i] > 0.16 && $br[$i] > 40;
    $rows = array_fill(0, $h, 0); $cols = array_fill(0, $w, 0);
    for ($y = 0; $y < $h; $y++) for ($x = 0; $x < $w; $x++) if ($isContent($y * $w + $x)) { $rows[$y]++; $cols[$x]++; }
    $minR = max(2, (int)ceil($w * 0.004)); $minC = max(2, (int)ceil($h * 0.004));
    $y0 = 0; while ($y0 < $h && $rows[$y0] < $minR) $y0++;
    $y1 = $h - 1; while ($y1 > $y0 && $rows[$y1] < $minR) $y1--;
    $x0 = 0; while ($x0 < $w && $cols[$x0] < $minC) $x0++;
    $x1 = $w - 1; while ($x1 > $x0 && $cols[$x1] < $minC) $x1--;
    if ($y0 >= $h || $x0 >= $w || $x1 - $x0 < 4 || $y1 - $y0 < 4) { imagedestroy($sm); return $full + ['empty' => true]; }

    // Solid tile? The middle half of every bbox edge (just inside it) must be ≥90% content.
    $bw = $x1 - $x0 + 1; $bh = $y1 - $y0 + 1;
    $d = max(1, (int)round(min($bw, $bh) * 0.03));
    $edge = function (bool $horiz, int $fixed) use ($x0, $y0, $bw, $bh, $w, $isContent) {
        $len = $horiz ? $bw : $bh; $from = (int)floor($len * 0.25); $to = (int)ceil($len * 0.75);
        $hit = 0; $tot = 0;
        for ($k = $from; $k < $to; $k++) {
            $i = $horiz ? $fixed * $w + ($x0 + $k) : ($y0 + $k) * $w + $fixed;
            $tot++; if ($isContent($i)) $hit++;
        }
        return $tot ? $hit / $tot : 0;
    };
    // Only a nearly square solid picture is a tile; a wide solid shape (a banner, a play button) is a floating logo.
    $tile = $bw / $bh >= 0.92 && $bw / $bh <= 1 / 0.92
        && $edge(true, $y0 + $d) >= 0.9 && $edge(true, $y1 - $d) >= 0.9 && $edge(false, $x0 + $d) >= 0.9 && $edge(false, $x1 - $d) >= 0.9;
    imagedestroy($sm);

    // back to original pixels (bbox end exclusive), slightly generous so anti-aliased edges are kept
    $k = 1 / $s;
    $bbox = [max(0, ($x0 - 0.5) * $k), max(0, ($y0 - 0.5) * $k), min($W, ($x1 + 1.5) * $k), min($H, ($y1 + 1.5) * $k)];
    $padding = max($bbox[0], $bbox[1], $W - $bbox[2], $H - $bbox[3]) / max($W, $H);
    if ($padding < 0.015) return $full;   // effectively no padding
    return ['kind' => $tile ? 'tile' : 'floating', 'bg' => $bg, 'bgColor' => $bgColor, 'bbox' => $bbox];
}
