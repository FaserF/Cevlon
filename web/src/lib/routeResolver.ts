// SPDX-License-Identifier: GPL-3.0-only
export type AppRouteId =
  | "home"
  | "media"
  | "apps"
  | "antigravity"
  | "plugins"
  | "smarthome"
  | "routines"
  | "notifications"
  | "hermes"
  | "comms"
  | "switchcraft"
  | "nexscore"
  | "settings"
  | "about";
export type MediaSuiteTab =
  | "discover"
  | "cinema"
  | "video"
  | "streaming"
  | "live_offline"
  | "search"
  | "library"
  | "radio"
  | "vault";
export type ShellMode = "music" | "hub";

import {
  mapSubAppMediaTab,
  resolveSubAppContext,
  type ResolvedSubAppContext,
} from "./subAppBridge";

export interface InitialShellContext {
  initialRoute: AppRouteId;
  initialMediaTab: MediaSuiteTab;
  mode: ShellMode;
  subAppContext?: ResolvedSubAppContext;
  shareTarget?: { title?: string; text?: string; url?: string } | null;
  linkToken?: string | null;
}

export interface LocationLike {
  hostname?: string;
  pathname?: string;
  search?: string;
  hash?: string;
}

const ALL_ROUTES: ReadonlySet<string> = new Set([
  "home",
  "media",
  "apps",
  "antigravity",
  "plugins",
  "smarthome",
  "routines",
  "notifications",
  "hermes",
  "comms",
  "switchcraft",
  "nexscore",
  "settings",
  "about",
]);

const MEDIA_TABS: ReadonlySet<string> = new Set([
  "discover",
  "cinema",
  "video",
  "streaming",
  "live_offline",
  "search",
  "library",
  "radio",
  "vault",
]);

export function parseHashRoute(hashRaw: string): {
  route: AppRouteId | null;
  mediaTab: MediaSuiteTab | null;
  linkToken: string | null;
} {
  const clean = (hashRaw || "").replace(/^#\/?/, "").trim();
  if (!clean) return { route: null, mediaTab: null, linkToken: null };
  if (clean.startsWith("link=")) {
    return { route: "apps", mediaTab: null, linkToken: clean.slice(5) || null };
  }
  if (clean.startsWith("tgWebAppData=")) {
    return { route: null, mediaTab: null, linkToken: null };
  }
  const [rawSegment, queryPart] = clean.split("?");
  const segment = rawSegment.split("/")[0].toLowerCase();
  const hashParams = new URLSearchParams(queryPart ?? "");
  const tabQ = hashParams.get("tab")?.toLowerCase() ?? "";
  const explicitTab = MEDIA_TABS.has(tabQ) ? (tabQ as MediaSuiteTab) : null;

  if (segment === "cinema" || segment === "radio" || segment === "video") {
    return { route: "media", mediaTab: segment, linkToken: null };
  }
  if (ALL_ROUTES.has(segment)) {
    return { route: segment as AppRouteId, mediaTab: explicitTab, linkToken: null };
  }
  return { route: null, mediaTab: explicitTab, linkToken: null };
}

export function formatRouteHash(route: AppRouteId, mediaTab?: MediaSuiteTab): string {
  if (route === "home") return "";
  if (route === "media" && mediaTab && mediaTab !== "discover") {
    return `#${mediaTab === "cinema" || mediaTab === "radio" || mediaTab === "video" ? mediaTab : `media?tab=${mediaTab}`}`;
  }
  return `#${route}`;
}

/**
 * Resolves the initial shell route and mode from Sub-App context (`window.__FASERF_SUBAPP__`,
 * `?subapp=`, configured wildcard/explicit domains) plus generic hostname/path/query/hash heuristics.
 * Preserves Home Assistant Ingress prefixes (`/api/hassio_ingress/...`) without mutating them.
 */
export function resolveInitialShellContext(loc?: LocationLike): InitialShellContext {
  const source: LocationLike = loc ?? (typeof window !== "undefined" ? window.location : {});
  const hostname = (source.hostname ?? "").toLowerCase();
  const pathname = (source.pathname ?? "").toLowerCase();
  const params = new URLSearchParams(source.search ?? "");

  const modeParam = params.get("mode")?.toLowerCase();
  const viewParam = params.get("view")?.toLowerCase();
  const tabParam = params.get("tab")?.toLowerCase() ?? "";
  const explicitMediaTab = MEDIA_TABS.has(tabParam) ? (tabParam as MediaSuiteTab) : null;

  const shareTitle = params.get("share_title") ?? undefined;
  const shareText = params.get("share_text") ?? undefined;
  const shareUrl = params.get("share_url") ?? undefined;
  const shareTarget = shareTitle || shareText || shareUrl ? { title: shareTitle, text: shareText, url: shareUrl } : null;

  const parsedHash = parseHashRoute(source.hash ?? "");

  const subAppContext = resolveSubAppContext({
    hostname: source.hostname,
    pathname: source.pathname,
    search: source.search,
  });

  const extras = {
    ...(shareTarget ? { shareTarget } : {}),
    ...(parsedHash.linkToken ? { linkToken: parsedHash.linkToken } : {}),
  };

  if (subAppContext.isSubApp && subAppContext.subApp) {
    const spec = subAppContext.subApp;
    const isMedia = spec.webRoute === "media";
    return {
      initialRoute: spec.webRoute,
      initialMediaTab: explicitMediaTab ?? parsedHash.mediaTab ?? mapSubAppMediaTab(spec) ?? "discover",
      mode: isMedia ? "music" : "hub",
      subAppContext,
      ...extras,
    };
  }

  const initialMediaTab: MediaSuiteTab = explicitMediaTab ?? parsedHash.mediaTab ?? "discover";

  if (parsedHash.route) {
    return {
      initialRoute: parsedHash.route,
      initialMediaTab,
      mode: parsedHash.route === "media" ? "music" : "hub",
      ...extras,
    };
  }

  if (shareTarget) {
    return {
      initialRoute: "hermes",
      initialMediaTab,
      mode: "hub",
      shareTarget,
    };
  }

  const isAboutPath = /^\/about(\/|$)/.test(pathname) || pathname.endsWith("/about");
  if (isAboutPath || viewParam === "about") {
    return { initialRoute: "about", initialMediaTab, mode: "hub", ...extras };
  }

  if (viewParam && ALL_ROUTES.has(viewParam)) {
    return {
      initialRoute: viewParam as AppRouteId,
      initialMediaTab,
      mode: viewParam === "media" ? "music" : "hub",
      ...extras,
    };
  }

  const isMusicHost = hostname.startsWith("music.") || hostname.startsWith("media.");
  const isMediaPath = /^\/media(\/|$)/.test(pathname) || pathname.endsWith("/media");
  const isMusicQuery = modeParam === "music" || viewParam === "media";

  if (isMusicHost || isMediaPath || isMusicQuery) {
    return { initialRoute: "media", initialMediaTab, mode: "music", ...extras };
  }

  return { initialRoute: "home", initialMediaTab, mode: "hub", ...extras };
}
