(() => {
  if (window.__youviewPageBridge) return;
  window.__youviewPageBridge = true;

  const REQ = "__youview_req";
  const RES = "__youview_res";
  const LOG = "__youview_log";

  function emit(type, payload) {
    try {
      document.documentElement.dispatchEvent(
        new CustomEvent(type, { detail: JSON.stringify(payload || {}) }),
      );
    } catch (_) {}
  }

  function log(step, detail) {
    emit(LOG, { step: step || "", detail: detail || "", href: location.href });
  }

  function reply(reqId, payload) {
    emit(RES, Object.assign({ reqId: reqId || "" }, payload || {}));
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

  function locationVideoId() {
    return videoIdFromHref(location.href);
  }

  function moviePlayer() {
    return (
      document.querySelector("#movie_player") ||
      document.querySelector(".html5-video-player") ||
      null
    );
  }

  function playerState() {
    const player = moviePlayer();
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
    // Presence of real metadata under the player is enough; title need not equal id.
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
      locationId: locationVideoId(),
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
      metaReady: watchMetaReady(data.video_id || locationVideoId()),
    };
  }

  function tryPlainLink(videoId) {
    const href = "/watch?v=" + videoId;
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

  async function navigate(videoId) {
    log("try:plainlink", videoId);
    const fired = tryPlainLink(videoId);
    log(fired.ok ? "ok:plainlink" : "fail:plainlink", fired.error || "");
    if (!fired.ok) {
      return {
        ok: false,
        method: "plainlink",
        error: fired.error || "fail",
        snapshot: playbackSnapshot(),
      };
    }
    const verified = await verifyNav(videoId, 5000);
    log(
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
      player.playVideo();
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

  document.documentElement.addEventListener(REQ, (event) => {
    let msg = null;
    try {
      msg = JSON.parse(event.detail || "{}");
    } catch (_) {
      return;
    }
    const reqId = msg.reqId || "";
    const op = msg.op || "";
    const handle = async () => {
      if (op === "ping") {
        reply(reqId, { ok: true, result: { ready: true, href: location.href } });
        return;
      }
      if (op === "navigate") {
        const result = await navigate(msg.videoId || "");
        reply(reqId, result);
        return;
      }
      if (op === "playVideo") {
        reply(reqId, playVideoIfNeeded(msg.expectedId || ""));
        return;
      }
      if (op === "snapshot") {
        reply(reqId, { ok: true, result: playbackSnapshot() });
        return;
      }
      reply(reqId, { ok: false, error: "unknown-op:" + op });
    };
    handle().catch((err) => {
      reply(reqId, { ok: false, error: String(err && err.message ? err.message : err) });
    });
  });

  log("bridge:ready", location.href);
})();
