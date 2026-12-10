// A call's picture of this computer: thumbnails from Electron's own capturer, posted to the harness that fans them out
// to the phone. Only while someone is looking, and never through a picker: the call itself is the person's intent.
const FRAME_INTERVAL_MS = 140;
const THUMBNAIL = { width: 960, height: 600 };
const JPEG_QUALITY = 55;
const MAX_FAILURES = 5;

export function createScreenPreview({ desktopCapturer, screen, post, log = () => {} }) {
  let timer = null;
  let running = false;
  let inFlight = false;
  let failures = 0;
  let reported = false;

  const stop = () => {
    running = false;
    if (timer) clearInterval(timer);
    timer = null;
  };

  const capture = async () => {
    if (!running || inFlight) return;
    if (process.platform !== "darwin" && process.platform !== "win32") return stop();
    inFlight = true;
    try {
      const sources = await desktopCapturer.getSources({ types: ["screen"], thumbnailSize: THUMBNAIL });
      if (!running) return;
      const primary = screen.getPrimaryDisplay();
      const source = sources.find((candidate) => String(candidate.display_id) === String(primary.id)) ?? sources[0];
      if (!source || source.thumbnail.isEmpty()) return;
      const jpeg = source.thumbnail.toJPEG(JPEG_QUALITY);
      if (jpeg.length < 1024) return;
      const response = await post(jpeg);
      if (response && response.ok === false) throw new Error(`screen preview POST ${response.status}`);
      failures = 0;
    } catch (error) {
      failures += 1;
      if (!reported) {
        reported = true;
        log(`[screen-preview] ${error?.message ?? error}`);
      }
      if (failures >= MAX_FAILURES) stop();
    } finally {
      inFlight = false;
    }
  };

  const start = () => {
    if (running) return;
    running = true;
    failures = 0;
    void capture();
    timer = setInterval(() => void capture(), FRAME_INTERVAL_MS);
    timer.unref?.();
  };

  return {
    /** The harness asks for frames while a call preview is open, and stops the moment the last viewer leaves. */
    receive(_proc, message) {
      if (!message || message.type !== "openmausbot:screen-preview") return false;
      if (message.on === true) {
        log("[screen-preview] start");
        start();
      } else {
        log("[screen-preview] stop");
        stop();
      }
      return true;
    },
    stop,
  };
}
