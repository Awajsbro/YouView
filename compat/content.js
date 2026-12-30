(() => {
  if (window.__youviewHelper) return;
  window.__youviewHelper = true;

  /**
   * Mini-player architecture (native + helper):
   * Native keeps two GeckoSessions. browseSession stays on the feed/search/history
   * page the user came from; playerSession loads the watch URL. Pull-down sends
   * {type:"collapse"} so MainActivity docks playerSession above the bottom bar
   * and shows browseSession again — no history.back() required. Close loads
   * about:blank on the player session.
   */
  const NATIVE = "browser";
  const messages = [];
  let selectors = window.__YOUVIEW_SELECTORS__ || null;
  let lastVideoId = "";
  let endedSentFor = "";
  let pullStartY = 0;
  let pullStartX = 0;
  let pullArmed = false;
  let pullMoved = false;
  let longPressTimer = null;
  let lastMenuVideo = null;
  let uiMode = "expanded";
  let savedBrowseScrollY = 0;
  let savedBrowseScrollUrl = "";
  let armPlayExpected = "";
  let armPlayUntil = 0;
  let lastArmLogKey = "";
  let lastArmLogAt = 0;
  /**
   * Runtime nav/play strategy (test builds override via DEBUG_STRATEGY).
   * chain = spa → loadbyid → linkclick → pushstate, then playbtn (native may
   * finish with trustedtap). Release always uses chain.
   */
  let navStrategy = "chain";
  const NEAR_END_SECONDS = 0.75;
  // Seeking the scrubber to the end often lands 1–2s early before YT shows Up next.
  const SEEK_END_SECONDS = 2.5;

  function runtime() {
    try {
      return typeof browser !== "undefined" ? browser.runtime : null;
    } catch (_) {
      return null;
    }
  }

  function send(payload) {
    messages.push(payload);
    window.__youviewMessages = messages;
    const rt = runtime();
    if (rt && rt.sendNativeMessage) {
      try { rt.sendNativeMessage(NATIVE, payload); } catch (_) {}
    }
  }

  function $(sel) {
    if (!sel) return null;
    try { return document.querySelector(sel); } catch (_) { return null; }
  }

  function $all(sel) {
    if (!sel) return [];
    try { return Array.from(document.querySelectorAll(sel)); } catch (_) { return []; }
  }

  function firstMatch(sel) {
    if (!sel) return null;
    const parts = String(sel).split(",").map((part) => part.trim()).filter(Boolean);
    for (const part of parts) {
      const node = $(part);
      if (node) return node;
    }
    return null;
  }

  function videoIdFromHref(href) {
    if (!href) return "";
    try {
      const url = new URL(href, location.href);
      if (url.searchParams.get("v")) return url.searchParams.get("v");
      const parts = url.pathname.split("/").filter(Boolean);
      if (parts[0] === "shorts" || parts[0] === "live" || parts[0] === "embed" || parts[0] === "watch") {
        return parts[1] || "";
      }
    } catch (_) {}
    return "";
  }

  function videoIdFromLocation() {
    try {
      const url = new URL(location.href);
      if (url.searchParams.get("v")) return url.searchParams.get("v");
      const parts = url.pathname.split("/").filter(Boolean);
      if (parts[0] === "shorts" || parts[0] === "live" || parts[0] === "embed") return parts[1] || "";
    } catch (_) {}
    return "";
  }

  function currentTitle() {
    const title = $(selectors && selectors.title);
    let text = (title && title.textContent ? title.textContent : document.title || "").trim();
    text = text.replace(/ - YouTube$/, "");
    // Never report the document placeholder — native queue would store "YouTube".
    if (!text || /^youtube$/i.test(text)) return "";
    return text;
  }

  function videoEl() {
    return $(selectors && selectors.video) || document.querySelector("video");
  }

  function videoDiag(video) {
    if (!video) {
      return {
        hasVideo: false,
        hidden: document.hidden,
        fullscreen: !!document.fullscreenElement,
      };
    }
    const rect = video.getBoundingClientRect();
    const style = window.getComputedStyle(video);
    return {
      hasVideo: true,
      paused: !!video.paused,
      ended: !!video.ended,
      rect: {
        left: Math.round(rect.left),
        top: Math.round(rect.top),
        width: Math.round(rect.width),
        height: Math.round(rect.height),
      },
      visibility: style.visibility,
      display: style.display,
      opacity: style.opacity,
      videoWidth: video.videoWidth || 0,
      videoHeight: video.videoHeight || 0,
      innerWidth: window.innerWidth,
      innerHeight: window.innerHeight,
      hidden: document.hidden,
      fullscreen: !!document.fullscreenElement,
    };
  }

  function reportState(extra) {
    const video = videoEl();
    const diag = videoDiag(video);
    send({
      type: extra && extra.type ? extra.type : "videoState",
      videoId: videoIdFromLocation(),
      title: currentTitle(),
      url: location.href,
      playing: !!(video && !video.paused && !video.ended),
      ended: !!(video && video.ended),
      currentTime: video ? video.currentTime : 0,
      duration: video ? video.duration : 0,
      diag,
    });
  }

  function clickSkipAds() {
    const list = (selectors && selectors.adSkip) || [];
    list.forEach((sel) => {
      $all(sel).forEach((btn) => {
        try { btn.click(); } catch (_) {}
      });
    });
    const player = $(selectors && selectors.player);
    const video = videoEl();
    const adShowing = player && (
      player.classList.contains("ad-showing") ||
      player.classList.contains("ad-interrupting") ||
      !!$(selectors && selectors.adShowing)
    );
    if (adShowing && video && isFinite(video.duration) && video.duration > 0) {
      try {
        video.muted = true;
        video.currentTime = Math.max(0, video.duration - 0.2);
      } catch (_) {}
    }
  }

  function hideFeedAds() {
    const list = (selectors && selectors.feedAds) || [];
    list.forEach((sel) => {
      $all(sel).forEach((node) => {
        node.style.setProperty("display", "none", "important");
      });
    });
  }

  function hidePivotBar() {
    const sel = (selectors && selectors.pivotBar) || "ytm-pivot-bar-renderer";
    $all(sel).forEach((node) => {
      node.style.setProperty("display", "none", "important");
      node.style.setProperty("height", "0", "important");
      node.setAttribute("aria-hidden", "true");
    });
    document.body && document.body.setAttribute("has-pivot-bar", "false");
    const app = document.querySelector("ytm-app");
    if (app) {
      app.style.setProperty("padding-bottom", "0", "important");
      app.style.setProperty("margin-bottom", "0", "important");
    }
  }

  function inPlayerArea(target) {
    if (!target || !target.closest) return false;
    if (target.closest("#youview-pull-handle")) return true;
    const sel = (selectors && selectors.player) || "video";
    try { return !!target.closest(sel); } catch (_) { return false; }
  }

  function cardFromNode(node) {
    if (!node || !node.closest) return null;
    const sel = (selectors && selectors.videoCard) || "ytm-video-with-context-renderer";
    try {
      const direct = node.closest(sel);
      if (direct) return direct;
    } catch (_) {}
    // Logged-in lockups sometimes nest the menu outside the media-item; walk up
    // until we find a container that holds a watch link.
    let cur = node.parentElement;
    for (let i = 0; i < 8 && cur; i++) {
      if (cur.querySelector && cur.querySelector("a[href*='/watch'], a[href*='/shorts/']")) {
        return cur;
      }
      cur = cur.parentElement;
    }
    return null;
  }

  function videoInfoFromCard(card) {
    if (!card) return null;
    const link = card.querySelector("a[href*='/watch'], a[href*='/shorts/']");
    const href = link && (link.href || link.getAttribute("href"));
    const id = videoIdFromHref(href);
    if (!id) return null;
    const titleNode = card.querySelector(
      ".media-item-headline, h3, h4, .yt-core-attributed-string, .video-title, .ytLockupViewModelHostMetadataTitle, .yt-lockup-metadata-view-model-wiz__title",
    );
    const title = ((titleNode && titleNode.textContent) || id).trim().replace(/\s+/g, " ");
    return {
      videoId: id,
      title,
      url: "https://m.youtube.com/watch?v=" + id,
    };
  }

  function queuePayload(info) {
    if (!info || !info.videoId) return null;
    return {
      type: "addToQueue",
      videoId: info.videoId,
      title: info.title || info.videoId,
      url: info.url || ("https://m.youtube.com/watch?v=" + info.videoId),
    };
  }

  function emitCollapse() {
    if (uiMode === "mini" || uiMode === "pip") return;
    send({ type: "collapse" });
  }

  function onTouchStart(event) {
    const touch = event.touches && event.touches[0];
    if (!touch) return;

    clearTimeout(longPressTimer);
    longPressTimer = null;

    const card = cardFromNode(event.target);
    if (card && !inPlayerArea(event.target) && !videoIdFromLocation()) {
      const info = videoInfoFromCard(card);
      if (info) {
        longPressTimer = setTimeout(() => {
          longPressTimer = null;
          const payload = queuePayload(info);
          if (payload) send(payload);
        }, 550);
      }
    }

    // Allow pull-down during watch loads (v= may be briefly missing after advance).
    const onWatchPage =
      !!videoIdFromLocation() ||
      location.pathname.indexOf("/watch") >= 0 ||
      uiMode === "expanded" ||
      uiMode === "fullscreen";
    pullArmed =
      inPlayerArea(event.target) &&
      onWatchPage &&
      uiMode !== "mini" &&
      uiMode !== "pip";
    pullMoved = false;
    pullStartY = touch.clientY;
    pullStartX = touch.clientX;
  }

  function onTouchMove(event) {
    if (longPressTimer) {
      clearTimeout(longPressTimer);
      longPressTimer = null;
    }
    if (!pullArmed) return;
    const touch = event.touches && event.touches[0];
    if (!touch) return;
    const dy = touch.clientY - pullStartY;
    const dx = Math.abs(touch.clientX - pullStartX);
    if (dy > 24 && dy > dx) {
      pullMoved = true;
      try { event.preventDefault(); } catch (_) {}
    }
    if (dy > 72 && dy > dx * 1.2) {
      pullArmed = false;
      emitCollapse();
    }
  }

  function onTouchEnd(event) {
    if (longPressTimer) {
      clearTimeout(longPressTimer);
      longPressTimer = null;
    }
    if (!pullArmed) return;
    const touch = event.changedTouches && event.changedTouches[0];
    pullArmed = false;
    if (!touch) return;
    const dy = touch.clientY - pullStartY;
    const dx = Math.abs(touch.clientX - pullStartX);
    if ((pullMoved || dy > 72) && dy > 72 && dy > dx) emitCollapse();
  }

  document.addEventListener("touchstart", onTouchStart, { passive: true, capture: true });
  document.addEventListener("touchmove", onTouchMove, { passive: false, capture: true });
  document.addEventListener("touchend", onTouchEnd, { passive: true, capture: true });
  document.addEventListener("touchcancel", onTouchEnd, { passive: true, capture: true });

  document.addEventListener("click", (event) => {
    const btn = event.target && event.target.closest && event.target.closest(
      (selectors && selectors.menuButton) || "button[aria-label*=\"Menu\"], button[aria-label*=\"Autres\"]",
    );
    if (!btn) return;
    const card = cardFromNode(btn);
    lastMenuVideo = videoInfoFromCard(card);
    // Retry injection after YouTube paints the bottom sheet (timing varies).
    [80, 200, 450, 900, 1600, 2400].forEach((ms) => {
      setTimeout(() => ensureMenuQueueItem(), ms);
    });
  }, true);

  function commentNodes() {
    return $all(selectors && selectors.commentNodes);
  }

  function openComments() {
    if (commentNodes().length) return true;
    const opener = firstMatch(selectors && selectors.commentOpen);
    if (!opener) return false;
    try { opener.click(); } catch (_) {}
    const inner = opener.querySelector && opener.querySelector("button, [role='button'], a");
    if (inner) {
      try { inner.click(); } catch (_) {}
    }
    return commentNodes().length > 0;
  }

  function commentsAnchor() {
    return firstMatch(selectors && selectors.commentsPanel) || firstMatch(selectors && selectors.commentsRoot);
  }

  function ensureCommentSearch() {
    const commentsRoot = commentsAnchor();
    if (!commentsRoot || !commentsRoot.parentNode) return false;
    if (document.getElementById("youview-comment-search")) return true;
    const bar = document.createElement("div");
    bar.id = "youview-comment-search";
    bar.innerHTML = '<input type="search" placeholder="Rechercher dans les commentaires" /><span></span>';
    const input = bar.querySelector("input");
    const count = bar.querySelector("span");
    input.addEventListener("input", () => filterComments(input.value, count));
    commentsRoot.parentNode.insertBefore(bar, commentsRoot);
    return true;
  }

  function filterComments(query, countEl) {
    const q = (query || "").trim().toLowerCase();
    const nodes = commentNodes();
    let visible = 0;
    nodes.forEach((node) => {
      const text = (node.textContent || "").toLowerCase();
      const match = !q || text.includes(q);
      node.style.display = match ? "" : "none";
      if (match) visible += 1;
    });
    const label = countEl || document.querySelector("#youview-comment-search span");
    if (label) label.textContent = q ? visible + " résultat(s)" : "";
    if (q) {
      const more = $(selectors && selectors.commentMore);
      if (more && nodes.length < 40) {
        try { more.click(); } catch (_) {}
      }
    }
    return { total: nodes.length, visible };
  }

  function isAdPlaying() {
    const player = $(selectors && selectors.player);
    if (!player) return false;
    try {
      if (player.classList.contains("ad-showing") || player.classList.contains("ad-interrupting")) {
        return true;
      }
    } catch (_) {}
    return !!$(selectors && selectors.adShowing);
  }

  function emitEnded(reason, video) {
    const id = videoIdFromLocation();
    if (!id || endedSentFor === id) return false;
    endedSentFor = id;
    send({
      type: "ended",
      reason: reason || "ended",
      videoId: id,
      title: currentTitle(),
      url: location.href,
      currentTime: video ? video.currentTime : 0,
      duration: video ? video.duration : 0,
      uiMode,
      hidden: document.hidden,
    });
    return true;
  }

  function maybeEmitNearEnd(video, thresholdSeconds) {
    if (!video || isAdPlaying()) return;
    const duration = video.duration;
    const currentTime = video.currentTime;
    if (!isFinite(duration) || duration < 5) return;
    if (!isFinite(currentTime)) return;
    const threshold = thresholdSeconds == null ? NEAR_END_SECONDS : thresholdSeconds;
    if (currentTime < duration - threshold) return;
    emitEnded(video.ended ? "ended" : "nearEnd", video);
  }

  function upNextVisible() {
    const nodes = [
      ...$all(".ytp-upnext, .ytp-suggestion-set, ytm-autonav-toast-renderer, .autonav-endscreen"),
      ...$all("[class*='upnext' i], [class*='UpNext']"),
    ];
    for (const node of nodes) {
      try {
        const style = window.getComputedStyle(node);
        if (style.display === "none" || style.visibility === "hidden" || style.opacity === "0") continue;
        if (node.offsetParent === null && style.position !== "fixed") continue;
        return true;
      } catch (_) {}
    }
    const bodyText = (document.body && document.body.innerText) || "";
    return /Up next in\s*\d/i.test(bodyText) || /À suivre dans\s*\d/i.test(bodyText);
  }

  function maybeAdvanceFromUpNext() {
    if (!videoIdFromLocation()) return;
    if (!upNextVisible()) return;
    const video = videoEl();
    emitEnded("upNext", video);
  }

  function hookVideo() {
    const video = videoEl();
    if (!video) return;
    if (!video.__youviewHooked) {
      video.__youviewHooked = true;
      ["play", "pause", "ended", "timeupdate", "seeked", "emptied", "loadedmetadata", "canplay", "loadeddata"].forEach((name) => {
        video.addEventListener(name, () => {
          const id = videoIdFromLocation();
          if (name === "ended") emitEnded("ended", video);
          if (name === "seeked") {
            maybeEmitNearEnd(video, SEEK_END_SECONDS);
            maybeAdvanceFromUpNext();
          }
          if (name === "timeupdate") {
            maybeEmitNearEnd(video);
            maybeAdvanceFromUpNext();
          }
          if (name === "canplay" || name === "loadeddata" || name === "loadedmetadata") {
            tryArmedPlay(name);
          }
          if (name === "pause") {
            // Paused at/near the end is another path YouTube uses instead of ended.
            maybeEmitNearEnd(video, SEEK_END_SECONDS);
            maybeAdvanceFromUpNext();
            send({
              type: "pauseDiag",
              videoId: id,
              uiMode,
              diag: videoDiag(video),
            });
          }
          if (name !== "timeupdate") reportState();
        });
      });
    }
    maybeEmitNearEnd(video);
    maybeAdvanceFromUpNext();
    tryArmedPlay("hook");
  }

  function ensurePullHandle() {
    if (!videoIdFromLocation() || uiMode === "mini" || uiMode === "pip" || uiMode === "fullscreen") {
      const existing = document.getElementById("youview-pull-handle");
      if (existing) existing.remove();
      return;
    }
    const player = firstMatch(selectors && selectors.player);
    if (!player) return;
    let handle = document.getElementById("youview-pull-handle");
    if (!handle) {
      handle = document.createElement("div");
      handle.id = "youview-pull-handle";
      handle.setAttribute("role", "button");
      handle.setAttribute("aria-label", "Réduire le lecteur");
      handle.addEventListener("touchstart", (event) => {
        const touch = event.touches && event.touches[0];
        if (!touch) return;
        pullArmed = true;
        pullMoved = false;
        pullStartY = touch.clientY;
        pullStartX = touch.clientX;
      }, { passive: true });
      handle.addEventListener("click", (event) => {
        event.preventDefault();
        event.stopPropagation();
        emitCollapse();
      });
    }
    const host = player.style ? player : player.parentElement;
    if (!host) return;
    try {
      const style = window.getComputedStyle(host);
      if (style.position === "static") host.style.position = "relative";
    } catch (_) {}
    if (handle.parentNode !== host) host.appendChild(handle);
  }

  function ensureWatchQueueButton() {
    // Current-video "add to queue" UI removed: now-playing is auto-queued.
    const existing = document.getElementById("youview-watch-queue");
    if (existing) existing.remove();
    return false;
  }

  function findOpenMenuHost() {
    const items = $all(selectors && selectors.menuItem);
    if (!items.length) return null;
    const visible = items.find((node) => {
      const style = window.getComputedStyle(node);
      return style.display !== "none" && style.visibility !== "hidden" && node.offsetParent !== null;
    });
    if (!visible) return null;
    return visible.parentElement || visible.closest(".ytSpecBottomSheetLayoutHost, bottom-sheet-container, [role='dialog']");
  }

  function menuItemLooksLikeYouTube(sample) {
    return !!(sample && sample.tagName && /YTM-MENU|YT-LIST-ITEM|MENU-ITEM/i.test(sample.tagName));
  }

  function sampleMenuStyle(sample) {
    // Match neighboring row ink + typography so light/dark sheets look native.
    let textColor = "";
    let iconColor = "";
    let fontSize = "";
    let fontWeight = "";
    let lineHeight = "";
    let pad = "";
    let gap = "";
    let iconSize = 24;
    try {
      if (sample) {
        const textEl =
          sample.querySelector("yt-formatted-string, .yt-core-attributed-string, span") || sample;
        const iconEl = sample.querySelector("c3-icon, yt-icon, svg, img") || null;
        const textStyle = window.getComputedStyle(textEl);
        textColor = textStyle.color || "";
        fontSize = textStyle.fontSize || "";
        fontWeight = textStyle.fontWeight || "";
        lineHeight = textStyle.lineHeight || "";
        const rowStyle = window.getComputedStyle(sample);
        pad = rowStyle.padding || "";
        if (iconEl) {
          const iconStyle = window.getComputedStyle(iconEl);
          iconColor = iconStyle.color || textColor;
          const w = parseFloat(iconStyle.width) || iconEl.getBoundingClientRect().width;
          if (w > 0) iconSize = Math.round(w);
        }
        const sampleRow = sample.querySelector("[class*='item'], [class*='Item'], div");
        if (sampleRow) {
          try {
            gap = window.getComputedStyle(sampleRow).gap || "";
          } catch (_) {}
        }
      }
    } catch (_) {}
    if (!textColor) {
      try {
        textColor = window.getComputedStyle(document.body).color || "";
      } catch (_) {}
    }
    if (!textColor) textColor = "#f1f1f1";
    if (!iconColor) iconColor = textColor;
    if (!fontSize) fontSize = "16px";
    if (!fontWeight) fontWeight = "400";
    if (!lineHeight || lineHeight === "normal") lineHeight = "22px";
    if (!pad) pad = "12px 16px";
    if (!gap) gap = "16px";
    return { textColor, iconColor, fontSize, fontWeight, lineHeight, pad, gap, iconSize };
  }

  const QUEUE_ICON_PATH =
    "M3 6h14v2H3V6zm0 5h14v2H3v-2zm0 5h10v2H3v-2zm14 0v-4h-2v2h-2v2h2v2h2v-2h2v-2h-2z";

  function bindQueueMenuClick(item, info) {
    item.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      if (typeof event.stopImmediatePropagation === "function") event.stopImmediatePropagation();
      const payload = queuePayload(info);
      if (payload) send(payload);
      const scrim = document.querySelector("ytw-scrim, .ytWebScrimHost");
      if (scrim) {
        try { scrim.click(); } catch (_) {}
      }
    }, true);
  }

  function buildQueueMenuItem(info, sample) {
    // Prefer cloning a real YouTube row so padding/icon/type match exactly.
    if (sample && sample.cloneNode) {
      const item = sample.cloneNode(true);
      item.id = "youview-menu-queue";
      item.setAttribute("role", "menuitem");
      item.setAttribute("aria-label", "Ajouter à la file");
      item.setAttribute("title", "Ajouter à la file");
      try { item.removeAttribute("href"); } catch (_) {}
      const labels = item.querySelectorAll(
        "yt-formatted-string, .yt-core-attributed-string, span, p",
      );
      let labeled = false;
      labels.forEach((node) => {
        const text = (node.textContent || "").trim();
        if (!text) return;
        if (labeled) return;
        // Skip tiny accessibility-only nodes inside icons.
        if (text.length < 2) return;
        node.textContent = "Ajouter à la file";
        labeled = true;
      });
      if (!labeled) {
        const fallback = document.createElement("span");
        fallback.textContent = "Ajouter à la file";
        item.appendChild(fallback);
      }
      const path = item.querySelector("svg path, c3-icon path, yt-icon path");
      if (path) {
        try { path.setAttribute("d", QUEUE_ICON_PATH); } catch (_) {}
      } else {
        const iconHost = item.querySelector("c3-icon, yt-icon, svg") || item;
        try {
          iconHost.innerHTML =
            '<svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true">' +
            '<path fill="currentColor" d="' + QUEUE_ICON_PATH + '"/></svg>';
        } catch (_) {}
      }
      bindQueueMenuClick(item, info);
      return item;
    }

    const item = document.createElement(menuItemLooksLikeYouTube(sample) ? sample.tagName.toLowerCase() : "button");
    item.id = "youview-menu-queue";
    item.setAttribute("role", "menuitem");
    item.setAttribute("aria-label", "Ajouter à la file");
    item.setAttribute("title", "Ajouter à la file");
    item.className = (sample && sample.className) || "youview-menu-queue-item";
    const style = sampleMenuStyle(sample);
    item.style.cssText =
      "display:block;width:100%;border:0;background:transparent;color:inherit;text-align:left;padding:0;margin:0;";
    item.style.color = style.textColor;
    item.innerHTML =
      '<div class="youview-menu-queue-row">' +
      '<span class="youview-menu-queue-icon" aria-hidden="true">' +
      '<svg viewBox="0 0 24 24" width="' + style.iconSize + '" height="' + style.iconSize + '">' +
      '<path fill="currentColor" d="' + QUEUE_ICON_PATH + '"/>' +
      "</svg></span>" +
      '<span class="youview-menu-queue-label">Ajouter à la file</span>' +
      "</div>";
    const row = item.querySelector(".youview-menu-queue-row");
    const icon = item.querySelector(".youview-menu-queue-icon");
    const label = item.querySelector(".youview-menu-queue-label");
    if (row) {
      row.style.cssText =
        "display:flex;align-items:center;box-sizing:border-box;min-height:48px;" +
        "gap:" + style.gap + ";padding:" + style.pad + ";color:" + style.textColor + ";";
    }
    if (icon) {
      icon.style.cssText =
        "display:inline-flex;flex:0 0 auto;width:" + style.iconSize + "px;height:" +
        style.iconSize + "px;color:" + style.iconColor + ";";
    }
    if (label) {
      label.style.cssText =
        "color:" + style.textColor + ";font-size:" + style.fontSize +
        ";font-weight:" + style.fontWeight + ";line-height:" + style.lineHeight + ";";
    }
    bindQueueMenuClick(item, info);
    return item;
  }

  function ensureMenuQueueItem() {
    const existing = document.getElementById("youview-menu-queue");
    if (existing) existing.remove();
    const host = findOpenMenuHost();
    if (!host) return false;
    const info = lastMenuVideo;
    if (!info || !info.videoId) return false;
    // Do not offer "add to queue" for the video that is already playing.
    const playingId = videoIdFromLocation();
    if (playingId && info.videoId === playingId) return false;

    const sample = host.querySelector((selectors && selectors.menuItem) || "ytm-menu-item, [role='menuitem']");
    const item = buildQueueMenuItem(info, sample);
    if (sample && sample.parentNode) {
      sample.parentNode.insertBefore(item, sample);
    } else {
      host.insertBefore(item, host.firstChild);
    }
    return true;
  }

  function clickFullscreenButton() {
    const btn = firstMatch(selectors && selectors.fullscreenButton);
    if (!btn) return false;
    try {
      btn.click();
      return true;
    } catch (_) {
      return false;
    }
  }

  function isYoutubeFullscreen() {
    if (document.fullscreenElement) return true;
    const player = firstMatch(selectors && selectors.player);
    if (!player) return false;
    try {
      if (player.classList && (
        player.classList.contains("ytp-fullscreen") ||
        player.classList.contains("ytp-fullscreen-window")
      )) return true;
    } catch (_) {}
    return false;
  }

  function requestPlayerFullscreen() {
    if (isYoutubeFullscreen()) return true;
    const video = videoEl();
    const player = firstMatch(selectors && selectors.player);
    const targets = [player, video].filter(Boolean);
    for (const target of targets) {
      const req = target.requestFullscreen || target.webkitRequestFullscreen || target.mozRequestFullScreen;
      if (!req) continue;
      try {
        const result = req.call(target);
        if (result && typeof result.catch === "function") result.catch(() => {});
        return true;
      } catch (_) {}
    }
    return clickFullscreenButton();
  }

  function exitPlayerFullscreen() {
    try {
      if (document.fullscreenElement && document.exitFullscreen) {
        document.exitFullscreen().catch(() => {});
      }
    } catch (_) {}
  }

  function setUiMode(mode, opts) {
    // Native may broadcast to every tab. Never restyle the browse page.
    // Mini is a native clip/scale — do not add fill CSS that blacks the surface.
    // Fullscreen: ask YouTube to paint FS; only hide our pull-handle via class.
    const options = opts || {};
    document.documentElement.classList.remove(
      "youview-mini",
      "youview-pip",
      "youview-fullscreen",
      "youview-watch",
    );
    if (!videoIdFromLocation()) {
      uiMode = "expanded";
      ensurePullHandle();
      ensureWatchQueueButton();
      return;
    }
    uiMode = mode || "expanded";
    if (uiMode === "fullscreen") {
      document.documentElement.classList.add("youview-fullscreen");
      const already = options.alreadyFullscreen || isYoutubeFullscreen();
      if (options.requestYoutube !== false && !already) {
        requestPlayerFullscreen();
      }
    } else if (uiMode === "pip") {
      document.documentElement.classList.add("youview-pip");
      if (document.fullscreenElement) exitPlayerFullscreen();
    } else if (uiMode === "mini") {
      document.documentElement.classList.add("youview-mini");
      if (document.fullscreenElement) exitPlayerFullscreen();
    } else {
      if (document.fullscreenElement) exitPlayerFullscreen();
    }
    ensurePullHandle();
    ensureWatchQueueButton();
    reportState({ type: "videoState" });
  }

  function saveBrowseScroll(reason) {
    if (videoIdFromLocation()) return;
    const y = Math.round(window.scrollY || document.documentElement.scrollTop || 0);
    // Never clobber a good saved position with a post-divert 0/partial y.
    if (y <= 0) return;
    if (reason === "scroll" && savedBrowseScrollY > 0 && y + 80 < savedBrowseScrollY) {
      // Likely a transient reset after history.back — keep the higher value.
      send({
        type: "browseScroll",
        y: savedBrowseScrollY,
        url: location.href,
        reason: "keep:" + reason,
      });
      return;
    }
    if (y >= savedBrowseScrollY || reason === "watchClick" || reason === "openWatch") {
      savedBrowseScrollY = y;
      savedBrowseScrollUrl = location.href;
      try {
        sessionStorage.setItem("youviewScrollY", String(y));
        sessionStorage.setItem("youviewScrollUrl", location.href);
      } catch (_) {}
    }
    send({
      type: "browseScroll",
      y: savedBrowseScrollY,
      url: location.href,
      reason: reason || "save",
    });
  }

  function restoreBrowseScroll(requestedY, reason) {
    if (videoIdFromLocation()) return false;
    let y = typeof requestedY === "number" ? requestedY : NaN;
    if (!isFinite(y) || y < 0) {
      try {
        y = parseInt(sessionStorage.getItem("youviewScrollY") || "", 10);
      } catch (_) {
        y = NaN;
      }
    }
    if (!isFinite(y) || y < 0) y = savedBrowseScrollY;
    if (!isFinite(y) || y <= 0) return false;
    const apply = () => {
      try {
        window.scrollTo(0, y);
        document.documentElement.scrollTop = y;
        document.body.scrollTop = y;
      } catch (_) {}
    };
    apply();
    [50, 150, 350, 700, 1200].forEach((ms) => setTimeout(apply, ms));
    send({
      type: "browseScrollRestore",
      y,
      reason: reason || "restore",
      url: location.href,
    });
    return true;
  }

  /** Reach page-defined expandos hidden from Xray content-script wrappers. */
  function unwrap(node) {
    if (!node) return null;
    try {
      return node.wrappedJSObject || node;
    } catch (_) {
      return node;
    }
  }

  function pageWindow() {
    try {
      return window.wrappedJSObject || window;
    } catch (_) {
      return window;
    }
  }

  function methodNames(obj, limit) {
    const out = [];
    if (!obj) return out;
    try {
      let cur = obj;
      let depth = 0;
      while (cur && depth < 4 && out.length < (limit || 40)) {
        const names = Object.getOwnPropertyNames(cur);
        for (const name of names) {
          if (out.length >= (limit || 40)) break;
          try {
            if (typeof cur[name] === "function") out.push(name);
          } catch (_) {}
        }
        try {
          cur = Object.getPrototypeOf(cur);
        } catch (_) {
          break;
        }
        depth += 1;
      }
    } catch (_) {}
    return out;
  }

  function ytPlayerApi() {
    const nodes = [
      document.querySelector("#movie_player"),
      document.querySelector(".html5-video-player"),
      document.querySelector("ytm-player"),
    ].filter(Boolean);
    for (const node of nodes) {
      const page = unwrap(node);
      if (page && typeof page.loadVideoById === "function") return page;
      if (page && page.player_ && typeof page.player_.loadVideoById === "function") {
        return page.player_;
      }
      if (typeof node.loadVideoById === "function") return node;
      if (node.player_ && typeof node.player_.loadVideoById === "function") return node.player_;
    }
    return null;
  }

  function playButtonNodes() {
    const sels = [
      ".ytp-large-play-button",
      ".ytm-large-play-button",
      "button.ytp-large-play-button",
      "button.ytp-play-button",
      ".ytp-play-button",
      "button[aria-label*='Play' i]",
      "button[aria-label*='Lecture' i]",
      ".player-controls-play-pause-icon",
      "ytm-player button.icon-button",
    ];
    const found = [];
    for (const sel of sels) {
      try {
        document.querySelectorAll(sel).forEach((node) => found.push({ sel, node }));
      } catch (_) {}
    }
    return found;
  }

  function playButtonRect() {
    const candidates = playButtonNodes();
    for (const item of candidates) {
      try {
        const rect = item.node.getBoundingClientRect();
        if (rect.width >= 8 && rect.height >= 8) {
          return {
            sel: item.sel,
            left: rect.left,
            top: rect.top,
            width: rect.width,
            height: rect.height,
            centerX: rect.left + rect.width / 2,
            centerY: rect.top + rect.height / 2,
          };
        }
      } catch (_) {}
    }
    // Fall back to the video element's center (large poster play sits there).
    const video = videoEl();
    if (video) {
      try {
        const rect = video.getBoundingClientRect();
        if (rect.width >= 8 && rect.height >= 8) {
          return {
            sel: "video-center",
            left: rect.left,
            top: rect.top,
            width: rect.width,
            height: rect.height,
            centerX: rect.left + rect.width / 2,
            centerY: rect.top + rect.height / 2,
          };
        }
      } catch (_) {}
    }
    return null;
  }

  function logStrategy(step, detail) {
    send({
      type: "strategyLog",
      strategy: navStrategy,
      step: step || "",
      detail: detail || "",
      videoId: videoIdFromLocation(),
      url: location.href,
    });
  }

  function watchEndpoint(videoId) {
    return {
      clickTrackingParams: "",
      commandMetadata: {
        webCommandMetadata: {
          url: "/watch?v=" + videoId,
          webPageType: "WEB_PAGE_TYPE_WATCH",
          rootVe: 3832,
        },
      },
      watchEndpoint: { videoId: videoId },
    };
  }

  function trySpaNavigate(videoId) {
    if (!videoId) return { ok: false, method: "spa", error: "no-id" };
    const appNode = document.querySelector("ytm-app, ytd-app");
    const app = unwrap(appNode);
    const endpoint = watchEndpoint(videoId);
    const attempts = [];

    const tryCall = (label, fn) => {
      try {
        fn();
        attempts.push(label + ":ok");
        return true;
      } catch (err) {
        attempts.push(label + ":" + String(err && err.message ? err.message : err));
        return false;
      }
    };

    if (app) {
      if (typeof app.resolveCommand === "function" &&
          tryCall("app.resolveCommand", () => app.resolveCommand(endpoint))) {
        return { ok: true, method: "spa:resolveCommand", detail: attempts.join("|") };
      }
      if (typeof app.navigate === "function" &&
          tryCall("app.navigate", () => app.navigate(endpoint))) {
        return { ok: true, method: "spa:navigate", detail: attempts.join("|") };
      }
      if (typeof app.onYtNavigate_ === "function" &&
          tryCall("app.onYtNavigate_", () => app.onYtNavigate_({ detail: { endpoint } }))) {
        return { ok: true, method: "spa:onYtNavigate_", detail: attempts.join("|") };
      }
      if (typeof app.handleCommand === "function" &&
          tryCall("app.handleCommand", () => app.handleCommand(endpoint))) {
        return { ok: true, method: "spa:handleCommand", detail: attempts.join("|") };
      }
    }

    // Fire yt-navigate / yt-navigate-start in page context with a cloned detail.
    try {
      const win = pageWindow();
      const detail = { endpoint, pageType: "watch", reload: false };
      let pageDetail = detail;
      try {
        if (typeof cloneInto === "function") pageDetail = cloneInto(detail, win, { cloneFunctions: false });
      } catch (_) {}
      const Evt = win.CustomEvent || CustomEvent;
      const names = ["yt-navigate", "yt-navigate-start", "yt-navigate-finish"];
      for (const name of names) {
        try {
          const evt = new Evt(name, { bubbles: true, cancelable: true, composed: true, detail: pageDetail });
          (unwrap(document) || document).dispatchEvent(evt);
          attempts.push(name + ":dispatched");
        } catch (err) {
          attempts.push(name + ":" + String(err && err.message ? err.message : err));
        }
      }
      // If URL already reflects the id shortly after, treat as success.
      if (videoIdFromLocation() === videoId) {
        return { ok: true, method: "spa:event", detail: attempts.join("|") };
      }
      // Optimistic: events were dispatched; caller verifies id later.
      if (attempts.some((a) => a.indexOf(":dispatched") >= 0)) {
        return { ok: true, method: "spa:event", detail: attempts.join("|") };
      }
    } catch (err) {
      attempts.push("events:" + String(err && err.message ? err.message : err));
    }

    return { ok: false, method: "spa", error: attempts.join("|") || "no-api" };
  }

  function tryLoadVideoById(nextId) {
    if (!nextId) return { ok: false, method: "loadbyid", error: "no-id" };
    const player = ytPlayerApi();
    if (!player) return { ok: false, method: "loadbyid", error: "no-player-api" };
    try {
      player.loadVideoById(nextId);
      return { ok: true, method: "loadbyid:string" };
    } catch (err) {
      try {
        player.loadVideoById({ videoId: nextId });
        return { ok: true, method: "loadbyid:object" };
      } catch (err2) {
        return {
          ok: false,
          method: "loadbyid",
          error: String(err2 && err2.message ? err2.message : err2),
        };
      }
    }
  }

  function tryLinkClick(videoId) {
    if (!videoId) return { ok: false, method: "linkclick", error: "no-id" };
    const href = "/watch?v=" + videoId;
    const full = "https://m.youtube.com/watch?v=" + videoId;
    const preferred = Array.from(document.querySelectorAll(
      "ytm-video-with-context-renderer a[href*='watch'], " +
      "ytm-compact-video-renderer a[href*='watch'], " +
      "ytm-item-section-renderer a[href*='watch'], " +
      "a[href*='/watch']",
    ));
    let link = preferred.find((a) => {
      try {
        return !!a.closest(
          "ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-item-section-renderer",
        );
      } catch (_) {
        return false;
      }
    }) || preferred[0] || null;

    let created = false;
    if (!link) {
      link = document.createElement("a");
      link.href = href;
      link.style.cssText = "position:fixed;left:-1000px;top:0;width:1px;height:1px;opacity:0;";
      document.documentElement.appendChild(link);
      created = true;
    }

    try {
      link.setAttribute("href", href);
      try { link.href = full; } catch (_) {}
      const pageLink = unwrap(link);
      if (pageLink) {
        try {
          if (pageLink.data) {
            if (pageLink.data.watchEndpoint) pageLink.data.watchEndpoint.videoId = videoId;
            else pageLink.data.watchEndpoint = { videoId };
          }
        } catch (_) {}
        try {
          if (pageLink.__data && pageLink.__data.command) {
            pageLink.__data.command = watchEndpoint(videoId);
          }
        } catch (_) {}
        try {
          if (pageLink.commandData) pageLink.commandData = watchEndpoint(videoId);
        } catch (_) {}
      }
      link.click();
      if (created) {
        setTimeout(() => {
          try { link.remove(); } catch (_) {}
        }, 2000);
      }
      return { ok: true, method: created ? "linkclick:synthetic" : "linkclick:rewrite" };
    } catch (err) {
      return {
        ok: false,
        method: "linkclick",
        error: String(err && err.message ? err.message : err),
      };
    }
  }

  function tryPushState(videoId) {
    if (!videoId) return { ok: false, method: "pushstate", error: "no-id" };
    const url = "/watch?v=" + videoId;
    const attempts = [];
    try {
      const win = pageWindow();
      const hist = unwrap(win.history) || win.history || history;
      const state = { youview: true, videoId };
      let pageState = state;
      try {
        if (typeof cloneInto === "function") pageState = cloneInto(state, win);
      } catch (_) {}
      hist.pushState(pageState, "", url);
      attempts.push("pushState:ok");
      try {
        const Evt = win.PopStateEvent || PopStateEvent || Event;
        const pop = new Evt("popstate", { state: pageState, bubbles: true });
        win.dispatchEvent(pop);
        attempts.push("popstate:ok");
      } catch (err) {
        attempts.push("popstate:" + String(err && err.message ? err.message : err));
      }
      // Also poke yt-navigate so Polymer routers notice the URL.
      const spa = trySpaNavigate(videoId);
      attempts.push(spa.method + (spa.ok ? ":ok" : ":" + (spa.error || "fail")));
      return { ok: true, method: "pushstate", detail: attempts.join("|") };
    } catch (err) {
      return {
        ok: false,
        method: "pushstate",
        error: String(err && err.message ? err.message : err),
      };
    }
  }

  function clickPlayControls() {
    let clicked = 0;
    playButtonNodes().forEach((item) => {
      try {
        item.node.click();
        clicked += 1;
      } catch (_) {}
    });
    return clicked;
  }

  function attemptPlayImmediate(method) {
    const expected = armPlayExpected || "";
    const video = videoEl();
    const id = videoIdFromLocation();
    const report = (error, extra) => {
      send(Object.assign({
        type: "playAttempt",
        method: method || "play",
        videoId: id,
        currentTime: video ? video.currentTime : 0,
        paused: video ? !!video.paused : true,
        error: error || "",
        expectedVideoId: expected,
        videoWidth: video ? video.videoWidth : 0,
        readyState: video ? video.readyState : 0,
      }, extra || {}));
    };
    if (expected && id && id !== expected) {
      report("wrong-id");
      return false;
    }
    // Intentionally no videoWidth/readyState gate: cold m.youtube loads stay at
    // rs=0 until YouTube's own player is told to play.
    let usedApi = false;
    try {
      const api = ytPlayerApi();
      if (api && typeof api.playVideo === "function") {
        api.playVideo();
        usedApi = true;
      }
    } catch (_) {}
    const clicked = clickPlayControls();
    let rejected = "";
    if (video) {
      try { video.muted = false; } catch (_) {}
      try {
        const result = video.play();
        if (result && typeof result.then === "function") {
          result.then(() => {
            report("");
            if (video && !video.paused) clearArmPlay("playing");
          }).catch((err) => {
            rejected = String(err && err.message ? err.message : err);
            report(rejected, { playButtons: clicked, usedApi });
          });
          report(usedApi || clicked ? "" : "play-pending", { playButtons: clicked, usedApi });
          return true;
        }
      } catch (err) {
        rejected = String(err && err.message ? err.message : err);
      }
    } else if (!usedApi && !clicked) {
      report("no-video");
      return false;
    }
    report(rejected, { playButtons: clicked, usedApi });
    if (video && !video.paused) clearArmPlay("playing");
    return usedApi || clicked > 0 || !rejected;
  }

  function runNavStrategy(nextId, strategyName) {
    const strategy = strategyName || navStrategy || "chain";
    const results = [];
    const run = (name, fn) => {
      logStrategy("try:" + name, nextId);
      const result = fn(nextId);
      results.push(result);
      logStrategy(result.ok ? "ok:" + result.method : "fail:" + result.method, result.error || result.detail || "");
      return result;
    };

    if (strategy === "spa") return run("spa", trySpaNavigate);
    if (strategy === "loadbyid") return run("loadbyid", tryLoadVideoById);
    if (strategy === "linkclick") return run("linkclick", tryLinkClick);
    if (strategy === "pushstate") return run("pushstate", tryPushState);
    if (strategy === "playbtn" || strategy === "trustedtap" || strategy === "loaduri") {
      // Navigation is loadUri (native); helper only kicks play afterwards.
      return { ok: false, method: strategy, error: "native-loaduri", skipNav: true };
    }
    // chain (default): same-document YouTube navigation, first success wins.
    const order = [trySpaNavigate, tryLoadVideoById, tryLinkClick, tryPushState];
    for (const fn of order) {
      const result = run(fn.name || "step", fn);
      if (result.ok) return result;
    }
    return {
      ok: false,
      method: "chain",
      error: results.map((r) => r.method + ":" + (r.error || "fail")).join(";"),
    };
  }

  function armPlay(expectedId, windowMs) {
    armPlayExpected = expectedId || videoIdFromLocation() || "";
    armPlayUntil = Date.now() + (windowMs || 20000);
    try {
      sessionStorage.setItem("youviewArmPlayId", armPlayExpected);
      sessionStorage.setItem("youviewArmPlayUntil", String(armPlayUntil));
    } catch (_) {}
    tryArmedPlay("arm");
  }

  function restoreArmPlay() {
    try {
      const id = sessionStorage.getItem("youviewArmPlayId") || "";
      const until = parseInt(sessionStorage.getItem("youviewArmPlayUntil") || "0", 10) || 0;
      if (id && until > Date.now()) {
        armPlayExpected = id;
        armPlayUntil = until;
      }
    } catch (_) {}
  }

  function clearArmPlay(reason) {
    if (armPlayExpected || armPlayUntil) {
      logStrategy("disarm", reason || "clear");
    }
    armPlayExpected = "";
    armPlayUntil = 0;
    try {
      sessionStorage.removeItem("youviewArmPlayId");
      sessionStorage.removeItem("youviewArmPlayUntil");
    } catch (_) {}
  }

  function logArmPlay(payload) {
    const key = (payload.error || "ok") + ":" + (payload.videoId || "") + ":" + (payload.method || "");
    const now = Date.now();
    if (key === lastArmLogKey && now - lastArmLogAt < 900) return;
    lastArmLogKey = key;
    lastArmLogAt = now;
    send(payload);
  }

  function tryArmedPlay(reason) {
    if (!armPlayExpected || Date.now() > armPlayUntil) return false;
    const id = videoIdFromLocation();
    if (!id || id !== armPlayExpected) {
      logArmPlay({
        type: "playAttempt",
        method: reason || "armed",
        videoId: id || "",
        currentTime: 0,
        paused: true,
        error: id ? "wrong-id" : "no-id",
        expectedVideoId: armPlayExpected,
      });
      return false;
    }
    const video = videoEl();
    if (video && !video.paused && !video.ended) {
      clearArmPlay("already-playing");
      logArmPlay({
        type: "playAttempt",
        method: reason || "armed",
        videoId: id,
        currentTime: video.currentTime || 0,
        paused: false,
        error: "",
        expectedVideoId: id,
      });
      return true;
    }
    // No readiness gate — tell YouTube's player to play immediately.
    return attemptPlayImmediate(reason || "armed-play");
  }

  function collectDebugProbe() {
    const appNode = document.querySelector("ytm-app, ytd-app");
    const app = unwrap(appNode);
    const playerNode = document.querySelector("#movie_player, .html5-video-player, ytm-player");
    const player = unwrap(playerNode);
    const video = videoEl();
    const buttons = playButtonNodes().map((item) => {
      let rect = null;
      try {
        const r = item.node.getBoundingClientRect();
        rect = { left: r.left, top: r.top, width: r.width, height: r.height };
      } catch (_) {}
      return { sel: item.sel, rect };
    });
    const playerState = {};
    try {
      if (player && typeof player.getPlayerState === "function") {
        playerState.getPlayerState = player.getPlayerState();
      }
    } catch (_) {}
    try {
      if (player && typeof player.getVideoData === "function") {
        playerState.getVideoData = player.getVideoData();
      }
    } catch (_) {}
    return {
      type: "debugProbe",
      strategy: navStrategy,
      href: location.href,
      videoId: videoIdFromLocation(),
      hasApp: !!appNode,
      appMethods: methodNames(app, 50),
      hasPlayer: !!playerNode,
      playerMethods: methodNames(player, 50),
      hasLoadVideoById: !!(player && typeof player.loadVideoById === "function"),
      hasPlayVideo: !!(player && typeof player.playVideo === "function"),
      playerState,
      video: video ? {
        paused: !!video.paused,
        ended: !!video.ended,
        readyState: video.readyState,
        videoWidth: video.videoWidth,
        currentTime: video.currentTime,
      } : null,
      playButtons: buttons,
      playButtonRect: playButtonRect(),
      relatedLinks: document.querySelectorAll("a[href*='/watch']").length,
    };
  }

  function handleMessage(message) {
    if (!message || !message.type) return;
    if (message.type === "setUiMode") setUiMode(message.mode);
    if (message.type === "enterFullscreen") {
      setUiMode("fullscreen", {
        requestYoutube: message.requestYoutube !== false,
        alreadyFullscreen: !!message.alreadyFullscreen,
      });
    }
    if (message.type === "exitFullscreen") setUiMode("expanded");
    if (message.type === "restoreBrowseScroll") {
      restoreBrowseScroll(message.y, message.reason || "native");
    }
    if (message.type === "setNavStrategy") {
      const name = String(message.name || "chain").toLowerCase();
      navStrategy = name || "chain";
      logStrategy("set", navStrategy);
    }
    if (message.type === "clearArmPlay") {
      clearArmPlay(message.reason || "native");
    }
    if (message.type === "armPlay") {
      const onWatch =
        !!videoIdFromLocation() ||
        location.pathname.indexOf("/watch") >= 0 ||
        /[?&]v=/.test(location.search);
      if (!onWatch) return;
      if (message.strategy) navStrategy = String(message.strategy).toLowerCase();
      armPlay(message.expectedVideoId || "", message.windowMs || 20000);
    }
    if (message.type === "navigateWatch") {
      // Same-document transition on the player session only.
      const onWatch =
        !!videoIdFromLocation() ||
        location.pathname.indexOf("/watch") >= 0 ||
        /[?&]v=/.test(location.search);
      if (!onWatch) return;
      const nextUrl = message.url || "";
      const nextId = message.videoId || videoIdFromHref(nextUrl);
      if (!nextUrl && !nextId) return;
      if (message.strategy) navStrategy = String(message.strategy).toLowerCase();
      endedSentFor = "";
      lastVideoId = nextId || "";
      armPlay(nextId, message.windowMs || 20000);
      const result = runNavStrategy(nextId, navStrategy);
      send({
        type: "navOutcome",
        ok: !!result.ok,
        method: result.method || navStrategy,
        error: result.error || "",
        detail: result.detail || "",
        skipNav: !!result.skipNav,
        videoId: nextId,
        currentId: videoIdFromLocation(),
        strategy: navStrategy,
        playButtonRect: playButtonRect(),
      });
      if (result.ok) {
        // Kick play without waiting for readiness; SPA nav keeps user activation.
        setTimeout(() => attemptPlayImmediate("post-nav"), 200);
        setTimeout(() => attemptPlayImmediate("post-nav@800"), 800);
        setTimeout(() => attemptPlayImmediate("post-nav@2000"), 2000);
      }
      setTimeout(() => reportState({ type: "videoChanged" }), 500);
    }
    if (message.type === "debugProbe") {
      send(collectDebugProbe());
    }
    if (message.type === "debugSeekNearEnd") {
      const video = videoEl();
      if (!video || !isFinite(video.duration) || video.duration < 6) return;
      const before = Math.max(1, Number(message.secondsBeforeEnd) || 5);
      try {
        video.currentTime = Math.max(0, video.duration - before);
        send({
          type: "playAttempt",
          method: "debugSeekNearEnd",
          videoId: videoIdFromLocation(),
          currentTime: video.currentTime,
          paused: video.paused,
          error: "",
        });
      } catch (err) {
        send({
          type: "playAttempt",
          method: "debugSeekNearEnd",
          videoId: videoIdFromLocation(),
          currentTime: video ? video.currentTime : 0,
          paused: true,
          error: String(err && err.message ? err.message : err),
        });
      }
    }
    if (message.type === "requestPlayButtonRect") {
      send({
        type: "playButtonRect",
        videoId: videoIdFromLocation(),
        expectedVideoId: armPlayExpected || message.expectedVideoId || "",
        rect: playButtonRect(),
      });
    }
    if (message.type === "focusCommentSearch") {
      openComments();
      ensureCommentSearch();
      const input = document.querySelector("#youview-comment-search input");
      if (input) {
        input.focus();
        input.scrollIntoView({ behavior: "smooth", block: "center" });
      }
    }
    if (message.type === "play") {
      if (message.strategy) navStrategy = String(message.strategy).toLowerCase();
      if (message.expectedVideoId) {
        armPlay(message.expectedVideoId, Math.max(1000, armPlayUntil - Date.now()));
      }
      attemptPlayImmediate(message.reason || "nativePlay");
    }
    if (message.type === "pause") {
      const video = videoEl();
      if (video) video.pause();
    }
    if (message.type === "filterComments") {
      openComments();
      ensureCommentSearch();
      const input = document.querySelector("#youview-comment-search input");
      if (input) input.value = message.query || "";
      return filterComments(message.query || "");
    }
  }

  function tick() {
    if (!selectors) return;
    hidePivotBar();
    clickSkipAds();
    hideFeedAds();
    hookVideo();
    maybeAdvanceFromUpNext();
    tryArmedPlay("tick");
    ensureCommentSearch();
    ensureWatchQueueButton();
    ensurePullHandle();
    ensureMenuQueueItem();
    const id = videoIdFromLocation();
    if (id && id !== lastVideoId) {
      lastVideoId = id;
      endedSentFor = "";
      reportState({ type: "videoChanged" });
    }
  }

  async function loadSelectors() {
    if (selectors) return selectors;
    const rt = runtime();
    if (rt && rt.getURL) {
      const response = await fetch(rt.getURL("selectors.json"));
      selectors = await response.json();
      return selectors;
    }
    throw new Error("youView selectors missing");
  }

  window.__youviewCompat = {
    messages,
    get selectors() { return selectors; },
    tick,
    setUiMode,
    openComments,
    ensureCommentSearch,
    filterComments,
    ensureMenuQueueItem,
    hidePivotBar,
    requestPlayerFullscreen,
    videoEl,
    videoIdFromLocation,
    handleMessage,
    probe() {
      return collectDebugProbe();
    },
  };

  const rt = runtime();
  if (rt && rt.onMessage && rt.onMessage.addListener) {
    rt.onMessage.addListener(handleMessage);
  }

  document.addEventListener("click", (event) => {
    // On feed/search pages, intercept watch taps so browse never navigates —
    // scroll position and loaded items stay put; native opens playerSession.
    if (videoIdFromLocation()) return;
    if (event.defaultPrevented) return;
    if (event.button != null && event.button !== 0) return;
    const anchor = event.target && event.target.closest ? event.target.closest("a") : null;
    if (!anchor) return;
    const href = anchor.href || anchor.getAttribute("href") || "";
    const id = videoIdFromHref(href);
    if (!id) return;
    // Let the ⋮ menu button / long-press paths alone.
    if (anchor.closest("ytm-menu-renderer, button, [role='button']") &&
        !/watch|shorts|live|youtu\.be/i.test(href)) {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
    if (typeof event.stopImmediatePropagation === "function") event.stopImmediatePropagation();
    saveBrowseScroll("openWatch");
    let title = "";
    try {
      const card = anchor.closest("ytm-rich-item-renderer, ytm-video-with-context-renderer, ytm-compact-video-renderer, ytd-rich-item-renderer") || anchor;
      const titleNode = card.querySelector("h3, h4, .media-item-headline, yt-formatted-string");
      title = (titleNode && titleNode.textContent ? titleNode.textContent : "").trim();
    } catch (_) {}
    send({
      type: "openWatch",
      url: "https://m.youtube.com/watch?v=" + id,
      videoId: id,
      title: title,
      scrollY: savedBrowseScrollY,
    });
  }, true);

  let scrollSaveTimer = null;
  window.addEventListener("scroll", () => {
    if (videoIdFromLocation()) return;
    if (scrollSaveTimer) return;
    scrollSaveTimer = setTimeout(() => {
      scrollSaveTimer = null;
      saveBrowseScroll("scroll");
    }, 250);
  }, { passive: true });

  window.addEventListener("pageshow", () => restoreBrowseScroll(undefined, "pageshow"));
  window.addEventListener("popstate", () => restoreBrowseScroll(undefined, "popstate"));
  document.addEventListener("visibilitychange", () => {
    if (!document.hidden) restoreBrowseScroll(undefined, "visible");
  });
  window.addEventListener("resize", () => {
    if (videoIdFromLocation()) return;
    const y = window.scrollY || 0;
    if (y < 40 && savedBrowseScrollY > 40) {
      restoreBrowseScroll(savedBrowseScrollY, "resize");
    }
  });

  loadSelectors().then(() => {
    hidePivotBar();
    try {
      savedBrowseScrollY = parseInt(sessionStorage.getItem("youviewScrollY") || "0", 10) || 0;
      savedBrowseScrollUrl = sessionStorage.getItem("youviewScrollUrl") || "";
    } catch (_) {}
    restoreArmPlay();
    setInterval(tick, 400);
    tick();
    reportState();
    tryArmedPlay("init");
  }).catch((err) => {
    console.warn("youView helper failed", err);
  });
})();
