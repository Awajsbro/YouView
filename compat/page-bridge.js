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

  function ownKeys(obj, limit) {
    const out = [];
    if (!obj) return out;
    try {
      const names = Object.getOwnPropertyNames(obj);
      for (const name of names) {
        if (out.length >= (limit || 60)) break;
        let kind = "other";
        try {
          const val = obj[name];
          kind = typeof val;
        } catch (_) {
          kind = "inaccessible";
        }
        out.push(name + ":" + kind);
      }
    } catch (_) {}
    return out;
  }

  function visiblePlayerButtons() {
    const root =
      document.querySelector("#movie_player") ||
      document.querySelector("ytm-player") ||
      document.querySelector(".html5-video-player") ||
      document.body;
    if (!root) return [];
    const nodes = root.querySelectorAll("button, [role='button'], a.ytp-button");
    const out = [];
    nodes.forEach((node) => {
      try {
        const rect = node.getBoundingClientRect();
        if (rect.width < 4 || rect.height < 4) return;
        if (rect.bottom < 0 || rect.right < 0) return;
        if (rect.top > (window.innerHeight || 0) || rect.left > (window.innerWidth || 0)) return;
        const style = window.getComputedStyle(node);
        if (style.display === "none" || style.visibility === "hidden" || Number(style.opacity) === 0) {
          return;
        }
        out.push({
          tag: node.tagName,
          className: String(node.className || "").slice(0, 120),
          ariaLabel: node.getAttribute("aria-label") || "",
          title: node.getAttribute("title") || "",
          rect: {
            left: rect.left,
            top: rect.top,
            width: rect.width,
            height: rect.height,
          },
        });
      } catch (_) {}
    });
    return out.slice(0, 40);
  }

  function safeHistoryState() {
    try {
      return JSON.parse(JSON.stringify(history.state));
    } catch (_) {
      try {
        return String(history.state);
      } catch (__) {
        return null;
      }
    }
  }

  function shapeWatchState(videoId, base) {
    const url = "/watch?v=" + videoId;
    const endpoint = {
      clickTrackingParams: "",
      commandMetadata: {
        webCommandMetadata: {
          url,
          webPageType: "WEB_PAGE_TYPE_WATCH",
          rootVe: 3832,
        },
      },
      watchEndpoint: { videoId },
    };
    const state = base && typeof base === "object" ? Object.assign({}, base) : {};
    // Preserve YouTube-ish keys when present; always stamp our watch target.
    state.youviewNav = true;
    state.videoId = videoId;
    if (state.endpoint) {
      try {
        state.endpoint = Object.assign({}, state.endpoint, {
          watchEndpoint: { videoId },
          commandMetadata: endpoint.commandMetadata,
        });
      } catch (_) {
        state.endpoint = endpoint;
      }
    } else {
      state.endpoint = endpoint;
    }
    if (state.navigation) {
      try {
        state.navigation = Object.assign({}, state.navigation, { videoId, url });
      } catch (_) {}
    }
    return { state, url, endpoint };
  }

  function tryPushState(videoId) {
    const shaped = shapeWatchState(videoId, history.state);
    const attempts = [];
    try {
      history.pushState(shaped.state, "", shaped.url);
      attempts.push("pushState:ok");
    } catch (err) {
      return { ok: false, method: "pushstate", error: String(err && err.message ? err.message : err) };
    }
    try {
      const evt = new PopStateEvent("popstate", { state: shaped.state, bubbles: true });
      window.dispatchEvent(evt);
      attempts.push("popstate:ok");
    } catch (err) {
      attempts.push("popstate:" + String(err && err.message ? err.message : err));
      try {
        window.dispatchEvent(new Event("popstate"));
        attempts.push("popstate-event:ok");
      } catch (err2) {
        attempts.push("popstate-event:" + String(err2 && err2.message ? err2.message : err2));
      }
    }
    return { ok: true, method: "pushstate", detail: attempts.join("|") };
  }

  function tryHistBack(videoId) {
    const currentId = locationVideoId();
    const attempts = [];
    try {
      const target = shapeWatchState(videoId, history.state);
      history.pushState(target.state, "", target.url);
      attempts.push("pushTarget:ok");
      const current = shapeWatchState(currentId || videoId, history.state);
      // Return URL to current so back() lands on target.
      history.pushState(current.state, "", current.url);
      attempts.push("pushCurrent:ok");
      history.back();
      attempts.push("back:ok");
      return { ok: true, method: "histback", detail: attempts.join("|") };
    } catch (err) {
      return {
        ok: false,
        method: "histback",
        error: String(err && err.message ? err.message : err),
        detail: attempts.join("|"),
      };
    }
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

  function trySpa(videoId) {
    const app = document.querySelector("ytm-app") || document.querySelector("ytd-app");
    const shaped = shapeWatchState(videoId, history.state);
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
          tryCall("resolveCommand", () => app.resolveCommand(shaped.endpoint))) {
        return { ok: true, method: "spa:resolveCommand", detail: attempts.join("|") };
      }
      if (typeof app.navigate === "function" &&
          tryCall("navigate", () => app.navigate(shaped.endpoint))) {
        return { ok: true, method: "spa:navigate", detail: attempts.join("|") };
      }
      if (typeof app.handleCommand === "function" &&
          tryCall("handleCommand", () => app.handleCommand(shaped.endpoint))) {
        return { ok: true, method: "spa:handleCommand", detail: attempts.join("|") };
      }
    }
    for (const name of ["yt-navigate", "yt-navigate-start"]) {
      try {
        const evt = new CustomEvent(name, {
          bubbles: true,
          cancelable: true,
          composed: true,
          detail: {
            endpoint: shaped.endpoint,
            pageType: "watch",
            reload: false,
          },
        });
        document.dispatchEvent(evt);
        attempts.push(name + ":ok");
      } catch (err) {
        attempts.push(name + ":" + String(err && err.message ? err.message : err));
      }
    }
    if (attempts.some((a) => a.endsWith(":ok"))) {
      return { ok: true, method: "spa:event", detail: attempts.join("|") };
    }
    return { ok: false, method: "spa", error: attempts.join("|") || "no-api" };
  }

  function tryLoadById(videoId) {
    const player = moviePlayer();
    if (!player || typeof player.loadVideoById !== "function") {
      return { ok: false, method: "loadbyid", error: "no-api" };
    }
    try {
      player.loadVideoById(videoId);
      return { ok: true, method: "loadbyid:string" };
    } catch (err) {
      try {
        player.loadVideoById({ videoId });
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

  function runNavOnce(strategy, videoId) {
    if (strategy === "pushstate") return tryPushState(videoId);
    if (strategy === "histback") return tryHistBack(videoId);
    if (strategy === "plainlink") return tryPlainLink(videoId);
    if (strategy === "spa") return trySpa(videoId);
    if (strategy === "loadbyid") return tryLoadById(videoId);
    return { ok: false, method: strategy || "unknown", error: "unsupported" };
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

  async function navigate(strategy, videoId) {
    const name = String(strategy || "chain").toLowerCase();
    const order =
      name === "chain"
        ? ["pushstate", "histback", "plainlink", "spa"]
        : [name];
    const results = [];
    for (const step of order) {
      if (step === "playbtn" || step === "loaduri") {
        results.push({ ok: false, method: step, error: "native-loaduri", skipNav: true });
        continue;
      }
      log("try:" + step, videoId);
      const fired = runNavOnce(step, videoId);
      results.push(fired);
      log(fired.ok ? "ok:" + fired.method : "fail:" + fired.method, fired.error || fired.detail || "");
      if (!fired.ok) continue;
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
          method: fired.method,
          detail: fired.detail || "",
          snapshot: verified.snapshot,
          results,
        };
      }
      results.push(verified);
    }
    const skip = results.find((r) => r.skipNav);
    if (skip) return Object.assign({ results }, skip);
    return {
      ok: false,
      method: name,
      error: results
        .map((r) => r.method + ":" + (r.error || (r.ok ? "unverified" : "fail")))
        .join(";"),
      results,
      snapshot: playbackSnapshot(),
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

  function collectProbe() {
    const app = document.querySelector("ytm-app") || document.querySelector("ytd-app");
    const player = moviePlayer();
    const snap = playbackSnapshot();
    return {
      type: "debugProbe",
      href: snap.href,
      videoId: snap.locationId,
      snapshot: snap,
      historyState: safeHistoryState(),
      hasApp: !!app,
      appOwn: ownKeys(app, 80),
      hasPlayer: !!player,
      playerOwn: ownKeys(player, 80),
      hasLoadVideoById: snap.hasLoadVideoById,
      hasPlayVideo: snap.hasPlayVideo,
      playerState: {
        getPlayerState: snap.playerState,
        getVideoData: playerState().data,
      },
      visibleButtons: visiblePlayerButtons(),
      relatedLinks: document.querySelectorAll("a[href*='/watch']").length,
    };
  }

  function runEval(code) {
    try {
      // eslint-disable-next-line no-new-func
      const result = Function('"use strict"; return (async () => { ' + code + "\n })();")();
      return Promise.resolve(result).then((value) => {
        let text;
        try {
          text = typeof value === "string" ? value : JSON.stringify(value);
        } catch (_) {
          text = String(value);
        }
        return { ok: true, result: text == null ? "null" : String(text) };
      });
    } catch (err) {
      return Promise.resolve({
        ok: false,
        error: String(err && err.message ? err.message : err),
      });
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
        const result = await navigate(msg.strategy || "chain", msg.videoId || "");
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
      if (op === "probe") {
        reply(reqId, { ok: true, result: collectProbe() });
        return;
      }
      if (op === "eval") {
        const evaluated = await runEval(String(msg.code || ""));
        reply(reqId, evaluated);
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
