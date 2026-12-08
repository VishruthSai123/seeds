import { unreadBadgeIcon } from "./color-dot.mjs";

/** The Windows overlay dot, or the dock/taskbar count elsewhere. */
export function createUnreadBadge({ app, nativeImage, getNativeT, getWindow, getCount, normalizeCount }) {
  let overlay;
  return (win = getWindow()) => {
    const count = normalizeCount(getCount());
    if (process.platform === "win32") {
      if (!win || win.isDestroyed()) return;
      if (overlay === undefined) overlay = unreadBadgeIcon(nativeImage); // a dot: the overlay sits on the app's own icon
      win.setOverlayIcon(
        count > 0 ? overlay : null,
        count > 0 ? getNativeT()(count === 1 ? "native.badge.one" : "native.badge.many", { count }) : getNativeT()("native.badge.none"),
      );
      return;
    }
    if (process.platform === "darwin" || process.platform === "linux") app.setBadgeCount(count);
  };
}

export function desktopRemoteState(access) {
  return access
    ? {
        active: true,
        endpoint: access.endpoint,
        serverName: access.serverName,
        deviceId: access.deviceId,
      }
    : { active: false };
}
