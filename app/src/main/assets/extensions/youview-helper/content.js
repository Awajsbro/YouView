(() => {
  /**
   * Mini-player architecture (native + helper):
   * Native keeps two GeckoSessions. browseSession stays on the feed/search/history
   * page the user came from; playerSession loads the watch URL. Pull-down sends
   * {type:"collapse"} so MainActivity docks playerSession above the bottom bar
   * and shows browseSession again — no history.back() required. Close loads
   * about:blank on the player session.
   *
   * Page-visible identifiers intentionally avoid the product brand. Healthcheck
   * sets window.__helperHarness before injection to expose __youviewCompat.
   */
  const harness = !!(typeof window !== "undefined" && window.__helperHarness);
  if (harness && window.__youviewCompat) return;

  const NATIVE = "browser";
  const messages = [];
  let selectors = (harness && window.__helperSelectors) || null;
  let i18nCatalog = (harness && window.__helperI18n) || null;
  let lastAvatarUrl = "";
  let lastAvatarSignedIn = null;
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
  /** When true, watchdog / playVideo must not resume after a user pause. */
  let userPausedLocked = false;
  let lastUserPauseAt = 0;
  let lastForcePlayAt = 0;
  /** Last real touch/click on the player or its controls (ms). */
  let lastTrustedInputAt = 0;
  /** Remaining YouTube-FS enter attempts for the current native generation. */
  let fullscreenEnterBudget = 0;
  /** Ignore transient pauses right after cold-load confirmation. */
  let ignoreUserPauseUntil = 0;
  /** Throttle media-session position/channel ticks from timeupdate. */
  let lastPlaybackTickAt = 0;
  let lastReportedChannel = "";
  /** Same-document queue advance uses plainlink only (native loadUri fallback). */
  const NAV_METHOD = "plainlink";
  let watchdogTimer = null;
  let watchdogGen = 0;
  let armBaselineTime = 0;
  const hookedVideos = new WeakSet();
  let commentSearchHost = null;
  let commentSearchShadow = null;
  /** Nodes we hid with display:none for the active comment filter. */
  let commentHiddenNodes = [];
  /** Folded query last applied; empty when filter is cleared. */
  let commentFilterQuery = "";
  /** Thread count at last apply — tick reapplies only when this changes. */
  let commentFilterThreadCount = -1;
  /** True while a non-empty filter is applied (including after clear races). */
  let commentFilterActive = false;
  /** Remaining continuation clicks while a filter is active. */
  let commentLoadMoreBudget = 0;
  /** Panels already identified as comments — skip title/text rescans on tick. */
  const knownCommentsPanels = typeof WeakSet !== "undefined" ? new WeakSet() : null;
  let pullHandleHost = null;
  let pullHandleShadow = null;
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
    if (harness) {
      try { window.__youviewMessages = messages; } catch (_) {}
    }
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

  function currentChannel() {
    // Player API author is available before the owner link paints in the DOM.
    try {
      const { data } = playerState();
      const author = String(
        (data && (data.author || data.ownerChannelName || data.channelTitle)) || "",
      )
        .trim()
        .replace(/\s+/g, " ");
      if (author && !/^youtube$/i.test(author)) return author.slice(0, 120);
    } catch (_) {}
    const sels = [
      "ytm-slim-owner-renderer a",
      "ytm-slim-owner-renderer .yt-core-attributed-string",
      "ytm-channel-name-renderer a",
      ".slim-owner-channel-name",
      "ytm-video-owner-renderer a",
      "#channel-name a",
      "ytd-channel-name a",
      "a[href*='/@']",
      "a[href*='/channel/']",
    ];
    for (const sel of sels) {
      try {
        const node = document.querySelector(sel);
        const text = ((node && (node.getAttribute("aria-label") || node.textContent)) || "")
          .trim()
          .replace(/\s+/g, " ");
        if (text && !/^youtube$/i.test(text) && text.length < 80) return text.slice(0, 120);
      } catch (_) {}
    }
    return "";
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
    const channel = currentChannel();
    if (channel) lastReportedChannel = channel;
    send({
      type: extra && extra.type ? extra.type : "videoState",
      videoId: videoIdFromLocation(),
      title: currentTitle(),
      channel: channel || lastReportedChannel,
      url: location.href,
      playing: !!(video && !video.paused && !video.ended),
      ended: !!(video && video.ended),
      currentTime: video ? video.currentTime : 0,
      duration: video ? video.duration : 0,
      diag,
    });
  }

  /** ~1 Hz while playing so native media session position/channel stay fresh. */
  function maybeReportPlaybackTick(video) {
    const now = Date.now();
    if (now - lastPlaybackTickAt < 1000) return;
    lastPlaybackTickAt = now;
    const channel = currentChannel();
    if (channel && channel !== lastReportedChannel) {
      lastReportedChannel = channel;
    }
    send({
      type: "videoState",
      videoId: videoIdFromLocation(),
      title: currentTitle(),
      channel: channel || lastReportedChannel,
      url: location.href,
      playing: !!(video && !video.paused && !video.ended),
      ended: !!(video && video.ended),
      currentTime: video ? video.currentTime : 0,
      duration: video ? video.duration : 0,
      tick: true,
      diag: videoDiag(video),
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
    if (target.closest("#ph-host")) return true;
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

  function startSecondsFromHref(href) {
    if (!href) return 0;
    try {
      const url = new URL(href, location.href);
      const raw = url.searchParams.get("t") || url.searchParams.get("start") || "";
      if (!raw) return 0;
      if (/^\d+$/.test(raw)) return parseInt(raw, 10) || 0;
      if (/^\d+s$/i.test(raw)) return parseInt(raw, 10) || 0;
      let total = 0;
      const re = /(\d+)(h|m|s)/gi;
      let match;
      while ((match = re.exec(raw))) {
        const n = parseInt(match[1], 10) || 0;
        if (match[2].toLowerCase() === "h") total += n * 3600;
        else if (match[2].toLowerCase() === "m") total += n * 60;
        else total += n;
      }
      return total;
    } catch (_) {
      return 0;
    }
  }

  function watchUrlForId(id, startSeconds) {
    let url = "https://m.youtube.com/watch?v=" + id;
    const start = Math.floor(Number(startSeconds) || 0);
    if (start > 0) url += "&t=" + start + "s";
    return url;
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
      url: watchUrlForId(id, startSecondsFromHref(href)),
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

  function markTrustedInput(reason) {
    lastTrustedInputAt = Date.now();
    send({
      type: "userInput",
      reason: reason || "touch",
      videoId: videoIdFromLocation(),
    });
  }

  function recentTrustedInput(windowMs) {
    const window = windowMs || 1000;
    return lastTrustedInputAt > 0 && Date.now() - lastTrustedInputAt < window;
  }

  function onTouchStart(event) {
    const touch = event.touches && event.touches[0];
    if (!touch) return;

    clearTimeout(longPressTimer);
    longPressTimer = null;

    if (inPlayerArea(event.target) || videoIdFromLocation()) {
      markTrustedInput("touch");
    }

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
    // Never arm pull-to-mini while immersive FS — Back/exit must not collapse.
    pullArmed =
      inPlayerArea(event.target) &&
      onWatchPage &&
      uiMode !== "mini" &&
      uiMode !== "pip" &&
      uiMode !== "fullscreen";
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
    if (inPlayerArea(event.target) || videoIdFromLocation()) {
      markTrustedInput("click");
    }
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

  function foldText(value) {
    const raw = String(value || "");
    try {
      return raw.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
    } catch (_) {
      return raw.toLowerCase();
    }
  }

  function isDisplayed(node) {
    if (!node) return false;
    try {
      const style = window.getComputedStyle(node);
      if (style.display === "none" || style.visibility === "hidden" || style.opacity === "0") {
        return false;
      }
      if (node.offsetParent === null && style.position !== "fixed" && style.position !== "sticky") {
        return false;
      }
      return true;
    } catch (_) {
      return false;
    }
  }

  function rememberCommentsPanel(node) {
    if (node && knownCommentsPanels) {
      try { knownCommentsPanels.add(node); } catch (_) {}
    }
    return true;
  }

  function panelLooksLikeComments(node) {
    if (!node) return false;
    if (knownCommentsPanels) {
      try {
        if (knownCommentsPanels.has(node)) return true;
      } catch (_) {}
    }
    // Skip tiny teasers on the watch page (closed entry point).
    if (
      node.matches &&
      node.matches(
        "comments-entry-point-teaser-view-model, yt-comment-teaser-carousel-item-view-model, yt-video-metadata-carousel-view-model",
      )
    ) {
      return false;
    }
    const target = (
      node.getAttribute("target-id") ||
      node.getAttribute("panel-id") ||
      node.getAttribute("visibility") ||
      node.id ||
      ""
    ).toLowerCase();
    if (/playlist|chapter|transcript|donation|fundraiser|product|shop|poll|live-chat|chat-panel/.test(target)) {
      return false;
    }
    if (/comment/.test(target)) return rememberCommentsPanel(node);
    if (
      node.querySelector(
        "ytm-comments-header-renderer, ytm-comments-section-renderer, ytm-comment-section-renderer, " +
          "ytm-comment-thread-renderer, yt-comment-thread-view-model, ytm-comment-view-model, " +
          "yt-comment-view-model, ytm-comment-simplebox-renderer, sort-filter-sub-menu-renderer",
      )
    ) {
      return rememberCommentsPanel(node);
    }
    // Freshly opened sheets often paint the title before threads hydrate.
    // Read a small title/header node only — never whole-panel innerText (tick).
    let titleText = "";
    try {
      const title = node.querySelector(
        "ytm-comments-header-renderer, ytm-engagement-panel-title-header-renderer, " +
          "#header, h2, h1, [class*='title']",
      );
      titleText = foldText(
        ((title && (title.getAttribute("aria-label") || title.textContent)) || "").slice(0, 80),
      );
    } catch (_) {}
    if (
      titleText.indexOf("commentaire") >= 0 ||
      /(^|\s)comments?(\s|$)/.test(titleText) ||
      titleText.indexOf("comentarios") >= 0 ||
      titleText.indexOf("kommentare") >= 0
    ) {
      return rememberCommentsPanel(node);
    }
    return false;
  }

  function commentsPanelEl() {
    const sels = (selectors && selectors.commentsPanel) ||
      "ytm-engagement-panel-section-list-renderer, bottom-sheet-container, .ytSpecBottomSheetLayoutHost, [role='dialog']";
    const parts = String(sels).split(",").map((p) => p.trim()).filter(Boolean);
    for (const part of parts) {
      let nodes = [];
      try { nodes = Array.from(document.querySelectorAll(part)); } catch (_) { continue; }
      for (const node of nodes) {
        if (!isDisplayed(node)) continue;
        if (!panelLooksLikeComments(node)) continue;
        return node;
      }
    }
    const header = document.querySelector("ytm-comments-header-renderer");
    if (header && isDisplayed(header)) {
      return (
        header.closest(
          "ytm-engagement-panel-section-list-renderer, ytm-comments-section-renderer, " +
            "bottom-sheet-container, .ytSpecBottomSheetLayoutHost, [role='dialog']",
        ) || header.parentElement
      );
    }
    return null;
  }

  function commentThreadSelector() {
    return (
      (selectors && selectors.commentNodes) ||
      "ytm-comment-thread-renderer, yt-comment-thread-view-model, ytm-comment-view-model, yt-comment-view-model, ytd-comment-thread-renderer"
    );
  }

  function commentNodes(panel) {
    const root = panel || commentsPanelEl() || document;
    const sel = commentThreadSelector();
    const raw = (() => {
      try { return Array.from(root.querySelectorAll(sel)); } catch (_) { return []; }
    })();
    // Prefer thread roots; drop nested replies / composer / teasers.
    const threads = [];
    raw.forEach((node) => {
      const tag = (node.tagName || "").toLowerCase();
      if (tag.indexOf("simplebox") >= 0) return;
      if (tag.indexOf("teaser") >= 0) return;
      if (tag.indexOf("entry-point") >= 0) return;
      // Keep outermost matching ancestor only — O(depth) via closest, not O(n²).
      try {
        if (node.parentElement && node.parentElement.closest(sel)) return;
      } catch (_) {}
      threads.push(node);
    });
    return threads;
  }

  function openComments() {
    if (commentsPanelEl()) return true;
    const openers = [];
    const primary = firstMatch(selectors && selectors.commentOpen);
    if (primary) openers.push(primary);
    try {
      Array.from(
        document.querySelectorAll(
          "comments-entry-point-teaser-view-model, yt-comment-teaser-carousel-item-view-model, " +
            "yt-video-metadata-carousel-view-model, ytm-comments-entry-point-header-renderer, " +
            "button, [role='button'], a",
        ),
      ).forEach((el) => {
        const label = foldText(el.getAttribute("aria-label") || "");
        const text = foldText((el.textContent || "").slice(0, 48));
        if (
          label.indexOf("comment") >= 0 ||
          label.indexOf("commentaire") >= 0 ||
          text.indexOf("commentaire") >= 0 ||
          /(^|\s)comments?(\s|$)/.test(text)
        ) {
          openers.push(el);
        }
      });
    } catch (_) {}
    for (const opener of openers) {
      try { opener.scrollIntoView({ block: "center", inline: "nearest" }); } catch (_) {}
      try { opener.click(); } catch (_) {}
      const inner = opener.querySelector && opener.querySelector("button, [role='button'], a");
      if (inner && inner !== opener) {
        try { inner.click(); } catch (_) {}
      }
      if (commentsPanelEl()) return true;
    }
    return !!commentsPanelEl();
  }

  function commentsHeader(panel) {
    if (!panel) return null;
    return (
      panel.querySelector(
        "ytm-comments-header-renderer, #header, .engagement-panel-title-header, " +
          "[class*='engagement-panel'][class*='header'], h2, h1",
      ) || null
    );
  }

  function styleCommentSearchBar(bar, input, count) {
    let sample = null;
    try {
      sample =
        commentsHeader(commentsPanelEl()) ||
        document.querySelector("ytm-comments-header-renderer, ytm-comment-simplebox-renderer, yt-formatted-string");
    } catch (_) {}
    const style = sampleMenuStyle(sample);
    bar.style.cssText =
      "display:flex;gap:8px;align-items:center;margin:8px 12px 4px;padding:8px 10px;" +
      "border-radius:18px;background:rgba(128,128,128,0.14);color:" + style.textColor + ";";
    if (input) {
      input.placeholder = t("comment_search_hint");
      input.style.cssText =
        "flex:1;border:0;outline:none;background:transparent;color:" + style.textColor +
        ";font-size:" + style.fontSize + ";font-family:" + style.fontFamily +
        ";font-weight:" + style.fontWeight + ";line-height:" + style.lineHeight + ";";
      try { input.dir = injectLangTag() === "ar" ? "rtl" : "auto"; } catch (_) {}
    }
    if (count) {
      count.style.cssText =
        "color:" + style.iconColor + ";font-size:12px;white-space:nowrap;font-family:" +
        style.fontFamily + ";";
    }
  }

  function restoreHiddenCommentNodes() {
    commentHiddenNodes.forEach((node) => {
      try { node.style.removeProperty("display"); } catch (_) {}
    });
    commentHiddenNodes = [];
    commentFilterActive = false;
  }

  function removeCommentSearch() {
    restoreHiddenCommentNodes();
    commentFilterQuery = "";
    commentFilterThreadCount = -1;
    commentLoadMoreBudget = 0;
    if (commentSearchHost) {
      try { commentSearchHost.remove(); } catch (_) {}
    }
    commentSearchHost = null;
    commentSearchShadow = null;
    const leftover = document.getElementById("cs-host");
    if (leftover) leftover.remove();
  }

  function bindCommentSearchInput(input, count) {
    // stopPropagation only — stopImmediatePropagation on capture "input"
    // prevented the filter listener from running, so clears never restored rows.
    const stopBubble = (event) => {
      try { event.stopPropagation(); } catch (_) {}
    };
    ["keydown", "keyup", "keypress"].forEach((name) => {
      input.addEventListener(name, stopBubble, true);
    });
    const onFilter = (event) => {
      try { event.stopPropagation(); } catch (_) {}
      filterComments(input.value, count);
    };
    input.addEventListener("input", onFilter, true);
    input.addEventListener("search", onFilter, true);
  }

  function ensureCommentSearch() {
    const panel = commentsPanelEl();
    if (!panel) {
      removeCommentSearch();
      return false;
    }
    if (commentSearchHost && commentSearchHost.isConnected && commentSearchShadow) {
      if (!panel.contains(commentSearchHost)) {
        placeCommentSearch(panel);
      }
      const input = commentSearchShadow.querySelector("input");
      const count = commentSearchShadow.querySelector("span");
      if (input && input.placeholder !== t("comment_search_hint")) {
        styleCommentSearchBar(input.parentElement, input, count);
      }
      return true;
    }
    commentSearchHost = document.createElement("div");
    commentSearchHost.id = "cs-host";
    commentSearchShadow = commentSearchHost.attachShadow({ mode: "closed" });
    const style = document.createElement("style");
    style.textContent =
      ":host{display:block;}" +
      ".bar{display:flex;gap:8px;align-items:center;margin:8px 12px 4px;padding:8px 10px;" +
      "background:rgba(128,128,128,0.14);border-radius:18px;}" +
      "input{flex:1;border:0;outline:none;background:transparent;color:inherit;font:inherit;font-size:14px;}" +
      "span{color:inherit;opacity:0.7;font-size:12px;white-space:nowrap;}";
    const bar = document.createElement("div");
    bar.className = "bar";
    bar.innerHTML = '<input type="search" autocomplete="off" enterkeyhint="search" /><span></span>';
    commentSearchShadow.appendChild(style);
    commentSearchShadow.appendChild(bar);
    const input = bar.querySelector("input");
    const count = bar.querySelector("span");
    styleCommentSearchBar(bar, input, count);
    bindCommentSearchInput(input, count);
    placeCommentSearch(panel);
    return true;
  }

  function placeCommentSearch(panel) {
    if (!commentSearchHost || !panel) return;
    const header = commentsHeader(panel);
    if (header && header.parentNode) {
      if (header.nextSibling) {
        header.parentNode.insertBefore(commentSearchHost, header.nextSibling);
      } else {
        header.parentNode.appendChild(commentSearchHost);
      }
      return;
    }
    if (panel.firstChild) {
      panel.insertBefore(commentSearchHost, panel.firstChild);
    } else {
      panel.appendChild(commentSearchHost);
    }
  }

  function loadMoreComments(panel) {
    if (!panel || commentLoadMoreBudget <= 0) return false;
    const contSel =
      (selectors && selectors.commentMore) ||
      "ytm-continuation-item-renderer, yt-continuation-item-renderer";
    let cont = null;
    try { cont = panel.querySelector(contSel.split(",")[0].trim()); } catch (_) {}
    if (!cont) {
      try {
        const parts = String(contSel).split(",").map((p) => p.trim()).filter(Boolean);
        for (const part of parts) {
          cont = panel.querySelector(part);
          if (cont) break;
        }
      } catch (_) {}
    }
    if (!cont || !panel.contains(cont)) return false;
    commentLoadMoreBudget -= 1;
    try { cont.scrollIntoView({ block: "nearest", inline: "nearest" }); } catch (_) {}
    const btn = cont.querySelector("button");
    if (btn) {
      try { btn.click(); } catch (_) {}
    }
    return true;
  }

  function collectCommentCandidateTags(panel) {
    if (!panel) return [];
    const counts = {};
    Array.from(panel.querySelectorAll("*")).forEach((el) => {
      const tag = (el.tagName || "").toLowerCase();
      if (!/comment|thread|continuation|engagement/i.test(tag)) return;
      counts[tag] = (counts[tag] || 0) + 1;
    });
    return Object.keys(counts)
      .sort()
      .slice(0, 24)
      .map((tag) => tag + ":" + counts[tag]);
  }

  /**
   * @param {string} query
   * @param {Element|null} countEl
   * @param {{ fromTick?: boolean }} [opts]
   */
  function filterComments(query, countEl, opts) {
    opts = opts || {};
    const panel = commentsPanelEl();
    const rawQuery = (query || "").trim();
    const q = foldText(rawQuery);
    const nodes = commentNodes(panel);
    const queryChanged = q !== commentFilterQuery;
    const countChanged = nodes.length !== commentFilterThreadCount;

    // tick(): reapply only when the query or thread count changed. Always
    // fall through to restore when the input is empty but rows are still hidden.
    if (opts.fromTick && !queryChanged && !countChanged && !(!q && commentFilterActive)) {
      return {
        total: nodes.length,
        visible: commentFilterActive ? Math.max(0, nodes.length - commentHiddenNodes.length) : nodes.length,
        skipped: true,
      };
    }

    if (queryChanged) {
      commentLoadMoreBudget = q ? 4 : 0;
      commentFilterQuery = q;
    }
    commentFilterThreadCount = nodes.length;

    restoreHiddenCommentNodes();

    const label = countEl || (commentSearchShadow && commentSearchShadow.querySelector("span"));
    let visible = nodes.length;

    if (!q) {
      if (label) label.textContent = "";
      commentFilterActive = false;
      commentFilterQuery = "";
      const payload = {
        type: "commentFilter",
        total: nodes.length,
        visible: nodes.length,
        query: "",
        candidateTags: nodes.length === 0 ? collectCommentCandidateTags(panel) : [],
      };
      send(payload);
      return { total: nodes.length, visible: nodes.length };
    }

    visible = 0;
    nodes.forEach((node) => {
      const text = foldText(node.textContent || "");
      const match = text.indexOf(q) >= 0;
      try {
        if (match) {
          node.style.removeProperty("display");
          visible += 1;
        } else {
          node.style.setProperty("display", "none", "important");
          commentHiddenNodes.push(node);
        }
      } catch (_) {
        if (match) visible += 1;
      }
    });
    commentFilterActive = true;
    if (label) label.textContent = formatCommentResults(visible);
    if (panel && nodes.length < 60) loadMoreComments(panel);

    send({
      type: "commentFilter",
      total: nodes.length,
      visible: visible,
      query: rawQuery.slice(0, 48),
      candidateTags: nodes.length === 0 ? collectCommentCandidateTags(panel) : [],
    });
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
    if (!hookedVideos.has(video)) {
      hookedVideos.add(video);
      ["play", "pause", "ended", "timeupdate", "seeked", "emptied", "loadedmetadata", "canplay", "loadeddata"].forEach((name) => {
        video.addEventListener(name, () => {
          const id = videoIdFromLocation();
          if (name === "ended") emitEnded("ended", video);
          if (name === "seeked") {
            maybeEmitNearEnd(video, SEEK_END_SECONDS);
            maybeAdvanceFromUpNext();
            // Deliberate scrub back to the start must clear local resume backup.
            try {
              const t = video.currentTime;
              if (isFinite(t) && t < 3) {
                send({
                  type: "clearLocalResume",
                  videoId: id,
                  currentTime: t,
                  reason: "seek-near-start",
                });
              }
            } catch (_) {}
          }
          if (name === "timeupdate") {
            maybeEmitNearEnd(video);
            maybeAdvanceFromUpNext();
            // Throttled position/channel ticks so the media session stays accurate.
            maybeReportPlaybackTick(video);
          }
          if (name === "canplay" || name === "loadeddata" || name === "loadedmetadata") {
            if (armPlayExpected) {
              callPage("snapshot", {}, 1500).then((res) => {
                maybeConfirmPlayback(res && res.result, name);
              });
            }
          }
          if (name === "pause") {
            // Paused at/near the end is another path YouTube uses instead of ended.
            maybeEmitNearEnd(video, SEEK_END_SECONDS);
            maybeAdvanceFromUpNext();
            // Treat in-player pause as user intent once media has actually started.
            // A real touch/click within ~1s always sticks (even during force-play grace).
            // Otherwise skip cold load / queue advance / near-end churn.
            const hadProgress = isFinite(video.currentTime) && video.currentTime > 0.4;
            const inGrace = Date.now() < ignoreUserPauseUntil;
            const duration = video.duration;
            const nearEnd =
              isFinite(duration) &&
              duration > 5 &&
              isFinite(video.currentTime) &&
              video.currentTime >= duration - SEEK_END_SECONDS;
            const endedOrEnding = !!video.ended || nearEnd;
            const advanceArmed =
              !!armPlayExpected && id && armPlayExpected !== id;
            const userTouched = recentTrustedInput(1000);
            if (hadProgress && !document.hidden && !endedOrEnding && userTouched) {
              lockUserPause("user-touch-pause");
            } else if (
              hadProgress &&
              !document.hidden &&
              !armPlayExpected &&
              !inGrace &&
              !endedOrEnding &&
              !advanceArmed
            ) {
              lockUserPause("video-pause");
            } else if (
              lastForcePlayAt > 0 &&
              Date.now() - lastForcePlayAt < 1500 &&
              hadProgress &&
              !endedOrEnding &&
              !userTouched
            ) {
              send({
                type: "pauseUndone",
                videoId: id,
                detail: "pause-soon-after-forcePlay",
                msSinceForcePlay: Date.now() - lastForcePlayAt,
              });
            }
            send({
              type: "pauseDiag",
              videoId: id,
              uiMode,
              userPaused: userPausedLocked,
              diag: videoDiag(video),
            });
          }
          if (name === "play") {
            if (userPausedLocked) {
              // Only fight resumes that our own force-play just triggered.
              if (
                lastForcePlayAt >= lastUserPauseAt &&
                Date.now() - lastForcePlayAt < 1200
              ) {
                send({
                  type: "pauseUndone",
                  videoId: id,
                  detail: "forcePlay-after-user-pause",
                  msSincePause: Date.now() - lastUserPauseAt,
                });
                try { video.pause(); } catch (_) {}
                return;
              }
              userPausedLocked = false;
              send({
                type: "userPlay",
                reason: "video-play",
                videoId: id,
              });
            }
          }
          if (name !== "timeupdate") reportState();
        });
      });
    }
    maybeEmitNearEnd(video);
    maybeAdvanceFromUpNext();
  }

  function ensurePullHandle() {
    if (!videoIdFromLocation() || uiMode === "mini" || uiMode === "pip" || uiMode === "fullscreen") {
      if (pullHandleHost) {
        try { pullHandleHost.remove(); } catch (_) {}
        pullHandleHost = null;
        pullHandleShadow = null;
      }
      const leftover = document.getElementById("ph-host");
      if (leftover) leftover.remove();
      return;
    }
    const player = firstMatch(selectors && selectors.player);
    if (!player) return;
    if (!pullHandleHost) {
      pullHandleHost = document.createElement("div");
      pullHandleHost.id = "ph-host";
      pullHandleHost.setAttribute("role", "button");
      pullHandleHost.setAttribute("aria-label", t("reduce_player"));
      pullHandleShadow = pullHandleHost.attachShadow({ mode: "closed" });
      const style = document.createElement("style");
      // No visible grip/gradient. pointer-events:none so YT top controls stay
      // tappable; collapse still comes from video pull-down + native handle.
      style.textContent =
        ":host{display:block;height:28px;background:transparent;opacity:0;" +
        "pointer-events:none;}" +
        ".grip{display:none;}";
      const grip = document.createElement("div");
      grip.className = "grip";
      pullHandleShadow.appendChild(style);
      pullHandleShadow.appendChild(grip);
    }
    const host = player.style ? player : player.parentElement;
    if (!host) return;
    try {
      const style = window.getComputedStyle(host);
      if (style.position === "static") host.style.position = "relative";
    } catch (_) {}
    if (pullHandleHost.parentNode !== host) host.appendChild(pullHandleHost);
  }

  function ensureWatchQueueButton() {
    // Current-video "add to queue" UI removed: now-playing is auto-queued.
    const existing = document.getElementById("aq-watch");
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
    // Copy computed styles from a sibling native entry so light/dark, font,
    // spacing and row height match YouTube exactly.
    let textColor = "";
    let iconColor = "";
    let fontSize = "";
    let fontWeight = "";
    let fontFamily = "";
    let letterSpacing = "";
    let lineHeight = "";
    let pad = "";
    let gap = "";
    let minHeight = "";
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
        fontFamily = textStyle.fontFamily || "";
        letterSpacing = textStyle.letterSpacing || "";
        lineHeight = textStyle.lineHeight || "";
        const rowStyle = window.getComputedStyle(sample);
        pad = rowStyle.padding || "";
        minHeight = rowStyle.minHeight || "";
        if (!minHeight || minHeight === "0px") {
          const h = sample.getBoundingClientRect().height;
          if (h > 0) minHeight = Math.round(h) + "px";
        }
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
    if (!fontFamily) {
      try {
        fontFamily = window.getComputedStyle(document.body).fontFamily || "";
      } catch (_) {}
    }
    if (!textColor) textColor = "#f1f1f1";
    if (!iconColor) iconColor = textColor;
    if (!fontSize) fontSize = "14px";
    if (!fontWeight) fontWeight = "400";
    if (!fontFamily) fontFamily = "Roboto, Arial, sans-serif";
    if (!letterSpacing) letterSpacing = "normal";
    if (!lineHeight || lineHeight === "normal") lineHeight = "20px";
    if (!pad) pad = "12px 16px";
    if (!gap) gap = "16px";
    if (!minHeight) minHeight = "48px";
    return {
      textColor,
      iconColor,
      fontSize,
      fontWeight,
      fontFamily,
      letterSpacing,
      lineHeight,
      pad,
      gap,
      minHeight,
      iconSize,
    };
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
    const labelText = t("queue_add_label");
    // Prefer cloning a real YouTube row so padding/icon/type match exactly.
    if (sample && sample.cloneNode) {
      const item = sample.cloneNode(true);
      item.id = "aq-entry";
      item.setAttribute("role", "menuitem");
      item.setAttribute("aria-label", labelText);
      item.setAttribute("title", labelText);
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
        node.textContent = labelText;
        labeled = true;
      });
      if (!labeled) {
        const fallback = document.createElement("span");
        fallback.textContent = labelText;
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
    item.id = "aq-entry";
    item.setAttribute("role", "menuitem");
    item.setAttribute("aria-label", labelText);
    item.setAttribute("title", labelText);
    item.className = (sample && sample.className) || "aq-item";
    const style = sampleMenuStyle(sample);
    item.style.cssText =
      "display:block;width:100%;border:0;background:transparent;color:inherit;text-align:left;padding:0;margin:0;" +
      "font-family:" + style.fontFamily + ";";
    item.style.color = style.textColor;
    item.innerHTML =
      '<div class="aq-row">' +
      '<span class="aq-icon" aria-hidden="true">' +
      '<svg viewBox="0 0 24 24" width="' + style.iconSize + '" height="' + style.iconSize + '">' +
      '<path fill="currentColor" d="' + QUEUE_ICON_PATH + '"/>' +
      "</svg></span>" +
      '<span class="aq-label"></span>' +
      "</div>";
    const row = item.querySelector(".aq-row");
    const icon = item.querySelector(".aq-icon");
    const label = item.querySelector(".aq-label");
    if (label) label.textContent = labelText;
    if (row) {
      row.style.cssText =
        "display:flex;align-items:center;box-sizing:border-box;min-height:" + style.minHeight + ";" +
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
        ";font-weight:" + style.fontWeight + ";line-height:" + style.lineHeight +
        ";font-family:" + style.fontFamily + ";letter-spacing:" + style.letterSpacing + ";";
    }
    bindQueueMenuClick(item, info);
    return item;
  }

  function ensureMenuQueueItem() {
    const existing = document.getElementById("aq-entry");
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

  /** Prefs pushed from native (hide Shorts shelves, ui language, etc.). */
  let helperPrefs = {
    hideShortsShelves: false,
    uiLanguage: "auto",
  };

  const SETTINGS_ICON_PATH =
    "M19.14,12.94a7.43,7.43,0,0,0,.05-.94,7.43,7.43,0,0,0-.05-.94l2.03-1.58a.5.5,0,0,0,.12-.64l-1.92-3.32a.5.5,0,0,0-.6-.22l-2.39.96a7.2,7.2,0,0,0-1.62-.94l-.36-2.54A.5.5,0,0,0,13.9,1h-3.8a.5.5,0,0,0-.49.42l-.36,2.54a7.2,7.2,0,0,0-1.62.94l-2.39-.96a.5.5,0,0,0-.6.22L2.72,8.48a.5.5,0,0,0,.12.64l2.03,1.58a7.43,7.43,0,0,0-.05.94,7.43,7.43,0,0,0,.05.94L2.84,14.52a.5.5,0,0,0-.12.64l1.92,3.32a.5.5,0,0,0,.6.22l2.39-.96a7.2,7.2,0,0,0,1.62.94l.36,2.54a.5.5,0,0,0,.49.42h3.8a.5.5,0,0,0,.49-.42l.36-2.54a7.2,7.2,0,0,0,1.62-.94l2.39.96a.5.5,0,0,0,.6-.22l1.92-3.32a.5.5,0,0,0-.12-.64ZM12,15.5A3.5,3.5,0,1,1,15.5,12,3.5,3.5,0,0,1,12,15.5Z";

  function pageLangTag() {
    try {
      const raw = (
        document.documentElement.lang ||
        document.documentElement.getAttribute("xml:lang") ||
        (navigator.language || "en")
      ).trim();
      return normalizeLangTag(raw);
    } catch (_) {
      return "en";
    }
  }

  function normalizeLangTag(raw) {
    const lower = String(raw || "en").toLowerCase().replace("_", "-");
    if (lower.indexOf("zh") === 0) return "zh-CN";
    if (lower.indexOf("pt") === 0) return "pt-BR";
    if (lower.indexOf("in") === 0) return "id";
    const primary = lower.split("-")[0];
    const supported = [
      "en", "fr", "es", "pt-BR", "de", "it", "ru", "ar", "hi", "zh-CN", "ja", "ko", "id", "tr",
    ];
    if (supported.indexOf(lower) >= 0) return lower;
    if (supported.indexOf(primary) >= 0) return primary;
    return "en";
  }

  function injectLangTag() {
    const pref = helperPrefs && helperPrefs.uiLanguage;
    if (!pref || pref === "auto") return pageLangTag();
    return normalizeLangTag(pref);
  }

  function t(key) {
    const lang = injectLangTag();
    const entry = i18nCatalog && i18nCatalog[key];
    if (!entry) return key;
    return entry[lang] || entry.en || key;
  }

  function refreshInjectedLabels() {
    const queueLabel = t("queue_add_label");
    const settingsLabel = appSettingsLabel();
    const aq = document.getElementById("aq-entry");
    if (aq) {
      try {
        aq.setAttribute("aria-label", queueLabel);
        aq.setAttribute("title", queueLabel);
      } catch (_) {}
      const labels = aq.querySelectorAll(
        "yt-formatted-string, .yt-core-attributed-string, span, p, .aq-label",
      );
      let labeled = false;
      labels.forEach((node) => {
        const text = (node.textContent || "").trim();
        if (!text || labeled || text.length < 2) return;
        node.textContent = queueLabel;
        labeled = true;
      });
    }
    const as = document.getElementById("as-entry");
    if (as) {
      try {
        as.setAttribute("aria-label", settingsLabel);
        as.setAttribute("title", settingsLabel);
      } catch (_) {}
      const labels = as.querySelectorAll(
        "yt-formatted-string, .yt-core-attributed-string, span, p, .as-label",
      );
      let labeled = false;
      labels.forEach((node) => {
        const text = (node.textContent || "").trim();
        if (!text || labeled || text.length < 2) return;
        node.textContent = settingsLabel;
        labeled = true;
      });
    }
    if (commentSearchShadow) {
      const input = commentSearchShadow.querySelector("input");
      const count = commentSearchShadow.querySelector("span");
      if (input) styleCommentSearchBar(input.parentElement, input, count);
    }
  }

  function appSettingsLabel() {
    return t("settings_entry_fallback") || t("settings_title");
  }

  function formatCommentResults(count) {
    const lang = injectLangTag();
    const n = Number(count) || 0;
    // Lightweight pluralization for the injected comment search label.
    const forms = {
      en: [n + " result", n + " results"],
      fr: [n + " résultat", n + " résultats"],
      es: [n + " resultado", n + " resultados"],
      "pt-BR": [n + " resultado", n + " resultados"],
      de: [n + " Ergebnis", n + " Ergebnisse"],
      it: [n + " risultato", n + " risultati"],
      ru: [n + " результат", n + " результатов"],
      ar: [n + " نتيجة", n + " نتائج"],
      hi: [n + " परिणाम", n + " परिणाम"],
      "zh-CN": [n + " 个结果", n + " 个结果"],
      ja: [n + " 件", n + " 件"],
      ko: ["결과 " + n + "개", "결과 " + n + "개"],
      id: [n + " hasil", n + " hasil"],
      tr: [n + " sonuç", n + " sonuç"],
    };
    const pair = forms[lang] || forms.en;
    return n === 1 ? pair[0] : pair[1];
  }

  function isLibraryPage() {
    try {
      const path = (location.pathname || "").toLowerCase();
      return (
        path.indexOf("/feed/library") >= 0 ||
        path.indexOf("/feed/you") >= 0 ||
        path === "/library"
      );
    } catch (_) {
      return false;
    }
  }

  function collectVisibleMenuTexts() {
    const nodes = $all(selectors && selectors.menuItem);
    const fromMenu = nodes
      .filter((node) => {
        try {
          const style = window.getComputedStyle(node);
          return style.display !== "none" && style.visibility !== "hidden" && node.offsetParent !== null;
        } catch (_) {
          return false;
        }
      })
      .map((n) => (n.textContent || "").trim().toLowerCase())
      .filter(Boolean);
    if (fromMenu.length) return fromMenu;
    return Array.from(
      document.querySelectorAll(
        "ytm-setting-item, ytm-compact-link-renderer, ytm-settings-option, [class*='setting']",
      ),
    )
      .slice(0, 40)
      .map((n) => (n.textContent || "").trim().toLowerCase())
      .filter(Boolean);
  }

  function looksLikeSettingsTexts(texts) {
    if (!texts || !texts.length) return false;
    // Video action sheets must not get a settings row.
    const videoMenu = texts.some((t) =>
      /ajouter à la file|add to queue|enregistrer|save to|partager|share|pas intéress|not interested|ne pas recommander|don't recommend|signaler|report/.test(t),
    );
    if (videoMenu) return false;
    const hits = texts.filter((t) =>
      /paramètres|settings|apparence|appearance|notifications|général|general|lecture|playback|données|data|confidentialité|privacy|compte|account|thème|theme|historique|history|achats|purchases/.test(t),
    );
    return hits.length >= 2;
  }

  function isSettingsUrl() {
    try {
      const path = (location.pathname || "").toLowerCase();
      return (
        path.indexOf("/account") >= 0 ||
        path.indexOf("/select_site") >= 0 ||
        path.indexOf("/preferences") >= 0 ||
        path.indexOf("/settings") >= 0 ||
        path.indexOf("/paired_apps") >= 0
      );
    } catch (_) {
      return false;
    }
  }

  function isSettingsPageOrSheet() {
    if (isSettingsUrl()) return true;
    return looksLikeSettingsTexts(collectVisibleMenuTexts());
  }

  function findSettingsHost() {
    if (!isSettingsPageOrSheet()) return null;
    if (isSettingsUrl()) {
      return (
        document.querySelector(
          "ytm-settings-list, ytm-setting-collection-renderer, ytm-browse ytm-item-section-renderer, ytm-browse, [role='list']",
        ) || document.querySelector("ytm-app") || document.body
      );
    }
    return findOpenMenuHost();
  }

  function openNativeYouViewSettings(event) {
    if (event) {
      try {
        event.preventDefault();
        event.stopPropagation();
        if (typeof event.stopImmediatePropagation === "function") event.stopImmediatePropagation();
      } catch (_) {}
    }
    send({ type: "openYouViewSettings" });
  }

  function buildSettingsMenuItem(sample) {
    const label = appSettingsLabel();
    if (menuItemLooksLikeYouTube(sample)) {
      const item = sample.cloneNode(true);
      item.id = "as-entry";
      item.setAttribute("role", "menuitem");
      item.setAttribute("aria-label", label);
      item.setAttribute("title", label);
      try { item.removeAttribute("href"); } catch (_) {}
      const labels = item.querySelectorAll(
        "yt-formatted-string, .yt-core-attributed-string, span, p",
      );
      let labeled = false;
      labels.forEach((node) => {
        const text = (node.textContent || "").trim();
        if (!text || labeled || text.length < 2) return;
        node.textContent = label;
        labeled = true;
      });
      if (!labeled) {
        const fallback = document.createElement("span");
        fallback.textContent = label;
        item.appendChild(fallback);
      }
      const path = item.querySelector("svg path, c3-icon path, yt-icon path");
      if (path) {
        try { path.setAttribute("d", SETTINGS_ICON_PATH); } catch (_) {}
      }
      item.addEventListener("click", openNativeYouViewSettings, true);
      return item;
    }

    const item = document.createElement(sample && sample.tagName ? sample.tagName.toLowerCase() : "button");
    item.id = "as-entry";
    item.setAttribute("role", "menuitem");
    item.setAttribute("aria-label", label);
    item.setAttribute("title", label);
    item.className = (sample && sample.className) || "as-item";
    const style = sampleMenuStyle(sample);
    item.style.cssText =
      "display:block;width:100%;border:0;background:transparent;color:inherit;text-align:left;padding:0;margin:0;";
    item.style.color = style.textColor;
    item.innerHTML =
      '<div class="as-row">' +
      '<span class="as-icon" aria-hidden="true">' +
      '<svg viewBox="0 0 24 24" width="' + style.iconSize + '" height="' + style.iconSize + '">' +
      '<path fill="currentColor" d="' + SETTINGS_ICON_PATH + '"/>' +
      "</svg></span>" +
      '<span class="as-label">' + label + "</span>" +
      "</div>";
    const row = item.querySelector(".as-row");
    const icon = item.querySelector(".as-icon");
    const labelEl = item.querySelector(".as-label");
    if (row) {
      row.style.cssText =
        "display:flex;align-items:center;box-sizing:border-box;min-height:" + style.minHeight + ";" +
        "gap:" + style.gap + ";padding:" + style.pad + ";color:" + style.textColor + ";";
    }
    if (icon) {
      icon.style.cssText =
        "display:inline-flex;flex:0 0 auto;width:" + style.iconSize + "px;height:" +
        style.iconSize + "px;color:" + style.iconColor + ";";
    }
    if (labelEl) {
      labelEl.style.cssText =
        "color:" + style.textColor + ";font-size:" + style.fontSize +
        ";font-weight:" + style.fontWeight + ";line-height:" + style.lineHeight +
        ";font-family:" + style.fontFamily + ";letter-spacing:" + style.letterSpacing + ";";
    }
    item.style.fontFamily = style.fontFamily;
    item.addEventListener("click", openNativeYouViewSettings, true);
    return item;
  }

  function ensureSettingsMenuEntry() {
    const existing = document.getElementById("as-entry");
    if (!isSettingsPageOrSheet()) {
      if (existing && existing.dataset.entryKind === "sheet") existing.remove();
      return false;
    }
    if (existing) return true;
    const host = findSettingsHost();
    if (!host) return false;
    const sample =
      host.querySelector((selectors && selectors.menuItem) || "ytm-menu-item, [role='menuitem'], ytm-setting-item, ytm-compact-link-renderer") ||
      document.querySelector((selectors && selectors.menuItem) || "ytm-menu-item, [role='menuitem']");
    const item = buildSettingsMenuItem(sample);
    item.dataset.entryKind = "sheet";
    const first =
      host.querySelector((selectors && selectors.menuItem) || "ytm-menu-item, [role='menuitem'], ytm-setting-item, ytm-compact-link-renderer") ||
      host.firstChild;
    if (first && first.parentNode) {
      first.parentNode.insertBefore(item, first);
    } else {
      host.insertBefore(item, host.firstChild);
    }
    return true;
  }

  function ensureLibrarySettingsFallback() {
    // Injected library pill removed: it covered YouTube search/gear and stole taps.
    // Settings stay reachable via the gear-menu entry and a native You-tab long-press.
    const existing = document.getElementById("ls-entry");
    if (existing) existing.remove();
    return false;
  }

  let lastPrefsAckKey = "";
  let lastPrefsAckAt = 0;

  function applyHelperPrefs(message) {
    helperPrefs = {
      hideShortsShelves: !!(message && message.hideShortsShelves),
      uiLanguage: (message && message.uiLanguage) || "auto",
    };
    refreshInjectedLabels();
    try {
      document.documentElement.classList.toggle(
        "hide-shorts-rails",
        helperPrefs.hideShortsShelves,
      );
    } catch (_) {}
    const hidden = hideShortsShelvesTick(true);
    const key = String(!!helperPrefs.hideShortsShelves) + ":" + hidden;
    const now = Date.now();
    if (key !== lastPrefsAckKey || now - lastPrefsAckAt > 2000) {
      lastPrefsAckKey = key;
      lastPrefsAckAt = now;
      send({
        type: "prefsAck",
        hideShortsShelves: !!helperPrefs.hideShortsShelves,
        hiddenShelves: hidden,
      });
    }
  }

  function isShortsPlayerPage() {
    try {
      return (location.pathname || "").indexOf("/shorts/") === 0;
    } catch (_) {
      return false;
    }
  }

  function shortsShelfRoot(node) {
    if (!node || !node.closest) return null;
    // Never treat the watch/Shorts player chrome as a feed shelf.
    if (node.closest("#player, ytm-player, .html5-video-player, ytm-watch, #movie_player")) {
      return null;
    }
    return (
      node.closest(
        "ytm-reel-shelf-renderer, ytm-rich-shelf-renderer, ytm-rich-section-renderer, " +
          "grid-shelf-view-model, ytm-horizontal-card-list-renderer, ytm-item-section-renderer, " +
          "ytm-shelf-renderer",
      ) || null
    );
  }

  function findShortsShelves() {
    if (isShortsPlayerPage()) return [];
    const found = new Set();
    const lockups =
      "ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytm-reel-item-renderer";
    $all(lockups).forEach((el) => {
      const root = shortsShelfRoot(el) || el;
      if (root) found.add(root);
    });
    $all('a[href*="/shorts/"]').forEach((a) => {
      if (a.closest("#player, ytm-player, .html5-video-player, ytm-pivot-bar-renderer")) return;
      const root = shortsShelfRoot(a);
      if (root) found.add(root);
    });
    // Header-only shelves (2x2 grids) sometimes omit classic /shorts/ hrefs.
    $all("h1, h2, h3, span, yt-formatted-string, a").forEach((node) => {
      const text = ((node.textContent || "") + "").trim();
      if (!/^shorts$/i.test(text)) return;
      if (node.closest("ytm-pivot-bar-renderer, ytm-pivot-bar-item-renderer, nav")) return;
      const root = shortsShelfRoot(node);
      if (root) found.add(root);
    });
    return Array.from(found);
  }

  function restoreHiddenShortsShelves() {
    $all('[data-hs="1"]').forEach((el) => {
      try {
        el.style.removeProperty("display");
        el.removeAttribute("data-hs");
      } catch (_) {}
    });
  }

  /** Hide matching shelves; returns how many roots are currently marked hidden. */
  function hideShortsShelvesTick(forceCount) {
    if (!helperPrefs.hideShortsShelves) {
      restoreHiddenShortsShelves();
      try { document.documentElement.classList.remove("hide-shorts-rails"); } catch (_) {}
      return 0;
    }
    try { document.documentElement.classList.add("hide-shorts-rails"); } catch (_) {}
    findShortsShelves().forEach((el) => {
      try {
        el.setAttribute("data-hs", "1");
        el.style.setProperty("display", "none", "important");
      } catch (_) {}
    });
    const count = $all('[data-hs="1"]').length;
    if (forceCount) return count;
    return count;
  }

  function detectAccountAvatarUrl() {
    const sel =
      (selectors && selectors.accountAvatar) ||
      "ytm-pivot-bar-item-renderer img, ytm-pivot-bar-renderer img, button[aria-label*='Account'] img, button[aria-label*='Compte'] img, ytm-topbar-menu-button-renderer img, #avatar-btn img, img.ytm-profile-icon";
    const nodes = $all(sel);
    for (let i = 0; i < nodes.length; i++) {
      const img = nodes[i];
      try {
        const src = img.currentSrc || img.src || img.getAttribute("src") || "";
        if (!src) continue;
        if (!/ggpht\.com|googleusercontent\.com|yt3\.ggpht|ytimg\.com\/.*s(88|100|176|512)/i.test(src)) {
          // Still accept common avatar hosts.
          if (!/ggpht|googleusercontent|yt3\./i.test(src)) continue;
        }
        // Ignore tiny decorative icons.
        const w = img.naturalWidth || img.width || 0;
        if (w > 0 && w < 20) continue;
        return src;
      } catch (_) {}
    }
    return "";
  }

  function reportAccountAvatar() {
    const url = detectAccountAvatarUrl();
    const signedIn = !!url;
    if (url === lastAvatarUrl && signedIn === lastAvatarSignedIn) return;
    lastAvatarUrl = url;
    lastAvatarSignedIn = signedIn;
    send({ type: "accountAvatar", url: url, signedIn: signedIn });
  }

  function findFullscreenEnterButton() {
    const sel = (selectors && selectors.fullscreenButton) || "";
    const candidates = [];
    try {
      if (sel) {
        document.querySelectorAll(sel).forEach((n) => candidates.push(n));
      }
    } catch (_) {}
    try {
      document.querySelectorAll(
        ".fullscreen-icon, button.fullscreen-icon, ytm-custom-control button, " +
          "ytm-player-control-button, .player-controls-bottom button, " +
          ".ytm-player-control-button",
      ).forEach((n) => candidates.push(n));
    } catch (_) {}
    for (let i = 0; i < candidates.length; i++) {
      const btn = candidates[i];
      if (!btn || !isVisibleRect(btn)) continue;
      const label = String(
        btn.getAttribute("aria-label") ||
          btn.getAttribute("title") ||
          btn.getAttribute("aria-keyshortcuts") ||
          btn.className ||
          "",
      ).toLowerCase();
      if (
        label.indexOf("exit") >= 0 ||
        label.indexOf("quitter") >= 0 ||
        label.indexOf("minimize") >= 0
      ) {
        continue;
      }
      if (
        label.indexOf("full") >= 0 ||
        label.indexOf("plein") >= 0 ||
        (btn.classList && (
          btn.classList.contains("fullscreen-icon") ||
          btn.classList.contains("ytp-fullscreen-button") ||
          btn.classList.contains("ytp-fullerscreen-button")
        ))
      ) {
        return btn;
      }
    }
    return firstMatch(selectors && selectors.fullscreenButton);
  }

  function isVisibleRect(node) {
    try {
      const r = node.getBoundingClientRect();
      return !!(r && r.width >= 2 && r.height >= 2);
    } catch (_) {
      return false;
    }
  }

  function clickFullscreenButton() {
    const btn = findFullscreenEnterButton();
    if (!btn) return false;
    try {
      const raw = unwrap(btn);
      if (raw && typeof raw.click === "function") {
        raw.click();
        return true;
      }
      btn.click();
      return true;
    } catch (_) {
      return false;
    }
  }

  function playerRootEl() {
    return (
      firstMatch(selectors && selectors.player) ||
      document.querySelector("#movie_player") ||
      document.querySelector(".html5-video-player") ||
      document.querySelector("ytm-player") ||
      null
    );
  }

  function playerContainerEl() {
    return (
      document.getElementById("player-container-id") ||
      document.querySelector("#player-container-id") ||
      document.querySelector(".player-container#player-container-id") ||
      document.querySelector("#player-container-id, ytm-player .player-container, #player .player-container") ||
      null
    );
  }

  function fullscreenElementId() {
    try {
      const el = document.fullscreenElement;
      if (!el) return "";
      return String(el.id || el.className || el.tagName || "");
    } catch (_) {
      return "";
    }
  }

  function exitFullscreenIconVisible() {
    try {
      const exitBtn = document.querySelector(
        ".ytp-fullscreen-button[title*='Exit'], " +
          ".ytp-fullscreen-button[aria-label*='Exit'], " +
          ".ytp-fullscreen-button[aria-label*='Quitter'], " +
          ".ytp-fullscreen-button[title*='Quitter'], " +
          "button[aria-label*='Exit full'], " +
          "button[aria-label*='Quitter le plein'], " +
          "button[aria-label*='Exit Full'], " +
          ".fullscreen-icon[aria-label*='Exit'], " +
          ".fullscreen-icon[aria-label*='Quitter']",
      );
      return !!(exitBtn && isVisibleRect(exitBtn));
    } catch (_) {
      return false;
    }
  }

  /**
   * Real m.youtube.com fullscreen: fsEl=player-container-id, or exit icon with
   * an active DOM fullscreen element. Never trust bare #movie_player.
   */
  function isYoutubeFullscreen() {
    const id = fullscreenElementId();
    if (id === "player-container-id" || id.indexOf("player-container") >= 0) {
      return true;
    }
    try {
      if (document.fullscreenElement && exitFullscreenIconVisible()) return true;
    } catch (_) {}
    return false;
  }

  function videoRectInfo(el) {
    if (!el) return null;
    try {
      const r = el.getBoundingClientRect();
      return {
        left: Math.round(r.left),
        top: Math.round(r.top),
        width: Math.round(r.width),
        height: Math.round(r.height),
      };
    } catch (_) {
      return null;
    }
  }

  /**
   * Self-check: video must be non-zero and geometrically inside both the player
   * and the viewport (top:-414 must fail). PiP compares against the live
   * GeckoView/window size after MATCH_PARENT — not a leftover landscape FS page.
   * Optional surfaceW/H from native: fail if CSS viewport is still the old FS size.
   */
  function visualViewportSize() {
    try {
      if (window.visualViewport) {
        return {
          w: Math.round(window.visualViewport.width || 0),
          h: Math.round(window.visualViewport.height || 0),
        };
      }
    } catch (_) {}
    return { w: 0, h: 0 };
  }

  /**
   * Native sends GeckoView size in view pixels. CSS innerWidth is CSS px.
   * Pick the interpretation closer to the CSS viewport we actually see.
   */
  function geckoSizeInCssPx(geckoPx, dpr, innerCss) {
    const density = dpr > 0.5 ? dpr : 1;
    const asCss = geckoPx / density;
    if (!(innerCss > 0)) return asCss;
    const distPx = Math.abs(innerCss - geckoPx);
    const distCss = Math.abs(innerCss - asCss);
    return distPx + 0.5 < distCss ? geckoPx : asCss;
  }

  function axisCloseToGecko(css, geckoCss) {
    if (!(geckoCss >= 2)) return true;
    const tol = Math.max(16, geckoCss * 0.2);
    return Math.abs(css - geckoCss) <= tol;
  }

  /** True when CSS viewport matches the live PiP GeckoView / window size. */
  function pipCssMatchesGeckoSurface(surfW, surfH) {
    if (!(surfW >= 40) || !(surfH >= 40)) return true;
    const dpr = Number(window.devicePixelRatio) || 1;
    const vw = window.innerWidth || 0;
    const vh = window.innerHeight || 0;
    if (!(vw >= 2) || !(vh >= 2)) return false;
    const geckoCssW = geckoSizeInCssPx(surfW, dpr, vw);
    const geckoCssH = geckoSizeInCssPx(surfH, dpr, vh);
    if (!axisCloseToGecko(vw, geckoCssW) || !axisCloseToGecko(vh, geckoCssH)) {
      return false;
    }
    const vv = visualViewportSize();
    if (vv.w >= 2 && !axisCloseToGecko(vv.w, geckoCssW)) return false;
    if (vv.h >= 2 && !axisCloseToGecko(vv.h, geckoCssH)) return false;
    return true;
  }

  function runVideoSizeCheck(reason, surfaceW, surfaceH) {
    const player = playerRootEl();
    const video = videoEl();
    const playerRect = videoRectInfo(player);
    const videoRect = videoRectInfo(video);
    const vw = window.innerWidth || 0;
    const vh = window.innerHeight || 0;
    const vv = visualViewportSize();
    const surfW = Number(surfaceW) || 0;
    const surfH = Number(surfaceH) || 0;
    let ok = false;
    let detail = "missing-el";
    if (videoRect && playerRect) {
      const vBottom = videoRect.top + videoRect.height;
      const vRight = videoRect.left + videoRect.width;
      const pBottom = playerRect.top + playerRect.height;
      const pRight = playerRect.left + playerRect.width;
      if (videoRect.height < 2 || videoRect.width < 2) {
        detail = "video-zero";
      } else if (uiMode === "pip" && surfW >= 40 && vw > surfW * 1.35) {
        // Page still laid out for landscape FS (e.g. 2400) while PiP is ~229.
        detail = "pip-stale-viewport";
      } else if (uiMode === "pip" && !pipCssMatchesGeckoSurface(surfW, surfH)) {
        // CSS can still look filled while the PiP GeckoView size disagrees.
        detail = "pip-gecko-mismatch";
      } else if (
        videoRect.top < playerRect.top - 8 ||
        videoRect.left < playerRect.left - 8 ||
        vBottom > pBottom + 8 ||
        vRight > pRight + 8
      ) {
        detail = "outside-player";
      } else if (
        videoRect.top < -8 ||
        videoRect.left < -8 ||
        vBottom > vh + 8 ||
        vRight > vw + 8
      ) {
        detail = "outside-viewport";
      } else if (uiMode === "pip") {
        // Fixed inset video must own the PiP window (reject left:92 FS leftovers).
        if (videoRect.left > 16 || videoRect.top > 16) {
          detail = "pip-offset";
        } else if (vw >= 40 && vh >= 40) {
          const fillW = videoRect.width / vw;
          const fillH = videoRect.height / vh;
          if (fillW < 0.92 && fillH < 0.92) {
            detail = "undersized";
          } else if (Math.max(fillW, fillH) < 0.92) {
            detail = "undersized";
          } else {
            ok = true;
            detail = "fit";
          }
        } else {
          ok = true;
          detail = "fit";
        }
      } else if (
        playerRect.width >= 80 &&
        videoRect.width < playerRect.width * 0.85 &&
        videoRect.height < playerRect.height * 0.85
      ) {
        // Letterbox/pillarbox fills one axis; reject only when neither does.
        detail = "undersized";
      } else if (
        vw >= 80 &&
        uiMode !== "mini" &&
        playerRect.left > 24 &&
        playerRect.width < vw * 0.92
      ) {
        // Shifted player shell after PiP (e.g. 362×204 at left 52 in a 414 viewport),
        // not letterboxing inside a full-width player.
        detail = "undersized-viewport";
      } else {
        ok = true;
        detail = "fit";
      }
    }
    send({
      type: "videoSizeCheck",
      reason: reason || "",
      ok: !!ok,
      detail: detail,
      playerRect: playerRect,
      videoRect: videoRect,
      innerWidth: vw,
      innerHeight: vh,
      visualViewportW: vv.w,
      visualViewportH: vv.h,
      devicePixelRatio: Number(window.devicePixelRatio) || 1,
      surfaceWidth: surfW || 0,
      surfaceHeight: surfH || 0,
      uiMode: uiMode,
    });
    return ok;
  }

  function dumpPlayerLayoutState(reason) {
    const player = playerRootEl();
    const container = playerContainerEl();
    const video = videoEl();
    const vv = visualViewportSize();
    const root = document.documentElement;
    send({
      type: "playerLayoutDump",
      reason: reason || "",
      innerWidth: window.innerWidth || 0,
      innerHeight: window.innerHeight || 0,
      visualViewportW: vv.w,
      visualViewportH: vv.h,
      devicePixelRatio: Number(window.devicePixelRatio) || 1,
      playerRect: videoRectInfo(player),
      videoRect: videoRectInfo(video),
      containerRect: videoRectInfo(container),
      playerClasses: player ? String(player.className || "").slice(0, 200) : "",
      htmlClass: root ? String(root.className || "").slice(0, 200) : "",
      containerStyle: container ? String(container.getAttribute("style") || "").slice(0, 200) : "",
      videoStyle: video ? String(video.getAttribute("style") || "").slice(0, 200) : "",
      uiMode: uiMode,
    });
  }

  /**
   * After a failed portrait repair: ask YT to resize to the container, or soft-
   * reload the watch URL at the current time (keep pause + queue on the native side).
   */
  function recoverPlayerLayout(reason) {
    if (uiMode === "pip") {
      send({
        type: "layoutRecover",
        method: "skip-pip",
        reason: reason || "",
        detail: "no-seek-in-pip",
      });
      return;
    }
    dumpPlayerLayoutState("before-recover:" + (reason || ""));
    const container = playerContainerEl() || playerRootEl();
    const rect = container ? container.getBoundingClientRect() : null;
    const w = Math.max(2, Math.round((rect && rect.width) || window.innerWidth || 0));
    const h = Math.max(2, Math.round((rect && rect.height) || w * 9 / 16));
    const player = moviePlayerEl();
    try {
      if (player && typeof player.setSize === "function") {
        player.setSize(w, h);
        resetPageLayout(reason || "setSize", true);
        send({
          type: "layoutRecover",
          method: "setSize",
          reason: reason || "",
          detail: w + "x" + h,
        });
        setTimeout(() => runVideoSizeCheck("recover-setSize"), 200);
        return;
      }
    } catch (e) {
      send({
        type: "layoutRecover",
        method: "setSize-error",
        reason: reason || "",
        detail: String((e && e.message) || e || ""),
      });
    }
    // Last resort: soft reload at current time without losing the queue (native).
    try {
      const id = videoIdFromLocation();
      if (!id) {
        send({
          type: "layoutRecover",
          method: "softReload-skip",
          reason: reason || "",
          detail: "no-id",
        });
        return;
      }
      const video = videoEl();
      let t = 0;
      let paused = false;
      try {
        if (video) {
          t = Math.max(0, Math.floor(video.currentTime || 0));
          paused = !!video.paused;
        }
      } catch (_) {}
      const url =
        "https://m.youtube.com/watch?v=" +
        encodeURIComponent(id) +
        (t > 0 ? "&t=" + t + "s" : "");
      send({
        type: "layoutRecover",
        method: "softReload",
        reason: reason || "",
        detail: url,
        t: t,
        paused: paused,
      });
      if (paused) userPausedLocked = true;
      else {
        userPausedLocked = false;
        armPlay(id, 15000);
      }
      location.replace(url);
    } catch (e) {
      send({
        type: "layoutRecover",
        method: "softReload-error",
        reason: reason || "",
        detail: String((e && e.message) || e || ""),
      });
    }
  }

  /**
   * Clear horizontal scroll / leftover transforms that leave the watch page
   * shifted after landscape FS → portrait (e.g. player left 52 in a 414 viewport).
   * With forceRelayout, also fire orientationchange + briefly toggle the landscape
   * watch class so YT recomputes player geometry without a reload.
   */
  function resetPageLayout(reason, forceRelayout) {
    try {
      const y = Math.round(window.scrollY || document.documentElement.scrollTop || 0);
      window.scrollTo(0, y);
      if (document.documentElement) document.documentElement.scrollLeft = 0;
      if (document.body) document.body.scrollLeft = 0;
      const root = document.documentElement;
      if (root && root.style) {
        if (root.style.transform) root.style.transform = "";
        if (root.style.left) root.style.left = "";
      }
      const player = playerRootEl();
      if (player && player.style) {
        if (player.style.transform) player.style.transform = "";
        if (player.style.left) player.style.left = "";
      }
      const video = videoEl();
      if (video && video.style && video.style.transform) {
        video.style.transform = "";
      }
    } catch (_) {}
    if (forceRelayout) {
      try {
        window.dispatchEvent(new Event("orientationchange"));
      } catch (_) {}
      try {
        const root = document.documentElement;
        if (root) {
          const had = root.classList.contains("mode-watch-landscape");
          if (had) root.classList.remove("mode-watch-landscape");
          else root.classList.add("mode-watch-landscape");
          // Force a style flush, then restore the correct class for this viewport.
          void root.offsetWidth;
          applyLandscapeWatchFit();
        }
      } catch (_) {}
    }
    dispatchPlayerResize(reason || "resetPageLayout");
  }

  /** After real FS only: ask the page to reflow — never strip YT inline styles. */
  function dispatchPlayerResize(reason) {
    try {
      window.dispatchEvent(new Event("resize"));
    } catch (_) {}
    try {
      if (window.visualViewport) {
        window.dispatchEvent(new Event("scroll"));
      }
    } catch (_) {}
    if (reason) {
      send({
        type: "strategyLog",
        strategy: "ytResize",
        step: reason || "",
        detail: "",
      });
    }
    setTimeout(() => runVideoSizeCheck(reason || "resize"), 120);
  }

  function applyLandscapeWatchFit() {
    const landscape = window.innerWidth > window.innerHeight;
    const onWatch = !!videoIdFromLocation();
    const root = document.documentElement;
    if (!root) return;
    if (landscape && onWatch && uiMode !== "fullscreen" && uiMode !== "mini" && uiMode !== "pip") {
      root.classList.add("mode-watch-landscape");
    } else {
      root.classList.remove("mode-watch-landscape");
    }
  }

  /** Drop the false-positive movie_player DOM FS from player.toggleFullscreen. */
  function exitBarePlayerApiFullscreen() {
    try {
      const el = document.fullscreenElement;
      if (!el) return false;
      const id = String(el.id || "");
      const isBare =
        id === "movie_player" ||
        (el.classList && el.classList.contains("html5-video-player"));
      if (!isBare) return false;
      if (document.exitFullscreen) {
        document.exitFullscreen().catch(() => {});
        return true;
      }
    } catch (_) {}
    return false;
  }

  function rectPayload(el) {
    try {
      if (!el || !el.getBoundingClientRect) return null;
      const r = el.getBoundingClientRect();
      return {
        left: Math.round(r.left),
        top: Math.round(r.top),
        width: Math.round(r.width),
        height: Math.round(r.height),
        bottom: Math.round(r.bottom),
        right: Math.round(r.right),
      };
    } catch (_) {
      return null;
    }
  }

  function dumpFullscreenState(reason) {
    const player = playerRootEl();
    const video = videoEl();
    const movie = document.querySelector("#movie_player");
    const container = playerContainerEl();
    let playerRect = null;
    let videoRect = null;
    let classes = "";
    let apiFs = null;
    let fsEl = "";
    try {
      if (player) {
        playerRect = rectPayload(player);
        classes = String(player.className || "");
        try {
          const p = unwrap(player);
          if (p && typeof p.isFullscreen === "function") apiFs = !!p.isFullscreen();
        } catch (_) {}
      }
    } catch (_) {}
    try {
      videoRect = rectPayload(video);
    } catch (_) {}
    fsEl = fullscreenElementId();
    let fsElRect = null;
    try {
      fsElRect = rectPayload(document.fullscreenElement);
    } catch (_) {}
    const btn = fullscreenButtonRect();
    const youtubeFs = isYoutubeFullscreen();
    const vv = visualViewportSize();
    const payload = {
      type: "fullscreenDump",
      reason: reason || "",
      youtubeFs: youtubeFs,
      domFs: !!document.fullscreenElement,
      fullscreenElement: String(fsEl).slice(0, 120),
      fullscreenElementRect: fsElRect,
      exitIcon: exitFullscreenIconVisible(),
      apiFs: apiFs,
      playerClasses: String(classes).slice(0, 200),
      playerRect: playerRect,
      moviePlayerRect: rectPayload(movie),
      containerRect: rectPayload(container),
      videoRect: videoRect,
      button: btn,
      innerWidth: window.innerWidth,
      innerHeight: window.innerHeight,
      visualViewportW: vv.w,
      visualViewportH: vv.h,
      screenWidth: Number(window.screen && window.screen.width) || 0,
      screenHeight: Number(window.screen && window.screen.height) || 0,
      devicePixelRatio: Number(window.devicePixelRatio) || 1,
      uiMode: uiMode,
    };
    send(payload);
    reportFullscreenPath("dump", youtubeFs, reason || "");
    return payload;
  }

  function reportFullscreenPath(path, ok, detail) {
    send({
      type: "fullscreenPath",
      path: path || "",
      ok: !!ok,
      detail: detail || "",
      youtubeFs: isYoutubeFullscreen(),
      domFs: !!document.fullscreenElement,
    });
  }

  function fullscreenButtonRect() {
    const btn = findFullscreenEnterButton();
    if (!btn) return null;
    try {
      const r = btn.getBoundingClientRect();
      if (!r || r.width < 2 || r.height < 2) return null;
      return {
        x: r.left + r.width / 2,
        y: r.top + r.height / 2,
        w: r.width,
        h: r.height,
      };
    } catch (_) {
      return null;
    }
  }

  function tryPlayerContainerFullscreen() {
    const el = playerContainerEl();
    if (!el) return false;
    try {
      const raw = unwrap(el) || el;
      if (typeof raw.requestFullscreen === "function") {
        const result = raw.requestFullscreen();
        if (result && typeof result.catch === "function") {
          result.catch(() => {});
        }
        return true;
      }
      if (typeof raw.mozRequestFullScreen === "function") {
        raw.mozRequestFullScreen();
        return true;
      }
    } catch (_) {}
    try {
      if (typeof el.requestFullscreen === "function") {
        el.requestFullscreen().catch(() => {});
        return true;
      }
    } catch (_) {}
    return false;
  }

  /** Show controls without toggling playback. */
  function revealPlayerControls() {
    const player = playerRootEl();
    const video = videoEl();
    try {
      const raw = unwrap(player) || player;
      if (raw) {
        if (typeof raw.showControls === "function") raw.showControls();
        if (typeof raw.wakeUpControls === "function") raw.wakeUpControls();
        if (typeof raw.updateControls === "function") raw.updateControls();
      }
    } catch (_) {}
    try {
      if (player && player.classList) {
        player.classList.remove("ytp-autohide", "autohide", "ytm-autohide");
      }
      const root = document.documentElement;
      if (root && root.classList) {
        root.classList.remove("ytm-autohide");
      }
    } catch (_) {}
    const target = video || player;
    if (!target) return;
    try {
      const r = target.getBoundingClientRect();
      const x = r.left + Math.min(48, Math.max(12, r.width * 0.15));
      const y = r.top + Math.min(48, Math.max(12, r.height * 0.2));
      ["pointermove", "mousemove", "mouseover"].forEach((type) => {
        try {
          target.dispatchEvent(new MouseEvent(type, {
            bubbles: true,
            cancelable: true,
            clientX: x,
            clientY: y,
            view: window,
          }));
        } catch (_) {}
      });
    } catch (_) {}
  }

  function consumeFullscreenBudget(reason) {
    if (fullscreenEnterBudget <= 0) {
      reportFullscreenPath("budget-exhausted", false, reason || "");
      return false;
    }
    fullscreenEnterBudget -= 1;
    return true;
  }

  function verifyYoutubeFullscreenSoon(path, onFail) {
    setTimeout(() => {
      if (!isYoutubeFullscreen()) exitBarePlayerApiFullscreen();
      const ok = isYoutubeFullscreen();
      const detail =
        "fsEl=" + fullscreenElementId() +
        " exitIcon=" + exitFullscreenIconVisible();
      reportFullscreenPath(path, ok, detail);
      dumpFullscreenState(path);
      if (ok) {
        // Crop fix: resize only — never strip YouTube inline styles.
        dispatchPlayerResize("verify-ok:" + path);
      }
      if (!ok && typeof onFail === "function") onFail();
    }, 500);
  }

  /**
   * d9d62f0 path: reveal → click ytm FS button → else requestFullscreen on
   * #player-container-id. No native/trusted taps.
   */
  function requestPlayerFullscreen(opts) {
    const options = opts || {};
    if (isYoutubeFullscreen()) {
      reportFullscreenPath("already", true, "fsEl=" + fullscreenElementId());
      dumpFullscreenState("already");
      dispatchPlayerResize("already-fs");
      return true;
    }
    const surfW = Math.max(0, Math.round(Number(options.surfaceWidth) || 0));
    const surfH = Math.max(0, Math.round(Number(options.surfaceHeight) || 0));
    // Cold-start / first landscape rotation: CSS viewport can lag the GeckoView
    // size. Ask native to nudge/reattach before clicking the FS button.
    if (
      surfW >= 40 &&
      surfH >= 40 &&
      options.requestYoutube !== false &&
      !pipCssMatchesGeckoSurface(surfW, surfH)
    ) {
      const vv = visualViewportSize();
      send({
        type: "cssViewportStaleBeforeFs",
        reason: options.reason || "enterFullscreen",
        innerWidth: window.innerWidth || 0,
        innerHeight: window.innerHeight || 0,
        visualViewportW: vv.w,
        visualViewportH: vv.h,
        devicePixelRatio: Number(window.devicePixelRatio) || 1,
        surfaceWidth: surfW,
        surfaceHeight: surfH,
      });
      dumpFullscreenState("stale-before-enter:" + (options.reason || ""));
      return false;
    }
    if (!consumeFullscreenBudget(options.reason || "enter")) {
      return false;
    }
    exitBarePlayerApiFullscreen();
    document.documentElement.classList.remove("mode-watch-landscape");
    dumpFullscreenState("before-enter:" + (options.reason || ""));
    revealPlayerControls();

    const finishWithVerify = (path) => {
      reportFullscreenPath(path, false, "pending-verify");
      verifyYoutubeFullscreenSoon(path + "-verify", () => {
        if (!isYoutubeFullscreen()) exitBarePlayerApiFullscreen();
        if (fullscreenEnterBudget <= 0) return;
        requestPlayerFullscreen({ reason: path + "-miss" });
      });
    };

    if (clickFullscreenButton()) {
      finishWithVerify("youtube-button");
      return false;
    }

    setTimeout(() => {
      if (isYoutubeFullscreen()) return;
      revealPlayerControls();
      if (clickFullscreenButton()) {
        finishWithVerify("youtube-button-delayed");
        return;
      }
      if (tryPlayerContainerFullscreen()) {
        finishWithVerify("player-container");
        return;
      }
      reportFullscreenPath(
        "no-button-give-up",
        false,
        "fsEl=" + fullscreenElementId() + " reason=" + (options.reason || ""),
      );
      dumpFullscreenState("no-button-give-up");
    }, 180);
    return false;
  }

  function clickExitFullscreenButton() {
    try {
      const exitBtn = document.querySelector(
        ".ytp-fullscreen-button[title*='Exit'], " +
          ".ytp-fullscreen-button[aria-label*='Exit'], " +
          ".ytp-fullscreen-button[aria-label*='Quitter'], " +
          ".ytp-fullscreen-button[title*='Quitter'], " +
          "button[aria-label*='Exit full'], " +
          "button[aria-label*='Quitter le plein'], " +
          ".fullscreen-icon[aria-label*='Exit'], " +
          ".fullscreen-icon[aria-label*='Quitter']",
      );
      if (!exitBtn || !isVisibleRect(exitBtn)) return false;
      const raw = unwrap(exitBtn);
      if (raw && typeof raw.click === "function") {
        raw.click();
        return true;
      }
      exitBtn.click();
      return true;
    } catch (_) {
      return false;
    }
  }

  function exitPlayerFullscreen() {
    if (clickExitFullscreenButton()) return;
    try {
      if (document.fullscreenElement && document.exitFullscreen) {
        document.exitFullscreen().catch(() => {});
      }
    } catch (_) {}
  }

  /**
   * Drop every PiP-only class/layout effect and force YT to reflow against the
   * live viewport. Must run on PiP exit before portrait repair / landscape FS.
   */
  function clearPipPageChrome(reason) {
    document.documentElement.classList.remove("mode-pip");
    // Only clear class + reflow — do not clobber a newly assigned uiMode.
    resetPageLayout(reason || "clearPip", false);
    dispatchPlayerResize(reason || "clearPip");
    send({ type: "pipChromeCleared", reason: reason || "" });
  }

  let pipViewportObserver = null;
  let pipViewportWaitGen = 0;

  function stopPipViewportWait() {
    pipViewportWaitGen += 1;
    if (pipViewportObserver) {
      try {
        pipViewportObserver.disconnect();
      } catch (_) {}
      pipViewportObserver = null;
    }
  }

  /**
   * Deterministic page chrome reset: exit YT FS, drop every mode-* class,
   * clear leftover transforms/scroll, optionally apply target mode. Native
   * calls this on PiP enter/exit, rotation, and Back-from-FS.
   */
  function resetPlaybackChrome(targetMode, reason) {
    stopPipViewportWait();
    exitPlayerFullscreen();
    exitBarePlayerApiFullscreen();
    const root = document.documentElement;
    if (root) {
      root.classList.remove(
        "mode-pip",
        "mode-fs",
        "mode-mini",
        "mode-watch",
        "mode-watch-landscape",
      );
    }
    // Clear transforms without the landscape-class toggle (that fights PiP).
    resetPageLayout(reason || "resetPlaybackChrome", false);
    const next = targetMode || "expanded";
    uiMode = next;
    if (next === "pip") {
      if (root) root.classList.add("mode-pip");
    } else if (next === "fullscreen") {
      if (root) root.classList.add("mode-fs");
    } else if (next === "mini") {
      if (root) root.classList.add("mode-mini");
    } else {
      applyLandscapeWatchFit();
    }
    dispatchPlayerResize(reason || "resetPlaybackChrome");
    dumpPlayerLayoutState("reset:" + (reason || next));
    send({
      type: "playbackChromeReset",
      reason: reason || "",
      targetMode: next,
      innerWidth: window.innerWidth || 0,
      innerHeight: window.innerHeight || 0,
    });
  }

  /** Legacy name kept for native messages still using prepareForPip. */
  function prepareForPip(reason) {
    resetPlaybackChrome("pip", reason || "prepareForPip");
    send({ type: "pipPrepared", reason: reason || "" });
  }

  /**
   * After the PiP surface size is known: apply mode-pip fill and wait until
   * window.innerWidth tracks the surface (not a leftover 2400×1080 FS viewport).
   * Driven by ResizeObserver — not fixed delays.
   */
  function pipSurfaceReady(surfaceW, surfaceH, reason) {
    stopPipViewportWait();
    const surfW = Math.max(0, Math.round(Number(surfaceW) || 0));
    const surfH = Math.max(0, Math.round(Number(surfaceH) || 0));
    if (uiMode !== "pip") {
      document.documentElement.classList.add("mode-pip");
      uiMode = "pip";
    }
    // Ask YT to size the player to the real PiP surface when possible.
    try {
      const player = moviePlayerEl();
      if (player && typeof player.setSize === "function" && surfW >= 40 && surfH >= 40) {
        player.setSize(surfW, surfH);
      }
    } catch (_) {}
    resetPageLayout(reason || "pipSurface", false);
    dispatchPlayerResize(reason || "pipSurface");
    dumpPlayerLayoutState(reason || "pipSurface");

    const gen = ++pipViewportWaitGen;
    const finish = (how) => {
      if (gen !== pipViewportWaitGen) return;
      stopPipViewportWait();
      runVideoSizeCheck(reason || "pip", surfW, surfH);
      send({
        type: "pipViewportSettled",
        reason: reason || "",
        how: how || "",
        innerWidth: window.innerWidth || 0,
        innerHeight: window.innerHeight || 0,
        surfaceWidth: surfW,
        surfaceHeight: surfH,
      });
    };

    const viewportOk = () => {
      if (surfW < 40) return true;
      // Wait until CSS tracks the real PiP GeckoView size, not a leftover
      // landscape-FS viewport. CSS-only "small enough" can still be wrong.
      return pipCssMatchesGeckoSurface(surfW, surfH);
    };

    if (viewportOk()) {
      finish("already");
      return;
    }

    try {
      pipViewportObserver = new ResizeObserver(() => {
        if (gen !== pipViewportWaitGen) return;
        if (viewportOk()) finish("resizeObserver");
      });
      pipViewportObserver.observe(document.documentElement);
    } catch (_) {
      // ResizeObserver missing — fall through to visualViewport / timeout.
    }
    try {
      if (window.visualViewport) {
        const onVv = () => {
          if (gen !== pipViewportWaitGen) return;
          if (viewportOk()) {
            window.visualViewport.removeEventListener("resize", onVv);
            finish("visualViewport");
          }
        };
        window.visualViewport.addEventListener("resize", onVv);
      }
    } catch (_) {}
    // Absolute safety only — not the primary layout trigger.
    setTimeout(() => {
      if (gen !== pipViewportWaitGen) return;
      finish("timeout");
    }, 800);
  }

  function setUiMode(mode, opts) {
    const options = opts || {};
    const next = mode || "expanded";
    const leavingPip = uiMode === "pip" && next !== "pip";
    // Keep mode-pip attached when refreshing PiP so prepareForPip fill is not
    // briefly cleared by a later setUiMode("pip") from native.
    document.documentElement.classList.remove(
      "mode-mini",
      "mode-fs",
      "mode-watch",
      "mode-watch-landscape",
    );
    if (next !== "pip") {
      document.documentElement.classList.remove("mode-pip");
    }
    if (!videoIdFromLocation()) {
      uiMode = "expanded";
      ensurePullHandle();
      ensureWatchQueueButton();
      return;
    }
    uiMode = next;
    if (leavingPip) {
      // Undo fixed/inset fill before any expanded / FS layout work.
      clearPipPageChrome("leave-" + uiMode);
    }
    if (uiMode === "fullscreen") {
      document.documentElement.classList.add("mode-fs");
      const already = isYoutubeFullscreen();
      if (options.requestYoutube !== false && !already) {
        requestPlayerFullscreen({
          reason: options.reason || "enterFullscreen",
          surfaceWidth: options.surfaceWidth,
          surfaceHeight: options.surfaceHeight,
          requestYoutube: options.requestYoutube,
        });
      } else if (already) {
        dumpFullscreenState("setUiMode-already");
        dispatchPlayerResize("already-fs");
      }
    } else if (uiMode === "pip") {
      document.documentElement.classList.add("mode-pip");
      if (document.fullscreenElement) exitPlayerFullscreen();
      exitBarePlayerApiFullscreen();
      // Fill is applied from pipSurfaceReady once the native surface size is known.
      resetPageLayout("pip-enter", false);
      dispatchPlayerResize("pip-enter");
    } else if (uiMode === "mini") {
      document.documentElement.classList.add("mode-mini");
      if (document.fullscreenElement) exitPlayerFullscreen();
    } else {
      if (document.fullscreenElement) exitPlayerFullscreen();
      applyLandscapeWatchFit();
      setTimeout(() => runVideoSizeCheck("expanded"), 200);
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
        sessionStorage.setItem("bsY", String(y));
        sessionStorage.setItem("bsU", location.href);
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
        y = parseInt(sessionStorage.getItem("bsY") || "", 10);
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

  // --- Page API (isolated world via Xray unwrap; no MAIN script / DOM events) -

  function unwrap(node) {
    if (!node) return null;
    try {
      return node.wrappedJSObject || node;
    } catch (_) {
      return node;
    }
  }

  function logStrategy(step, detail) {
    send({
      type: "strategyLog",
      strategy: NAV_METHOD,
      step: step || "",
      detail: detail || "",
      videoId: videoIdFromLocation(),
      url: location.href,
    });
  }

  function moviePlayerEl() {
    const el =
      document.querySelector("#movie_player") ||
      document.querySelector(".html5-video-player") ||
      null;
    return unwrap(el);
  }

  function playerState() {
    const player = moviePlayerEl();
    let state = null;
    let data = null;
    try {
      if (player && typeof player.getPlayerState === "function") state = player.getPlayerState();
    } catch (_) {}
    try {
      if (player && typeof player.getVideoData === "function") data = player.getVideoData();
    } catch (_) {}
    return { player, state, data: data || {} };
  }

  function watchMetaReady(expectedId) {
    const titleNode =
      document.querySelector("h1.slim-video-metadata-title, .slim-video-metadata-header h1, ytm-video-metadata-renderer h1, #title h1, h1") ||
      document.querySelector(".slim-video-metadata-title, .media-item-headline");
    const text = ((titleNode && titleNode.textContent) || "").trim();
    if (!text || /^youtube$/i.test(text)) return false;
    const urlOk =
      location.href.indexOf("v=" + expectedId) >= 0 ||
      location.pathname.indexOf("/" + expectedId) >= 0;
    return urlOk && text.length > 0;
  }

  function playbackSnapshot() {
    const { player, state, data } = playerState();
    const video = document.querySelector("video");
    return {
      href: location.href,
      locationId: videoIdFromLocation(),
      playerVideoId: data.video_id || "",
      title: data.title || "",
      playerState: state,
      hasPlayVideo: !!(player && typeof player.playVideo === "function"),
      hasLoadVideoById: !!(player && typeof player.loadVideoById === "function"),
      currentTime: video ? video.currentTime : 0,
      paused: video ? !!video.paused : true,
      ended: video ? !!video.ended : false,
      readyState: video ? video.readyState : 0,
      videoWidth: video ? video.videoWidth : 0,
      metaReady: watchMetaReady(data.video_id || videoIdFromLocation()),
    };
  }

  function tryPlainLink(videoId, startSeconds) {
    let href = "/watch?v=" + videoId;
    const start = Math.floor(Number(startSeconds) || 0);
    if (start > 0) href += "&t=" + start + "s";
    const app = document.querySelector("ytm-app") || document.querySelector("ytd-app") || document.body;
    if (!app) return { ok: false, method: "plainlink", error: "no-app" };
    try {
      const link = document.createElement("a");
      link.href = href;
      link.setAttribute("href", href);
      link.style.cssText = "position:fixed;left:-9999px;top:0;width:1px;height:1px;opacity:0;";
      app.appendChild(link);
      link.click();
      setTimeout(() => {
        try { link.remove(); } catch (_) {}
      }, 2500);
      return { ok: true, method: "plainlink" };
    } catch (err) {
      return { ok: false, method: "plainlink", error: String(err && err.message ? err.message : err) };
    }
  }

  function verifyNav(expectedId, timeoutMs) {
    return new Promise((resolve) => {
      const started = Date.now();
      const tick = () => {
        const snap = playbackSnapshot();
        const idOk = snap.playerVideoId === expectedId;
        const urlOk =
          snap.href.indexOf("v=" + expectedId) >= 0 ||
          snap.href.indexOf("/" + expectedId) >= 0;
        const metaOk = watchMetaReady(expectedId);
        if (idOk && urlOk && metaOk) {
          resolve({
            ok: true,
            method: "verify",
            snapshot: snap,
            elapsedMs: Date.now() - started,
          });
          return;
        }
        if (Date.now() - started >= timeoutMs) {
          resolve({
            ok: false,
            method: "verify",
            error: "timeout",
            snapshot: snap,
            checks: { idOk, urlOk, metaOk },
            elapsedMs: Date.now() - started,
          });
          return;
        }
        setTimeout(tick, 250);
      };
      tick();
    });
  }

  async function navigateViaPlainLink(videoId, startSeconds) {
    logStrategy("try:plainlink", videoId + (startSeconds ? "@" + startSeconds : ""));
    const fired = tryPlainLink(videoId, startSeconds);
    logStrategy(fired.ok ? "ok:plainlink" : "fail:plainlink", fired.error || "");
    if (!fired.ok) {
      return {
        ok: false,
        method: "plainlink",
        error: fired.error || "fail",
        snapshot: playbackSnapshot(),
      };
    }
    const verified = await verifyNav(videoId, 5000);
    logStrategy(
      verified.ok ? "verify:ok" : "verify:fail",
      verified.error ||
        (verified.snapshot &&
          ("player=" +
            (verified.snapshot.playerVideoId || "") +
            " loc=" +
            (verified.snapshot.locationId || "") +
            " meta=" +
            !!verified.snapshot.metaReady)) ||
        "",
    );
    if (verified.ok) {
      return {
        ok: true,
        method: "plainlink",
        snapshot: verified.snapshot,
      };
    }
    return {
      ok: false,
      method: "plainlink",
      error: "verify-timeout",
      snapshot: verified.snapshot,
    };
  }

  function playVideoIfNeeded(expectedId) {
    // Never fight an explicit user / native pause while armed.
    if (userPausedLocked) {
      return { ok: true, skipped: true, state: 2, videoId: "", error: "user-paused" };
    }
    const { player, state, data } = playerState();
    if (!player || typeof player.playVideo !== "function") {
      return { ok: false, error: "no-playVideo", state, videoId: data.video_id || "" };
    }
    if (expectedId && data.video_id && data.video_id !== expectedId) {
      return { ok: false, error: "wrong-id", state, videoId: data.video_id || "" };
    }
    // YT player states: -1 unstarted, 0 ended, 1 playing, 2 paused, 3 buffering, 5 cued.
    if (state === 1 || state === 3) {
      return { ok: true, skipped: true, state, videoId: data.video_id || "" };
    }
    if (state != null && state !== -1 && state !== 2 && state !== 5) {
      return { ok: false, error: "bad-state:" + state, state, videoId: data.video_id || "" };
    }
    try {
      const before = (() => {
        try {
          const video = videoEl();
          return video ? video.currentTime : 0;
        } catch (_) {
          return 0;
        }
      })();
      lastForcePlayAt = Date.now();
      player.playVideo();
      send({
        type: "forcePlayApplied",
        reason: "playVideoIfNeeded",
        videoId: data.video_id || expectedId || "",
        currentTime: before,
        playerState: state,
      });
      return { ok: true, state, videoId: data.video_id || "" };
    } catch (err) {
      return {
        ok: false,
        error: String(err && err.message ? err.message : err),
        state,
        videoId: data.video_id || "",
      };
    }
  }

  function seekVideoTo(seconds, caller) {
    const target = Number(seconds);
    const from = caller || "seekVideoTo";
    const before = (() => {
      try {
        const v = videoEl();
        return v && isFinite(v.currentTime) ? v.currentTime : -1;
      } catch (_) {
        return -1;
      }
    })();
    // 0 is a valid seek (clear local resume / scrubber to start).
    if (!isFinite(target) || target < 0) {
      return { ok: false, error: "bad-seconds" };
    }
    // Block helper/resume seeks in PiP — stale near-zero samples were seeking
    // backwards. Notification scrub still uses geckoMedia.seekTo on native.
    if (uiMode === "pip") {
      send({
        type: "seekTrace",
        caller: from,
        blocked: true,
        reason: "blocked-in-pip",
        from: before,
        to: target,
        uiMode: uiMode,
      });
      return { ok: false, error: "blocked-in-pip", currentTime: target };
    }
    const video = videoEl();
    const { player } = playerState();
    try {
      send({
        type: "seekTrace",
        caller: from,
        blocked: false,
        from: before,
        to: target,
        uiMode: uiMode,
      });
      if (player && typeof player.seekTo === "function") {
        player.seekTo(target, true);
      } else if (video) {
        video.currentTime = target;
      } else {
        return { ok: false, error: "no-media" };
      }
      if (target < 1) {
        send({
          type: "clearLocalResume",
          videoId: videoIdFromLocation(),
          reason: "seek-to-start",
          currentTime: target,
        });
      }
      return { ok: true, currentTime: target };
    } catch (err) {
      return { ok: false, error: String(err && err.message ? err.message : err) };
    }
  }

  function callPage(op, args) {
    // In-process page API via Xray unwrap — no MAIN-world script, no DOM events.
    try {
      if (op === "ping") {
        return Promise.resolve({ ok: true, result: { ready: true, href: location.href } });
      }
      if (op === "snapshot") {
        return Promise.resolve({ ok: true, result: playbackSnapshot() });
      }
      if (op === "playVideo") {
        return Promise.resolve(playVideoIfNeeded((args && args.expectedId) || ""));
      }
      if (op === "seekTo") {
        return Promise.resolve(seekVideoTo(args && args.seconds, "callPage.seekTo"));
      }
      if (op === "navigate") {
        return navigateViaPlainLink(
          (args && args.videoId) || "",
          args && args.startSeconds,
        );
      }
      return Promise.resolve({ ok: false, error: "unknown-op:" + op });
    } catch (err) {
      return Promise.resolve({
        ok: false,
        error: String(err && err.message ? err.message : err),
        op: op,
      });
    }
  }

  function ensurePageBridge() {
    return Promise.resolve(true);
  }

  function armPlay(expectedId, windowMs) {
    userPausedLocked = false;
    armPlayExpected = expectedId || videoIdFromLocation() || "";
    armPlayUntil = Date.now() + (windowMs || 12000);
    armBaselineTime = -1;
    // Cover ending-video pause + cold-load pauses through the arm window.
    ignoreUserPauseUntil = Math.max(ignoreUserPauseUntil, Date.now() + 4000);
    lastReportedChannel = "";
    try {
      sessionStorage.setItem("apId", armPlayExpected);
      sessionStorage.setItem("apUntil", String(armPlayUntil));
    } catch (_) {}
    startPlayWatchdog("arm");
  }

  function restoreArmPlay() {
    try {
      const id = sessionStorage.getItem("apId") || "";
      const until = parseInt(sessionStorage.getItem("apUntil") || "0", 10) || 0;
      if (id && until > Date.now()) {
        armPlayExpected = id;
        armPlayUntil = until;
        startPlayWatchdog("restore");
      }
    } catch (_) {}
  }

  function clearArmPlay(reason) {
    if (armPlayExpected || armPlayUntil) {
      logStrategy("disarm", reason || "clear");
    }
    armPlayExpected = "";
    armPlayUntil = 0;
    armBaselineTime = -1;
    watchdogGen += 1;
    if (watchdogTimer) {
      clearInterval(watchdogTimer);
      watchdogTimer = null;
    }
    // YouTube often emits a transient pause ~100ms after loadedmetadata confirm.
    if (String(reason || "").indexOf("confirmed") >= 0) {
      ignoreUserPauseUntil = Date.now() + 2500;
    }
    try {
      sessionStorage.removeItem("apId");
      sessionStorage.removeItem("apUntil");
    } catch (_) {}
  }

  function lockUserPause(reason) {
    userPausedLocked = true;
    lastUserPauseAt = Date.now();
    clearArmPlay("user-pause:" + (reason || "pause"));
    send({
      type: "userPause",
      reason: reason || "pause",
      videoId: videoIdFromLocation(),
    });
  }

  function maybeConfirmPlayback(snap, reason) {
    if (!armPlayExpected || !snap) return false;
    const playerId = snap.playerVideoId || "";
    if (!playerId || playerId !== armPlayExpected) return false;
    const t = Number(snap.currentTime) || 0;
    if (armBaselineTime < 0) armBaselineTime = t;
    // Require ~1s of progress on the expected media itself.
    if (t < armBaselineTime + 0.9) return false;
    if (snap.paused) return false;
    send({
      type: "playbackConfirmed",
      videoId: playerId,
      currentTime: t,
      playerState: snap.playerState,
      reason: reason || "watchdog",
      expectedVideoId: armPlayExpected,
    });
    clearArmPlay("confirmed:" + (reason || "watchdog"));
    return true;
  }

  function startPlayWatchdog(reason) {
    watchdogGen += 1;
    const gen = watchdogGen;
    if (watchdogTimer) {
      clearInterval(watchdogTimer);
      watchdogTimer = null;
    }
    logStrategy("watchdog:start", reason || "");
    let ticks = 0;
    const maxTicks = 12;
    const tickOnce = () => {
      if (gen !== watchdogGen) return;
      if (!armPlayExpected || Date.now() > armPlayUntil) {
        clearArmPlay("watchdog-expired");
        return;
      }
      ticks += 1;
      callPage("playVideo", { expectedId: armPlayExpected }, 2000).then((res) => {
        if (gen !== watchdogGen) return;
        send({
          type: "playAttempt",
          method: "playVideo:" + (reason || "watchdog"),
          videoId: (res && res.videoId) || videoIdFromLocation(),
          expectedVideoId: armPlayExpected,
          paused: !(res && res.ok && (res.skipped || !res.error)),
          error: (res && (res.error || (res.skipped ? "skipped-playing" : ""))) || "",
          playerState: res && res.state,
          currentTime: 0,
        });
      });
      callPage("snapshot", {}, 2000).then((res) => {
        if (gen !== watchdogGen) return;
        const snap = res && res.result;
        if (snap) maybeConfirmPlayback(snap, "watchdog@" + ticks);
      });
      if (ticks >= maxTicks) {
        clearArmPlay("watchdog-done");
      }
    };
    tickOnce();
    watchdogTimer = setInterval(tickOnce, 1000);
  }

  function navigateWatch(nextId, startSeconds) {
    return ensurePageBridge().then(() =>
      callPage("navigate", { videoId: nextId, startSeconds: startSeconds || 0 }, 10000),
    ).then((result) => {
      send({
        type: "navOutcome",
        ok: !!result.ok,
        method: result.method || NAV_METHOD,
        error: result.error || "",
        detail: result.detail || "",
        skipNav: !!result.skipNav,
        videoId: nextId,
        startSeconds: Math.floor(Number(startSeconds) || 0),
        currentId: videoIdFromLocation(),
        strategy: NAV_METHOD,
        snapshot: result.snapshot || null,
      });
      if (result.ok) {
        armPlay(nextId, 12000);
      }
      return result;
    });
  }

  function handleMessage(message) {
    if (!message || !message.type) return;
    if (message.type === "setUiMode") setUiMode(message.mode);
    if (message.type === "resetPlaybackChrome") {
      resetPlaybackChrome(message.targetMode || "expanded", message.reason || "native");
    }
    if (message.type === "prepareForPip") {
      prepareForPip(message.reason || "native");
    }
    if (message.type === "clearPipChrome") {
      clearPipPageChrome(message.reason || "native");
    }
    if (message.type === "pipSurfaceReady") {
      pipSurfaceReady(
        message.surfaceWidth,
        message.surfaceHeight,
        message.reason || "pipSurface",
      );
    }
    if (message.type === "enterFullscreen") {
      if (message.resetBudget) {
        const budget = Number(message.attemptBudget);
        fullscreenEnterBudget = isFinite(budget) && budget > 0 ? budget : 3;
      }
      setUiMode("fullscreen", {
        requestYoutube: message.requestYoutube !== false,
        alreadyFullscreen: !!message.alreadyFullscreen,
        reason: message.reason || "",
        surfaceWidth: message.surfaceWidth,
        surfaceHeight: message.surfaceHeight,
      });
    }
    if (message.type === "checkVideoSize") {
      runVideoSizeCheck(
        message.reason || "native",
        message.surfaceWidth,
        message.surfaceHeight,
      );
    }
    if (message.type === "dispatchPlayerResize") {
      dispatchPlayerResize(message.reason || "native");
    }
    if (message.type === "resetPageLayout") {
      resetPageLayout(message.reason || "native", !!message.forceRelayout);
    }
    if (message.type === "dumpPlayerLayout") {
      dumpPlayerLayoutState(message.reason || "native");
    }
    if (message.type === "recoverPlayerLayout") {
      recoverPlayerLayout(message.reason || "native");
    }
    if (message.type === "queryFullscreen" || message.type === "dumpFullscreen") {
      const dump = dumpFullscreenState(message.reason || message.type || "query");
      reportFullscreenPath(
        message.type === "dumpFullscreen" ? "dump" : "query",
        !!dump.youtubeFs,
      );
      if (dump && dump.youtubeFs) {
        runVideoSizeCheck(message.reason || message.type || "query");
      }
    }
    if (message.type === "exitFullscreen") {
      clearPipPageChrome("exitFullscreen");
      setUiMode("expanded");
      resetPageLayout("exitFullscreen", true);
      setTimeout(() => resetPageLayout("exitFullscreen", true), 250);
    }
    if (message.type === "restoreBrowseScroll") {
      restoreBrowseScroll(message.y, message.reason || "native");
    }
    if (message.type === "clearArmPlay") {
      clearArmPlay(message.reason || "native");
      if (String(message.reason || "").indexOf("user") >= 0 || message.userPaused) {
        userPausedLocked = true;
        lastUserPauseAt = Date.now();
      }
    }
    if (message.type === "armPlay") {
      const onWatch =
        !!videoIdFromLocation() ||
        location.pathname.indexOf("/watch") >= 0 ||
        /[?&]v=/.test(location.search);
      if (!onWatch) return;
      // Advances must always re-arm even if an ending-video pause locked us.
      if (userPausedLocked && !message.force) return;
      armPlay(message.expectedVideoId || "", message.windowMs || 12000);
    }
    if (message.type === "reportState") {
      reportState({ type: "videoState" });
    }
    if (message.type === "navigateWatch") {
      const onWatch =
        !!videoIdFromLocation() ||
        location.pathname.indexOf("/watch") >= 0 ||
        /[?&]v=/.test(location.search);
      if (!onWatch) return;
      const nextUrl = message.url || "";
      const nextId = message.videoId || videoIdFromHref(nextUrl);
      if (!nextUrl && !nextId) return;
      const startSeconds =
        Number(message.startSeconds) ||
        startSecondsFromHref(nextUrl) ||
        0;
      endedSentFor = "";
      lastVideoId = nextId || "";
      // Clear sticky pause from the ending clip before navigating.
      userPausedLocked = false;
      ignoreUserPauseUntil = Date.now() + 8000;
      armPlay(nextId, message.windowMs || 12000);
      navigateWatch(nextId, startSeconds);
    }
    if (message.type === "seekTo") {
      const result = seekVideoTo(message.seconds, "message.seekTo");
      send({
        type: "seekApplied",
        ok: !!result.ok,
        seconds: Number(message.seconds) || 0,
        error: result.error || "",
        videoId: videoIdFromLocation(),
      });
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
    if (message.type === "focusCommentSearch") {
      openComments();
      ensureCommentSearch();
      const input = (commentSearchShadow && commentSearchShadow.querySelector("input"));
      if (input) {
        input.focus();
        input.scrollIntoView({ behavior: "smooth", block: "center" });
      }
    }
    if (message.type === "play") {
      if (userPausedLocked && !message.force) {
        send({
          type: "forcePlayApplied",
          reason: "skipped-user-paused",
          videoId: videoIdFromLocation(),
          detail: message.reason || "",
        });
        return;
      }
      if (message.expectedVideoId) {
        armPlay(message.expectedVideoId, Math.max(1000, armPlayUntil - Date.now()));
      } else if (armPlayExpected) {
        startPlayWatchdog(message.reason || "nativePlay");
      }
    }
    if (message.type === "pause") {
      lockUserPause(message.reason || "native-pause");
      const video = videoEl();
      if (video) video.pause();
    }
    if (message.type === "filterComments") {
      openComments();
      ensureCommentSearch();
      const input = (commentSearchShadow && commentSearchShadow.querySelector("input"));
      if (input) input.value = message.query || "";
      return filterComments(message.query || "");
    }
    if (message.type === "prefs") {
      applyHelperPrefs(message);
    }
  }

  function tick() {
    if (!selectors) return;
    hidePivotBar();
    clickSkipAds();
    hideFeedAds();
    const hiddenNow = hideShortsShelvesTick();
    if (helperPrefs.hideShortsShelves) {
      const key = "true:" + hiddenNow;
      const now = Date.now();
      if (key !== lastPrefsAckKey && (hiddenNow > 0 || now - lastPrefsAckAt > 5000)) {
        lastPrefsAckKey = key;
        lastPrefsAckAt = now;
        send({
          type: "prefsAck",
          hideShortsShelves: true,
          hiddenShelves: hiddenNow,
        });
      }
    }
    hookVideo();
    maybeAdvanceFromUpNext();
    ensureCommentSearch();
    if (commentSearchShadow) {
      const input = commentSearchShadow.querySelector("input");
      const count = commentSearchShadow.querySelector("span");
      const raw = input ? input.value : "";
      // Reapply when query/thread count changes; also restore when cleared
      // while rows are still hidden (filter listener may have missed the clear).
      if ((raw || "").trim() || commentFilterActive) {
        filterComments(raw, count, { fromTick: true });
      }
    }
    ensureWatchQueueButton();
    ensurePullHandle();
    ensureMenuQueueItem();
    ensureSettingsMenuEntry();
    ensureLibrarySettingsFallback();
    reportAccountAvatar();
    const id = videoIdFromLocation();
    if (id && id !== lastVideoId) {
      lastVideoId = id;
      endedSentFor = "";
      reportState({ type: "videoChanged" });
      setTimeout(() => runVideoSizeCheck("advance"), 400);
    }
  }

  async function loadSelectors() {
    const rt = runtime();
    if (!selectors) {
      if (rt && rt.getURL) {
        const response = await fetch(rt.getURL("selectors.json"));
        selectors = await response.json();
      } else {
        throw new Error("helper selectors missing");
      }
    }
    if (!i18nCatalog && rt && rt.getURL) {
      try {
        const response = await fetch(rt.getURL("i18n.json"));
        i18nCatalog = await response.json();
        if (harness) {
          try { window.__helperI18n = i18nCatalog; } catch (_) {}
        }
      } catch (err) {
        i18nCatalog = {};
      }
    }
    return selectors;
  }

  const compatApi = {
    messages,
    get selectors() { return selectors; },
    tick,
    setUiMode,
    openComments,
    ensureCommentSearch,
    filterComments,
    ensureMenuQueueItem,
    ensureSettingsMenuEntry,
    ensureLibrarySettingsFallback,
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
        hasMenuQueueItem: !!document.getElementById("aq-entry"),
        hasSettingsMenuItem: !!document.getElementById("as-entry"),
        hasLibrarySettingsFallback: !!document.getElementById("ls-entry"),
        hasPullHandle: !!(pullHandleHost && pullHandleHost.isConnected),
        commentCount: commentNodes().length,
        commentSearch: !!(commentSearchHost && commentSearchHost.isConnected),
        videoId: videoIdFromLocation(),
        paused: video ? video.paused : null,
        ended: video ? video.ended : null,
        readyState: video ? video.readyState : 0,
        strategy: NAV_METHOD,
        hideShortsShelves: !!helperPrefs.hideShortsShelves,
        pageLang: injectLangTag(),
        pageLangAuto: pageLangTag(),
        uiLanguage: helperPrefs.uiLanguage || "auto",
        accountAvatar: lastAvatarUrl || "",
        accountSignedIn: !!lastAvatarSignedIn,
      };
    },
  };
  // Expose the healthcheck probe only when the harness flag is set.
  if (harness) {
    window.__youviewCompat = compatApi;
  }

  const rt = runtime();
  if (rt && rt.onMessage && rt.onMessage.addListener) {
    rt.onMessage.addListener(handleMessage);
  }

  function requestHelperPrefs() {
    // Pull cached prefs from background (covers the race where native pushed
    // before this document's listener existed), and ask native via helperReady.
    try {
      if (rt && rt.sendMessage) rt.sendMessage({ type: "requestPrefs" });
    } catch (_) {}
    send({ type: "helperReady" });
  }
  requestHelperPrefs();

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
      url: watchUrlForId(id, startSecondsFromHref(href)),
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
    applyLandscapeWatchFit();
    if (videoIdFromLocation()) return;
    const y = window.scrollY || 0;
    if (y < 40 && savedBrowseScrollY > 40) {
      restoreBrowseScroll(savedBrowseScrollY, "resize");
    }
  });

  loadSelectors().then(() => {
    hidePivotBar();
    try {
      savedBrowseScrollY = parseInt(sessionStorage.getItem("bsY") || "0", 10) || 0;
      savedBrowseScrollUrl = sessionStorage.getItem("bsU") || "";
    } catch (_) {}
    restoreArmPlay();
    ensurePageBridge().then((ok) => {
      logStrategy("bridge", ok ? "ready" : "missing");
      // Cold open can deliver armPlay before the bridge exists; restart the
      // watchdog once MAIN-world playVideo is reachable if still armed.
      if (ok && armPlayExpected && Date.now() <= armPlayUntil) {
        startPlayWatchdog("bridge-ready");
      }
    });
    requestHelperPrefs();
    setInterval(tick, 400);
    tick();
    reportState();
  }).catch(() => {});
})();
