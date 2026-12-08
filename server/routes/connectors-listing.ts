import type { AppConfig } from "../config.ts";
import type * as Composio from "../composio.ts";
import { PASS, type RouteHandler } from "./table.ts";

export interface ConnectorListingDeps {
  cfg(): AppConfig;
  composio: Pick<typeof Composio, "listToolkits" | "configured" | "connectionMode" | "connectorSetup" | "connectorAvailability" | "sharedConnectedInventory" | "listConnectorTools" | "connectionStatus" | "CURATED_SLUGS">;
  /** The desktop app or a Cloud home: a host the managed service comes with. */
  managedHost: boolean;
  /** The apps this computer runs itself, beside the managed catalog. */
  nativeTools?(): Record<string, unknown>;
  /** A connect card still open for one of these apps can settle. */
  settle?(services: Record<string, { connected?: boolean; accounts?: ReadonlyArray<{ alias?: string; status: string }> } | undefined>): void;
}

export function createConnectorListingRoutes(deps: ConnectorListingDeps): RouteHandler {
  const { composio } = deps;
  return async ({ req, res, path, method, url, json }) => {
    if (method !== "GET") return PASS;
    if (path === "/api/connectors/tools") {
      const cfg = deps.cfg();
      const availability = composio.connectorAvailability(cfg);
      const nativeTools = deps.nativeTools?.() ?? {};
      if (availability !== "configured") {
        return json(res, 200, { configured: Object.keys(nativeTools).length > 0, services: nativeTools });
      }
      try {
        return json(res, 200, { configured: true, services: { ...await composio.listConnectorTools(cfg), ...nativeTools } });
      } catch (e) {
        return json(res, 502, { configured: true, services: {}, error: e instanceof Error ? e.message : String(e) });
      }
    }
    if (path === "/api/connectors") {
      const cfg = deps.cfg();
      const services = (url.searchParams.get("services") ?? "").split(",").filter(Boolean);
      const availability = composio.connectorAvailability(cfg);
      if (availability !== "configured") {
        return json(res, 200, {
          configured: false,
          credentialStore: availability === "unreadable" ? "unavailable" : "ok",
          services: {},
        });
      }
      const status = await composio.connectionStatus(cfg, services.length ? services : composio.CURATED_SLUGS);
      if (services.length) deps.settle?.(status);
      return json(res, 200, { configured: true, services: status });
    }
    if (path === "/api/connectors/catalog") {
      const cfg = deps.cfg();
      const { cards, source, pagination } = await composio.listToolkits(cfg);
      return json(res, 200, {
        configured: composio.configured(cfg),
        mode: composio.connectionMode(cfg),
        setup: composio.connectorSetup(cfg, deps.managedHost),
        source,
        cards,
        ...(pagination ? { pagination } : {}),
      });
    }
    if (path === "/api/connectors/connected") {
      const cfg = deps.cfg();
      const availability = composio.connectorAvailability(cfg);
      if (availability !== "configured") {
        return json(res, 200, {
          configured: false,
          credentialStore: availability === "unreadable" ? "unavailable" : "ok",
          services: {},
        });
      }
      // The page's Refresh asks with no-cache; every other reader shares one read.
      const inventory = await composio.sharedConnectedInventory(cfg, { fresh: req.headers["cache-control"] === "no-cache" });
      return json(res, 200, {
        configured: true,
        credentialStore: "ok",
        inventoryComplete: inventory.complete,
        services: inventory.services,
      });
    }
    return PASS;
  };
}
