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

    pullArmed = inPlayerArea(event.target) && !!videoIdFromLocation() && uiMode !== "mini" && uiMode !== "pip";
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

  function hookVideo() {
    const video = videoEl();
    if (!video || video.__youviewHooked) return;
    video.__youviewHooked = true;
    ["play", "pause", "ended", "timeupdate"].forEach((name) => {
      video.addEventListener(name, () => {
        const id = videoIdFromLocation();
        if (name === "ended" && id && endedSentFor !== id) {
          endedSentFor = id;
          send({ type: "ended", videoId: id, title: currentTitle(), url: location.href });
        }
        if (name === "pause") {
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

  function buildQueueMenuItem(info, sample) {
    const item = document.createElement(menuItemLooksLikeYouTube(sample) ? sample.tagName.toLowerCase() : "button");
    item.id = "youview-menu-queue";
    item.setAttribute("role", "menuitem");
    item.setAttribute("aria-label", "Ajouter à la file");
    item.setAttribute("title", "Ajouter à la file");
    item.className = (sample && sample.className) || "youview-menu-queue-item";
    // Inline colors beat YT sheet themes that inherit white ink on light bg.
    item.style.cssText = "display:block;width:100%;border:0;background:transparent;color:#0f0f0f;text-align:left;padding:0;margin:0;";
    item.innerHTML =
      '<div class="youview-menu-queue-row" style="display:flex;align-items:center;gap:18px;padding:12px 16px;min-height:48px;color:#0f0f0f;">' +
      '<span class="youview-menu-queue-icon" aria-hidden="true" style="color:#0f0f0f;">' +
      '<svg viewBox="0 0 24 24" width="24" height="24">' +
      '<path fill="currentColor" d="M3 6h14v2H3V6zm0 5h14v2H3v-2zm0 5h10v2H3v-2zm14 0v-4h-2v2h-2v2h2v2h2v-2h2v-2h-2z"/>' +
      "</svg></span>" +
      '<span class="youview-menu-queue-label" style="color:#0f0f0f;font-size:14px;font-weight:500;">Ajouter à la file</span>' +
      "</div>";
    item.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      const payload = queuePayload(info);
      if (payload) send(payload);
      const scrim = document.querySelector("ytw-scrim, .ytWebScrimHost");
      if (scrim) {
        try { scrim.click(); } catch (_) {}
      }
    });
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
      const video = videoEl();
      if (video) video.play();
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
      const video = videoEl();
      return {
        hasVideo: !!video,
        hasPlayer: !!$(selectors && selectors.player),
        hasTitle: !!$(selectors && selectors.title),
        hasHomeLinks: $all(selectors && selectors.homeVideoLinks).length,
        hasCommentsRoot: !!$(selectors && selectors.commentsRoot),
        hasPivotBar: !!firstMatch(selectors && selectors.pivotBar),
        pivotHidden: (() => {
          const node = firstMatch(selectors && selectors.pivotBar);
          if (!node) return true;
          return getComputedStyle(node).display === "none";
        })(),
        hasMenuQueueItem: !!document.getElementById("youview-menu-queue"),
        hasPullHandle: !!document.getElementById("youview-pull-handle"),
        commentCount: commentNodes().length,
        commentSearch: !!document.getElementById("youview-comment-search"),
        videoId: videoIdFromLocation(),
        paused: video ? video.paused : null,
        ended: video ? video.ended : null,
        readyState: video ? video.readyState : 0,
      };
    },
  };

  const rt = runtime();
  if (rt && rt.onMessage && rt.onMessage.addListener) {
    rt.onMessage.addListener(handleMessage);
  }

  loadSelectors().then(() => {
    hidePivotBar();
    setInterval(tick, 700);
    tick();
    reportState();
  }).catch((err) => {
    console.warn("youView helper failed", err);
  });
})();
