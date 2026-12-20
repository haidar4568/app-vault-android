<?php
/* Manual ordering tests (run: php web-tests/order_test.php). Uses a temporary storage folder; never touches web/storage. */
declare(strict_types=1);
$root = sys_get_temp_dir() . '/jcas-order-' . bin2hex(random_bytes(4));
mkdir($root . '/storage', 0755, true);
define('JC_ROOT', $root);
require __DIR__ . '/../web/inc/lib.php';

$fails = 0; $count = 0;
function check(string $name, bool $ok, string $detail = ''): void {
    global $fails, $count; $count++;
    if (!$ok) $fails++;
    printf("%s %s%s\n", $ok ? 'ok  ' : 'FAIL', $name, $ok || $detail === '' ? '' : "  ($detail)");
}
function ids(array $apps): string { return implode(',', array_map(fn($a) => $a['name'], $apps)); }
function app(string $n, array $extra = []): array { return ['id' => str_pad(bin2hex($n), 24, '0'), 'name' => $n, 'file' => 'x.apk'] + $extra; }
function reset_store(array $apps, ?array $cats = null): void {
    write_json(JC_DB, $apps);
    @unlink(JC_CATS);
    if ($cats !== null) write_json(JC_CATS, ['order' => $cats]);
    foreach (glob(JC_BACKUPS . '/*') ?: [] as $f) unlink($f);
}

// 1. Migration of a 2.1 catalogue (no sort_order): order kept exactly, positions 1..N, data untouched, backup made.
$legacy = [app('A', ['downloads_note' => 'keep', 'logo' => 'l.png', 'updated' => 5]), app('B', ['published' => false]), app('C')];
reset_store($legacy);
check('legacy file is not normalised', !order_is_normal(load_apps_raw()));
ensure_order();
$raw = load_apps_raw();
check('migration keeps the order', ids($raw) === 'A,B,C', ids($raw));
check('migration numbers 1..N', array_column($raw, 'sort_order') === [1, 2, 3]);
$strip = fn($a) => array_diff_key($a, ['sort_order' => 1]);
check('migration changes nothing else', array_map($strip, $raw) === $legacy);
check('backup written before migration', count(glob(JC_BACKUPS . '/apps-*.json') ?: []) === 1);
$m = filemtime(JC_DB); clearstatcache();
ensure_order();
check('second run writes nothing', count(glob(JC_BACKUPS . '/apps-*.json') ?: []) === 1);

// 2. Duplicates and gaps are repaired, ties keep file order.
reset_store([app('A', ['sort_order' => 5]), app('B', ['sort_order' => 2]), app('C', ['sort_order' => 2]), app('D', ['sort_order' => 9])]);
check('duplicate positions detected', !order_is_normal(load_apps_raw()));
ensure_order();
$raw = load_apps_raw();
check('duplicates resolved stably', ids($raw) === 'B,C,A,D', ids($raw));
check('positions unique after repair', array_column($raw, 'sort_order') === [1, 2, 3, 4]);

// 3. Categories: listed order, new categories after listed ones, uncategorised last.
reset_store([app('A'), app('B', ['category' => 'Tools']), app('C', ['category' => 'Streaming']), app('D', ['category' => 'Tools']), app('E', ['category' => 'Games'])], ['Streaming', 'Tools']);
$o = load_apps();
check('category order applied', ids($o) === 'C,B,D,E,A', ids($o));
check('used categories in order', used_categories($o) === ['Streaming', 'Tools', 'Games', '']);
save_apps($o);
check('category file gains new names', category_order() === ['Streaming', 'Tools', 'Games'], json_encode(category_order()));
check('array stored in display order', ids(load_apps_raw()) === 'C,B,D,E,A');

// 4. Unused categories are pruned, "" placement remembered.
write_json(JC_CATS, ['order' => ['', 'Old', 'Tools', 'Streaming', 'Games']]);
$o = load_apps();
check('uncategorised can be placed first', ids($o)[0] === 'A', ids($o));
save_apps($o);
check('unused category pruned', category_order() === ['', 'Tools', 'Streaming', 'Games'], json_encode(category_order()));

// 5. New app goes to the bottom of its group; fingerprint changes with order.
reset_store([app('A'), app('B'), app('C')]);
ensure_order();
$apps = load_apps();
$fp = order_fingerprint($apps);
$apps[] = app('N', ['sort_order' => next_sort_order($apps) + 0.5]);
$saved = save_apps($apps);
check('new app at the bottom', ids($saved) === 'A,B,C,N' && end($saved)['sort_order'] === 4);
check('fingerprint changes when apps change', order_fingerprint(load_apps()) !== $fp);
$fp = order_fingerprint(load_apps());
$apps = load_apps(); $apps[1]['version'] = '9.9'; $apps[1]['updated'] = time(); save_apps($apps);
check('editing keeps the position', ids(load_apps()) === 'A,B,C,N' && load_apps()[1]['version'] === '9.9');
check('editing keeps the fingerprint', order_fingerprint(load_apps()) === $fp);

// 6. Category names are cleaned.
check('category trimmed and collapsed', clean_category("  Live \t TV  ") === 'Live TV');
check('category limited to 40 chars', mb_strlen(clean_category(str_repeat('é', 60))) === 40);

// 7. Concurrency: many processes appending at once under the lock never collide.
reset_store([app('A')]);
ensure_order();
$php = PHP_BINARY; $lib = realpath(__DIR__ . '/../web/inc/lib.php');
$procs = [];
for ($i = 0; $i < 8; $i++) {
    $code = "define('JC_ROOT', " . var_export($root, true) . "); require " . var_export($lib, true) . ";"
          . "with_lock(function () { \$a = load_apps(); \$a[] = ['id' => bin2hex(random_bytes(12)), 'name' => 'P$i', 'file' => 'x.apk', 'sort_order' => next_sort_order(\$a) + 0.5]; usleep(20000); save_apps(\$a); });";
    $procs[] = proc_open([$php, '-r', $code], [], $pipes);
}
foreach ($procs as $p) proc_close($p);
$raw = load_apps_raw();
check('parallel writers: no app lost', count($raw) === 9, (string)count($raw));
check('parallel writers: positions unique 1..N', array_column($raw, 'sort_order') === range(1, 9));

// cleanup
exec('rm -rf ' . escapeshellarg($root));
printf("\n%d checks, %d failed\n", $count, $fails);
exit($fails ? 1 : 0);
