import { useEffect, useRef } from "react";

/** A status read can run engine CLIs, and a Keychain prompt refocuses the window. */
export function useFocusProbe(refresh: (options?: { cached?: boolean }) => void): void {
  const lastFocusProbe = useRef(0);
  useEffect(() => {
    const onFocus = () => {
      const now = Date.now();
      if (now - lastFocusProbe.current < 30_000) return;
      lastFocusProbe.current = now;
      void refresh({ cached: true });
    };
    window.addEventListener("focus", onFocus);
    const onVisible = () => { if (document.visibilityState === "visible") onFocus(); };
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      window.removeEventListener("focus", onFocus);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [refresh]);
}
