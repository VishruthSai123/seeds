import { describe, expect, it, vi } from "vitest";

import { PASS, type RouteContext } from "./table.ts";
import { createTeamMapRoutes, type TeamMapDeps } from "./team-map.ts";

function setup(overrides: Partial<TeamMapDeps> = {}) {
  const deps: TeamMapDeps = {
    bots: () => [{ id: "a" }, { id: "b" }, { id: "hidden", hidden: true }],
    groups: () => [{ id: "dm", dm: true, memberIds: ["a", "b"], threadId: "t1", createdAt: 1 }],
    visibleFor: () => ({ bot: () => true, group: () => true }),
    lastRowAt: () => undefined,
    liveEdges: () => [
      { sourceBotId: "a", targetBotId: "b", state: "queued" },
      { sourceBotId: "b", targetBotId: "a", state: "running" },
      { sourceBotId: "a", targetBotId: "hidden", state: "running" },
    ],
    ...overrides,
  };
  const route = createTeamMapRoutes(deps);
  const call = async (path = "/api/team-map", method = "GET") => {
    const json = vi.fn();
    const out = await route({ path, method, auth: {}, res: {}, json } as unknown as RouteContext);
    return { out, answer: json.mock.calls[0] as [unknown, number, Record<string, unknown>] | undefined };
  };
  return { call };
}

describe("the team map", () => {
  it("projects visible collaborations and live links, and drops hidden bots", async () => {
    const { call } = setup();
    const { answer } = await call();
    expect(answer![1]).toBe(200);
    expect(answer![2]).toEqual({
      collaborations: [{ groupId: "dm", botIds: ["a", "b"], lastAt: 1 }],
      queued: [{ sourceBotId: "a", targetBotId: "b" }],
      running: [{ sourceBotId: "b", targetBotId: "a" }],
    });
  });

  it("uses the last row time when the store has one", async () => {
    const { call } = setup({ lastRowAt: () => 9 });
    expect((await call()).answer![2].collaborations).toEqual([{ groupId: "dm", botIds: ["a", "b"], lastAt: 9 }]);
  });

  it("leaves another method and path to the next handler", async () => {
    const { call } = setup();
    expect((await call("/api/team-map", "POST")).out).toBe(PASS);
    expect((await call("/api/team-map/other")).out).toBe(PASS);
  });
});
