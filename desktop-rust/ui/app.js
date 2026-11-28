(function () {
  const invoke = window.__TAURI__?.core?.invoke;
  let currentLang = (navigator.language || "en").toLowerCase().startsWith("vi") ? "vi" : "en";
  let currentSettings = null;
  let runtimeInfo = { mediaPort: 18088, lanAuthToken: "" };

  function t(key) {
    return (window.I18N[currentLang] && window.I18N[currentLang][key]) || window.I18N.en[key] || key;
  }

  function applyI18n() {
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      el.textContent = t(el.getAttribute("data-i18n"));
    });
    document.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
      el.placeholder = t(el.getAttribute("data-i18n-placeholder"));
    });
    document.getElementById("btnLangEn").classList.toggle("active", currentLang === "en");
    document.getElementById("btnLangVi").classList.toggle("active", currentLang === "vi");
  }

  function setStatus(id, msg, ok) {
    const el = document.getElementById(id);
    if (!el) return;
    el.textContent = msg;
    el.className = "status-msg " + (ok ? "ok" : "err");
  }

  function redactRtsp(u) {
    return String(u || "").replace(/(rtsp[s]?:\/\/[^:@\/\s]+:)([^@\/\s]+)(@)/i, "$1***$3");
  }

  let activePeerConns = [];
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
          if (badgeEl) {
            badgeEl.textContent = "● LIVE · WebRTC";
            badgeEl.style.background = "#16a34a";
            badgeEl.style.color = "#fff";
          }
        }
      };
      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      const q = quality ? `&quality=${encodeURIComponent(quality)}` : "";
      const url = `http://127.0.0.1:${runtimeInfo.mediaPort}/api/v1/webrtc/${encodeURIComponent(camId)}?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}${q}`;
      const resp = await fetch(url, {
        method: "POST",
        headers: { "Content-Type": "application/sdp" },
        body: offer.sdp
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const answerSdp = await resp.text();
      await pc.setRemoteDescription({ type: "answer", sdp: answerSdp });
    } catch (_) {
      // Seamless automatic fallback to fMP4 when WebRTC/go2rtc is unavailable
      if (badgeEl) badgeEl.textContent = "● LIVE · fMP4";
      if (fallbackUrl) {
        videoEl.src = fallbackUrl;
        videoEl.play().catch(() => {});
      }
    }
  }

  function switchTab(name) {
    if (name !== "cameras") stopLiveGridVideos();
    document.querySelectorAll(".tab-btn").forEach((b) => b.classList.toggle("active", b.dataset.tab === name));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.toggle("active", p.id === "tab-" + name));
    if (name === "cameras") {
      renderCameras();
      refreshArchiverStatus();
    }
    if (name === "vault") loadVault();
  }

  let gridCols = 2;
  let vaultLimit = 8;
  let vaultFilesCache = [];
  let playRate = 1.0;

  function applyBranding() {
    if (!currentSettings) return;
    const name = currentSettings.workspace_name || "Imou Cloud Studio";
    const accent = currentSettings.accent_color || "#ea580c";
    document.getElementById("brandTitle").textContent = name;
    document.title = name;
    document.documentElement.style.setProperty("--primary", accent);
    document.documentElement.style.setProperty("--primary-hover", accent);
  }

  function renderCameras() {
    stopLiveGridVideos();
    const grid = document.getElementById("cameraGrid");
    grid.style.gridTemplateColumns = `repeat(${gridCols}, minmax(0, 1fr))`;
    const cams = currentSettings?.imou?.cameras || [];
    if (!cams.length) {
      grid.innerHTML = `<p class="muted">${t("empty_cams")}</p>`;
      return;
    }
    grid.innerHTML = "";
    cams.forEach((c) => {
      const card = document.createElement("div");
      card.className = "cam-card";
      const qMode = gridCols >= 3 && c.sub_rtsp_url ? "sub" : "";
      const qParam = qMode ? "&quality=sub" : "";
      const hasStream = !!(c.rtsp_url || c.hls_url);
      const fallbackSrc = c.rtsp_url
        ? `http://127.0.0.1:${runtimeInfo.mediaPort}/api/live/mp4/${encodeURIComponent(c.id)}?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}${qParam}`
        : (c.hls_url || "");
      const safeSub = c.serial || redactRtsp(c.rtsp_url) || "—";
      card.innerHTML = `
        <div class="cam-card-head">
          <strong>${escapeHtml(c.name || c.serial)}</strong>
          <div>
            <span class="badge" data-live-badge="1">${escapeHtml((c.brand || c.source || "CAM").toUpperCase())}</span>
            ${hasStream ? `<button class="btn" style="padding:3px 8px;font-size:12px" data-fs="1" title="Fullscreen">[ ]</button>` : ""}
          </div>
        </div>
        ${hasStream ? `<div style="position:relative;background:#0b1120;border-radius:10px;overflow:hidden;margin:6px 0"><video class="video-player" style="width:100%;aspect-ratio:16/9;max-height:260px;object-fit:contain;margin:0;display:block;background:#0b1120" autoplay controls muted playsinline></video></div>` : ""}
        <div class="muted" style="margin-bottom:8px;word-break:break-all;font-size:12px">${escapeHtml(safeSub)}</div>
        <button class="btn" data-remove="${escapeHtml(c.id)}">${currentLang === "vi" ? "Xóa" : "Remove"}</button>
      `;
      const vid = card.querySelector("video");
      const badgeEl = card.querySelector("[data-live-badge]");
      const fsBtn = card.querySelector("[data-fs]");
      if (fsBtn && vid) {
        fsBtn.onclick = () => vid.requestFullscreen?.().catch(() => {});
      }
      if (vid && hasStream) {
        startWebRtcPlayer(vid, c.id, qMode, fallbackSrc, badgeEl);
      }
      card.querySelector("[data-remove]").onclick = async () => {
        if (!invoke) return;
        if (!confirm(currentLang === "vi" ? `Xóa camera "${c.name || c.serial}"?` : `Remove camera "${c.name || c.serial}"?`)) return;
        try {
          const nextCams = await invoke("cmd_remove_camera", { camId: c.id });
          currentSettings.imou.cameras = nextCams;
          renderCameras();
        } catch (err) {
          setStatus("archiverStatus", String(err), false);
        }
      };
      grid.appendChild(card);
    });
  }

  function renderVaultList() {
    const list = document.getElementById("vaultList");
    if (!vaultFilesCache.length) {
      list.innerHTML = `<p class="muted">${t("empty_vault")}</p>`;
      return;
    }
    list.innerHTML = "";
    const shown = vaultFilesCache.slice(0, vaultLimit);
    shown.forEach((f) => {
      const row = document.createElement("div");
      row.className = "vault-row";
      const mb = (f.size_bytes / (1024 * 1024)).toFixed(1);
      row.innerHTML = `<span><strong>${escapeHtml(f.name)}</strong></span><span class="muted">${mb} MB</span>`;
      row.onclick = () => {
        const player = document.getElementById("vaultPlayer");
        const url = `http://127.0.0.1:${runtimeInfo.mediaPort}/api/drive/stream?fileId=${encodeURIComponent(f.id)}&token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`;
        player.src = url;
        player.classList.remove("hidden");
        document.getElementById("vaultTransport").classList.remove("hidden");
        player.playbackRate = playRate;
        player.play().catch(() => {});
      };
      list.appendChild(row);
    });
    if (vaultFilesCache.length > vaultLimit) {
      const more = document.createElement("button");
      more.className = "btn";
      more.textContent = currentLang === "vi"
        ? `Mở rộng thêm (${vaultFilesCache.length - vaultLimit} cuộn) ▾`
        : `Show more (${vaultFilesCache.length - vaultLimit} more) ▾`;
      more.onclick = () => { vaultLimit += 20; renderVaultList(); };
      list.appendChild(more);
    }
  }

  async function loadVault() {
    const list = document.getElementById("vaultList");
    if (!invoke) return;
    list.innerHTML = `<p class="muted">Loading...</p>`;
    try {
      const quota = await invoke("cmd_get_drive_quota").catch(() => null);
      const qb = document.getElementById("quotaBanner");
      qb.classList.remove("hidden");
      if (quota && quota.limit_bytes > 0) {
        const usedGb = (quota.usage_bytes / (1024 ** 3)).toFixed(1);
        const limGb = (quota.limit_bytes / (1024 ** 3)).toFixed(1);
        const warn = quota.needs_cleanup
          ? (currentLang === "vi" ? " · CẢNH BÁO >=80%: Nên dọn dẹp để lưu trữ lâu dài!" : " · WARNING >=80%: Cleanup recommended!")
          : "";
        document.getElementById("quotaSummary").innerHTML =
          `<strong>Drive: ${usedGb} GB / ${limGb} GB (${quota.usage_percent}%)</strong><span class="${quota.needs_cleanup ? "status-msg err" : "muted"}">${warn}</span>`;
      } else {
        document.getElementById("quotaSummary").innerHTML =
          `<span class="muted">${currentLang === "vi" ? "Quản lý & dọn dẹp dữ liệu Google Drive" : "Google Drive Storage & Cleanup"}</span>`;
      }
      const files = await invoke("cmd_list_drive_files");
      vaultFilesCache = Array.isArray(files) ? files : [];
      vaultLimit = 8;
      renderVaultList();
    } catch (err) {
      list.innerHTML = `<p class="status-msg err">${escapeHtml(String(err))}</p>`;
    }
  }

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, (ch) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch]));
  }

  async function setLangPersist(lang) {
    currentLang = lang;
    applyI18n();
    if (invoke && currentSettings) {
      currentSettings.language = lang;
      await invoke("update_settings", { next: currentSettings }).catch(() => {});
    }
  }
  document.getElementById("btnLangEn").onclick = () => setLangPersist("en");
  document.getElementById("btnLangVi").onclick = () => setLangPersist("vi");

  document.querySelectorAll(".tab-btn").forEach((b) => {
    b.onclick = () => switchTab(b.dataset.tab);
  });
  let archiverRunning = false;
  let sseSource = null;
  async function refreshArchiverStatus() {
    if (!invoke) return;
    const ov = await invoke("cmd_system_overview").catch(() => null);
    if (!ov) return;
    const st = ov.archiver || {};
    const q = ov.uploadQueue || {};
    archiverRunning = !!st.running;
    const btn = document.getElementById("btnToggleArchiver");
    if (btn) btn.textContent = archiverRunning ? t("btn_stop_archiver") : t("btn_start_archiver");
    setStatus("archiverStatus", `${st.last_event || ""} · Workers: ${st.active_workers || 0} · Uploaded: ${st.uploaded_segments || 0}`, st.running || st.ffmpeg_available);
    const qEl = document.getElementById("queueStatsText");
    if (qEl) {
      const pendMb = ((q.pending_bytes || 0) / (1024 * 1024)).toFixed(1);
      const onlineCount = (ov.cameraHealth || []).filter((h) => h.state === "online").length;
      qEl.textContent = `Pending: ${q.pending_count || 0} (${pendMb} MB) · Synced: ${q.uploaded_total || 0} · Catalog: ${ov.catalogSegments || 0} segs · Cameras Online: ${onlineCount}`;
    }
  }

  function connectSseEvents() {
    if (sseSource) { try { sseSource.close(); } catch (_) {} }
    if (!runtimeInfo.mediaPort || !runtimeInfo.lanAuthToken) return;
    const url = `http://127.0.0.1:${runtimeInfo.mediaPort}/api/v1/events?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`;
    try {
      sseSource = new EventSource(url);
      sseSource.onopen = () => {
        const el = document.getElementById("liveEventLine");
        if (el) el.textContent = "SSE: Live event stream connected";
      };
      sseSource.onmessage = (e) => {
        try {
          const ev = JSON.parse(e.data);
          const el = document.getElementById("liveEventLine");
          if (el) el.textContent = `[${ev.type}] ${ev.cam_name ? ev.cam_name + ": " : ""}${ev.detail || ev.message || ev.status || ""}`;
          refreshArchiverStatus();
        } catch (_) {}
      };
    } catch (_) {}
  }

  function populateTimelineCamSelect() {
    const sel = document.getElementById("tlCamSelect");
    if (!sel) return;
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
    if (dt && !dt.value) dt.value = new Date().toISOString().slice(0, 10);
  }

  async function loadPerCameraTimeline(syncDrive) {
    if (!invoke) return;
    populateTimelineCamSelect();
    const camId = document.getElementById("tlCamSelect")?.value || "all";
    const dateYmd = document.getElementById("tlDateInput")?.value || new Date().toISOString().slice(0, 10);
    const day = await invoke("cmd_query_timeline", { camId, dateYmd, syncDrive: !!syncDrive }).catch(() => null);
    if (!day) return;
    const bar = document.getElementById("tlSlotsBar");
    if (bar) {
      bar.innerHTML = "";
      (day.slots_30m || []).forEach((filled, idx) => {
        const cell = document.createElement("div");
        cell.title = `${String(Math.floor(idx / 2)).padStart(2, "0")}:${idx % 2 ? "30" : "00"}`;
        cell.style.borderRadius = "2px";
        cell.style.background = filled ? "var(--primary)" : "#e2e8f0";
        bar.appendChild(cell);
      });
    }
    const sum = document.getElementById("tlSummary");
    if (sum) {
      const mb = ((day.total_bytes || 0) / (1024 * 1024)).toFixed(1);
      sum.textContent = `${day.date_ymd} · ${day.segments.length} segment(s) · ${mb} MB`;
    }
    const list = document.getElementById("vaultList");
    if (day.segments && day.segments.length) {
      list.innerHTML = "";
      day.segments.forEach((seg) => {
        const row = document.createElement("div");
        row.className = "vault-row";
        const mb = (seg.size_bytes / (1024 * 1024)).toFixed(1);
        const timeStr = new Date(seg.start_ts * 1000).toTimeString().slice(0, 8);
        row.innerHTML = `<span><strong>${escapeHtml(timeStr)}</strong> · ${escapeHtml(seg.cam_name)} <span class="badge">${escapeHtml(seg.status)}</span></span><span class="muted">${mb} MB</span>`;
        row.onclick = () => {
          const player = document.getElementById("vaultPlayer");
          const url = `http://127.0.0.1:${runtimeInfo.mediaPort}/api/v1/stream/vod/${encodeURIComponent(seg.segment_id)}?token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`;
          player.src = url;
          player.classList.remove("hidden");
          document.getElementById("vaultTransport").classList.remove("hidden");
          player.playbackRate = playRate;
          player.play().catch(() => {});
        };
        list.appendChild(row);
      });
    }
  }

  document.getElementById("btnLoadTimeline").onclick = () => loadPerCameraTimeline(true);

  document.getElementById("btnToggleArchiver").onclick = async () => {
    if (!invoke) return;
    await invoke("cmd_archiver_toggle", { start: !archiverRunning });
    refreshArchiverStatus();
  };

  document.getElementById("btnGoAddCam").onclick = () => switchTab("wizard");
  document.getElementById("btnRefreshVault").onclick = () => loadVault();

  document.querySelectorAll("#imouModeTabs .seg-btn").forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll("#imouModeTabs .seg-btn").forEach((x) => x.classList.toggle("active", x === btn));
      document.querySelectorAll(".imou-mode-form").forEach((f) => f.classList.add("hidden"));
      document.getElementById("imouForm-" + btn.dataset.mode).classList.remove("hidden");
    };
  });

  const accLoginBtn = document.getElementById("btnImouAccountLogin");
  if (accLoginBtn) {
    accLoginBtn.onclick = async () => {
      if (!invoke) return;
      setStatus("imouStatus", "Signing in...", true);
      const res = await invoke("cmd_imou_account_login", {
        region: document.getElementById("imouRegion").value,
        identifier: document.getElementById("accId")?.value || "",
        password: document.getElementById("accPass")?.value || ""
      });
      setStatus("imouStatus", res.message, res.ok);
      if (res.ok) currentSettings = await invoke("get_settings");
    };
  }

  document.getElementById("btnImouOpenApi").onclick = async () => {
    if (!invoke) return;
    setStatus("imouStatus", "Connecting OpenAPI...", true);
    const res = await invoke("cmd_imou_openapi_connect", {
      region: document.getElementById("imouRegion").value,
      appId: document.getElementById("openAppId").value,
      appSecret: document.getElementById("openAppSecret").value
    });
    setStatus("imouStatus", res.message, res.ok);
    if (res.ok) currentSettings = await invoke("get_settings");
  };

  document.querySelectorAll("#gridLayoutTabs .seg-btn").forEach((btn) => {
    btn.onclick = () => {
      gridCols = parseInt(btn.dataset.cols, 10) || 2;
      document.querySelectorAll("#gridLayoutTabs .seg-btn").forEach((b) => b.classList.toggle("active", b === btn));
      renderCameras();
    };
  });

  const vp = document.getElementById("vaultPlayer");
  document.getElementById("btnSeekM30").onclick = () => { vp.currentTime = Math.max(0, vp.currentTime - 30); };
  document.getElementById("btnSeekM15").onclick = () => { vp.currentTime = Math.max(0, vp.currentTime - 15); };
  document.getElementById("btnSeekP15").onclick = () => { vp.currentTime = vp.currentTime + 15; };
  document.getElementById("btnSeekP30").onclick = () => { vp.currentTime = vp.currentTime + 30; };
  document.getElementById("btnPlaySpeed").onclick = () => {
    const rates = [1.0, 1.5, 2.0, 0.5];
    playRate = rates[(rates.indexOf(playRate) + 1) % rates.length];
    vp.playbackRate = playRate;
    document.getElementById("btnPlaySpeed").textContent = `${playRate.toFixed(1)}x`;
  };

  const brandTemplates = {
    imou: "rtsp://admin:SafetyCode@192.168.1.50:554/cam/realmonitor?channel=1&subtype=0",
    dahua: "rtsp://admin:password@192.168.1.50:554/cam/realmonitor?channel=1&subtype=0",
    hikvision: "rtsp://admin:password@192.168.1.50:554/Streaming/Channels/101",
    ezviz: "rtsp://admin:VerifyCode@192.168.1.50:554/h264_stream",
    tapo: "rtsp://user:password@192.168.1.50:554/stream1",
    reolink: "rtsp://admin:password@192.168.1.50:554/h264Preview_01_main",
    onvif: "rtsp://user:password@192.168.1.50:554/stream"
  };
  document.getElementById("rtspBrand").onchange = (e) => {
    const urlEl = document.getElementById("rtspUrl");
    if (!urlEl.value.trim() || urlEl.value.includes("192.168.1.50")) {
      urlEl.value = brandTemplates[e.target.value] || brandTemplates.onvif;
    }
  };

  document.getElementById("btnSavePersonalize").onclick = async () => {
    if (!invoke || !currentSettings) return;
    currentSettings.workspace_name = document.getElementById("wsNameInput").value.trim() || "Imou Cloud Studio";
    currentSettings.accent_color = document.getElementById("wsAccentInput").value || "#ea580c";
    await invoke("update_settings", { next: currentSettings });
    applyBranding();
    setStatus("personalizeStatus", currentLang === "vi" ? "Đã áp dụng cá nhân hóa!" : "Personalization applied!", true);
  };

  document.getElementById("btnAddRtsp").onclick = async () => {
    if (!invoke) return;
    const res = await invoke("cmd_add_rtsp_camera", {
      name: document.getElementById("rtspName").value,
      brand: document.getElementById("rtspBrand").value,
      serial: document.getElementById("rtspSerial").value,
      safetyCode: document.getElementById("rtspSafety").value,
      rtspUrl: document.getElementById("rtspUrl").value,
      subRtspUrl: document.getElementById("rtspSubUrl")?.value || ""
    });
    setStatus("imouStatus", res.message, res.ok);
    currentSettings = await invoke("get_settings");
  };

  document.getElementById("btnSmartScanLan").onclick = async () => {
    if (!invoke) return;
    setStatus("imouStatus", currentLang === "vi" ? "Đang quét camera ONVIF/Imou trong mạng LAN..." : "Scanning LAN for ONVIF/Imou cameras...", true);
    const found = await invoke("cmd_discover_lan_cameras");
    const box = document.getElementById("discoveredLanList");
    box.innerHTML = "";
    if (!found.length) {
      setStatus("imouStatus", currentLang === "vi" ? "Không tìm thấy camera LAN tự động. Bạn có thể nhập RTSP hoặc OpenAPI." : "No LAN cameras responded to ONVIF discovery.", false);
      return;
    }
    setStatus("imouStatus", `Found ${found.length} LAN camera(s). Click one to prefill.`, true);
    found.forEach((cam) => {
      const row = document.createElement("div");
      row.className = "vault-row";
      row.innerHTML = `<span><strong>${escapeHtml(cam.model)}</strong> · ${escapeHtml(cam.ip)}</span><span class="badge">${escapeHtml(cam.protocol)}</span>`;
      row.onclick = () => {
        document.getElementById("rtspName").value = cam.model;
        document.getElementById("rtspSerial").value = cam.serial;
        document.getElementById("rtspUrl").value = cam.suggested_rtsp;
      };
      box.appendChild(row);
    });
  };

  document.getElementById("btnCleanupDrive").onclick = async () => {
    if (!invoke) return;
    const ymd = document.getElementById("cleanDateYmd").value || null;
    const daysRaw = parseInt(document.getElementById("cleanOlderDays").value, 10);
    const older = Number.isFinite(daysRaw) && daysRaw > 0 ? daysRaw : null;
    if (!ymd && !older) {
      setStatus("cleanupStatus", currentLang === "vi" ? "Hãy chọn 1 ngày cụ thể hoặc nhập số ngày cũ hơn." : "Pick a date or enter older-than days.", false);
      return;
    }
    const confirmMsg = currentLang === "vi"
      ? `XÁC NHẬN XÓA VĨNH VIỄN video trên Google Drive (${ymd ? "ngày " + ymd : "cũ hơn " + older + " ngày"})? Không thể hoàn tác!`
      : `PERMANENTLY DELETE Google Drive videos (${ymd ? "date " + ymd : "older than " + older + " days"})? This cannot be undone!`;
    if (!confirm(confirmMsg)) return;
    setStatus("cleanupStatus", currentLang === "vi" ? "Đang dọn dẹp Google Drive..." : "Cleaning up Google Drive...", true);
    try {
      const res = await invoke("cmd_cleanup_drive_files", { targetDateYmd: ymd, olderThanDays: older });
      setStatus("cleanupStatus", res.message, res.ok);
      loadVault();
    } catch (err) {
      setStatus("cleanupStatus", String(err), false);
    }
  };

  document.getElementById("btnSaveDlProfile").onclick = async () => {
    if (!invoke || !currentSettings) return;
    currentSettings.download_profile = {
      mode: document.getElementById("dlMode").value,
      streams_per_camera: Math.max(1, Math.min(8, parseInt(document.getElementById("dlPerCam").value, 10) || 2)),
      max_total_streams: Math.max(1, Math.min(64, parseInt(document.getElementById("dlMaxTotal").value, 10) || 8))
    };
    await invoke("update_settings", { next: currentSettings });
    setStatus("dlStatus", currentLang === "vi" ? "Đã lưu cấu hình luồng tải!" : "Download thread profile saved!", true);
  };

  document.getElementById("btnDriveOAuth").onclick = async () => {
    if (!invoke) return;
    setStatus("driveStatus", "Opening browser for Google Sign-In...", true);
    const res = await invoke("cmd_drive_oauth_signin", {
      clientId: document.getElementById("drvClientId").value,
      clientSecret: document.getElementById("drvClientSecret").value,
      folderName: document.getElementById("drvFolder").value
    });
    setStatus("driveStatus", res.message, res.ok);
    if (res.ok) currentSettings = await invoke("get_settings");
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
    } catch (err) {
      setStatus("driveStatus", String(err), false);
    }
  };

  document.getElementById("btnTestTelegram").onclick = async () => {
    if (!invoke) return;
    setStatus("tgStatus", "Sending test message...", true);
    const res = await invoke("cmd_test_telegram", {
      botToken: document.getElementById("tgToken").value,
      chatId: document.getElementById("tgChatId").value,
      topicId: document.getElementById("tgTopicId").value,
      lang: currentLang
    });
    setStatus("tgStatus", res.message, res.ok);
    if (res.ok) currentSettings = await invoke("get_settings");
  };

  document.getElementById("btnSaveLan").onclick = async () => {
    if (!invoke || !currentSettings) return;
    try {
      currentSettings.lan_bind_all = document.getElementById("chkLanBind").checked;
      currentSettings.setup_completed = true;
      await invoke("update_settings", { next: currentSettings });
      setStatus(
        "lanStatus",
        currentLang === "vi"
          ? "Đã lưu! Khởi động lại ứng dụng để áp dụng cổng LAN (và cho phép Windows Firewall nếu cần)."
          : "Saved! Restart the app to apply LAN bind changes (and allow port in Windows Firewall).",
        true
      );
    } catch (err) {
      setStatus("lanStatus", String(err), false);
    }
  };

  async function init() {
    applyI18n();
    if (!invoke) return;
    currentSettings = await invoke("get_settings");
    runtimeInfo = await invoke("get_runtime_info");
    if (currentSettings.language === "en" || currentSettings.language === "vi") {
      currentLang = currentSettings.language;
      applyI18n();
    }
    document.getElementById("imouRegion").value = currentSettings.imou.region || "sg";
    const accEl = document.getElementById("accId");
    if (accEl) accEl.value = currentSettings.imou.account_identifier || "";
    document.getElementById("openAppId").value = currentSettings.imou.app_id || "";
    document.getElementById("drvClientId").value = currentSettings.drive.client_id || "";
    document.getElementById("drvFolder").value = currentSettings.drive.folder_name || "ImouCloudStudio";
    const sc = await invoke("cmd_sidecar_status").catch(() => null);
    const rtBadge = document.getElementById("runtimeBadge");
    if (sc && rtBadge) {
      rtBadge.textContent = `go2rtc: ${sc.go2rtc_found ? "READY" : "Missing"} · FFmpeg: ${sc.ffmpeg_found ? "READY" : "Missing"} · rclone: ${sc.rclone_found ? "READY" : "Missing"}`;
    }
    document.getElementById("tgChatId").value = currentSettings.telegram.chat_id || "";
    document.getElementById("tgTopicId").value = currentSettings.telegram.topic_id || "";
    document.getElementById("pairLanUrl").textContent = runtimeInfo.lanUrl || (`http://127.0.0.1:${runtimeInfo.mediaPort}`);
    document.getElementById("pairToken").textContent = runtimeInfo.lanAuthToken || "";
    const pairBox = document.getElementById("pairPayloadBox");
    if (pairBox) pairBox.value = runtimeInfo.pairPayload || "";
    const copyBtn = document.getElementById("btnCopyPairPayload");
    if (copyBtn && pairBox) {
      copyBtn.onclick = () => {
        navigator.clipboard?.writeText(pairBox.value).catch(() => {});
        setStatus("lanStatus", currentLang === "vi" ? "Đã sao chép mã ghép đôi!" : "Copied 1-tap pairing payload!", true);
      };
    }
    document.getElementById("chkLanBind").checked = !!currentSettings.lan_bind_all;
    populateTimelineCamSelect();
    connectSseEvents();
    const rec = await invoke("cmd_get_device_profile").catch(() => null);
    if (rec) {
      document.getElementById("deviceRecHint").textContent =
        currentLang === "vi"
          ? `Thiết bị phát hiện: ${rec.cpu_cores} luồng CPU (${rec.tier}) · Đề xuất: ${rec.recommended_per_cam} luồng/cam, tối đa ${rec.recommended_total} luồng tổng.`
          : `Detected hardware: ${rec.cpu_cores} CPU threads (${rec.tier}) · Recommended: ${rec.recommended_per_cam}/cam, max ${rec.recommended_total} total.`;
    }
    document.getElementById("wsNameInput").value = currentSettings.workspace_name || "Imou Cloud Studio";
    document.getElementById("wsAccentInput").value = currentSettings.accent_color || "#ea580c";
    applyBranding();
    refreshArchiverStatus();
    if (currentSettings.download_profile) {
      document.getElementById("dlMode").value = currentSettings.download_profile.mode || "auto";
      document.getElementById("dlPerCam").value = currentSettings.download_profile.streams_per_camera || 2;
      document.getElementById("dlMaxTotal").value = currentSettings.download_profile.max_total_streams || 8;
    }
  }

  init();
})();
