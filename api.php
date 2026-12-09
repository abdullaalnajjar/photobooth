<?php
/*
 * Photobooth photo server — receives photos from the booth app and serves them to guests.
 * Actions (POST, multipart): test | upload | delete. Every action needs the secret key.
 */
declare(strict_types=1);
require __DIR__ . '/config.php';

header('Content-Type: application/json; charset=utf-8');
header('X-Content-Type-Options: nosniff');
header('Cache-Control: no-store');

$origin = $_SERVER['HTTP_ORIGIN'] ?? '';
if ($origin !== '' && in_array(rtrim($origin, '/'), PB_ALLOWED_ORIGINS, true)) {
  header('Access-Control-Allow-Origin: ' . $origin);
  header('Vary: Origin');
  header('Access-Control-Allow-Methods: POST, OPTIONS');
  header('Access-Control-Allow-Headers: Content-Type');
  header('Access-Control-Max-Age: 86400');
}
if (($_SERVER['REQUEST_METHOD'] ?? '') === 'OPTIONS') { http_response_code(204); exit; }

function out(int $code, array $data): void { http_response_code($code); echo json_encode($data, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES); exit; }
function fail(int $code, string $msg): void { out($code, ['ok' => false, 'error' => $msg]); }

if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') fail(405, 'POST only');
if (PB_SECRET_KEY === 'CHANGE-ME-to-a-long-random-key' || strlen(PB_SECRET_KEY) < 16) fail(500, 'Set PB_SECRET_KEY in config.php first');
if (!hash_equals(PB_SECRET_KEY, (string)($_POST['key'] ?? ''))) { usleep(300000); fail(403, 'Wrong key'); }

$photosDir = __DIR__ . '/photos';
$https = (isset($_SERVER['HTTPS']) && $_SERVER['HTTPS'] !== 'off')
  || strtolower((string)($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '')) === 'https'
  || (int)($_SERVER['SERVER_PORT'] ?? 0) === 443;
$base = ($https ? 'https' : 'http') . '://' . $_SERVER['HTTP_HOST']
      . rtrim(str_replace('\\', '/', dirname($_SERVER['SCRIPT_NAME'])), '/');

function token(string $id, int $exp): string { return $exp . '.' . hash_hmac('sha256', $id . '|' . $exp, PB_SECRET_KEY); }
function safeEvent(string $e): string { $e = preg_replace('/[^A-Za-z0-9_-]/', '', $e) ?? ''; return $e !== '' ? substr($e, 0, 40) : 'misc'; }

$action = (string)($_POST['action'] ?? '');

if ($action === 'test') {
  if (!is_dir($photosDir) && !@mkdir($photosDir, 0755, true)) fail(500, 'Cannot create photos folder');
  if (!is_writable($photosDir)) fail(500, 'photos folder is not writable');
  out(200, ['ok' => true, 'deleteWindowMin' => PB_DELETE_WINDOW_MIN]);
}

if ($action === 'upload') {
  $f = $_FILES['file'] ?? null;
  if (!$f || ($f['error'] ?? 1) !== UPLOAD_ERR_OK) fail(400, 'No file (error ' . ($f['error'] ?? 'none') . ')');
  if ($f['size'] > PB_MAX_MB * 1024 * 1024) fail(413, 'File too large');
  $info = @getimagesize($f['tmp_name']);
  $types = [IMAGETYPE_JPEG => 'jpg', IMAGETYPE_PNG => 'png'];
  if (!$info || !isset($types[$info[2]])) fail(415, 'Only JPG/PNG images');
  $ext = $types[$info[2]];

  $event = safeEvent((string)($_POST['event'] ?? ''));
  $dir = $photosDir . '/' . $event;
  if (!is_dir($dir) && !@mkdir($dir, 0755, true)) fail(500, 'Cannot create folder');
  if (!is_file($dir . '/index.html')) @file_put_contents($dir . '/index.html', '');

  $name = bin2hex(random_bytes(12)) . '.' . $ext;
  if (!move_uploaded_file($f['tmp_name'], $dir . '/' . $name)) fail(500, 'Cannot save file');
  @chmod($dir . '/' . $name, 0644);

  $id = $event . '/' . $name;
  $exp = time() + PB_DELETE_WINDOW_MIN * 60;
  out(200, [
    'ok' => true,
    'id' => $id,
    'url' => $base . '/photos/' . $id,
    'page' => $base . '/p.php?i=' . rawurlencode($id),
    'delete_token' => token($id, $exp),
  ]);
}

if ($action === 'delete') {
  $id = (string)($_POST['id'] ?? '');
  $tok = (string)($_POST['token'] ?? '');
  if (!preg_match('~^[A-Za-z0-9_-]{1,40}/[a-f0-9]{24}\.(jpg|png)$~', $id)) fail(400, 'Bad id');
  [$exp] = explode('.', $tok, 2) + [''];
  if (!ctype_digit($exp) || (int)$exp < time()) fail(403, 'Delete window expired');
  if (!hash_equals(token($id, (int)$exp), $tok)) fail(403, 'Bad token');
  $path = $photosDir . '/' . $id;
  if (is_file($path)) @unlink($path);
  out(200, ['ok' => true]);
}

fail(400, 'Unknown action');
