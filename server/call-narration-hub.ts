import { CallNarrationState, type CallActivity, type CallNarrationEvent } from "../shared/call-narration.ts";

export interface CallNarrationHubDeps {
  broadcast(event: CallNarrationEvent): void;
  now?: () => number;
  intervalMs?: number;
}

/**
 * One per-call state machine per thread. The timer only asks the pure state for
 * a line; it never invents one. A record exists only while a turn has shown a
 * real tool activity, and the first activity is what starts the spoken call.
 */
export function createCallNarrationHub({ broadcast, now = Date.now, intervalMs = 1_000 }: CallNarrationHubDeps) {
  const active = new Map<string, { state: CallNarrationState; timer: ReturnType<typeof setInterval> }>();

  const emit = (event: CallNarrationEvent): void => {
    try {
      broadcast(event);
    } catch {
      // A closed SSE client must not take the turn down.
    }
  };

  const tick = (threadId: string): void => {
    const call = active.get(threadId);
    if (!call) return;
    const event = call.state.tick(now());
    if (event) emit(event);
  };

  return {
    activity(input: CallActivity): void {
      let call = active.get(input.threadId);
      if (!call) {
        const state = new CallNarrationState(input.threadId, input.botId);
        const timer = setInterval(() => tick(input.threadId), intervalMs);
        timer.unref?.();
        call = { state, timer };
        active.set(input.threadId, call);
      }
      const event = call.state.activity(input);
      if (event) emit(event);
    },

    /** A card opened: drop the queued activity, keep the call alive for its answer. */
    pause(threadId: string): void {
      active.get(threadId)?.state.pause();
    },

    /** A tool completed; held briefly so the final answer can cancel it. */
    toolFinished(input: { threadId: string; at?: number; ok?: boolean; itemId?: string; messageId?: string }): void {
      const call = active.get(input.threadId);
      if (!call) return;
      call.state.finished({ ...input, at: input.at ?? now() });
    },

    /** The turn's terminal answer or completion: cancel pending progress and stop the timer. */
    end(threadId: string, at: number = now()): void {
      const call = active.get(threadId);
      if (!call) return;
      emit(call.state.end(at));
      clearInterval(call.timer);
      active.delete(threadId);
    },

    stop(threadId: string): void {
      const call = active.get(threadId);
      if (!call) return;
      clearInterval(call.timer);
      active.delete(threadId);
    },
  };
}
