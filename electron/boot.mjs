// The desktop app's entry (package.json "main"): Node's compile cache for this process first (main-compile-cache.mjs),
// then the app itself. main.mjs is one static module graph, compiled as it loads, so the cache must be on before it.
import module from "node:module";
import path from "node:path";
import { app } from "electron";

import { mainCompileCacheDir, settleCompileCache } from "./main-compile-cache.mjs";

// The window, menu and About box use the product name even before a packaged
// build's productName is available to Electron. The app id stays unchanged so
// existing installs keep updating and their data stays put.
app.setName("Seeds");
// Electron derives userData from the app name; existing installs keep their
// profile (window state, updater cache, logs, saved accounts) in the old folder.
// An explicit --user-data-dir still wins, as tests and portable setups expect.
if (!app.commandLine.hasSwitch("user-data-dir")) app.setPath("userData", path.join(app.getPath("appData"), "OpenMausBot"));

const root = mainCompileCacheDir({ packaged: app.isPackaged, userData: app.getPath("userData"), resourcesPath: process.resourcesPath });
let enabled = false;
if (root) {
  try {
    enabled = module.enableCompileCache(root).status === module.constants.compileCacheStatus.ENABLED;
  } catch {
  }
}

await import("./main.mjs");

if (enabled) setTimeout(() => settleCompileCache({ module, root }), 10_000).unref();
