const port = browser.runtime.connectNative("browser");

port.onMessage.addListener((message) => {
  browser.tabs.query({}).then((tabs) => {
    tabs.forEach((tab) => {
      if (tab.id != null) browser.tabs.sendMessage(tab.id, message).catch(() => {});
    });
  });
});

browser.runtime.onMessage.addListener((message) => {
  try { port.postMessage(message); } catch (_) {}
});
