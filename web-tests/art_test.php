<?php
/*
 * Artwork processing tests (run: php web-tests/art_test.php). Synthetic images only, drawn with GD, covering the
 * cases seen in real stores: a solid tile with black or transparent padding (the "Downloader" case), off-centre
 * padding, floating logos on black / transparent, wide shapes, full-bleed pictures, tiny icons, text near the edge.
 */
declare(strict_types=1);
require __DIR__ . '/../web/inc/lib.php';

$fails = 0; $count = 0;
function check(string $name, bool $ok, string $detail = ''): void {
    global $fails, $count; $count++;
    if (!$ok) $fails++;
    printf("%s %s%s\n", $ok ? 'ok  ' : 'FAIL', $name, $ok || $detail === '' ? '' : "  ($detail)");
}
function canvas(int $w, int $h, ?array $rgb) {
    $im = imagecreatetruecolor($w, $h);
    imagealphablending($im, false); imagesavealpha($im, true);
    $c = $rgb ? imagecolorallocatealpha($im, $rgb[0], $rgb[1], $rgb[2], 0) : imagecolorallocatealpha($im, 0, 0, 0, 127);
    imagefilledrectangle($im, 0, 0, $w - 1, $h - 1, $c);
    imagealphablending($im, true);
    return $im;
}
function col($im, array $rgb, int $alpha = 0) { return imagecolorallocatealpha($im, $rgb[0], $rgb[1], $rgb[2], $alpha); }
function px($im, int $x, int $y): array {
    $v = imagecolorat($im, $x, $y);
    return [($v >> 16) & 255, ($v >> 8) & 255, $v & 255, 127 - (($v >> 24) & 0x7F)];
}
function near(array $p, array $rgb, int $tol = 40): bool {
    return $p[3] > 120 && abs($p[0] - $rgb[0]) <= $tol && abs($p[1] - $rgb[1]) <= $tol && abs($p[2] - $rgb[2]) <= $tol;
}
/** Bounding box of pixels matching $pred, as [x0, y0, x1, y1] inclusive, or null. */
function bbox($im, callable $pred): ?array {
    $w = imagesx($im); $h = imagesy($im); $b = null;
    for ($y = 0; $y < $h; $y++) for ($x = 0; $x < $w; $x++) if ($pred(px($im, $x, $y))) {
        $b = $b ? [min($b[0], $x), min($b[1], $y), max($b[2], $x), max($b[3], $y)] : [$x, $y, $x, $y];
    }
    return $b;
}
function corners_are($out, array $rgb, float $at = 0.03): bool {
    $s = imagesx($out); $i = (int)round($s * $at); $j = $s - 1 - $i;
    foreach ([[$i, $i], [$j, $i], [$i, $j], [$j, $j]] as [$x, $y]) if (!near(px($out, $x, $y), $rgb)) return false;
    return true;
}
/** Draws a "Downloader"-style tile: orange square, white arrow, white bar of text near the bottom edge. */
function tile_on($bg, int $W, int $H, int $x, int $y, int $side) {
    $im = canvas($W, $H, $bg);
    $or = [245, 129, 52];
    imagefilledrectangle($im, $x, $y, $x + $side - 1, $y + $side - 1, col($im, $or));
    $wht = col($im, [255, 255, 255]);
    $cx = $x + $side / 2;
    imagefilledrectangle($im, (int)($cx - $side * .08), $y + (int)($side * .1), (int)($cx + $side * .08), $y + (int)($side * .45), $wht);
    imagefilledpolygon($im, [(int)($cx - $side * .25), $y + (int)($side * .4), (int)($cx + $side * .25), $y + (int)($side * .4), (int)$cx, $y + (int)($side * .65)], $wht);
    imagefilledrectangle($im, $x + (int)($side * .12), $y + (int)($side * .82), $x + (int)($side * .88), $y + (int)($side * .9), $wht);  // "text"
    return $im;
}
$ORANGE = [245, 129, 52];

/* ---------- 1–3: solid tile with padding (the Downloader case) ---------- */
foreach ([
    'tile on black padding' => [[0, 0, 0], 512, 512, 26, 26, 460],
    'tile on transparent padding' => [null, 512, 512, 40, 40, 432],
    'tile on near-black JPEG-like padding' => [[14, 12, 13], 600, 600, 60, 60, 480],
    'tile with uneven padding' => [[0, 0, 0], 600, 520, 140, 50, 400],
] as $name => [$bg, $W, $H, $x, $y, $side]) {
    $im = tile_on($bg, $W, $H, $x, $y, $side);
    $a = art_analyse($im);
    [$out, $kind] = art_render($im, 'auto');
    check("$name: detected as tile", $kind === 'tile', "kind=$kind bg={$a['bg']}");
    check("$name: no padding left (corners are orange)", corners_are($out, $ORANGE, 0.01));
    check("$name: square output ≤ 512", imagesx($out) === imagesy($out) && imagesx($out) <= 512);
    $txt = bbox($out, fn($p) => $p[0] > 240 && $p[1] > 240 && $p[2] > 240);
    $s = imagesx($out);
    check("$name: text near the bottom edge is kept", $txt && $txt[3] >= $s * 0.85 && $txt[3] <= $s - 2 && $txt[0] >= 2 && $txt[2] <= $s - 3, json_encode($txt));
}

/* ---------- 4: round logo on transparent: floating, never cut, never stretched ---------- */
$im = canvas(512, 512, null);
imagefilledellipse($im, 256, 256, 240, 240, col($im, [30, 136, 229]));
[$out, $kind] = art_render($im, 'auto');
$b = bbox($out, fn($p) => $p[3] > 120 && $p[2] > 150);
$s = imagesx($out);
check('circle on transparent: floating', $kind === 'floating', $kind);
check('circle: corners stay transparent', px($out, 2, 2)[3] < 10 && px($out, $s - 3, $s - 3)[3] < 10);
check('circle: enlarged to ~80% with a margin, not cut', $b && $b[0] >= $s * 0.07 && $b[2] <= $s * 0.93 && ($b[2] - $b[0]) >= $s * 0.74, json_encode($b));
check('circle: aspect ratio kept', $b && abs(($b[2] - $b[0]) - ($b[3] - $b[1])) <= 3);

/* ---------- 5: wide play button on black: floating, aspect kept, margin on all sides ---------- */
$im = canvas(1024, 1024, [24, 24, 27]);
imagefilledrectangle($im, 232, 340, 792, 684, col($im, [229, 57, 53]));
[$out, $kind] = art_render($im, 'auto');
$b = bbox($out, fn($p) => $p[0] > 180 && $p[1] < 110);
$s = imagesx($out);
check('wide shape on dark: floating (not stretched into a tile)', $kind === 'floating', $kind);
check('wide shape: margin left/right', $b && $b[0] >= $s * 0.08 && $b[2] <= $s * 0.92, json_encode($b));
check('wide shape: aspect ratio kept', $b && abs(($b[2] - $b[0] + 1) / ($b[3] - $b[1] + 1) - 560 / 344) < 0.05, json_encode($b));
check('wide shape: background colour kept', near(px($out, 3, 3), [24, 24, 27], 6));

/* ---------- 6: logo that already fills well: size unchanged ---------- */
$im = canvas(512, 512, [0, 0, 0]);
imagefilledrectangle($im, 40, 120, 471, 390, col($im, [217, 180, 95]));   // occupies 84% of the width
[$out, $kind] = art_render($im, 'auto');
$b = bbox($out, fn($p) => $p[0] > 150);
check('well-sized floating logo: not made smaller or bigger', $b && abs(($b[2] - $b[0] + 1) / imagesx($out) - 432 / 512) < 0.02, json_encode($b));

/* ---------- 7: full-bleed square picture: untouched framing ---------- */
$im = canvas(400, 400, [200, 40, 40]);
imagefilledrectangle($im, 0, 0, 199, 399, col($im, [40, 40, 200]));
[$out, $kind] = art_render($im, 'auto');
check('full-bleed square: kind full', $kind === 'full', $kind);
check('full-bleed square: both halves kept', near(px($out, 2, 200), [40, 40, 200]) && near(px($out, imagesx($out) - 3, 200), [200, 40, 40]));

/* ---------- 8: wide picture without padding: shown whole, nothing cut ---------- */
$im = canvas(800, 400, [90, 160, 60]);
imagefilledrectangle($im, 0, 150, 30, 250, col($im, [255, 0, 255]));      // markers touching the left and right edges
imagefilledrectangle($im, 769, 150, 799, 250, col($im, [255, 0, 255]));
[$out, $kind] = art_render($im, 'auto');
$b = bbox($out, fn($p) => $p[0] > 200 && $p[1] < 60 && $p[2] > 200);
check('wide picture: shown whole', $kind === 'full-fit' && $b && $b[0] <= 2 && $b[2] >= imagesx($out) - 3, "$kind " . json_encode($b));

/* ---------- 9: text close to the bottom of a floating logo is never cut ---------- */
$im = canvas(512, 512, [0, 0, 0]);
imagefilledrectangle($im, 150, 150, 362, 300, col($im, [217, 180, 95]));
imagefilledrectangle($im, 120, 330, 392, 372, col($im, [240, 220, 120]));   // "Premium" text line
[$out, $kind] = art_render($im, 'auto');
$b = bbox($out, fn($p) => $p[0] > 150);
$s = imagesx($out);
check('logo with text: everything inside the tile', $b && $b[1] > 0.05 * $s && $b[3] < 0.95 * $s && $b[0] > 0.05 * $s && $b[2] < 0.95 * $s, json_encode($b));

/* ---------- 10–11: tiny and empty images ---------- */
$im = tile_on([0, 0, 0], 48, 48, 4, 4, 40);
[$out, $kind] = art_render($im, 'auto');
check('tiny icon: processed, at least 96 px', imagesx($out) >= 96 && $kind === 'tile', imagesx($out) . " $kind");
$im = canvas(300, 300, [0, 0, 0]);
[$out, $kind] = art_render($im, 'auto');
check('all-black image: left as it is', $kind === 'full' && imagesx($out) === 300);

/* ---------- 12: explicit modes ---------- */
$im = canvas(512, 512, [0, 0, 0]);
imagefilledellipse($im, 256, 256, 200, 200, col($im, [67, 160, 71]));
[$out] = art_render($im, 'fill');
check('mode fill: covers the tile', near(px($out, (int)(imagesx($out) / 2), 3), [67, 160, 71]));
$im = tile_on([0, 0, 0], 512, 512, 26, 26, 460);
[$out, $kind] = art_render($im, 'fit');
$b = bbox($out, fn($p) => near($p, [245, 129, 52]));
check('mode fit: whole tile with a margin', $kind === 'fit' && $b && $b[0] > 0.05 * imagesx($out), json_encode($b));

/* ---------- 13: file names ---------- */
$logo = str_repeat('ab', 12) . '-0123456789.png';
$n1 = art_base_name($logo, 'auto');
check('display name is deterministic', $n1 === art_base_name($logo, 'auto'));
check('display name changes with mode and logo', $n1 !== art_base_name($logo, 'fit') && $n1 !== art_base_name(str_repeat('ab', 12) . '-9999999999.png', 'auto'));
check('display name is a valid public storage name', (bool)preg_match(JC_FILE_RE, "$n1.webp") && (bool)preg_match(JC_FILE_RE, "$n1.png") && $n1 !== substr($logo, 0, -4));
check('unknown mode falls back to auto', art_mode(['art' => 'weird']) === 'auto' && art_mode([]) === 'auto' && art_mode(['art' => 'fit']) === 'fit');

/* ---------- 14: publish flag ---------- */
check('apps saved before 2.1 are published', is_published(['id' => 'x']) && is_published(['published' => true]) && !is_published(['published' => false]));

/* ---------- 15: speed (shared hosting) ---------- */
$im = tile_on([0, 0, 0], 2048, 2048, 100, 100, 1848);
$t = microtime(true);
art_render($im, 'auto');
$ms = (microtime(true) - $t) * 1000;
check(sprintf('2048 px logo processed in %.0f ms (< 1500)', $ms), $ms < 1500);

printf("\n%d checks, %d failed\n", $count, $fails);
exit($fails ? 1 : 0);
