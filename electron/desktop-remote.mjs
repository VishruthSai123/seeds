/** Whether this Cloud home already has a live session for its own origin. */
export async function cloudHomeSignedIn(fetch, origin, timeoutMs = 5_000) {
  try {
    const response = await fetch(`${origin}/api/auth/session`, { credentials: "include", signal: AbortSignal.timeout(timeoutMs) });
    return response.ok && (await response.json())?.kind === "session";
  } catch { return false; }
}

/** A managed organization can forbid remote access to this computer. */
export function remoteAccessRefusal(managedDesktop) {
  const policy = managedDesktop?.policy?.();
  return policy?.remoteAccess === false ? `${policy.organizationName} does not allow remote access to this computer.` : null;
}

export function createContextMenu({ Menu, template, getMediaDownloads, clipboard, getNativeT }) {
  return (win, params) => Menu.buildFromTemplate(template(params, {
    webContents: win.webContents,
    clipboard,
    downloads: getMediaDownloads(),
    t: getNativeT(),
  })).popup({ window: win, frame: params.frame });
}
