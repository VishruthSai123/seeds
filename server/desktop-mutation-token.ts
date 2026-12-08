/** The desktop's private parent sends its per-launch capability in this one message. */
export function createDesktopMutationTokenSink(apply: (token: string, companionToken?: string) => void) {
  return (raw: unknown): boolean => {
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) return false;
    const message = raw as Record<string, unknown>;
    if (message.type !== "openmausbot:desktop-mutation-token") return false;
    if (typeof message.token !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(message.token)) {
      throw new Error("invalid desktop mutation capability");
    }
    const companionToken = typeof message.companionToken === "string" && /^[A-Za-z0-9_-]{43}$/.test(message.companionToken)
      ? message.companionToken
      : undefined;
    apply(message.token, companionToken);
    return true;
  };
}
