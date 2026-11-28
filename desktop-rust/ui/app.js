(function () {
  const invoke = window.__TAURI__?.core?.invoke;
  let currentLang = "vi";
  let currentSettings = null;
  let runtimeInfo = { mediaPort: 18088, lanAuthToken: "" };
  let gridCols = 2;
  let vaultLimit = 12;
  let vaultFilesCache = [];
  let playRate = 1.0;
  let archiverRunning = false;
  let activePeerConns = [];
  let sseSource = null;

  const TXT = {
    vi: {
      nav_live: "Trực tiếp", nav_playback: "Xem lại & Drive", nav_pair: "Điện thoại", nav_settings: "Cài đặt",
      title_cameras: "Xem Trực Tiếp", title_vault: "Xem lại 24h & Kho Drive", title_pair: "Kết nối Điện thoại", title_settings: "Cài đặt",
      empty_h: "Chưa có camera nào", empty_p: "Bấm nút bên dưới để quét tự động camera Imou / ONVIF trong mạng Wi-Fi nhà bạn.",
      scan_btn: "🔍 Quét tìm Camera Wi-Fi", add_btn: "+ Thêm thủ công", rec_on: "■ Dừng ghi 24/7", rec_off: "● Bắt đầu ghi 24/7"
    },
    en: {
      nav_live: "Live", nav_playback: "Playback & Drive", nav_pair: "Mobile", nav_settings: "Settings",
      title_cameras: "Live Cameras", title_vault: "24h Playback & Drive", title_pair: "Pair Mobile App", title_settings: "Settings",
      empty_h: "No cameras yet", empty_p: "Click below to automatically discover Imou / ONVIF cameras on your Wi-Fi network.",
      scan_btn: "🔍 Smart Scan Wi-Fi", add_btn: "+ Add Manually", rec_on: "■ Stop 24/7 Rec", rec_off: "● Start 24/7 Rec"
    }
  };
  const tr = (k) => (TXT[currentLang] && TXT[currentLang][k]) || TXT.en[k] || k;

  function escapeHtml(s) {
    return String(s || "").replace(/[&<>"']/g, (ch) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch]));
  }
  function redactRtsp(u) {
    return String(u || "").replace(/(rtsp[s]?:\/\/[^:@\/\s]+:)([^@\/\s]+)(@)/i, "$1***$3");
  }
  function setStatus(id, msg, ok) {
    const el = document.getElementById(id);
    if (!el) return;
    el.textContent = msg;
    el.className = "status-msg " + (ok ? "ok" : "err");
  }

  function applyI18n() {
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      el.textContent = tr(el.getAttribute("data-i18n"));
    });
    document.getElementById("btnLangVi").classList.toggle("active", currentLang === "vi");
    document.getElementById("btnLangEn").classList.toggle("active", currentLang === "en");
  }

  function applyBranding() {
    if (!currentSettings) return;
    const name = currentSettings.workspace_name || "Imou Cloud Studio";
    const accent = currentSettings.accent_color || "#ea580c";
    document.getElementById("brandTitle").textContent = name;
    document.title = name;
    document.documentElement.style.setProperty("--primary", accent);
    document.documentElement.style.setProperty("--primary-hover", accent);
    document.querySelectorAll("#accentSwatches .swatch").forEach((s) => {
      s.classList.toggle("active", s.dataset.color.toLowerCase() === accent.toLowerCase());
    });
  }

  function stopLiveGridVideos() {
    activePeerConns.forEach((pc) => { try { pc.close(); } catch (_) {} });
    activePeerConns = [];
    document.querySelectorAll("#cameraGrid video").forEach((v) => {
      try { v.pause(); v.srcObject = null; v.removeAttribute("src"); v.load(); } catch (_) {}
    });
  }

  async function startWebRtcPlayer(videoEl, camId, quality, fallbackUrl, badgeEl) {
    if (!window.RTCPeerConnection || !runtimeInfo.mediaPort) {
      if (fallbackUrl) { videoEl.src = fallbackUrl; videoEl.play().catch(() => {}); }
      return;
    }
    try {
      const pc = new RTCPeerConnection({ iceServers: [] });
      activePeerConns.push(pc);
      pc.addTransceiver("video", { direction: "recvonly" });
      pc.addTransceiver("audio", { direction: "recvonly" });
      pc.ontrack = (ev) => {
        if (ev.streams && ev.streams[0]) {
          videoEl.srcObject = ev.streams[0];
          videoEl.play().catch(() => {});
          if (badgeEl) { badgeEl.textContent = "● LIVE · WebRTC"; badgeEl.classList.add("webrtc"); }
        }
      };
      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      const q = quality ? `&quality=${encodeURIComponent(quality)}` : "";
      const url = `http://127.0.0.1:${runtimeInfo.mediaPort}/api/v1/webrtc/${encodeURIComponent(camId)}?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}${q}`;
      const resp = await fetch(url, { method: "POST", headers: { "Content-Type": "application/sdp" }, body: offer.sdp });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      await pc.setRemoteDescription({ type: "answer", sdp: await resp.text() });
    } catch (_) {
      if (badgeEl) badgeEl.textContent = "● LIVE";
      if (fallbackUrl) { videoEl.src = fallbackUrl; videoEl.play().catch(() => {}); }
    }
  }

  function switchTab(name) {
    if (name !== "cameras") stopLiveGridVideos();
    document.querySelectorAll(".nav-item").forEach((b) => b.classList.toggle("active", b.dataset.tab === name));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.toggle("active", p.id === "tab-" + name));
    document.getElementById("pageTitle").textContent = tr("title_" + name);
    document.getElementById("liveHeadActions").classList.toggle("hidden", name !== "cameras");
    if (name === "cameras") { renderCameras(); refreshOverview(); }
    if (name === "vault") loadVault();
  }

  function openAddCamModal(autoScan) {
    document.getElementById("addCamModal").classList.remove("hidden");
    setStatus("imouStatus", "", true);
    if (autoScan) document.getElementById("btnSmartScanLan").click();
  }
  function closeAddCamModal() {
    document.getElementById("addCamModal").classList.add("hidden");
  }

  function renderCameras() {
    stopLiveGridVideos();
    const grid = document.getElementById("cameraGrid");
    const cams = currentSettings?.imou?.cameras || [];
    if (!cams.length) {
      grid.style.gridTemplateColumns = "1fr";
      grid.innerHTML = `
        <div class="empty-hero">
          <div class="hero-ico">📷</div>
          <h2>${escapeHtml(tr("empty_h"))}</h2>
          <p>${escapeHtml(tr("empty_p"))}</p>
          <div class="empty-actions">
            <button class="btn primary" id="heroScanBtn">${escapeHtml(tr("scan_btn"))}</button>
            <button class="btn" id="heroAddBtn">${escapeHtml(tr("add_btn"))}</button>
          </div>
        </div>`;
      document.getElementById("heroScanBtn").onclick = () => openAddCamModal(true);
      document.getElementById("heroAddBtn").onclick = () => openAddCamModal(false);
      return;
    }

    grid.style.gridTemplateColumns = `repeat(${Math.min(gridCols, cams.length === 1 ? 1 : gridCols)}, minmax(0, 1fr))`;
    grid.innerHTML = "";
    cams.forEach((c) => {
      const card = document.createElement("div");
      card.className = "cam-card";
      const qMode = gridCols >= 3 && c.sub_rtsp_url ? "sub" : "";
      const hasStream = !!(c.rtsp_url || c.hls_url);
      const fallbackSrc = c.rtsp_url
        ? `http://127.0.0.1:${runtimeInfo.mediaPort}/api/live/mp4/${encodeURIComponent(c.id)}?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}${qMode ? "&quality=sub" : ""}`
        : (c.hls_url || "");
      const subText = c.rtsp_url ? redactRtsp(c.rtsp_url) : (c.serial ? `Serial: ${c.serial} (chưa có link RTSP)` : "Chưa có link RTSP");
      card.innerHTML = `
        <div class="cam-stage">
          ${hasStream ? `<video autoplay controls muted playsinline></video>` : `<div style="height:100%;display:grid;place-items:center;color:#94a3b8;font-size:13px;padding:16px;text-align:center">Chưa có link RTSP/IP LAN — bấm "+ Thêm Camera" → Quét tìm Wi-Fi</div>`}
          <div class="cam-overlay-top">
            <span class="live-pill" data-live-badge="1">${escapeHtml((c.brand || "CAM").toUpperCase())}</span>
            ${hasStream ? `<button class="icon-circle" data-fs="1" title="Toàn màn hình">[ ]</button>` : ""}
          </div>
        </div>
        <div class="cam-foot">
          <div style="min-width:0">
            <strong>${escapeHtml(c.name || c.serial || "Camera")}</strong>
            <div class="sub" style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${escapeHtml(subText)}</div>
          </div>
          <button class="btn sm danger" data-remove="1">Xóa</button>
        </div>`;
      const vid = card.querySelector("video");
      const badgeEl = card.querySelector("[data-live-badge]");
      const fsBtn = card.querySelector("[data-fs]");
      if (fsBtn && vid) fsBtn.onclick = () => vid.requestFullscreen?.().catch(() => {});
      if (vid && hasStream) startWebRtcPlayer(vid, c.id, qMode, fallbackSrc, badgeEl);
      card.querySelector("[data-remove]").onclick = async () => {
        if (!invoke) return;
        if (!confirm(currentLang === "vi" ? `Xóa camera "${c.name || c.serial}"?` : `Remove "${c.name || c.serial}"?`)) return;
        currentSettings.imou.cameras = await invoke("cmd_remove_camera", { camId: c.id });
        renderCameras();
      };
      grid.appendChild(card);
    });
  }

  async function refreshOverview() {
    if (!invoke) return;
    const ov = await invoke("cmd_system_overview").catch(() => null);
    if (!ov) return;
    const st = ov.archiver || {};
    const q = ov.uploadQueue || {};
    archiverRunning = !!st.running;
    const btn = document.getElementById("btnToggleArchiver");
    if (btn) {
      btn.textContent = archiverRunning ? tr("rec_on") : tr("rec_off");
      btn.classList.toggle("primary", archiverRunning);
    }
    document.getElementById("archiverStatus").textContent = st.last_event || "";
    const mb = ((q.pending_bytes || 0) / (1024 * 1024)).toFixed(1);
    document.getElementById("queueStatsText").textContent = `Hàng đợi: ${q.pending_count || 0} (${mb} MB) · Đã đồng bộ: ${q.uploaded_total || 0}`;
  }

  function populateTimelineCamSelect() {
    const sel = document.getElementById("tlCamSelect");
    const prev = sel.value || "all";
    sel.innerHTML = `<option value="all">${currentLang === "vi" ? "Tất cả Camera" : "All Cameras"}</option>`;
    (currentSettings?.imou?.cameras || []).forEach((c) => {
      const opt = document.createElement("option");
      opt.value = c.id;
      opt.textContent = c.name || c.serial || c.id;
      sel.appendChild(opt);
    });
    sel.value = prev;
    const dt = document.getElementById("tlDateInput");
    if (!dt.value) dt.value = new Date().toISOString().slice(0, 10);
  }

  function playVaultUrl(url) {
    const p = document.getElementById("vaultPlayer");
    p.src = url;
    p.classList.remove("hidden");
    document.getElementById("vaultTransport").classList.remove("hidden");
    p.playbackRate = playRate;
    p.play().catch(() => {});
  }

  function renderVaultFiles() {
    const list = document.getElementById("vaultList");
    if (!vaultFilesCache.length) {
      list.innerHTML = `<p class="muted" style="text-align:center;padding:24px">${currentLang === "vi" ? "Chưa có video nào trên Google Drive." : "No archived videos yet."}</p>`;
      return;
    }
    list.innerHTML = "";
    vaultFilesCache.slice(0, vaultLimit).forEach((f) => {
      const row = document.createElement("div");
      row.className = "vault-row";
      const mb = (f.size_bytes / (1024 * 1024)).toFixed(1);
      row.innerHTML = `<span>▶ <strong>${escapeHtml(f.name)}</strong></span><span class="muted">${mb} MB</span>`;
      row.onclick = () => playVaultUrl(`http://127.0.0.1:${runtimeInfo.mediaPort}/api/drive/stream?fileId=${encodeURIComponent(f.id)}&token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`);
      list.appendChild(row);
    });
    if (vaultFilesCache.length > vaultLimit) {
      const more = document.createElement("button");
      more.className = "btn sm";
      more.textContent = `Xem thêm (${vaultFilesCache.length - vaultLimit}) ▾`;
      more.onclick = () => { vaultLimit += 20; renderVaultFiles(); };
      list.appendChild(more);
    }
  }

  async function loadVault() {
    if (!invoke) return;
    populateTimelineCamSelect();
    const list = document.getElementById("vaultList");
    list.innerHTML = `<p class="muted">Đang tải từ Google Drive...</p>`;
    try {
      const q = await invoke("cmd_get_drive_quota").catch(() => null);
      const qEl = document.getElementById("quotaSummary");
      if (q && q.limit_bytes > 0) {
        qEl.textContent = `Drive: ${(q.usage_bytes / 1e9).toFixed(1)} / ${(q.limit_bytes / 1e9).toFixed(1)} GB (${q.usage_percent}%)`;
        qEl.className = q.needs_cleanup ? "badge" : "badge ok";
      }
      vaultFilesCache = (await invoke("cmd_list_drive_files")) || [];
      vaultLimit = 12;
      renderVaultFiles();
    } catch (e) {
      list.innerHTML = `<p class="status-msg err">${escapeHtml(String(e))}</p>`;
    }
  }

  async function loadPerCameraTimeline() {
    if (!invoke) return;
    const camId = document.getElementById("tlCamSelect").value || "all";
    const dateYmd = document.getElementById("tlDateInput").value || new Date().toISOString().slice(0, 10);
    const day = await invoke("cmd_query_timeline", { camId, dateYmd, syncDrive: true }).catch(() => null);
    if (!day) return;
    const bar = document.getElementById("tlSlotsBar");
    bar.innerHTML = "";
    (day.slots_30m || []).forEach((on, idx) => {
      const c = document.createElement("div");
      c.className = "tl-cell" + (on ? " on" : "");
      c.title = `${String(Math.floor(idx / 2)).padStart(2, "0")}:${idx % 2 ? "30" : "00"}`;
      bar.appendChild(c);
    });
    document.getElementById("tlSummary").textContent = `${day.date_ymd} · ${day.segments.length} đoạn · ${((day.total_bytes || 0) / (1024 * 1024)).toFixed(1)} MB`;
    if (day.segments.length) {
      const list = document.getElementById("vaultList");
      list.innerHTML = "";
      day.segments.forEach((seg) => {
        const row = document.createElement("div");
        row.className = "vault-row";
        const ts = new Date(seg.start_ts * 1000).toTimeString().slice(0, 8);
        row.innerHTML = `<span>▶ <strong>${ts}</strong> · ${escapeHtml(seg.cam_name)}</span><span class="badge">${escapeHtml(seg.status)}</span>`;
        row.onclick = () => playVaultUrl(`http://127.0.0.1:${runtimeInfo.mediaPort}/api/v1/stream/vod/${encodeURIComponent(seg.segment_id)}?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`);
        list.appendChild(row);
      });
    }
  }

  function connectSse() {
    if (sseSource) try { sseSource.close(); } catch (_) {}
    if (!runtimeInfo.mediaPort || !runtimeInfo.lanAuthToken) return;
    try {
      sseSource = new EventSource(`http://127.0.0.1:${runtimeInfo.mediaPort}/api/v1/events?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`);
      sseSource.onmessage = () => refreshOverview();
    } catch (_) {}
  }

  // Event Wiring
  document.querySelectorAll(".nav-item").forEach((b) => { b.onclick = () => switchTab(b.dataset.tab); });
  document.getElementById("btnLangVi").onclick = async () => { currentLang = "vi"; applyI18n(); if (invoke && currentSettings) { currentSettings.language = "vi"; await invoke("update_settings", { next: currentSettings }).catch(() => {}); } };
  document.getElementById("btnLangEn").onclick = async () => { currentLang = "en"; applyI18n(); if (invoke && currentSettings) { currentSettings.language = "en"; await invoke("update_settings", { next: currentSettings }).catch(() => {}); } };
  document.getElementById("btnTheme").onclick = () => {
    const dark = document.body.classList.toggle("dark");
    document.getElementById("btnTheme").textContent = dark ? "☀️" : "🌙";
    try { localStorage.setItem("ics_dark", dark ? "1" : "0"); } catch (_) {}
  };
  document.querySelectorAll("#gridLayoutTabs .seg-btn").forEach((btn) => {
    btn.onclick = () => {
      gridCols = parseInt(btn.dataset.cols, 10) || 2;
      document.querySelectorAll("#gridLayoutTabs .seg-btn").forEach((b) => b.classList.toggle("active", b === btn));
      renderCameras();
    };
  });
  document.getElementById("btnToggleArchiver").onclick = async () => { if (!invoke) return; await invoke("cmd_archiver_toggle", { start: !archiverRunning }); refreshOverview(); };
  document.getElementById("btnOpenAddCam").onclick = () => openAddCamModal(false);
  document.getElementById("btnCloseAddCam").onclick = closeAddCamModal;
  document.getElementById("btnCancelAddCam").onclick = closeAddCamModal;
  document.getElementById("btnRefreshVault").onclick = loadVault;
  document.getElementById("btnLoadTimeline").onclick = loadPerCameraTimeline;

  const vp = document.getElementById("vaultPlayer");
  document.getElementById("btnSeekM30").onclick = () => { vp.currentTime = Math.max(0, vp.currentTime - 30); };
  document.getElementById("btnSeekM15").onclick = () => { vp.currentTime = Math.max(0, vp.currentTime - 15); };
  document.getElementById("btnSeekP15").onclick = () => { vp.currentTime += 15; };
  document.getElementById("btnSeekP30").onclick = () => { vp.currentTime += 30; };
  document.getElementById("btnPlaySpeed").onclick = () => {
    const r = [1.0, 1.5, 2.0, 0.5];
    playRate = r[(r.indexOf(playRate) + 1) % r.length];
    vp.playbackRate = playRate;
    document.getElementById("btnPlaySpeed").textContent = `${playRate.toFixed(1)}x`;
  };

  document.getElementById("btnSmartScanLan").onclick = async () => {
    if (!invoke) return;
    setStatus("imouStatus", "Đang quét camera trong mạng Wi-Fi...", true);
    const found = await invoke("cmd_discover_lan_cameras");
    const box = document.getElementById("discoveredLanList");
    box.innerHTML = "";
    if (!found.length) {
      setStatus("imouStatus", "Không thấy camera ONVIF tự động — bạn hãy dán link RTSP bên dưới.", false);
      return;
    }
    setStatus("imouStatus", `Tìm thấy ${found.length} camera! Chạm để điền nhanh:`, true);
    found.forEach((cam) => {
      const row = document.createElement("div");
      row.className = "vault-row";
      row.innerHTML = `<span><strong>${escapeHtml(cam.model)}</strong> · ${escapeHtml(cam.ip)}</span><span class="badge">${escapeHtml(cam.protocol)}</span>`;
      row.onclick = () => {
        document.getElementById("rtspName").value = cam.model;
        document.getElementById("rtspSerial").value = cam.serial || "";
        document.getElementById("rtspUrl").value = cam.suggested_rtsp;
        setStatus("imouStatus", "Hãy thay <SafetyCode> bằng mã an toàn dưới đáy camera rồi bấm Thêm Camera.", true);
      };
      box.appendChild(row);
    });
  };

  document.getElementById("btnAddRtsp").onclick = async () => {
    if (!invoke) return;
    const res = await invoke("cmd_add_rtsp_camera", {
      name: document.getElementById("rtspName").value,
      brand: document.getElementById("rtspBrand").value,
      serial: document.getElementById("rtspSerial").value,
      safetyCode: "",
      rtspUrl: document.getElementById("rtspUrl").value,
      subRtspUrl: document.getElementById("rtspSubUrl").value
    });
    setStatus("imouStatus", res.message, res.ok);
    currentSettings = await invoke("get_settings");
    renderCameras();
    if (res.ok) setTimeout(closeAddCamModal, 600);
  };

  document.getElementById("btnDriveOAuth").onclick = async () => {
    if (!invoke) return;
    setStatus("driveStatus", "Đang mở trình duyệt đăng nhập Google...", true);
    const res = await invoke("cmd_drive_oauth_signin", {
      clientId: document.getElementById("drvClientId").value,
      clientSecret: document.getElementById("drvClientSecret").value,
      folderName: document.getElementById("drvFolder").value
    });
    setStatus("driveStatus", res.message, res.ok);
    if (res.ok) {
      currentSettings = await invoke("get_settings");
      const b = document.getElementById("driveConnBadge");
      b.textContent = "✓ Đã kết nối";
      b.className = "badge ok";
    }
  };

  document.getElementById("btnImportRclone").onclick = async () => {
    if (!invoke) return;
    try {
      const res = await invoke("cmd_drive_import_rclone", {
        rcloneText: document.getElementById("rcloneSnippet").value,
        folderName: document.getElementById("drvFolder").value
      });
      setStatus("driveStatus", res.message, res.ok);
      currentSettings = await invoke("get_settings");
    } catch (e) { setStatus("driveStatus", String(e), false); }
  };

  document.getElementById("btnCleanupDrive").onclick = async () => {
    if (!invoke) return;
    const ymd = document.getElementById("cleanDateYmd").value || null;
    const d = parseInt(document.getElementById("cleanOlderDays").value, 10);
    const older = Number.isFinite(d) && d > 0 ? d : null;
    if (!ymd && !older) { setStatus("cleanupStatus", "Chọn ngày hoặc số ngày cũ hơn.", false); return; }
    if (!confirm("Xóa vĩnh viễn video khỏi Google Drive? Không thể hoàn tác!")) return;
    const res = await invoke("cmd_cleanup_drive_files", { targetDateYmd: ymd, olderThanDays: older });
    setStatus("cleanupStatus", res.message, res.ok);
    loadVault();
  };

  document.querySelectorAll("#accentSwatches .swatch").forEach((sw) => {
    sw.onclick = async () => {
      if (!currentSettings) return;
      currentSettings.accent_color = sw.dataset.color;
      applyBranding();
      if (invoke) await invoke("update_settings", { next: currentSettings }).catch(() => {});
    };
  });

  document.getElementById("btnSavePersonalize").onclick = async () => {
    if (!invoke || !currentSettings) return;
    currentSettings.workspace_name = document.getElementById("wsNameInput").value.trim() || "Imou Cloud Studio";
    await invoke("update_settings", { next: currentSettings });
    applyBranding();
    setStatus("personalizeStatus", "Đã lưu!", true);
  };

  document.getElementById("btnTestTelegram").onclick = async () => {
    if (!invoke) return;
    const res = await invoke("cmd_test_telegram", {
      botToken: document.getElementById("tgToken").value,
      chatId: document.getElementById("tgChatId").value,
      topicId: document.getElementById("tgTopicId").value,
      lang: currentLang
    });
    setStatus("tgStatus", res.message, res.ok);
  };

  document.getElementById("btnImouOpenApi").onclick = async () => {
    if (!invoke) return;
    const res = await invoke("cmd_imou_openapi_connect", {
      region: document.getElementById("imouRegion").value,
      appId: document.getElementById("openAppId").value,
      appSecret: document.getElementById("openAppSecret").value
    });
    setStatus("openApiStatus", res.message, res.ok);
    if (res.ok) { currentSettings = await invoke("get_settings"); renderCameras(); }
  };

  document.getElementById("btnSaveLan").onclick = async () => {
    if (!invoke || !currentSettings) return;
    currentSettings.lan_bind_all = document.getElementById("chkLanBind").checked;
    await invoke("update_settings", { next: currentSettings });
    setStatus("lanStatus", "Đã lưu! Khởi động lại app để áp dụng.", true);
  };

  async function init() {
    try { if (localStorage.getItem("ics_dark") === "1") { document.body.classList.add("dark"); document.getElementById("btnTheme").textContent = "☀️"; } } catch (_) {}
    if (!invoke) return;
    currentSettings = await invoke("get_settings");
    runtimeInfo = await invoke("get_runtime_info");
    if (currentSettings.language === "en" || currentSettings.language === "vi") currentLang = currentSettings.language;
    applyI18n();
    applyBranding();

    document.getElementById("wsNameInput").value = currentSettings.workspace_name || "Imou Cloud Studio";
    document.getElementById("drvFolder").value = currentSettings.drive.folder_name || "ImouCloudStudio";
    document.getElementById("drvClientId").value = currentSettings.drive.client_id || "";
    document.getElementById("tgChatId").value = currentSettings.telegram.chat_id || "";
    document.getElementById("tgTopicId").value = currentSettings.telegram.topic_id || "";
    document.getElementById("openAppId").value = currentSettings.imou.app_id || "";
    document.getElementById("chkLanBind").checked = !!currentSettings.lan_bind_all;
    document.getElementById("pairLanUrl").textContent = runtimeInfo.lanUrl || `http://127.0.0.1:${runtimeInfo.mediaPort}`;
    const pairBox = document.getElementById("pairPayloadBox");
    pairBox.value = runtimeInfo.pairPayload || "";
    document.getElementById("btnCopyPairPayload").onclick = () => {
      navigator.clipboard?.writeText(pairBox.value).catch(() => {});
      setStatus("lanStatus", "Đã sao chép mã ghép đôi!", true);
    };

    const db = document.getElementById("driveConnBadge");
    if (currentSettings.drive.enabled) {
      db.textContent = "✓ Đã kết nối";
      db.className = "badge ok";
    }
    const sc = await invoke("cmd_sidecar_status").catch(() => null);
    if (sc) {
      document.getElementById("runtimeBadge").textContent =
        `${sc.go2rtc_found ? "● WebRTC" : "○ WebRTC"} · ${sc.ffmpeg_found ? "● FFmpeg" : "○ FFmpeg"}`;
    }
    renderCameras();
    refreshOverview();
    connectSse();
  }

  init();
})();
