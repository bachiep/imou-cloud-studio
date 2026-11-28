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

  function switchTab(name) {
    document.querySelectorAll(".tab-btn").forEach((b) => b.classList.toggle("active", b.dataset.tab === name));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.toggle("active", p.id === "tab-" + name));
    if (name === "cameras") renderCameras();
    if (name === "vault") loadVault();
  }

  function renderCameras() {
    const grid = document.getElementById("cameraGrid");
    const cams = currentSettings?.imou?.cameras || [];
    if (!cams.length) {
      grid.innerHTML = `<p class="muted">${t("empty_cams")}</p>`;
      return;
    }
    grid.innerHTML = "";
    cams.forEach((c) => {
      const card = document.createElement("div");
      card.className = "cam-card";
      card.innerHTML = `
        <div class="cam-card-head">
          <strong>${escapeHtml(c.name || c.serial)}</strong>
          <span class="badge">${escapeHtml(c.source.toUpperCase())}</span>
        </div>
        <div class="muted">${escapeHtml(c.serial || c.rtsp_url || "—")}</div>
        <button class="btn" data-remove="${escapeHtml(c.id)}">Remove</button>
      `;
      card.querySelector("[data-remove]").onclick = async () => {
        if (!invoke) return;
        const nextCams = await invoke("cmd_remove_camera", { camId: c.id });
        currentSettings.imou.cameras = nextCams;
        renderCameras();
      };
      grid.appendChild(card);
    });
  }

  async function loadVault() {
    const list = document.getElementById("vaultList");
    if (!invoke) return;
    list.innerHTML = `<p class="muted">Loading...</p>`;
    try {
      const quota = await invoke("cmd_get_drive_quota").catch(() => null);
      const qb = document.getElementById("quotaBanner");
      if (quota && quota.limit_bytes > 0) {
        qb.classList.remove("hidden");
        const usedGb = (quota.usage_bytes / (1024 ** 3)).toFixed(1);
        const limGb = (quota.limit_bytes / (1024 ** 3)).toFixed(1);
        const warn = quota.needs_cleanup
          ? (currentLang === "vi" ? " · CẢNH BÁO >=80%: Nên dọn dẹp để lưu trữ lâu dài!" : " · WARNING >=80%: Cleanup recommended!")
          : "";
        document.getElementById("quotaSummary").innerHTML =
          `<strong>Drive: ${usedGb} GB / ${limGb} GB (${quota.usage_percent}%)</strong><span class="${quota.needs_cleanup ? "status-msg err" : "muted"}">${warn}</span>`;
      }
      const files = await invoke("cmd_list_drive_files");
      if (!files.length) {
        list.innerHTML = `<p class="muted">${t("empty_vault")}</p>`;
        return;
      }
      list.innerHTML = "";
      files.forEach((f) => {
        const row = document.createElement("div");
        row.className = "vault-row";
        const mb = (f.size_bytes / (1024 * 1024)).toFixed(1);
        row.innerHTML = `<span><strong>${escapeHtml(f.name)}</strong></span><span class="muted">${mb} MB</span>`;
        row.onclick = () => {
          const player = document.getElementById("vaultPlayer");
          const url = `http://127.0.0.1:${runtimeInfo.mediaPort}/api/drive/stream?fileId=${encodeURIComponent(f.id)}&token=${encodeURIComponent(runtimeInfo.lanAuthToken)}`;
          player.src = url;
          player.classList.remove("hidden");
          player.play().catch(() => {});
        };
        list.appendChild(row);
      });
    } catch (err) {
      list.innerHTML = `<p class="status-msg err">${escapeHtml(String(err))}</p>`;
    }
  }

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, (ch) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch]));
  }

  document.getElementById("btnLangEn").onclick = () => { currentLang = "en"; applyI18n(); };
  document.getElementById("btnLangVi").onclick = () => { currentLang = "vi"; applyI18n(); };

  document.querySelectorAll(".tab-btn").forEach((b) => {
    b.onclick = () => switchTab(b.dataset.tab);
  });
  let archiverRunning = false;
  async function refreshArchiverStatus() {
    if (!invoke) return;
    const st = await invoke("cmd_archiver_status").catch(() => null);
    if (!st) return;
    archiverRunning = !!st.running;
    const btn = document.getElementById("btnToggleArchiver");
    if (btn) btn.textContent = archiverRunning ? t("btn_stop_archiver") : t("btn_start_archiver");
    setStatus("archiverStatus", `${st.last_event} · Workers: ${st.active_workers} · Uploaded: ${st.uploaded_segments}`, st.running || st.ffmpeg_available);
  }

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

  document.getElementById("btnImouAccountLogin").onclick = async () => {
    if (!invoke) return;
    setStatus("imouStatus", "Signing in...", true);
    const res = await invoke("cmd_imou_account_login", {
      region: document.getElementById("imouRegion").value,
      identifier: document.getElementById("accId").value,
      password: document.getElementById("accPass").value
    });
    setStatus("imouStatus", res.message, res.ok);
    if (res.ok) currentSettings = await invoke("get_settings");
  };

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

  document.getElementById("btnAddRtsp").onclick = async () => {
    if (!invoke) return;
    const res = await invoke("cmd_add_rtsp_camera", {
      name: document.getElementById("rtspName").value,
      serial: document.getElementById("rtspSerial").value,
      safetyCode: document.getElementById("rtspSafety").value,
      rtspUrl: document.getElementById("rtspUrl").value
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
    currentSettings.lan_bind_all = document.getElementById("chkLanBind").checked;
    currentSettings.setup_completed = true;
    await invoke("update_settings", { next: currentSettings });
    alert(currentLang === "vi" ? "Đã lưu cấu hình mạng!" : "Network setting saved!");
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
    document.getElementById("accId").value = currentSettings.imou.account_identifier || "";
    document.getElementById("openAppId").value = currentSettings.imou.app_id || "";
    document.getElementById("drvClientId").value = currentSettings.drive.client_id || "";
    document.getElementById("drvFolder").value = currentSettings.drive.folder_name || "ImouCloudStudio";
    document.getElementById("tgChatId").value = currentSettings.telegram.chat_id || "";
    document.getElementById("tgTopicId").value = currentSettings.telegram.topic_id || "";
    document.getElementById("pairPort").textContent = String(runtimeInfo.mediaPort);
    document.getElementById("pairToken").textContent = runtimeInfo.lanAuthToken || "";
    document.getElementById("chkLanBind").checked = !!currentSettings.lan_bind_all;
    const rec = await invoke("cmd_get_device_profile").catch(() => null);
    if (rec) {
      document.getElementById("deviceRecHint").textContent =
        currentLang === "vi"
          ? `Thiết bị phát hiện: ${rec.cpu_cores} luồng CPU (${rec.tier}) · Đề xuất: ${rec.recommended_per_cam} luồng/cam, tối đa ${rec.recommended_total} luồng tổng.`
          : `Detected hardware: ${rec.cpu_cores} CPU threads (${rec.tier}) · Recommended: ${rec.recommended_per_cam}/cam, max ${rec.recommended_total} total.`;
    }
    if (currentSettings.download_profile) {
      document.getElementById("dlMode").value = currentSettings.download_profile.mode || "auto";
      document.getElementById("dlPerCam").value = currentSettings.download_profile.streams_per_camera || 2;
      document.getElementById("dlMaxTotal").value = currentSettings.download_profile.max_total_streams || 8;
    }
  }

  init();
})();
