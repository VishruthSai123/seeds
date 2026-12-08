// GET /api/team-map: ids, relationships, labels and timestamps only. Prompts and replies stay in their transcripts.
import type { RequestAuth } from "../request-auth.ts";
import { PASS, type RouteHandler } from "./table.ts";

export interface TeamMapDeps {
  bots(): ReadonlyArray<{ id: string; hidden?: boolean }>;
  groups(): ReadonlyArray<{ id: string; dm?: boolean; memberIds: string[]; threadId: string; createdAt: number }>;
  visibleFor(auth: RequestAuth): { bot(id: string): boolean; group(id: string): boolean };
  lastRowAt(threadId: string): number | null | undefined;
  liveEdges(): ReadonlyArray<{ sourceBotId: string; targetBotId: string; groupId?: string; state: string }>;
}

export function createTeamMapRoutes(deps: TeamMapDeps): RouteHandler {
  return async ({ auth, res, path, method, json }) => {
    if (method !== "GET" || path !== "/api/team-map") return PASS;
    const visible = deps.visibleFor(auth);
    const mapped = new Set(deps.bots().filter((bot) => !bot.hidden && visible.bot(bot.id)).map((bot) => bot.id));
    const collaborations = deps.groups()
      .filter((group) => group.dm === true && group.memberIds.length === 2 && group.memberIds.every((botId) => mapped.has(botId)))
      .map((group) => ({
        groupId: group.id,
        botIds: [group.memberIds[0], group.memberIds[1]] as [string, string],
        lastAt: deps.lastRowAt(group.threadId) ?? group.createdAt,
      }))
      .sort((a, b) => b.lastAt - a.lastAt);
    const handoffs = deps.liveEdges()
      .filter((edge) => mapped.has(edge.sourceBotId) && mapped.has(edge.targetBotId) && (!edge.groupId || visible.group(edge.groupId)));
    const links = (state: "queued" | "running") =>
      handoffs.flatMap(({ state: edgeState, ...link }) => edgeState === state ? [link] : []);
    return json(res, 200, { collaborations, queued: links("queued"), running: links("running") });
  };
}
