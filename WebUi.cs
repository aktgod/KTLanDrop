namespace KTLanDrop
{
    internal static class WebUi
    {
        public const string Html = @"<!DOCTYPE html>
<html lang=""zh-CN"">
<head>
<meta charset=""utf-8"">
<meta name=""viewport"" content=""width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"">
<meta name=""apple-mobile-web-app-capable"" content=""yes"">
<meta name=""apple-mobile-web-app-status-bar-style"" content=""default"">
<meta name=""apple-mobile-web-app-title"" content=""KTLanDrop"">
<meta id=""metaThemeColor"" name=""theme-color"" content=""#ffffff"">
<title>KTLanDrop · 局域网互传</title>
<style>
:root{
  --bg:#f4f6fb;--card:#ffffff;--card-alt:#f8fafc;--primary:#2563eb;--primary-soft:#eff6ff;
  --text:#0f172a;--muted:#64748b;--border:#e2e8f0;--row-sep:#f1f5f9;
  --amber-bg:#fef3c7;--amber-fg:#b45309;--green:#16a34a;--red:#dc2626;
  --header-bg:rgba(255,255,255,.88);--shadow:0 1px 3px rgba(15,23,42,.06);
  --msg-pc:#ffffff;--msg-ipad:#dbeafe;--msg-ipad-bd:#bfdbfe;
}
html[data-theme=""dark""]{
  --bg:#0b1120;--card:#111827;--card-alt:#1e293b;--primary:#3b82f6;--primary-soft:rgba(59,130,246,.16);
  --text:#f1f5f9;--muted:#94a3b8;--border:#1f2937;--row-sep:#1e293b;
  --amber-bg:rgba(245,158,11,.16);--amber-fg:#fbbf24;--green:#22c55e;--red:#f87171;
  --header-bg:rgba(17,24,39,.88);--shadow:0 2px 8px rgba(0,0,0,.35);
  --msg-pc:#1e293b;--msg-ipad:#1d4ed8;--msg-ipad-bd:#2563eb;
}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;}
html{height:100%;background:var(--card);}
body{
  height:100%;
  margin:0;font-family:-apple-system,BlinkMacSystemFont,""SF Pro Text"",""PingFang SC"",sans-serif;
  background:var(--bg);color:var(--text);padding-bottom:24px;
  transition:background .2s,color .2s;
}
html.reader-open,body.reader-open{
  overflow:hidden !important;background:#0a0a0c !important;
  height:100% !important;padding:0 !important;
}
header{
  position:sticky;top:0;z-index:20;background:var(--card);
  border-bottom:1px solid var(--border);
  padding:10px 14px;
  display:flex;align-items:center;justify-content:space-between;gap:10px;
}
.brand{display:flex;align-items:center;gap:8px;font-weight:700;font-size:16px;letter-spacing:-.2px;}
.dot{width:8px;height:8px;border-radius:50%;background:var(--green);box-shadow:0 0 0 3px rgba(34,197,94,.2);}
.dot.offline{background:var(--red);box-shadow:0 0 0 3px rgba(239,68,68,.2);}
.header-right{display:flex;align-items:center;gap:8px;}
.tabs{display:flex;background:var(--card-alt);border:1px solid var(--border);border-radius:11px;padding:3px;gap:3px;}
.tab{border:none;background:transparent;padding:6px 13px;border-radius:8px;font-size:13.5px;font-weight:600;color:var(--muted);cursor:pointer;position:relative;transition:all .15s;}
.tab.active{background:var(--card);color:var(--primary);box-shadow:var(--shadow);}
.badge{display:none;position:absolute;top:1px;right:3px;background:var(--red);color:#fff;font-size:10px;line-height:14px;min-width:14px;padding:0 4px;border-radius:99px;}
.icon-btn{
  border:1px solid var(--border);background:var(--card);color:var(--text);
  width:34px;height:34px;border-radius:10px;display:inline-flex;align-items:center;justify-content:center;
  font-size:15px;cursor:pointer;flex-shrink:0;
}
main{max-width:880px;margin:0 auto;padding:14px;}
.panel{display:none;}
.panel.active{display:block;}
.toolbar{display:flex;gap:8px;margin-bottom:12px;flex-wrap:wrap;}
.search{
  flex:1;min-width:170px;padding:10px 14px;border:1px solid var(--border);border-radius:11px;
  font-size:15px;background:var(--card);color:var(--text);outline:none;
}
.search:focus{border-color:var(--primary);}
.upload-btn{
  background:var(--primary);color:#fff;border:none;border-radius:11px;padding:10px 16px;
  font-size:14px;font-weight:600;cursor:pointer;display:inline-flex;align-items:center;gap:6px;
  box-shadow:0 2px 6px rgba(37,99,235,.25);
}
.section-card{
  background:var(--card);border:1px solid var(--border);border-radius:14px;
  overflow:hidden;box-shadow:var(--shadow);margin-bottom:14px;
}
.section-head{
  padding:10px 14px;background:var(--card-alt);border-bottom:1px solid var(--border);
  display:flex;align-items:center;justify-content:space-between;gap:8px;font-size:13px;font-weight:700;color:var(--muted);
}
.mini-btn{
  border:1px solid var(--border);background:var(--card);color:var(--text);
  border-radius:8px;padding:4px 10px;font-size:12px;font-weight:600;cursor:pointer;
}
.queue-item{padding:10px 14px;border-bottom:1px solid var(--row-sep);display:flex;flex-direction:column;gap:6px;}
.queue-item:last-child{border-bottom:none;}
.queue-top{display:flex;align-items:center;justify-content:space-between;gap:8px;font-size:13.5px;}
.queue-name{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-weight:600;}
.queue-stat{font-size:12px;color:var(--muted);flex-shrink:0;}
.queue-stat.ok{color:var(--green);font-weight:600;}
.queue-stat.err{color:var(--red);font-weight:600;}
.bar-bg{height:5px;border-radius:99px;background:var(--row-sep);overflow:hidden;}
.bar-fill{height:100%;width:0;background:var(--primary);border-radius:99px;transition:width .12s;}
.bar-fill.ok{background:var(--green);}
.bar-fill.err{background:var(--red);}
.crumb{font-size:13px;color:var(--muted);margin-bottom:10px;display:flex;align-items:center;gap:6px;flex-wrap:wrap;}
.crumb-link{color:var(--primary);background:none;border:none;padding:2px 4px;font-size:13px;font-weight:600;cursor:pointer;border-radius:6px;}
.crumb-link:active{background:var(--primary-soft);}
.row{display:flex;align-items:center;justify-content:space-between;padding:12px 14px;border-bottom:1px solid var(--row-sep);gap:10px;}
.row:last-child{border-bottom:none;}
.fname{
  flex:1;color:var(--text);text-decoration:none;font-size:15px;word-break:break-all;
  display:flex;align-items:center;gap:9px;background:none;border:none;padding:0;text-align:left;cursor:pointer;font-family:inherit;
}
.meta{display:flex;align-items:center;gap:8px;flex-shrink:0;font-size:12px;color:var(--muted);}
.dl{padding:6px 12px;background:var(--primary-soft);color:var(--primary);border-radius:8px;text-decoration:none;font-weight:600;font-size:13px;}
.read-btn{padding:6px 10px;background:var(--amber-bg);color:var(--amber-fg);border:none;border-radius:8px;font-weight:600;font-size:13px;cursor:pointer;}
.empty-row{padding:24px 14px;text-align:center;color:var(--muted);font-size:14px;}
.chat-wrap{
  display:flex;flex-direction:column;height:calc(100vh - 104px);
  background:var(--card);border:1px solid var(--border);border-radius:14px;overflow:hidden;box-shadow:var(--shadow);
}
.chat-list{flex:1;overflow-y:auto;padding:14px;display:flex;flex-direction:column;gap:10px;background:var(--card-alt);}
.msg{max-width:86%;padding:10px 12px;border-radius:13px;font-size:15px;line-height:1.48;word-break:break-word;}
.msg.pc{align-self:flex-start;background:var(--msg-pc);border:1px solid var(--border);}
.msg.ipad{align-self:flex-end;background:var(--msg-ipad);border:1px solid var(--msg-ipad-bd);}
html[data-theme=""dark""] .msg.ipad{color:#fff;}
html[data-theme=""dark""] .msg.ipad .msg-top{color:rgba(255,255,255,.78);}
.msg-top{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-bottom:5px;font-size:11.5px;color:var(--muted);}
.copy-btn{border:none;background:var(--card-alt);color:var(--text);padding:3px 9px;border-radius:6px;font-size:12px;font-weight:600;cursor:pointer;}
html[data-theme=""dark""] .msg.ipad .copy-btn{background:rgba(255,255,255,.18);color:#fff;}
.chat-bar{display:flex;gap:8px;padding:10px;border-top:1px solid var(--border);background:var(--card);}
.chat-input{
  flex:1;padding:10px 12px;border:1px solid var(--border);border-radius:11px;font-size:15px;
  resize:none;height:44px;font-family:inherit;outline:none;background:var(--card-alt);color:var(--text);
}
.chat-input:focus{border-color:var(--primary);}
.send-btn{background:var(--primary);color:#fff;border:none;border-radius:11px;padding:0 18px;font-size:15px;font-weight:600;cursor:pointer;}
.toast{
  position:fixed;bottom:max(24px,env(safe-area-inset-bottom));left:50%;transform:translateX(-50%);
  background:#0f172a;color:#fff;padding:9px 18px;border-radius:99px;font-size:13px;
  opacity:0;transition:opacity .2s;pointer-events:none;z-index:300;box-shadow:0 4px 14px rgba(0,0,0,.25);
}
.toast.show{opacity:1;}
#readerOverlay{
  display:none;position:fixed;top:0;left:0;right:0;bottom:0;
  width:100%;height:100%;height:100dvh;
  background:#0a0a0c;color:#fff;z-index:200;flex-direction:column;overflow:hidden;
}
#readerOverlay.open{display:flex;}
.r-bar{
  position:fixed;left:0;right:0;background:#141418;
  padding:10px 14px;display:flex;align-items:center;justify-content:space-between;gap:8px;z-index:210;
  transition:opacity .2s,transform .2s;
}
.r-top{top:0;border-bottom:1px solid #27272a;}
.r-bot{bottom:0;border-top:1px solid #27272a;}
.r-hidden .r-top{opacity:0;transform:translateY(-100%);pointer-events:none;}
.r-hidden .r-bot{opacity:0;transform:translateY(100%);pointer-events:none;}
.r-btn{background:#27272a;color:#f4f4f5;border:none;border-radius:8px;padding:7px 11px;font-size:13px;font-weight:600;cursor:pointer;white-space:nowrap;}
.r-title{flex:1;font-size:14px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;text-align:center;}
.r-body{flex:1;min-height:0;width:100%;height:100%;overflow-y:auto;-webkit-overflow-scrolling:touch;overscroll-behavior:contain;touch-action:pan-y;position:relative;background:#0a0a0c;}
.r-body.page-mode{overflow:hidden;touch-action:none;}
.r-webtoon{width:100%;max-width:960px;margin:0 auto;padding:0;background:#0a0a0c;}
.r-webtoon img{width:100%;max-width:100%;height:auto;display:block;background:#0a0a0c;}
.r-webtoon img[width][height]{object-fit:contain;}
.r-webtoon img.loading{background:#121216;}
.r-webtoon img.loading:not([width]){min-height:45vh;}
.r-page-box{width:100%;height:100%;display:flex;align-items:center;justify-content:center;overflow:hidden;user-select:none;background:#0a0a0c;}
.r-page-box img{max-width:100%;max-height:100%;width:auto;height:auto;object-fit:contain;display:block;}
.r-slider{flex:1;margin:0 8px;}
#chDrawer{display:none;position:fixed;top:0;left:0;right:0;bottom:0;z-index:220;background:rgba(0,0,0,.6);}
#chDrawer.open{display:flex;justify-content:flex-end;}
.ch-panel{width:min(330px,84vw);height:100%;background:#18181b;color:#f4f4f5;display:flex;flex-direction:column;border-left:1px solid #27272a;}
.ch-head{padding:14px 16px;font-weight:700;border-bottom:1px solid #27272a;display:flex;justify-content:space-between;align-items:center;}
.ch-list{flex:1;overflow-y:auto;padding:8px;}
.ch-item{padding:11px 12px;border-radius:9px;cursor:pointer;font-size:14px;margin-bottom:4px;word-break:break-all;}
.ch-item.active{background:#2563eb;color:#fff;font-weight:600;}
@media (display-mode:standalone){
  header{padding-top:max(30px,calc(env(safe-area-inset-top) + 10px));}
  .r-top{padding-top:max(30px,calc(env(safe-area-inset-top) + 10px));}
  .ch-head{padding-top:max(30px,calc(env(safe-area-inset-top) + 14px));}
}
</style>
</head>
<body>
<header>
  <div class=""brand""><span id=""connDot"" class=""dot""></span><span>KTLanDrop</span></div>
  <div class=""header-right"">
    <div class=""tabs"">
      <button id=""btnTabFiles"" class=""tab active"">文件</button>
      <button id=""btnTabChat"" class=""tab"">文字<span id=""unread"" class=""badge"">0</span></button>
    </div>
    <button id=""btnTheme"" class=""icon-btn"" title=""切换深浅色"">☀</button>
  </div>
</header>
<main>
  <section id=""tab-files"" class=""panel active"">
    <div class=""toolbar"">
      <input id=""search"" class=""search"" type=""search"" placeholder=""搜索当前目录文件..."">
      <label class=""upload-btn"">上传给电脑<input id=""upInput"" type=""file"" multiple style=""display:none""></label>
    </div>
    <div id=""queueCard"" class=""section-card"" style=""display:none"">
      <div class=""section-head"">
        <span>上传队列</span>
        <button id=""btnClearQueue"" class=""mini-btn"">清除已完成</button>
      </div>
      <div id=""queueList""></div>
    </div>
    <div id=""quickCard"" class=""section-card"" style=""display:none"">
      <div class=""section-head"">
        <span>📌 电脑临时快捷分享</span>
        <button id=""btnRefreshQuick"" class=""mini-btn"">刷新</button>
      </div>
      <div id=""quickList""></div>
    </div>
    <div id=""crumb"" class=""crumb""></div>
    <div id=""fileList"" class=""section-card""></div>
  </section>
  <section id=""tab-chat"" class=""panel"">
    <div class=""chat-wrap"">
      <div id=""chatList"" class=""chat-list""></div>
      <div class=""chat-bar"">
        <textarea id=""chatInput"" class=""chat-input"" placeholder=""输入或粘贴文字发给电脑...""></textarea>
        <button id=""btnSendChat"" class=""send-btn"">发送</button>
      </div>
    </div>
  </section>
</main>
<div id=""toast"" class=""toast""></div>
<div id=""readerOverlay"">
  <div class=""r-bar r-top"">
    <button id=""rCloseBtn"" class=""r-btn"">关闭</button>
    <div id=""rTitle"" class=""r-title"">加载中...</div>
    <button id=""rModeBtn"" class=""r-btn"">条漫</button>
    <button id=""rDirBtn"" class=""r-btn"" style=""display:none"">右→左</button>
    <button id=""rDrawerBtn"" class=""r-btn"">目录</button>
  </div>
  <div id=""rBody"" class=""r-body""></div>
  <div class=""r-bar r-bot"">
    <button id=""rPrevChBtn"" class=""r-btn"">◀ 上一话</button>
    <input id=""rSlider"" class=""r-slider"" type=""range"" min=""1"" max=""1"" value=""1"">
    <span id=""rPageTxt"" style=""font-size:12px;min-width:48px;text-align:center"">1/1</span>
    <button id=""rNextChBtn"" class=""r-btn"">下一话 ▶</button>
  </div>
</div>
<div id=""chDrawer"">
  <div class=""ch-panel"">
    <div class=""ch-head""><span>章节目录</span><button id=""chCloseBtn"" class=""r-btn"">关闭</button></div>
    <div id=""chList"" class=""ch-list""></div>
  </div>
</div>
<script>
let curDir='', allItems=[], lastMsgId=0, serverSession='', unreadCount=0, curTab='files';
let uploadQueue=[], isUploading=false, uploadSeq=1;
let rInfo=null, rPage=0, rMode=localStorage.getItem('kt_mode')||'webtoon', rRtl=localStorage.getItem('kt_rtl')!=='0', touchX=0;
let saveProgTimer=null, rScrollHandler=null, rScrollRaf=0;

function updateMetaTheme(readerOpen){
  const m=document.getElementById('metaThemeColor');
  if(!m) return;
  if(readerOpen){ m.setAttribute('content','#0a0a0c'); return; }
  const isDark = document.documentElement.getAttribute('data-theme')==='dark';
  m.setAttribute('content', isDark ? '#111827' : '#ffffff');
}
function applyTheme(t){
  const dark = t==='dark' || (t==='auto' && window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
  document.documentElement.setAttribute('data-theme', dark?'dark':'light');
  document.getElementById('btnTheme').textContent = dark?'🌙':'☀';
  updateMetaTheme(document.getElementById('readerOverlay').classList.contains('open'));
}
let curTheme = localStorage.getItem('kt_theme')||'auto';
applyTheme(curTheme);
document.getElementById('btnTheme').addEventListener('click', ()=>{
  const isDark = document.documentElement.getAttribute('data-theme')==='dark';
  curTheme = isDark ? 'light' : 'dark';
  localStorage.setItem('kt_theme', curTheme);
  applyTheme(curTheme);
});

function setOnline(ok){
  document.getElementById('connDot').classList.toggle('offline', !ok);
}
function toast(t){
  const el=document.getElementById('toast');
  el.textContent=t; el.classList.add('show');
  clearTimeout(el._tm); el._tm=setTimeout(()=>el.classList.remove('show'), 2000);
}
function fmtSize(b){
  if(b>=1073741824)return(b/1073741824).toFixed(2)+' GB';
  if(b>=1048576)return(b/1048576).toFixed(2)+' MB';
  if(b>=1024)return(b/1024).toFixed(1)+' KB';
  return b+' B';
}
function switchTab(tab){
  curTab=tab;
  document.getElementById('btnTabFiles').classList.toggle('active', tab==='files');
  document.getElementById('btnTabChat').classList.toggle('active', tab==='chat');
  document.getElementById('tab-files').classList.toggle('active', tab==='files');
  document.getElementById('tab-chat').classList.toggle('active', tab==='chat');
  if(tab==='chat'){
    unreadCount=0;
    document.getElementById('unread').style.display='none';
    const cl=document.getElementById('chatList');
    cl.scrollTop=cl.scrollHeight;
  }
}
document.getElementById('btnTabFiles').addEventListener('click', ()=>switchTab('files'));
document.getElementById('btnTabChat').addEventListener('click', ()=>switchTab('chat'));
document.getElementById('search').addEventListener('input', renderFiles);
document.getElementById('upInput').addEventListener('change', e=>{ enqueueUploads(e.target.files); e.target.value=''; });
document.getElementById('btnClearQueue').addEventListener('click', ()=>{
  uploadQueue = uploadQueue.filter(x=>x.state!=='ok');
  renderQueue();
});
document.getElementById('btnRefreshQuick').addEventListener('click', loadQuickShares);
document.getElementById('btnSendChat').addEventListener('click', sendChat);
document.getElementById('chatInput').addEventListener('keydown', e=>{
  if(e.key==='Enter' && !e.shiftKey){ e.preventDefault(); sendChat(); }
});

async function loadQuickShares(){
  try{
    const r=await fetch('/api/quick-shares');
    if(!r.ok) return;
    const d=await r.json();
    const items=d.items||[];
    const card=document.getElementById('quickCard');
    const list=document.getElementById('quickList');
    list.innerHTML='';
    if(!items.length){ card.style.display='none'; return; }
    card.style.display='block';
    items.forEach(item=>{
      const row=document.createElement('div'); row.className='row';
      const url='/api/quick-download?id='+encodeURIComponent(item.id);
      const a=document.createElement('a'); a.className='fname'; a.href=url; a.target='_blank';
      a.textContent='📎 '+item.name;
      const meta=document.createElement('span'); meta.className='meta';
      const sz=document.createElement('span'); sz.textContent=fmtSize(item.size);
      const dl=document.createElement('a'); dl.className='dl'; dl.href=url+'&dl=1'; dl.textContent='下载';
      meta.appendChild(sz); meta.appendChild(dl);
      row.appendChild(a); row.appendChild(meta);
      list.appendChild(row);
    });
  }catch{}
}

async function loadDir(dir){
  try{
    const r=await fetch('/api/files?dir='+encodeURIComponent(dir));
    if(!r.ok) throw new Error('HTTP '+r.status);
    const d=await r.json();
    setOnline(true);
    curDir=d.dir||''; allItems=d.items||[];
    document.getElementById('search').value='';
    renderCrumb(); renderFiles();
  }catch{
    setOnline(false);
    toast('无法连接电脑，请确认 KTLanDrop 已运行');
  }
}

function renderCrumb(){
  const c=document.getElementById('crumb');
  c.innerHTML='';
  const rootBtn=document.createElement('button');
  rootBtn.className='crumb-link'; rootBtn.textContent='根目录';
  rootBtn.addEventListener('click', ()=>loadDir(''));
  c.appendChild(rootBtn);
  if(curDir){
    const parts=curDir.split('/');
    let acc='';
    parts.forEach(p=>{
      acc = acc ? (acc+'/'+p) : p;
      const target = acc;
      const sep=document.createElement('span'); sep.textContent='/';
      const btn=document.createElement('button');
      btn.className='crumb-link'; btn.textContent=p;
      btn.addEventListener('click', ()=>loadDir(target));
      c.appendChild(sep); c.appendChild(btn);
    });
  }
}

function renderFiles(){
  const q=document.getElementById('search').value.trim().toLowerCase();
  const list=allItems.filter(x=>!q || x.name.toLowerCase().includes(q));
  const box=document.getElementById('fileList');
  box.innerHTML='';
  if(!list.length){
    const empty=document.createElement('div'); empty.className='empty-row'; empty.textContent='暂无匹配文件';
    box.appendChild(empty); return;
  }
  list.forEach(x=>{
    const row=document.createElement('div'); row.className='row';
    if(x.isDir){
      const btn=document.createElement('button'); btn.className='fname';
      btn.textContent='📁 '+x.name+'/';
      btn.addEventListener('click', ()=>loadDir(x.path));
      const meta=document.createElement('span'); meta.className='meta';
      const rd=document.createElement('button'); rd.className='read-btn'; rd.textContent='阅读';
      rd.addEventListener('click', ()=>openReader(x.path, false));
      meta.appendChild(rd);
      row.appendChild(btn); row.appendChild(meta);
    }else{
      const url='/api/download?path='+encodeURIComponent(x.path);
      const a=document.createElement('a'); a.className='fname'; a.href=url; a.target='_blank';
      a.textContent='📄 '+x.name;
      const meta=document.createElement('span'); meta.className='meta';
      const sz=document.createElement('span'); sz.textContent=fmtSize(x.size);
      meta.appendChild(sz);
      if(/\.(zip|cbz)$/i.test(x.name)){
        const rd=document.createElement('button'); rd.className='read-btn'; rd.textContent='阅读';
        rd.addEventListener('click', ()=>openReader(x.path, false));
        meta.appendChild(rd);
      }
      const dl=document.createElement('a'); dl.className='dl'; dl.href=url+'&dl=1'; dl.textContent='下载';
      meta.appendChild(dl);
      row.appendChild(a); row.appendChild(meta);
    }
    box.appendChild(row);
  });
}

function enqueueUploads(files){
  if(!files||!files.length) return;
  for(let i=0;i<files.length;i++){
    uploadQueue.push({ id:uploadSeq++, file:files[i], state:'wait', pct:0, msg:'等待中' });
  }
  renderQueue();
  processUploadQueue();
}

function renderQueue(){
  const card=document.getElementById('queueCard');
  const box=document.getElementById('queueList');
  if(!uploadQueue.length){ card.style.display='none'; return; }
  card.style.display='block';
  box.innerHTML='';
  uploadQueue.forEach(item=>{
    const wrap=document.createElement('div'); wrap.className='queue-item';
    const top=document.createElement('div'); top.className='queue-top';
    const name=document.createElement('span'); name.className='queue-name'; name.textContent=item.file.name;
    const stat=document.createElement('span'); stat.className='queue-stat '+(item.state==='ok'?'ok':(item.state==='err'?'err':''));
    stat.textContent=item.msg;
    top.appendChild(name); top.appendChild(stat);
    if(item.state==='err'){
      const retry=document.createElement('button'); retry.className='mini-btn'; retry.textContent='重试';
      retry.addEventListener('click', ()=>{ item.state='wait'; item.pct=0; item.msg='等待重试'; renderQueue(); processUploadQueue(); });
      top.appendChild(retry);
    }
    const barBg=document.createElement('div'); barBg.className='bar-bg';
    const barFill=document.createElement('div'); barFill.className='bar-fill '+(item.state==='ok'?'ok':(item.state==='err'?'err':''));
    barFill.style.width=item.pct+'%';
    barBg.appendChild(barFill);
    wrap.appendChild(top); wrap.appendChild(barBg);
    box.appendChild(wrap);
  });
}

async function processUploadQueue(){
  if(isUploading) return;
  isUploading=true;
  try{
    while(true){
      const next=uploadQueue.find(x=>x.state==='wait');
      if(!next) break;
      await uploadSingleItem(next);
    }
  }finally{
    isUploading=false;
  }
}

function uploadSingleItem(item){
  return new Promise(resolve=>{
    item.state='run'; item.pct=0; item.msg='上传中 0%'; renderQueue();
    const xhr=new XMLHttpRequest();
    xhr.open('POST', '/api/upload?name='+encodeURIComponent(item.file.name));
    xhr.upload.onprogress=e=>{
      if(e.lengthComputable){
        item.pct=Math.round(e.loaded*100/e.total);
        item.msg='上传中 '+item.pct+'%';
        renderQueue();
      }
    };
    xhr.onload=()=>{
      let ok=false, saved='', err='HTTP '+xhr.status;
      try{
        const j=JSON.parse(xhr.responseText||'{}');
        ok = xhr.status>=200 && xhr.status<300 && j.ok===true;
        saved = j.saved||'';
        if(j.error) err=j.error;
      }catch{}
      if(ok){
        item.state='ok'; item.pct=100; item.msg='已保存'+(saved && saved!==item.file.name ? ' ('+saved+')' : '');
      }else{
        item.state='err'; item.msg='失败: '+err;
      }
      renderQueue(); resolve();
    };
    xhr.onerror=()=>{ item.state='err'; item.msg='网络中断'; renderQueue(); resolve(); };
    xhr.onabort=()=>{ item.state='err'; item.msg='已取消'; renderQueue(); resolve(); };
    xhr.send(item.file);
  });
}

function copyText(btn,text){
  if(navigator.clipboard && window.isSecureContext){
    navigator.clipboard.writeText(text).then(()=>{
      toast('已复制到剪贴板'); btn.textContent='已复制'; setTimeout(()=>btn.textContent='复制',1200);
    }).catch(()=>fallbackCopy(btn,text));
  }else{
    fallbackCopy(btn,text);
  }
}
function fallbackCopy(btn,text){
  const ta=document.createElement('textarea');
  ta.value=text; ta.style.position='fixed'; ta.style.opacity='0';
  document.body.appendChild(ta); ta.focus(); ta.select();
  try{document.execCommand('copy');toast('已复制到剪贴板');btn.textContent='已复制';setTimeout(()=>btn.textContent='复制',1200);}
  catch{toast('复制失败，请长按文本手动复制');}
  document.body.removeChild(ta);
}

async function pollMsgs(){
  try{
    const url='/api/messages?since='+lastMsgId+'&session='+encodeURIComponent(serverSession);
    const r=await fetch(url);
    if(!r.ok) throw new Error('HTTP '+r.status);
    const d=await r.json();
    setOnline(true);
    const cl=document.getElementById('chatList');
    if(d.reset){
      cl.innerHTML='';
      lastMsgId=0;
      unreadCount=0;
      document.getElementById('unread').style.display='none';
    }
    if(d.session) serverSession=d.session;
    if(d.messages&&d.messages.length){
      d.messages.forEach(m=>{
        lastMsgId=Math.max(lastMsgId,m.id);
        const div=document.createElement('div');
        div.className='msg '+(m.sender==='iPad'?'ipad':'pc');
        const top=document.createElement('div'); top.className='msg-top';
        const info=document.createElement('span'); info.textContent=m.sender+' · '+m.time;
        const btn=document.createElement('button'); btn.className='copy-btn'; btn.textContent='复制';
        btn.addEventListener('click', ()=>copyText(btn,m.text));
        top.appendChild(info); top.appendChild(btn);
        const body=document.createElement('div'); body.style.whiteSpace='pre-wrap'; body.textContent=m.text;
        div.appendChild(top); div.appendChild(body);
        cl.appendChild(div);
        if(curTab!=='chat'&&m.sender!=='iPad'&&!d.reset){
          unreadCount++;
          const b=document.getElementById('unread'); b.textContent=unreadCount; b.style.display='inline-block';
        }
      });
      cl.scrollTop=cl.scrollHeight;
    }
  }catch{
    setOnline(false);
  }
}

async function sendChat(){
  const inp=document.getElementById('chatInput');
  const txt=inp.value.trim(); if(!txt)return;
  inp.value='';
  try{
    await fetch('/api/messages',{method:'POST',body:txt});
    pollMsgs();
  }catch{
    toast('发送失败，请检查连接');
  }
}

document.addEventListener('visibilitychange', ()=>{
  if(!document.hidden){
    pollMsgs();
    loadQuickShares();
  }
});

// Comic Reader
document.getElementById('rCloseBtn').addEventListener('click', closeReader);
document.getElementById('rModeBtn').addEventListener('click', toggleReadMode);
document.getElementById('rDirBtn').addEventListener('click', toggleRtl);
document.getElementById('rDrawerBtn').addEventListener('click', ()=>toggleDrawer(true));
document.getElementById('chCloseBtn').addEventListener('click', ()=>toggleDrawer(false));
document.getElementById('chDrawer').addEventListener('click', e=>{ if(e.target===e.currentTarget) toggleDrawer(false); });
document.getElementById('rPrevChBtn').addEventListener('click', ()=>stepChapter(-1));
document.getElementById('rNextChBtn').addEventListener('click', ()=>stepChapter(1));
document.getElementById('rSlider').addEventListener('input', e=>jumpPage(Number(e.target.value)-1));

function saveProgress(){
  if(!rInfo||!rInfo.series) return;
  try{ localStorage.setItem('kt_prog_'+rInfo.series, JSON.stringify({path:rInfo.current,page:rPage})); }catch{}
  clearTimeout(saveProgTimer);
  saveProgTimer = setTimeout(()=>{
    const body='series='+encodeURIComponent(rInfo.series)+'&path='+encodeURIComponent(rInfo.current)+'&page='+encodeURIComponent(rPage);
    fetch('/api/comic/progress',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:body}).catch(()=>{});
  }, 350);
}

async function fetchServerProgress(series){
  try{
    const r=await fetch('/api/comic/progress?series='+encodeURIComponent(series));
    if(!r.ok) return null;
    const d=await r.json();
    if(d && d.found) return { path:d.path, page:Number(d.page)||0 };
  }catch{}
  return null;
}

function detachReaderScroll(){
  const body=document.getElementById('rBody');
  if(rScrollHandler){ body.removeEventListener('scroll', rScrollHandler); rScrollHandler=null; }
  if(rScrollRaf){ cancelAnimationFrame(rScrollRaf); rScrollRaf=0; }
}
async function fetchComicInfo(path, includeSizes){
  const url='/api/comic/info?path='+encodeURIComponent(path)+(includeSizes?'&sizes=1':'');
  const response=await fetch(url);
  return response.json();
}
async function openReader(path, keepPage){
  const ov=document.getElementById('readerOverlay');
  ov.classList.add('open'); ov.classList.remove('r-hidden');
  document.documentElement.classList.add('reader-open');
  document.body.classList.add('reader-open');
  updateMetaTheme(true);
  const body=document.getElementById('rBody');
  detachReaderScroll(); body.scrollTop=0;
  document.getElementById('rTitle').textContent='加载中...';
  try{
    rInfo=await fetchComicInfo(path, rMode==='webtoon');
  }catch{
    toast('加载漫画信息失败'); closeReader(); return;
  }
  if(!rInfo.pages||!rInfo.pages.length){toast('该目录或压缩包内没有图片');closeReader();return;}
  rPage=0;
  if(!keepPage && rInfo.series){
    let saved = await fetchServerProgress(rInfo.series);
    if(!saved){
      try{ saved=JSON.parse(localStorage.getItem('kt_prog_'+rInfo.series)||'null'); }catch{}
    }
    if(saved && saved.path && saved.path !== rInfo.current){
      const match = (rInfo.chapters||[]).find(c=>c.path===saved.path);
      if(match && path === rInfo.series){
        await openReader(saved.path, true);
        if(saved.page>0 && saved.page<rInfo.pages.length){
          jumpPage(saved.page);
          toast('已续读：'+rInfo.currentName+' 第 '+(saved.page+1)+' 页');
        }
        return;
      }
    }
    if(saved && saved.path===rInfo.current && saved.page>0 && saved.page<rInfo.pages.length){
      rPage=saved.page; toast('已恢复到第 '+(rPage+1)+' 页');
    }
  }
  document.getElementById('rTitle').textContent=rInfo.currentName||'阅读';
  renderChapters(); renderReaderBody();
}

function closeReader(){
  detachReaderScroll();
  document.getElementById('readerOverlay').classList.remove('open');
  document.documentElement.classList.remove('reader-open');
  document.body.classList.remove('reader-open');
  updateMetaTheme(false);
  toggleDrawer(false);
}
function toggleDrawer(open){document.getElementById('chDrawer').classList.toggle('open',open);}
function renderChapters(){
  const box=document.getElementById('chList');
  box.innerHTML='';
  (rInfo.chapters||[]).forEach(c=>{
    const item=document.createElement('div');
    item.className='ch-item'+(c.path===rInfo.current?' active':'');
    item.textContent=(c.type==='zip'?'📦 ':'📁 ')+c.name;
    item.addEventListener('click', ()=>{ toggleDrawer(false); openReader(c.path, true); });
    box.appendChild(item);
  });
}
async function toggleReadMode(){
  const info=rInfo;
  if(!info || !info.pages || !info.pages.length) return;
  const previousMode=rMode;
  const nextMode=previousMode==='webtoon'?'page':'webtoon';
  if(nextMode==='webtoon' && !Array.isArray(info.pageSizes)){
    try{
      const sized=await fetchComicInfo(info.current, true);
      if(Array.isArray(sized.pageSizes) && sized.pages.length===info.pages.length
          && info.pages.every((url,i)=>url===sized.pages[i])){
        info.pageSizes=sized.pageSizes;
      }
    }catch{}
    if(info!==rInfo || rMode!==previousMode || !document.getElementById('readerOverlay').classList.contains('open')) return;
  }
  rMode=nextMode;
  localStorage.setItem('kt_mode',rMode);
  renderReaderBody();
}
function toggleRtl(){
  rRtl=!rRtl; localStorage.setItem('kt_rtl',rRtl?'1':'0');
  document.getElementById('rDirBtn').textContent=rRtl?'右→左':'左→右';
}
function renderReaderBody(){
  document.getElementById('rModeBtn').textContent=rMode==='webtoon'?'条漫':'页漫';
  document.getElementById('rDirBtn').style.display=rMode==='page'?'inline-block':'none';
  document.getElementById('rDirBtn').textContent=rRtl?'右→左':'左→右';
  const sl=document.getElementById('rSlider');
  sl.max=rInfo.pages.length; sl.value=rPage+1;
  document.getElementById('rPageTxt').textContent=(rPage+1)+'/'+rInfo.pages.length;
  const body=document.getElementById('rBody');
  detachReaderScroll();
  body.innerHTML='';
  body.classList.toggle('page-mode', rMode==='page');
  if(rMode==='webtoon'){
    const wrap=document.createElement('div'); wrap.className='r-webtoon';
    wrap.addEventListener('click', toggleBars);
    const imgList=[];
    rInfo.pages.forEach((u,i)=>{
      const img=document.createElement('img');
      img.loading='lazy';
      img.decoding='async';
      img.className='loading';
      img.dataset.idx=String(i);
      const size=rInfo.pageSizes && rInfo.pageSizes[i];
      if(size && size[0]>0 && size[1]>0){
        img.width=size[0];
        img.height=size[1];
        img.style.aspectRatio=size[0]+' / '+size[1];
      }
      img.addEventListener('load', ()=>img.classList.remove('loading'), {once:true});
      img.addEventListener('error', ()=>img.classList.remove('loading'), {once:true});
      img.src=u;
      wrap.appendChild(img);
      imgList.push(img);
    });
    body.appendChild(wrap);
    body.scrollTop=0;
    if(rPage>0 && imgList[rPage]){ setTimeout(()=>imgList[rPage].scrollIntoView(), 120); }
    const pageTxtEl=document.getElementById('rPageTxt');
    setTimeout(()=>{
      rScrollHandler=()=>{
        if(rScrollRaf) return;
        rScrollRaf=requestAnimationFrame(()=>{
          rScrollRaf=0;
          let found=rPage;
          for(let i=0;i<imgList.length;i++){
            const rc=imgList[i].getBoundingClientRect();
            if(rc.bottom>100){ found=i; break; }
          }
          if(found!==rPage){
            rPage=found;
            sl.value=found+1;
            pageTxtEl.textContent=(found+1)+'/'+rInfo.pages.length;
            saveProgress();
          }
        });
      };
      body.addEventListener('scroll', rScrollHandler, {passive:true});
    }, 150);
  }else{
    const pb=document.createElement('div'); pb.className='r-page-box'; pb.id='rPageBox';
    const img=document.createElement('img'); img.id='rCurImg'; img.decoding='async'; img.src=rInfo.pages[rPage];
    pb.appendChild(img);
    pb.addEventListener('click', e=>{
      const x=e.clientX/window.innerWidth;
      if(x<0.3) turnPage(rRtl?1:-1);
      else if(x>0.7) turnPage(rRtl?-1:1);
      else toggleBars();
    });
    pb.addEventListener('touchstart', e=>{touchX=e.changedTouches[0].clientX;}, {passive:true});
    pb.addEventListener('touchend', e=>{
      const dx=e.changedTouches[0].clientX-touchX;
      if(Math.abs(dx)>45) turnPage((dx>0)==rRtl?1:-1);
    }, {passive:true});
    body.appendChild(pb);
    preloadNext();
  }
  saveProgress();
}
function toggleBars(){document.getElementById('readerOverlay').classList.toggle('r-hidden');}
function preloadNext(){
  for(let k=1;k<=2;k++){if(rPage+k<rInfo.pages.length){const img=new Image();img.src=rInfo.pages[rPage+k];}}
}
function jumpPage(idx){
  rPage=Math.max(0,Math.min(rInfo.pages.length-1,idx));
  document.getElementById('rSlider').value=rPage+1;
  document.getElementById('rPageTxt').textContent=(rPage+1)+'/'+rInfo.pages.length;
  if(rMode==='webtoon'){const t=document.querySelectorAll('#rBody img')[rPage];if(t)t.scrollIntoView();}
  else{const im=document.getElementById('rCurImg');if(im)im.src=rInfo.pages[rPage];preloadNext();}
  saveProgress();
}
function turnPage(delta){
  const next=rPage+delta;
  if(next<0){stepChapter(-1);return;}
  if(next>=rInfo.pages.length){stepChapter(1);return;}
  jumpPage(next);
}
function stepChapter(delta){
  if(!rInfo||!rInfo.chapters)return;
  const idx=rInfo.chapters.findIndex(c=>c.path===rInfo.current);
  const ni=idx+delta;
  if(ni<0){toast('已经是第一话了');return;}
  if(ni>=rInfo.chapters.length){toast('已经是最后一话了');return;}
  openReader(rInfo.chapters[ni].path,true);
}

loadQuickShares();
loadDir('');
pollMsgs();
setInterval(pollMsgs, 1500);
setInterval(()=>{ if(!document.getElementById('readerOverlay').classList.contains('open')) loadQuickShares(); }, 5000);
</script>
</body>
</html>";
    }
}
