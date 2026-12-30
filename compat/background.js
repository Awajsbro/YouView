const port = browser.runtime.connectNative("browser");

/** Last prefs payload from native — replayed when a content script asks after load. */
let cachedPrefs = null;

port.onMessage.addListener((message) => {
  if (message && message.type === "prefs") {
    cachedPrefs = message;
  }
  browser.tabs.query({}).then((tabs) => {
    tabs.forEach((tab) => {
      if (tab.id != null) browser.tabs.sendMessage(tab.id, message).catch(() => {});
    });
  });
});

browser.runtime.onMessage.addListener((message, sender) => {
  if (message && message.type === "requestPrefs") {
    if (cachedPrefs && sender.tab && sender.tab.id != null) {
      browser.tabs.sendMessage(sender.tab.id, cachedPrefs).catch(() => {});
    }
    // Ask native for a fresh push so cold tabs and late listeners catch up.
    try {
      port.postMessage({ type: "helperReady" });
    } catch (_) {}
    return;
  }
  try {
    port.postMessage(message);
  } catch (_) {}
});
