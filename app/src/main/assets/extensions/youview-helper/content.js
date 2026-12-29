(() => {
  if (window.__youviewHelper) return;
  window.__youviewHelper = true;

  const NATIVE = "browser";
  const messages = [];
  let selectors = window.__YOUVIEW_SELECTORS__ || null;
  let lastVideoId = "";
  let endedSentFor = "";
  let pullStartY = 0;
  let pullArmed = false;
  let messageListener = null;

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
    const text = (title && title.textContent ? title.textContent : document.title || "").trim();
    return text.replace(/ - YouTube$/, "");
  }

  function videoEl() {
    return $(selectors && selectors.video) || document.querySelector("video");
  }

  function reportState(extra) {
    const video = videoEl();
    send({
      type: extra && extra.type ? extra.type : "videoState",
      videoId: videoIdFromLocation(),
      title: currentTitle(),
      url: location.href,
      playing: !!(video && !video.paused && !video.ended),
      ended: !!(video && video.ended),
      currentTime: video ? video.currentTime : 0,
      duration: video ? video.duration : 0,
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

  function inPlayerArea(target) {
    if (!target || !target.closest) return false;
    const sel = (selectors && selectors.player) || "video";
    try { return !!target.closest(sel); } catch (_) { return false; }
  }

  document.addEventListener("touchstart", (event) => {
    const touch = event.touches && event.touches[0];
    if (!touch) return;
    pullArmed = inPlayerArea(event.target);
    pullStartY = touch.clientY;
  }, { passive: true });

  document.addEventListener("touchend", (event) => {
    if (!pullArmed) return;
    const touch = event.changedTouches && event.changedTouches[0];
    pullArmed = false;
    if (!touch) return;
    if (touch.clientY - pullStartY > 72) send({ type: "collapse" });
  }, { passive: true });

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
        if (name !== "timeupdate") reportState();
      });
    });
  }

  function setUiMode(mode) {
    document.documentElement.classList.toggle("youview-mini", mode === "mini");
    document.documentElement.classList.toggle("youview-pip", mode === "pip");
    document.documentElement.classList.toggle("youview-fullscreen", mode === "fullscreen");
  }

  function handleMessage(message) {
    if (!message || !message.type) return;
    if (message.type === "setUiMode") setUiMode(message.mode);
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
    clickSkipAds();
    hideFeedAds();
    hookVideo();
    ensureCommentSearch();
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
    setInterval(tick, 700);
    tick();
    reportState();
  }).catch((err) => {
    console.warn("youView helper failed", err);
  });
})();
