package com.yourname.remotecontrol.service

/**
 * Trang Web Remote UI nhúng sẵn trong NanoHTTPD (cổng 8765),
 * cho phép điều khiển điện thoại từ trình duyệt máy tính qua IP nội bộ.
 */
object WebRemotePage {
    val HTML: String = """
<!DOCTYPE html>
<html lang="vi">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>YouTube Remote Control</title>
<link rel="icon" type="image/png" href="/icon.png">
<style>
  :root {
    --bg: #0f0e17;
    --surface: #1a1926;
    --surface-var: #252336;
    --purple: #9d4edd;
    --purple-dark: #7b2cbf;
    --purple-btn: #6c2bd9;
    --text: #fffffe;
    --text-sec: #a7a9be;
    --text-dim: #72757e;
    --green: #2cb67d;
    --red: #ef4565;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    background: var(--bg);
    color: var(--text);
    min-height: 100vh;
    display: flex;
    justify-content: center;
    padding: 20px 16px 48px;
  }
  .container { width: 100%; max-width: 560px; }

  .top-device {
    background: var(--surface);
    border-radius: 16px;
    padding: 14px 16px;
    margin-bottom: 14px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    border: 1px solid rgba(255,255,255,0.06);
  }
  .device-left { display: flex; align-items: center; gap: 12px; }
  .avatar {
    width: 42px; height: 42px; border-radius: 50%;
    background: #ede0ff;
    display: flex; align-items: center; justify-content: center;
    overflow: hidden;
    padding: 5px;
    flex-shrink: 0;
  }
  .avatar img { width: 100%; height: 100%; object-fit: contain; }
  .device-name { font-size: 16px; font-weight: 700; }
  .device-host { font-size: 12px; color: var(--text-sec); margin-top: 2px; }

  .status-pill {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: 12px;
    color: var(--green);
    background: rgba(44, 182, 125, 0.12);
    padding: 6px 10px;
    border-radius: 999px;
  }
  .status-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--green); }
  .status-pill.offline { color: var(--red); background: rgba(239, 69, 101, 0.12); }
  .status-pill.offline .status-dot { background: var(--red); }

  .quick-actions {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 12px;
    margin-bottom: 16px;
  }
  .btn-func {
    padding: 13px 12px;
    border: none;
    border-radius: 12px;
    background: var(--surface-var);
    color: var(--text);
    font-size: 14px;
    font-weight: 600;
    cursor: pointer;
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
  }
  .btn-func:hover { background: #302d46; }

  .card {
    background: var(--surface);
    border-radius: 16px;
    padding: 16px;
    margin-bottom: 18px;
    border: 1px solid rgba(255,255,255,0.06);
  }
  .section-title {
    font-size: 14px;
    font-weight: 600;
    margin-bottom: 10px;
    color: var(--text);
  }
  .link-input {
    width: 100%;
    background: var(--surface-var);
    border: 1px solid rgba(255,255,255,0.08);
    color: var(--text);
    padding: 12px 14px;
    border-radius: 12px;
    font-size: 14px;
    outline: none;
  }
  .link-input:focus { border-color: var(--purple); }
  .link-input::placeholder { color: var(--text-dim); }

  .video-title {
    margin-top: 8px;
    font-size: 12px;
    color: var(--purple);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .btn-primary {
    width: 100%;
    padding: 13px;
    border: none;
    border-radius: 12px;
    background: var(--purple-btn);
    color: var(--text);
    font-size: 15px;
    font-weight: 600;
    cursor: pointer;
    margin-top: 12px;
  }
  .btn-primary:hover { background: var(--purple-dark); }

  .repeat-row {
    margin-top: 12px;
    padding: 10px 12px;
    background: rgba(37, 35, 54, 0.65);
    border-radius: 12px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
  }
  .repeat-info { display: flex; flex-direction: column; gap: 2px; }
  .repeat-title { font-size: 14px; font-weight: 600; color: var(--text); }
  .repeat-sub { font-size: 12px; color: var(--text-dim); }
  .repeat-sub.active { color: var(--purple); }
  .repeat-stepper { display: flex; align-items: center; gap: 8px; }
  .step-btn {
    width: 34px; height: 34px;
    border: none;
    border-radius: 10px;
    background: var(--surface-var);
    color: var(--text);
    font-size: 18px;
    font-weight: 700;
    cursor: pointer;
    display: flex; align-items: center; justify-content: center;
  }
  .step-btn:hover:not(:disabled) { background: #302d46; }
  .step-btn:disabled { opacity: 0.35; cursor: not-allowed; }
  .repeat-val {
    min-width: 26px;
    text-align: center;
    font-size: 16px;
    font-weight: 700;
    color: var(--text);
  }
  .repeat-val.active { color: var(--purple); }
  .repeat-status {
    margin-top: 10px;
    padding: 8px 12px;
    border-radius: 10px;
    background: rgba(157, 78, 221, 0.12);
    border: 1px solid rgba(157, 78, 221, 0.35);
    display: none;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    font-size: 13px;
    color: var(--text);
  }
  .repeat-status.show { display: flex; }
  .btn-cancel-repeat {
    border: 1px solid rgba(239, 69, 101, 0.55);
    background: transparent;
    color: var(--red);
    border-radius: 8px;
    padding: 5px 10px;
    font-size: 12px;
    font-weight: 600;
    cursor: pointer;
    flex-shrink: 0;
  }

  .mix-toggle-row {
    margin-top: 10px;
    padding: 10px 12px;
    background: rgba(37, 35, 54, 0.65);
    border-radius: 12px;
    display: none;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
  }
  .mix-toggle-row.show { display: flex; }
  .mix-toggle-row input[type="checkbox"] {
    width: 18px; height: 18px; accent-color: var(--purple); cursor: pointer;
  }
  .music-toggle-row {
    margin-top: 10px;
    padding: 10px 12px;
    background: rgba(37, 35, 54, 0.65);
    border-radius: 12px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
  }
  .music-toggle-row input[type="checkbox"] {
    width: 18px; height: 18px; accent-color: var(--purple); cursor: pointer;
  }
  .playlist-box {
    margin-top: 10px;
    max-height: 190px;
    overflow-y: auto;
    background: rgba(15, 14, 23, 0.72);
    border: 1px solid rgba(255,255,255,0.06);
    border-radius: 12px;
    padding: 6px;
    display: none;
  }
  .playlist-box.show { display: block; }
  .track-item {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 7px 9px;
    border-radius: 8px;
    cursor: pointer;
    font-size: 13px;
    color: var(--text);
  }
  .track-item:hover { background: var(--surface-var); }
  .track-item.active { background: rgba(157, 78, 221, 0.2); color: var(--purple); }
  .track-idx { color: var(--text-dim); font-size: 12px; min-width: 22px; }
  .track-name {
    flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .track-dur { color: var(--text-sec); font-size: 12px; flex-shrink: 0; }

  .label-cap {
    font-size: 11px;
    letter-spacing: 1.5px;
    color: var(--text-dim);
    text-transform: uppercase;
    margin-bottom: 14px;
    font-weight: 600;
  }

  .controls-row {
    display: flex;
    justify-content: space-around;
    align-items: center;
    padding: 6px 0;
  }
  .ctrl-item {
    display: flex; flex-direction: column; align-items: center; gap: 8px;
  }
  .circle-btn {
    width: 60px; height: 60px; border-radius: 50%;
    border: none; color: var(--text); font-size: 22px;
    background: var(--surface-var);
    cursor: pointer;
    display: flex; align-items: center; justify-content: center;
    transition: transform 0.12s ease;
  }
  .circle-btn.main {
    width: 76px; height: 76px; font-size: 26px;
    background: linear-gradient(135deg, var(--purple), var(--purple-dark));
  }
  .circle-btn:active { transform: scale(0.94); }
  .ctrl-label { font-size: 12px; color: var(--text-sec); }

  .vol-header {
    display: flex; justify-content: space-between; align-items: center;
    margin-bottom: 12px;
  }
  .vol-value { font-size: 16px; font-weight: 700; color: var(--purple); }
  .vol-presets {
    display: grid;
    grid-template-columns: repeat(5, 1fr);
    gap: 8px;
  }
  .vol-btn {
    padding: 12px 4px;
    border: none;
    border-radius: 12px;
    background: var(--surface-var);
    color: var(--text-sec);
    font-size: 15px;
    font-weight: 600;
    cursor: pointer;
  }
  .vol-btn.active { background: var(--purple); color: var(--text); }

  .toast {
    position: fixed;
    bottom: 20px; left: 50%;
    transform: translateX(-50%) translateY(80px);
    background: #252336;
    color: var(--text);
    padding: 10px 18px;
    border-radius: 10px;
    border: 1px solid var(--purple);
    font-size: 13px;
    opacity: 0;
    transition: all 0.25s ease;
    pointer-events: none;
    z-index: 99;
  }
  .toast.show { opacity: 1; transform: translateX(-50%) translateY(0); }
</style>
</head>
<body>
<div class="container">
  <!-- Trên cùng: Tên thiết bị đã kết nối -->
  <div class="top-device">
    <div class="device-left">
      <div class="avatar"><img src="/icon.png" alt="App Icon"></div>
      <div>
        <div class="device-name" id="deviceName">Đang kết nối...</div>
        <div class="device-host" id="deviceHost">IP nội bộ</div>
      </div>
    </div>
    <div id="statusPill" class="status-pill">
      <span class="status-dot"></span>
      <span id="statusText">Sẵn sàng</span>
    </div>
  </div>

  <!-- 2 phím chức năng: Tắt màn hình & Home -->
  <div class="quick-actions">
    <button class="btn-func" onclick="sendAction('/api/lock-screen', 'Đã gửi lệnh tắt màn hình')">⏻ Tắt màn hình</button>
    <button class="btn-func" onclick="sendAction('/api/open-app', 'Đã về màn hình chính')">🏠 Home</button>
  </div>

  <!-- 1 ô điền link YouTube + danh sách kết hợp + chọn số lần lặp + nút Gửi đến máy phát -->
  <div class="card">
    <div class="section-title">Link YouTube / YouTube Music / Danh sách kết hợp</div>
    <input type="text" id="urlInput" class="link-input" placeholder="Dán link YouTube, YouTube Music hoặc Mix..." oninput="onUrlInput(this.value)">
    <div class="video-title" id="videoTitle" style="display:none;"></div>
    <div class="music-toggle-row" id="musicToggleRow">
      <div class="repeat-info">
        <span class="repeat-title">🎵 Ưu tiên YouTube Music</span>
        <span class="repeat-sub" id="musicToggleSub">Mọi link sẽ mở bằng YouTube Music</span>
      </div>
      <input type="checkbox" id="preferMusicChk" checked onchange="onPreferMusicChange()">
    </div>
    <div class="mix-toggle-row" id="mixToggleRow">
      <div class="repeat-info">
        <span class="repeat-title">🎶 Tự chuyển bài trong danh sách</span>
        <span class="repeat-sub" id="mixToggleSub">Tự phát lần lượt các bài trong Mix</span>
      </div>
      <input type="checkbox" id="autoPlaylistChk" checked onchange="onAutoPlaylistChange()">
    </div>
    <div class="playlist-box" id="playlistBox"></div>
    <div class="repeat-row">
      <div class="repeat-info">
        <span class="repeat-title">🔁 Số lần lặp</span>
        <span class="repeat-sub" id="repeatSub">Mặc định: phát 1 lần</span>
      </div>
      <div class="repeat-stepper">
        <button type="button" class="step-btn" id="repeatDecBtn" onclick="changeRepeat(-1)" disabled>−</button>
        <span class="repeat-val" id="repeatVal">1</span>
        <button type="button" class="step-btn" id="repeatIncBtn" onclick="changeRepeat(1)">+</button>
      </div>
    </div>
    <button class="btn-primary" id="sendVideoBtn" onclick="sendVideo()">Gửi đến máy phát</button>
    <div class="repeat-status" id="repeatStatus">
      <span id="repeatStatusText">Đang phát lặp: 1 / 1</span>
      <button type="button" class="btn-cancel-repeat" onclick="cancelRepeat()">Dừng</button>
    </div>
  </div>

  <!-- Bảng điều khiển 3 nút: Trước | Phát/Tạm dừng | Tiếp -->
  <div class="card">
    <div class="label-cap">Điều khiển phát</div>
    <div class="controls-row">
      <div class="ctrl-item">
        <button class="circle-btn" onclick="sendAction('/player/previous', 'Đã chuyển bài trước')">⏮</button>
        <span class="ctrl-label">Trước</span>
      </div>
      <div class="ctrl-item">
        <button class="circle-btn main" id="playPauseBtn" onclick="togglePlayPause()">⏯</button>
        <span class="ctrl-label">Phát / Tạm dừng</span>
      </div>
      <div class="ctrl-item">
        <button class="circle-btn" onclick="sendAction('/player/next', 'Đã chuyển bài tiếp')">⏭</button>
        <span class="ctrl-label">Tiếp</span>
      </div>
    </div>
  </div>

  <!-- Các mức âm lượng: 75 80 85 90 100 -->
  <div class="card">
    <div class="vol-header">
      <span class="label-cap" style="margin-bottom:0;">Âm lượng</span>
      <span class="vol-value" id="volValue">75%</span>
    </div>
    <div class="vol-presets" id="volPresets">
      <button class="vol-btn active" onclick="setVolume(75)">75</button>
      <button class="vol-btn" onclick="setVolume(80)">80</button>
      <button class="vol-btn" onclick="setVolume(85)">85</button>
      <button class="vol-btn" onclick="setVolume(90)">90</button>
      <button class="vol-btn" onclick="setVolume(100)">100</button>
    </div>
  </div>
</div>

<div id="toast" class="toast"></div>

<script>
  var toastTimer = null;
  var repeatCount = 1;
  var currentPlaylistId = '';
  var currentTracks = [];
  var oembedTimer = null;

  function changeRepeat(delta) {
    repeatCount = Math.max(1, Math.min(99, repeatCount + delta));
    var valEl = document.getElementById('repeatVal');
    var subEl = document.getElementById('repeatSub');
    var decBtn = document.getElementById('repeatDecBtn');
    var incBtn = document.getElementById('repeatIncBtn');
    var sendBtn = document.getElementById('sendVideoBtn');

    valEl.textContent = String(repeatCount);
    decBtn.disabled = (repeatCount <= 1);
    incBtn.disabled = (repeatCount >= 99);

    if (repeatCount > 1) {
      valEl.classList.add('active');
      subEl.classList.add('active');
      subEl.textContent = 'Phát lặp lại ' + repeatCount + ' lần';
      sendBtn.textContent = 'Gửi đến máy phát (lặp ' + repeatCount + ' lần)';
    } else {
      valEl.classList.remove('active');
      subEl.classList.remove('active');
      subEl.textContent = 'Mặc định: phát 1 lần';
      sendBtn.textContent = 'Gửi đến máy phát';
    }
  }

  function showToast(msg) {
    var el = document.getElementById('toast');
    el.textContent = msg;
    el.classList.add('show');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function() { el.classList.remove('show'); }, 2200);
  }

  function extractVideoId(url) {
    if (!url) return null;
    var m = url.match(/youtu\.be\/([a-zA-Z0-9_-]{11})/) ||
            url.match(/[?&]v=([a-zA-Z0-9_-]{11})/) ||
            url.match(/\/embed\/([a-zA-Z0-9_-]{11})/) ||
            url.match(/\/shorts\/([a-zA-Z0-9_-]{11})/) ||
            url.trim().match(/^([a-zA-Z0-9_-]{11})$/);
    return m ? m[1] : null;
  }

  function isPlaylistOrMix(url) {
    if (!url) return false;
    return /[?&]list=[a-zA-Z0-9_-]+/.test(url) ||
           /start_radio=1/i.test(url) ||
           /^(RD|PL|OLAK5uy_|UU)[a-zA-Z0-9_-]+$/.test(url.trim());
  }

  function onAutoPlaylistChange() {
    var chk = document.getElementById('autoPlaylistChk');
    var sub = document.getElementById('mixToggleSub');
    sub.textContent = chk.checked
      ? 'Tự phát lần lượt các bài trong Mix'
      : 'Mở trực tiếp bằng app YouTube';
  }

  function onPreferMusicChange() {
    var chk = document.getElementById('preferMusicChk');
    var sub = document.getElementById('musicToggleSub');
    sub.textContent = chk.checked
      ? 'Mọi link sẽ mở bằng YouTube Music'
      : 'Mở bằng app YouTube như bình thường';
  }

  function isMusicLink(url) {
    if (!url) return false;
    return /music\.youtube\.com/i.test(url) || /[?&]app=m(&|$)/i.test(url);
  }

  function isYoutubeLink(url) {
    if (!url) return false;
    return /youtube\.com|youtu\.be/i.test(url) || !!extractVideoId(url) || isPlaylistOrMix(url);
  }

  function toMusicUrl(url) {
    var videoId = extractVideoId(url);
    if (!videoId) return null;
    var s = 'https://music.youtube.com/watch?v=' + videoId;
    var listMatch = url.match(/[?&]list=([a-zA-Z0-9_-]+)/);
    if (listMatch) {
      s += '&list=' + listMatch[1];
      if (/start_radio=1/i.test(url) || listMatch[1].indexOf('RD') === 0) s += '&start_radio=1';
    }
    var indexMatch = url.match(/[?&]index=(\d+)/);
    if (indexMatch) s += '&index=' + indexMatch[1];
    var tMatch = url.match(/[?&]t=([^&]+)/);
    if (tMatch) s += '&t=' + tMatch[1];
    return s;
  }

  function normalizeMusicUrl(url) {
    if (!url) return url;
    var listMatch = url.match(/[?&]list=([a-zA-Z0-9_-]+)/);
    if (!listMatch) {
      var bare = url.trim();
      if (/^(RD|PL|OLAK5uy_|UU)[a-zA-Z0-9_-]+$/.test(bare)) listMatch = [null, bare];
    }
    // Link Mix RD... khong co v=: YT Music khong mo duoc playlist thuan (loi 404),
    // phai dung watch URL voi video goc (11 ky tu cuoi cua ma RD) lam bai dau tien
    if (listMatch && listMatch[1].indexOf('RD') === 0 && listMatch[1].length >= 13 && !extractVideoId(url)) {
      return 'https://music.youtube.com/watch?v=' + listMatch[1].slice(-11) +
        '&list=' + listMatch[1] + '&start_radio=1';
    }
    if (/music\.youtube\.com/i.test(url)) return url;
    return toMusicUrl(url) ||
      url.replace(/^(https?:\/\/)(www\.|m\.)?youtube\.com\//i, '$1music.youtube.com/');
  }

  function resolveSource(url, preferMusic) {
    if (isMusicLink(url)) return 'YOUTUBE_MUSIC';
    if (preferMusic && isYoutubeLink(url)) return 'YOUTUBE_MUSIC';
    return 'YOUTUBE';
  }

  function renderPlaylistTracks(tracks, activeIndexOneBased) {
    var box = document.getElementById('playlistBox');
    box.innerHTML = '';
    if (!tracks || tracks.length === 0) {
      box.classList.remove('show');
      return;
    }
    tracks.forEach(function(t, idx) {
      var row = document.createElement('div');
      row.className = 'track-item' + (activeIndexOneBased === (idx + 1) ? ' active' : '');
      row.onclick = function() { playTrackFromMix(t, idx + 1); };

      var num = document.createElement('span');
      num.className = 'track-idx';
      num.textContent = (idx + 1) + '.';

      var name = document.createElement('span');
      name.className = 'track-name';
      name.textContent = t.title || t.videoId;

      row.appendChild(num);
      row.appendChild(name);

      if (t.durationText) {
        var dur = document.createElement('span');
        dur.className = 'track-dur';
        dur.textContent = t.durationText;
        row.appendChild(dur);
      }
      box.appendChild(row);
    });
    box.classList.add('show');
  }

  function playTrackFromMix(track, indexOneBased) {
    var url = 'https://www.youtube.com/watch?v=' + track.videoId;
    if (currentPlaylistId) {
      url += '&list=' + encodeURIComponent(currentPlaylistId);
      if (currentPlaylistId.indexOf('RD') === 0) url += '&start_radio=1';
      url += '&index=' + indexOneBased;
    }
    fetch('/player/load', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: url, repeatCount: 1, autoPlaylist: false })
    })
    .then(function(r) { return r.json(); })
    .then(function() {
      showToast('Đang mở bài ' + indexOneBased + ': ' + (track.title || track.videoId));
      renderPlaylistTracks(currentTracks, indexOneBased);
    })
    .catch(function() { showToast('Lỗi gửi lệnh'); });
  }

  function onUrlInput(val) {
    var titleEl = document.getElementById('videoTitle');
    var mixRow = document.getElementById('mixToggleRow');
    var box = document.getElementById('playlistBox');
    titleEl.style.display = 'none';
    titleEl.textContent = '';
    currentPlaylistId = '';
    currentTracks = [];
    box.classList.remove('show');
    box.innerHTML = '';

    var looksPlaylist = isPlaylistOrMix(val);
    if (looksPlaylist) {
      mixRow.classList.add('show');
    } else {
      mixRow.classList.remove('show');
    }

    if (!val || (!extractVideoId(val) && !looksPlaylist)) return;
    if (oembedTimer) clearTimeout(oembedTimer);
    oembedTimer = setTimeout(function() {
      fetch('/api/oembed?url=' + encodeURIComponent(val.trim()))
        .then(function(r) { return r.json(); })
        .then(function(d) {
          if (!d) return;
          if (d.isPlaylist) {
            mixRow.classList.add('show');
            currentPlaylistId = d.playlistId || '';
            currentTracks = d.tracks || [];
            var plName = d.playlistTitle || d.title || 'Danh sách kết hợp';
            var suffix = currentTracks.length > 0 ? (' (' + currentTracks.length + ' bài)') : '';
            titleEl.textContent = '🎶 ' + plName + suffix;
            titleEl.style.display = 'block';
            renderPlaylistTracks(currentTracks, 0);
          } else if (d.title) {
            titleEl.textContent = '🎬 ' + d.title;
            titleEl.style.display = 'block';
          }
        })
        .catch(function() {});
    }, 220);
  }

  function sendVideo() {
    var url = (document.getElementById('urlInput').value || '').trim();
    if (!url) {
      showToast('Vui lòng nhập link YouTube');
      return;
    }
    var autoPl = document.getElementById('autoPlaylistChk').checked;
    var preferMusic = document.getElementById('preferMusicChk').checked;
    var source = resolveSource(url, preferMusic);
    var targetUrl = (source === 'YOUTUBE_MUSIC') ? normalizeMusicUrl(url) : url;
    fetch('/player/load', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: targetUrl, repeatCount: repeatCount, autoPlaylist: autoPl, source: source })
    })
    .then(function(r) { return r.json(); })
    .then(function() {
      var musicTag = (source === 'YOUTUBE_MUSIC') ? ' (YouTube Music)' : '';
      var msg = isPlaylistOrMix(url)
        ? ('Đã gửi danh sách kết hợp' + musicTag + (repeatCount > 1 ? (' (lặp ' + repeatCount + ' lần)') : ''))
        : (repeatCount > 1 ? ('Đã gửi video (lặp ' + repeatCount + ' lần)' + musicTag) : ('Đã gửi video đến máy phát' + musicTag));
      showToast(msg);
      setTimeout(refreshStatus, 500);
    })
    .catch(function() { showToast('Lỗi gửi lệnh'); });
  }

  function cancelRepeat() {
    fetch('/player/cancel-repeat', { method: 'POST' })
      .then(function(r) { return r.json(); })
      .then(function() {
        showToast('Đã dừng phát lặp / danh sách');
        refreshStatus();
      })
      .catch(function() { showToast('Lỗi dừng'); });
  }

  function togglePlayPause() {
    sendAction('/player/play-pause', 'Đã gửi Phát / Tạm dừng');
  }

  function sendAction(endpoint, successMsg) {
    fetch(endpoint, { method: 'POST' })
      .then(function(r) { return r.json(); })
      .then(function() { showToast(successMsg); })
      .catch(function() { showToast('Lỗi kết nối thiết bị'); });
  }

  function setVolume(level) {
    document.getElementById('volValue').textContent = level + '%';
    var btns = document.querySelectorAll('.vol-btn');
    btns.forEach(function(b) {
      b.classList.toggle('active', parseInt(b.textContent, 10) === level);
    });
    fetch('/player/volume', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ volume: String(level) })
    })
    .then(function() { showToast('Âm lượng: ' + level + '%'); })
    .catch(function() {});
  }

  function refreshStatus() {
    fetch('/api/status')
      .then(function(r) { return r.json(); })
      .then(function(d) {
        document.getElementById('deviceName').textContent = d.device || 'Thiết bị Android';
        document.getElementById('deviceHost').textContent = window.location.host;
        var pill = document.getElementById('statusPill');
        pill.classList.remove('offline');
        document.getElementById('statusText').textContent = 'Đã kết nối';

        var repStatus = document.getElementById('repeatStatus');
        var repTotal = d.repeatTotal || 0;
        var repCur = d.repeatCurrent || 0;
        var trkTotal = d.trackTotal || 0;
        var trkCur = d.trackCurrent || 0;
        if (trkTotal > 0 && trkCur > 0) {
          var label = 'Đang phát bài ' + trkCur + ' / ' + trkTotal;
          if (d.currentTrackTitle) label += ': ' + d.currentTrackTitle;
          if (repTotal > 1 && repCur > 0) label += ' (Lượt ' + repCur + '/' + repTotal + ')';
          document.getElementById('repeatStatusText').textContent = label;
          repStatus.classList.add('show');
          if (currentTracks.length > 0) renderPlaylistTracks(currentTracks, trkCur);
        } else if (repTotal > 1 && repCur > 0) {
          document.getElementById('repeatStatusText').textContent = 'Đang phát lặp: ' + repCur + ' / ' + repTotal;
          repStatus.classList.add('show');
        } else {
          repStatus.classList.remove('show');
        }
      })
      .catch(function() {
        var pill = document.getElementById('statusPill');
        pill.classList.add('offline');
        document.getElementById('statusText').textContent = 'Mất kết nối';
      });
  }

  refreshStatus();
  setInterval(refreshStatus, 5000);
</script>
</body>
</html>
    """.trimIndent()
}
