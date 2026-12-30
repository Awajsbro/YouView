import { firefox } from "playwright";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
const COMPAT = path.join(ROOT, "compat");
const SELECTORS = JSON.parse(fs.readFileSync(path.join(COMPAT, "selectors.json"), "utf8"));
const CONTENT_JS = fs.readFileSync(path.join(COMPAT, "content.js"), "utf8");
const CONTENT_CSS = fs.readFileSync(path.join(COMPAT, "content.css"), "utf8");
const EXTENSIONS = [
  {
    dir: "ublock",
    id: "uBlock0@raymondhill.net",
  },
  {
    dir: "bgplay",
    id: "video-bg-play@timdream.org",
  },
  {
    dir: "ycs",
    id: "ycs-cont-public@pymaster.tw",
  },
];

const MOBILE_UA =
  "Mozilla/5.0 (Android 14; Mobile; rv:162.0) Gecko/162.0 Firefox/162.0";
const HOME = "https://m.youtube.com/";
const SEARCH = "https://m.youtube.com/results?search_query=official+music+video";
const MAX_ATTEMPTS = 3;
const MAX_WATCH_CANDIDATES = 6;

const EXIT_OK = 0;
const EXIT_BREAKAGE = 1;
const EXIT_BLOCKED = 2;

function log(kind, message) {
  console.log(`[${kind}] ${message}`);
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function classifyBlock(page) {
  const url = page.url();
  const title = await page.title().catch(() => "");
  const body = await page.locator("body").innerText().catch(() => "");
  const haystack = `${url}\n${title}\n${body}`.toLowerCase();
  const markers = [
    "unusual traffic",
    "not a bot",
    "confirm you're not a bot",
    "detected unusual",
    "sorry/index",
    "recaptcha",
    "our systems have detected",
    "enable javascript",
    "pas un robot",
    "not a robot",
  ];
  if (url.includes("sorry") || url.includes("consent.google.com")) {
    return `bot-check or consent wall at ${url}`;
  }
  const hasVideo = await page.locator("video").count();
  for (const marker of markers) {
    if (haystack.includes(marker) && !hasVideo) return `bot-check marker: ${marker}`;
  }
  for (const sel of SELECTORS.botCheck || []) {
    if (await page.locator(sel).count()) return `bot-check selector: ${sel}`;
  }
  return null;
}

async function dismissConsent(page) {
  const labels = ["Accept all", "Tout accepter", "I agree", "J'accepte", "Accept"];
  for (const label of labels) {
    const button = page.getByRole("button", { name: label });
    if (await button.count()) {
      await button.first().click({ timeout: 2000 }).catch(() => {});
      await sleep(800);
      return;
    }
  }
}

function extensionManifest(dir) {
  return path.join(ROOT, "app/src/main/assets/extensions", dir, "manifest.json");
}

function assertBundledExtensions() {
  for (const item of EXTENSIONS) {
    const manifestPath = extensionManifest(item.dir);
    if (!fs.existsSync(manifestPath)) {
      throw Object.assign(new Error(`bundled extension missing: ${item.dir}`), { breakage: true });
    }
    const manifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
    const geckoId = (manifest.browser_specific_settings && manifest.browser_specific_settings.gecko && manifest.browser_specific_settings.gecko.id)
      || (manifest.applications && manifest.applications.gecko && manifest.applications.gecko.id)
      || "";
    if (geckoId !== item.id) {
      throw Object.assign(new Error(`bundled extension id mismatch: ${item.dir}`), { breakage: true });
    }
  }
  const helperManifest = path.join(COMPAT, "manifest.json");
  if (!fs.existsSync(helperManifest) || !fs.existsSync(path.join(COMPAT, "content.js"))) {
    throw Object.assign(new Error("compat helper sources missing"), { breakage: true });
  }
  const requiredSelectors = [
    "pivotBar",
    "menuButton",
    "menuItem",
    "menuSheet",
    "videoCard",
    "watchActions",
    "fullscreenButton",
    "player",
    "homeVideoLinks",
  ];
  for (const key of requiredSelectors) {
    if (!SELECTORS[key]) {
      throw Object.assign(new Error(`compat selectors missing key: ${key}`), { breakage: true });
    }
  }
  const ublockFilters = path.join(ROOT, "app/src/main/assets/extensions/ublock/assets/ublock/filters.min.txt");
  if (!fs.existsSync(ublockFilters)) {
    throw Object.assign(new Error("uBlock Origin filter lists missing"), { breakage: true });
  }
  const filters = fs.readFileSync(ublockFilters, "utf8").toLowerCase();
  if (!filters.includes("youtube")) {
    throw Object.assign(new Error("uBlock Origin filters no longer mention YouTube"), { breakage: true });
  }
}

function videoIdFromHref(href) {
  try {
    const url = new URL(href, HOME);
    if (url.searchParams.get("v")) return url.searchParams.get("v");
    const parts = url.pathname.split("/").filter(Boolean);
    if (parts[0] === "watch" && parts[1]) return parts[1];
  } catch (_) {}
  return "";
}

async function collectWatchCandidates(page) {
  const links = page.locator(SELECTORS.searchVideoLinks);
  const count = await links.count();
  const ids = [];
  for (let i = 0; i < count && ids.length < MAX_WATCH_CANDIDATES; i++) {
    const link = links.nth(i);
    const href = await link.getAttribute("href");
    if (!href || href.includes("/shorts/")) continue;
    const videoId = videoIdFromHref(href);
    if (!videoId) continue;
    const live = await link.evaluate((node, liveSel) => {
      const card = node.closest("ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-media-item") || node.parentElement;
      if (!card) return false;
      if (liveSel && card.querySelector(liveSel)) return true;
      const text = (card.textContent || "").toUpperCase();
      return text.includes("EN DIRECT") || /\bLIVE\b/.test(text);
    }, SELECTORS.liveBadge).catch(() => false);
    if (live) continue;
    if (!ids.includes(videoId)) ids.push(videoId);
  }
  return ids;
}

async function openWatch(page, videoId) {
  // Click through search results. Direct watch navigations trip YouTube bot checks more often.
  if (!page.url().includes("/results")) {
    await page.goto(SEARCH, { waitUntil: "domcontentloaded", timeout: 30000 });
    await dismissConsent(page);
    await sleep(1500);
  }
  const link = page.locator(`a[href*="v=${videoId}"]`).first();
  if (await link.count()) {
    await Promise.all([
      page.waitForNavigation({ waitUntil: "domcontentloaded", timeout: 30000 }).catch(() => {}),
      link.click({ timeout: 8000 }),
    ]);
  } else {
    await page.goto(`https://m.youtube.com/watch?v=${encodeURIComponent(videoId)}`, {
      waitUntil: "domcontentloaded",
      timeout: 30000,
    });
  }
  await dismissConsent(page);
  await sleep(2000);
  if (!page.url().includes("/watch") && !page.url().includes("sorry")) {
    await page.goto(`https://m.youtube.com/watch?v=${encodeURIComponent(videoId)}`, {
      waitUntil: "domcontentloaded",
      timeout: 30000,
    });
    await dismissConsent(page);
    await sleep(1500);
  }
}

async function openComments(page) {
  for (let attempt = 0; attempt < 4; attempt++) {
    await page.evaluate(() => {
      if (window.__youviewCompat && window.__youviewCompat.openComments) {
        window.__youviewCompat.openComments();
      }
    });
    const opener = page.locator(SELECTORS.commentOpen).first();
    if (await opener.count()) {
      await opener.click({ force: true, timeout: 3000 }).catch(() => {});
    }
    // French / English comment entry chip on the metadata carousel.
    const byLabel = page.getByRole("button", { name: /commentair|comments?/i }).first();
    if (await byLabel.count()) {
      await byLabel.click({ force: true, timeout: 2000 }).catch(() => {});
    }
    await sleep(700 + attempt * 400);
    const ready = await page.evaluate(() => {
      if (!window.__youviewCompat) return false;
      window.__youviewCompat.openComments();
      return !!(
        window.__youviewCompat.ensureCommentSearch() ||
        window.__youviewCompat.filterComments("").total > 0
      );
    });
    if (ready) return;
    await page.waitForSelector(SELECTORS.commentNodes.split(",")[0].trim(), { timeout: 2500 }).catch(() => {});
  }
  await sleep(500);
}

async function injectHelper(page) {
  await page.addStyleTag({ content: CONTENT_CSS });
  await page.evaluate((selectors) => {
    // Harness flag exposes __youviewCompat; keep product brand off the page otherwise.
    window.__helperHarness = true;
    window.__helperSelectors = selectors;
    window.browser = window.browser || {
      runtime: {
        sendNativeMessage: async (_app, payload) => {
          window.__youviewMessages = window.__youviewMessages || [];
          window.__youviewMessages.push(payload);
        },
        onMessage: { addListener() {} },
        getURL: (name) => name,
      },
    };
  }, SELECTORS);
  await page.addScriptTag({ content: CONTENT_JS });
  await page.waitForFunction(() => window.__youviewCompat && window.__youviewCompat.selectors, null, {
    timeout: 8000,
  });
}

async function runOnce() {
  assertBundledExtensions();

  const browser = await firefox.launch({ headless: true });
  const context = await browser.newContext({
    userAgent: MOBILE_UA,
    viewport: { width: 390, height: 844 },
    locale: "fr-FR",
    hasTouch: true,
  });
  const page = await context.newPage();
  page.setDefaultTimeout(20000);

  try {
    const response = await page.goto(HOME, { waitUntil: "domcontentloaded", timeout: 30000 });
    if (!response) {
      throw Object.assign(new Error("no response from YouTube"), { blocked: true });
    }
    if (response.status() >= 500 || response.status() === 429) {
      throw Object.assign(new Error(`YouTube HTTP ${response.status()}`), { blocked: true });
    }
    await dismissConsent(page);
    await sleep(1500);
    const blocked = await classifyBlock(page);
    if (blocked) throw Object.assign(new Error(blocked), { blocked: true });

    const homeChrome = await page.locator(SELECTORS.homeChrome).count();
    if (homeChrome < 1) {
      throw Object.assign(new Error("YouTube mobile chrome missing on home"), { breakage: true });
    }
    const pivotBefore = await page.locator(SELECTORS.pivotBar.split(",")[0].trim()).count();
    if (pivotBefore < 1) {
      throw Object.assign(new Error("YouTube pivot bar missing on home"), { breakage: true });
    }
    log("ok", "home chrome present");

    await injectHelper(page);
    await page.evaluate(() => {
      window.__youviewCompat.hidePivotBar();
      window.__youviewCompat.tick();
    });
    const pivotHidden = await page.evaluate((sel) => {
      const node = document.querySelector(sel.split(",")[0].trim());
      if (!node) return true;
      const style = getComputedStyle(node);
      return style.display === "none" || style.visibility === "hidden" || node.offsetParent === null;
    }, SELECTORS.pivotBar);
    if (!pivotHidden) {
      throw Object.assign(new Error("YouTube pivot bar still visible after helper CSS"), { breakage: true });
    }
    const appPadding = await page.evaluate(() => {
      const app = document.querySelector("ytm-app");
      return app ? getComputedStyle(app).paddingBottom : "0px";
    });
    if (parseFloat(appPadding) > 8) {
      throw Object.assign(new Error(`pivot padding gap remains: ${appPadding}`), { breakage: true });
    }
    log("ok", "YouTube pivot bar hidden without leftover gap");

    await page.goto(SEARCH, { waitUntil: "domcontentloaded", timeout: 30000 });
    await dismissConsent(page);
    await sleep(2000);
    const blockedSearch = await classifyBlock(page);
    if (blockedSearch) throw Object.assign(new Error(blockedSearch), { blocked: true });

    const searchLinks = page.locator(SELECTORS.searchVideoLinks);
    const searchCount = await searchLinks.count();
    if (searchCount < 1) {
      throw Object.assign(new Error("search results have no watch links"), { breakage: true });
    }
    log("ok", `search watch links: ${searchCount}`);

    await injectHelper(page);
    await page.evaluate(() => window.__youviewCompat.tick());
    const menuOpened = await page.evaluate(async (selectors) => {
      const btn = document.querySelector(selectors.menuButton.split(",")[0].trim())
        || document.querySelector("button[aria-label*=\"Menu d\"]")
        || document.querySelector("button[aria-label*='Action menu']");
      if (!btn) return { ok: false, reason: "menu button missing" };
      const card = btn.closest(selectors.videoCard);
      if (card) {
        const link = card.querySelector("a[href*='/watch']");
        const href = link && (link.href || link.getAttribute("href"));
        // Seed lastMenuVideo the same way a real click does.
        btn.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true }));
      } else {
        btn.click();
      }
      await new Promise((r) => setTimeout(r, 1000));
      window.__youviewCompat.ensureMenuQueueItem();
      return {
        ok: !!document.getElementById("aq-entry"),
        hasItems: document.querySelectorAll(selectors.menuItem).length,
      };
    }, SELECTORS);
    if (!menuOpened.ok) {
      throw Object.assign(
        new Error(`queue menu item missing (${menuOpened.reason || "inject failed"}, items=${menuOpened.hasItems || 0})`),
        { breakage: true },
      );
    }
    log("ok", "Ajouter à la file menu entry injected");
    await page.keyboard.press("Escape").catch(() => {});
    await page.evaluate(() => {
      const scrim = document.querySelector("ytw-scrim, .ytWebScrimHost");
      if (scrim) scrim.click();
    }).catch(() => {});
    await sleep(500);

    const candidates = await collectWatchCandidates(page);
    if (!candidates.length) {
      throw Object.assign(new Error("search results have no regular watch links"), { breakage: true });
    }

    let opened = false;
    let lastWatchError = null;
    for (const videoId of candidates) {
      await openWatch(page, videoId);
      const blockedWatch = await classifyBlock(page);
      if (blockedWatch) throw Object.assign(new Error(blockedWatch), { blocked: true });
      const hasVideo = await page.locator(SELECTORS.video).count();
      const hasComments = await page.locator(SELECTORS.commentOpen).count();
      if (hasVideo && hasComments) {
        opened = true;
        log("ok", `opened VOD ${videoId}`);
        break;
      }
      lastWatchError = `watch candidate missing video or comments: ${videoId}`;
      log("info", lastWatchError);
    }
    if (!opened) {
      throw Object.assign(new Error(lastWatchError || "no watch page with comments"), { breakage: true });
    }

    await injectHelper(page);
    await page.evaluate(() => window.__youviewCompat.tick());
    const probe = await page.evaluate(() => window.__youviewCompat.probe());
    if (!probe.hasVideo) {
      throw Object.assign(new Error("watch page has no <video>"), { breakage: true });
    }
    log("ok", `player video present, id=${probe.videoId || "?"}`);

    // Current-video add button must stay gone (now-playing is auto-queued natively).
    const legacyWatchQueue = await page.locator("#aq-watch, #youview-watch-queue").count();
    if (legacyWatchQueue > 0) {
      throw Object.assign(new Error("legacy watch-page queue button still present"), { breakage: true });
    }
    log("ok", "no legacy watch-page queue button");

    const played = await page.evaluate(async () => {
      const video = window.__youviewCompat.videoEl();
      if (!video) return false;
      try {
        video.muted = true;
        await Promise.race([
          video.play(),
          new Promise((_, reject) => setTimeout(() => reject(new Error("play timeout")), 4000)),
        ]);
      } catch (_) {}
      await new Promise((r) => setTimeout(r, 1200));
      return video.readyState >= 2 || !video.paused || video.currentTime > 0;
    });
    if (!played) {
      throw Object.assign(new Error("video did not start playback"), { breakage: true });
    }
    log("ok", "playback started");

    const ads = await page.evaluate((selectors) => {
      const skip = (selectors.adSkip || []).some((sel) => document.querySelector(sel));
      const showing = !!document.querySelector(selectors.adShowing);
      const feed = (selectors.feedAds || []).flatMap((sel) => Array.from(document.querySelectorAll(sel)));
      const hidden = feed.filter((node) => getComputedStyle(node).display === "none").length;
      return { skip, showing, feed: feed.length, hidden };
    }, SELECTORS);
    log("ok", `ad hooks skip=${ads.skip} showing=${ads.showing} feed=${ads.feed} hidden=${ads.hidden}`);

    await page.evaluate(() => window.__youviewCompat.setUiMode("expanded"));
    const collapsed = await page.evaluate(() => {
      window.__youviewMessages = [];
      const video = document.querySelector("video");
      if (!video) return false;
      const fire = (type, y, x = 40) => {
        const event = new Event(type, { bubbles: true, cancelable: true });
        const point = { identifier: 1, target: video, clientY: y, clientX: x };
        Object.defineProperty(event, "touches", { value: type === "touchend" || type === "touchcancel" ? [] : [point] });
        Object.defineProperty(event, "changedTouches", { value: [point] });
        video.dispatchEvent(event);
      };
      fire("touchstart", 40);
      fire("touchmove", 130);
      fire("touchend", 160);
      return (window.__youviewMessages || []).some((msg) => msg.type === "collapse");
    });
    if (!collapsed) {
      throw Object.assign(new Error("mini player pull-down hook missing"), { breakage: true });
    }
    log("ok", "mini player pull-down hook fired");

    await page.evaluate(() => window.__youviewCompat.setUiMode("mini"));
    const miniHidden = await page.evaluate((sel) => {
      const node = document.querySelector(sel.split(",")[0].trim());
      if (!node) return true;
      return getComputedStyle(node).display === "none" || document.documentElement.classList.contains("mode-mini");
    }, SELECTORS.miniHide);
    if (!miniHidden) {
      throw Object.assign(new Error("mini player CSS hook failed"), { breakage: true });
    }
    log("ok", "mini player hooks applied");

    await page.evaluate(() => window.__youviewCompat.setUiMode("fullscreen"));
    const fullscreenApplied = await page.evaluate(() => document.documentElement.classList.contains("mode-fs"));
    if (!fullscreenApplied) {
      throw Object.assign(new Error("fullscreen UI mode class missing"), { breakage: true });
    }
    log("ok", "fullscreen UI mode applied");

    await page.evaluate(() => window.__youviewCompat.setUiMode("expanded"));
    await openComments(page);
    await page.evaluate(() => {
      window.__youviewCompat.openComments();
      window.__youviewCompat.tick();
    });
    await sleep(1000);
    // Search field lives inside the open comments panel (closed shadow) — not on the teaser.
    let comments = { total: 0, visible: 0 };
    let searchBox = 0;
    for (let i = 0; i < 5; i++) {
      comments = await page.evaluate(() => {
        window.__youviewCompat.openComments();
        window.__youviewCompat.ensureCommentSearch();
        return window.__youviewCompat.filterComments("e");
      });
      searchBox = await page.evaluate(() => {
        window.__youviewCompat.ensureCommentSearch();
        return window.__youviewCompat.probe().commentSearch ? 1 : 0;
      });
      if (searchBox || comments.total > 0) break;
      await sleep(700);
      await openComments(page);
    }
    if (!searchBox && comments.total < 1) {
      throw Object.assign(new Error("comment search UI or comment nodes missing"), { breakage: true });
    }
    log("ok", `comment search ready, nodes=${comments.total} search=${!!searchBox}`);

    const ended = await page.evaluate(() => {
      const video = window.__youviewCompat.videoEl();
      if (!video) return false;
      video.dispatchEvent(new Event("ended"));
      return (window.__youviewMessages || []).some((msg) => msg.type === "ended");
    });
    if (!ended) {
      throw Object.assign(new Error("queue autoplay ended hook missing"), { breakage: true });
    }
    log("ok", "queue autoplay ended hook fired");

    return { status: "ok" };
  } finally {
    await browser.close();
  }
}

async function main() {
  let lastError = null;
  let sawBreakage = false;
  let sawBlocked = false;
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    try {
      log("info", `attempt ${attempt}/${MAX_ATTEMPTS}`);
      await runOnce();
      log("result", "COMPATIBLE");
      process.exit(EXIT_OK);
    } catch (error) {
      lastError = error;
      const message = String(error && error.message ? error.message : error);
      const blocked = !!(error && error.blocked) || /net::|NS_ERROR|Timeout|ECONN|ENOTFOUND|blocked|sorry/i.test(message);
      if (error && error.breakage) sawBreakage = true;
      else if (blocked) sawBlocked = true;
      else sawBreakage = true;
      log(blocked && !(error && error.breakage) ? "blocked" : "error", `attempt ${attempt}: ${message}`);
      if (attempt < MAX_ATTEMPTS) await sleep(20000 * attempt);
    }
  }
  if (sawBlocked && !sawBreakage) {
    log("result", "BLOCKED");
    log("detail", "YouTube bot-check or network block; this is not treated as an app breakage.");
    process.exit(EXIT_BLOCKED);
  }
  log("result", "BREAKAGE");
  log("detail", lastError ? String(lastError.message || lastError) : "unknown failure");
  process.exit(EXIT_BREAKAGE);
}

main();
