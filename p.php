<?php
// Guest download page: p.php?i=<event>/<file>
declare(strict_types=1);
header('X-Content-Type-Options: nosniff');
header('Referrer-Policy: no-referrer');
header('X-Robots-Tag: noindex, nofollow');
$id = (string)($_GET['i'] ?? '');
$ok = (bool)preg_match('~^[A-Za-z0-9_-]{1,40}/[a-f0-9]{24}\.(jpg|png)$~', $id) && is_file(__DIR__ . '/photos/' . $id);
$src = 'photos/' . htmlspecialchars($id, ENT_QUOTES);
$name = 'photo-' . htmlspecialchars(basename($id), ENT_QUOTES);
?><!doctype html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="robots" content="noindex,nofollow">
<title><?= $ok ? 'صورتك' : 'الصورة غير متوفرة' ?></title>
<meta name="theme-color" content="#14110f">
<link href="https://fonts.googleapis.com/css2?family=Tajawal:wght@400;700;800&display=swap" rel="stylesheet">
<style>
:root{--gold:#c9a96e;--bg:#14110f;--ink:#f6f1ea;--muted:#a59a8c}
*{box-sizing:border-box}
html,body{margin:0;min-height:100%;background:var(--bg);color:var(--ink);font-family:'Tajawal',system-ui,sans-serif}
main{min-height:100vh;min-height:100dvh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px;padding:24px 16px calc(24px + env(safe-area-inset-bottom))}
.orn{color:var(--gold);letter-spacing:.5em;font-size:14px}
h1{margin:0;font-size:26px;font-weight:800;text-align:center}
img{display:block;width:min(92vw,460px);height:auto;border-radius:12px;box-shadow:0 20px 60px rgba(0,0,0,.6);background:#1d1a17}
.btn{display:flex;align-items:center;justify-content:center;gap:10px;width:min(92vw,460px);padding:17px;border-radius:16px;background:var(--gold);color:var(--bg);font-size:19px;font-weight:800;text-decoration:none;border:0;font-family:inherit;cursor:pointer}
.btn svg{width:22px;height:22px}
.btn.ghost{background:transparent;color:var(--ink);border:1px solid #3a342d;font-weight:700;font-size:17px}
p{margin:0;color:var(--muted);font-size:14px;text-align:center;line-height:1.7;max-width:420px}
[hidden]{display:none!important}
</style>
</head>
<body>
<main>
  <div class="orn">◆ ◆ ◆</div>
<?php if ($ok): ?>
  <h1>صورتك جاهزة ✨</h1>
  <img src="<?= $src ?>" alt="صورتك">
  <a class="btn" href="<?= $src ?>" download="<?= $name ?>"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"><path d="M12 3v12M6 11l6 6 6-6M4 21h16"/></svg>حفظ الصورة</a>
  <button class="btn ghost" id="share" hidden>حفظ في ألبوم الصور</button>
  <p>إذا لم تُحفظ الصورة تلقائياً: اضغط على الصورة مطولاً ثم اختر "حفظ الصورة".</p>
  <script>
  (function () {
    if (!navigator.share) return;
    var b = document.getElementById('share'); b.hidden = false;
    b.onclick = function () {
      fetch(<?= json_encode('photos/' . $id) ?>).then(function (r) { return r.blob(); }).then(function (bl) {
        var f = new File([bl], <?= json_encode('photo-' . basename($id)) ?>, { type: bl.type || 'image/jpeg' });
        return navigator.share(navigator.canShare && navigator.canShare({ files: [f] }) ? { files: [f] } : { url: location.href });
      }).catch(function () {});
    };
  })();
  </script>
<?php else: ?>
  <h1>عذراً</h1>
  <p><b style="color:var(--ink);font-size:20px;display:block;margin-bottom:6px">الصورة غير متوفرة</b>ربما انتهت مدة حفظها أو حُذفت. تواصل مع منظمي الحفل.</p>
<?php endif; ?>
</main>
</body>
</html>
