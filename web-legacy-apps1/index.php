<?php
// Fallback for servers without mod_rewrite: forward the old store address (and its query) to /jcappstore/.
$q = $_SERVER['QUERY_STRING'] ?? '';
header('Location: https://jclicktv.com/jcappstore/' . ($q !== '' ? '?' . $q : ''), true, ($_SERVER['REQUEST_METHOD'] ?? 'GET') === 'POST' ? 307 : 302);
header('Cache-Control: no-store');
exit;
