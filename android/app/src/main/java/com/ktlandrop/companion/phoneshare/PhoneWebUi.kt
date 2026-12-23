package com.ktlandrop.companion.phoneshare

object PhoneWebUi {
    const val HTML: String = """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>KTLanDrop · 浏览手机文件</title>
<style>
  :root {
    --bg: #0f172a; --card: #1e293b; --muted: #94a3b8; --text: #f8fafc;
    --primary: #3b82f6; --border: #334155;
  }
  * { box-sizing: border-box; }
  body { margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; background: var(--bg); color: var(--text); }
  header { position: sticky; top: 0; z-index: 10; background: rgba(15,23,42,.95); border-bottom: 1px solid var(--border); padding: 14px 20px; display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; }
  .brand { font-size: 18px; font-weight: 700; display: flex; align-items: center; gap: 8px; }
  .badge { font-size: 12px; padding: 3px 9px; border-radius: 999px; background: #1d4ed8; color: #dbeafe; }
  .tabs { display: flex; gap: 8px; flex-wrap: wrap; }
  .tab { border: 1px solid var(--border); background: var(--card); color: var(--text); padding: 7px 14px; border-radius: 10px; cursor: pointer; font-size: 14px; }
  .tab.active { background: var(--primary); border-color: var(--primary); font-weight: 600; }
  main { max-width: 1280px; margin: 0 auto; padding: 18px 20px 48px; }
  .toolbar { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; margin-bottom: 16px; }
  select { background: var(--card); color: var(--text); border: 1px solid var(--border); padding: 8px 12px; border-radius: 10px; font-size: 14px; }
  .status { color: var(--muted); font-size: 13px; margin-left: auto; }
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 14px; }
  .item { background: var(--card); border: 1px solid var(--border); border-radius: 14px; overflow: hidden; display: flex; flex-direction: column; }
  .thumb-wrap { height: 150px; background: #0b1220; display: flex; align-items: center; justify-content: center; overflow: hidden; }
  .thumb-wrap img { width: 100%; height: 100%; object-fit: cover; }
  .icon-box { font-size: 38px; opacity: .75; }
  .meta { padding: 10px 12px; display: flex; flex-direction: column; gap: 6px; }
  .name { font-size: 13px; font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .sub { font-size: 12px; color: var(--muted); display: flex; justify-content: space-between; }
  .actions { display: flex; gap: 6px; margin-top: 4px; }
  .btn { flex: 1; text-align: center; text-decoration: none; background: var(--primary); color: #fff; padding: 6px 8px; border-radius: 8px; font-size: 12px; font-weight: 600; border: none; cursor: pointer; }
  .btn.ghost { background: #334155; }
  .more { margin: 22px auto 0; display: block; padding: 10px 26px; font-size: 14px; border-radius: 10px; border: 1px solid var(--border); background: var(--card); color: var(--text); cursor: pointer; }
  .err { background: #450a0a; border: 1px solid #991b1b; color: #fecaca; padding: 14px 16px; border-radius: 12px; margin-bottom: 16px; }
</style>
</head>
<body>
<header>
  <div class="brand">KTLanDrop <span class="badge" id="deviceBadge">手机只读共享</span></div>
  <div class="tabs">
    <button class="tab active" data-cat="photo">照片</button>
    <button class="tab" data-cat="video">视频</button>
    <button class="tab" data-cat="music">音乐</button>
  </div>
</header>
<main>
  <div id="errorBox" class="err" style="display:none"></div>
  <div class="toolbar">
    <select id="albumSelect"><option value="">全部相册</option></select>
    <span class="status" id="statusText">正在认证...</span>
  </div>
  <div class="grid" id="grid"></div>
  <button class="more" id="loadMoreBtn" style="display:none">加载更多</button>
</main>
<script>
const state = { category: 'photo', bucketId: '', offset: 0, limit: 60, hasMore: false, albums: [] };

function fmtSize(n) {
  if (n < 1024) return n + ' B';
  if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
  if (n < 1073741824) return (n / 1048576).toFixed(1) + ' MB';
  return (n / 1073741824).toFixed(2) + ' GB';
}

function showError(msg) {
  const el = document.getElementById('errorBox');
  el.textContent = msg;
  el.style.display = 'block';
}

async function authIfNeeded() {
  const hash = location.hash ? location.hash.slice(1) : '';
  if (hash) {
    history.replaceState(null, '', location.pathname + location.search);
    const res = await fetch('/api/auth', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token: hash })
    });
    if (!res.ok) throw new Error('访问凭证无效或手机共享已关闭，请在 PC 端重新点击「浏览手机文件」');
  }
}

async function loadAlbums() {
  const res = await fetch('/api/albums');
  if (res.status === 401) throw new Error('会话已过期，请在 PC 端重新点击「浏览手机文件」');
  const data = await res.json();
  if (data.deviceName) document.getElementById('deviceBadge').textContent = data.deviceName + ' · 只读';
  state.albums = data.albums || [];
  renderAlbumSelect();
}

function renderAlbumSelect() {
  const sel = document.getElementById('albumSelect');
  sel.innerHTML = '<option value="">全部相册</option>';
  state.albums.filter(a => a.category === state.category).forEach(a => {
    const opt = document.createElement('option');
    opt.value = a.bucketId;
    opt.textContent = a.name + ' (' + a.count + ')';
    sel.appendChild(opt);
  });
  sel.value = state.bucketId;
}

async function loadMedia(reset) {
  if (reset) {
    state.offset = 0;
    document.getElementById('grid').innerHTML = '';
  }
  document.getElementById('statusText').textContent = '加载中...';
  const params = new URLSearchParams({
    category: state.category,
    bucketId: state.bucketId,
    offset: String(state.offset),
    limit: String(state.limit)
  });
  const res = await fetch('/api/media?' + params.toString());
  if (res.status === 401) throw new Error('会话已过期，请在 PC 端重新点击「浏览手机文件」');
  const data = await res.json();
  const items = data.items || [];
  const grid = document.getElementById('grid');

  items.forEach(item => {
    const card = document.createElement('div');
    card.className = 'item';
    const isVisual = item.category === 'photo' || item.category === 'video';
    const thumbHtml = isVisual
      ? '<img loading="lazy" src="/api/thumbnail?id=' + encodeURIComponent(item.id) + '" alt="" />'
      : '<div class="icon-box">🎵</div>';
    const dlUrl = '/api/download?id=' + encodeURIComponent(item.id) + '&dl=1';
    const viewUrl = '/api/download?id=' + encodeURIComponent(item.id);
    card.innerHTML =
      '<div class="thumb-wrap">' + thumbHtml + '</div>' +
      '<div class="meta">' +
        '<div class="name" title="' + item.name.replace(/"/g, '&quot;') + '">' + item.name + '</div>' +
        '<div class="sub"><span>' + fmtSize(item.size) + '</span><span>' + (item.date || '') + '</span></div>' +
        '<div class="actions">' +
          '<a class="btn ghost" href="' + viewUrl + '" target="_blank">预览</a>' +
          '<a class="btn" href="' + dlUrl + '">下载</a>' +
        '</div>' +
      '</div>';
    grid.appendChild(card);
  });

  state.offset += items.length;
  state.hasMore = Boolean(data.hasMore);
  document.getElementById('loadMoreBtn').style.display = state.hasMore ? 'block' : 'none';
  document.getElementById('statusText').textContent = '已加载 ' + state.offset + ' 项';
}

document.querySelectorAll('.tab').forEach(btn => {
  btn.addEventListener('click', async () => {
    document.querySelectorAll('.tab').forEach(b => b.classList.remove('active'));
    btn.classList.add('active');
    state.category = btn.dataset.cat;
    state.bucketId = '';
    renderAlbumSelect();
    try { await loadMedia(true); } catch (e) { showError(e.message); }
  });
});

document.getElementById('albumSelect').addEventListener('change', async (e) => {
  state.bucketId = e.target.value;
  try { await loadMedia(true); } catch (err) { showError(err.message); }
});

document.getElementById('loadMoreBtn').addEventListener('click', async () => {
  try { await loadMedia(false); } catch (err) { showError(err.message); }
});

(async () => {
  try {
    await authIfNeeded();
    await loadAlbums();
    await loadMedia(true);
  } catch (e) {
    showError(e.message || '初始化失败');
    document.getElementById('statusText').textContent = '连接失败';
  }
})();
</script>
</body>
</html>"""
}
