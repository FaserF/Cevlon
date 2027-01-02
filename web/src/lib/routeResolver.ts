// SPDX-License-Identifier: GPL-3.0-only
export type AppRouteId =
  | "home"
  | "media"
  | "apps"
  | "antigravity"
  | "scrum"
  | "plugins"
  | "updates"
  | "smarthome"
  | "routines"
  | "notifications"
  | "hermes"
  | "comms"
  | "switchcraft"
  | "nexscore"
  | "settings"
  | "about"
  | "tv_studio";
export type MediaSuiteTab =
  | "discover"
  | "cinema"
  | "video"
  | "streaming"
  | "live_offline"
  | "samples"
  | "podcasts"
  | "search"
  | "library"
  | "radio"
  | "accounts"
  | "vault"
  | "tv_studio";
export type ShellMode = "music" | "hub";

import {
  mapSubAppMediaTab,
  resolveSubAppContext,
  type ResolvedSubAppContext,
} from "./subAppBridge";

export interface InitialShellContext {
  initialRoute: AppRouteId;
  initialMediaTab: MediaSuiteTab;
  initialSubAppTab?: string | null;
  mode: ShellMode;
  subAppContext?: ResolvedSubAppContext;
  initialPluginSlug?: string | null;
  initialStoreTab?: string | null;
  initialInstallRepoUrl?: string | null;
  shareTarget?: { title?: string; text?: string; url?: string } | null;
  linkToken?: string | null;
  musicDeepLink?: string | null;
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
  "scrum",
  "plugins",
  "updates",
  "smarthome",
  "routines",
  "notifications",
  "hermes",
  "comms",
  "switchcraft",
  "nexscore",
  "settings",
  "about",
  "tv_studio",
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
  "accounts",
  "vault",
  "samples",
  "podcasts",
  "tv_studio",
]);

function parseProtocolOrHashDeepLink(rawHash: string, params: URLSearchParams): {
  route?: AppRouteId;
  pluginSlug?: string | null;
  storeTab?: string | null;
  installRepoUrl?: string | null;
} | null {
  const h = rawHash.replace(/^#/, "");
  const pluginQuery = params.get("plugin") || params.get("slug");
  const installQuery = params.get("install_repo");
  if (h.startsWith("link=")) {
    const decoded = decodeURIComponent(h.slice(5)).trim();
    const cleaned = decoded.replace(/^(?:web\+smarthome|faserf-app|cevlon|smarthome-launcher):\/\//i, "");
    const [pathPart, qsPart = ""] = cleaned.split("?");
    const segs = pathPart.split("/").filter(Boolean).map((s) => s.toLowerCase());
    const innerParams = new URLSearchParams(qsPart);
    const host = segs[0] ?? "";
    if (host === "store" || host === "plugins" || host === "plugin_store") {
      const installRepo =
        innerParams.get("install_repo") ||
        (segs[1] === "install-repo" ? innerParams.get("url") || innerParams.get("repo") : null);
      if (installRepo) return { route: "plugins", installRepoUrl: installRepo, storeTab: "github" };
      const slug = innerParams.get("plugin") || innerParams.get("slug")
        || ((segs[1] === "plugin" || segs[1] === "plugins") ? segs[2] : null);
      const tab = innerParams.get("tab") || (segs[1] === "audio" ? "audio" : null);
      return { route: "plugins", pluginSlug: slug ?? null, storeTab: tab };
    }
    if (ALL_ROUTES.has(host)) {
      return { route: host as AppRouteId };
    }
  }
  const [hashPath, hashQs = ""] = h.split("?");
  const hashParams = new URLSearchParams(hashQs);
  const normPath = hashPath.replace(/^\/+/, "").toLowerCase();
  if (normPath === "plugins" || normPath === "store" || normPath.startsWith("store/plugin/") || normPath.startsWith("plugins/")) {
    const installRepo = hashParams.get("install_repo") || installQuery;
    if (installRepo) return { route: "plugins", installRepoUrl: installRepo, storeTab: "github" };
    const segs = normPath.split("/").filter(Boolean);
    const slug = hashParams.get("plugin") || hashParams.get("slug") || pluginQuery
      || ((segs[1] === "plugin" || segs[1] === "plugins") ? segs[2] : (segs[0] === "plugins" && segs[1] ? segs[1] : null));
    const tab = hashParams.get("tab") || params.get("tab");
    return { route: "plugins", pluginSlug: slug ?? null, storeTab: tab };
  }
  if (ALL_ROUTES.has(normPath)) {
    return { route: normPath as AppRouteId, pluginSlug: pluginQuery ?? null };
  }
  if (installQuery) return { route: "plugins", installRepoUrl: installQuery, storeTab: "github" };
  if (pluginQuery) {
    return { route: "plugins", pluginSlug: pluginQuery };
  }
  return null;
}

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

export function extractScrumIssueKeyFromHash(hashRaw: string): string | null {
  const match = (hashRaw || "").match(/^#\/?scrum\/([^?#]+)/i);
  if (!match) return null;
  try {
    const decoded = decodeURIComponent(match[1]).replace(/\/+$/, "").trim();
    return /^[A-Za-z0-9_-]+$/.test(decoded) ? decoded : null;
  } catch {
    return null;
  }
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
  const viewParam = (params.get("route") ?? params.get("view"))?.toLowerCase();
  const tabParam = params.get("tab")?.toLowerCase() ?? "";
  const explicitMediaTab = MEDIA_TABS.has(tabParam) ? (tabParam as MediaSuiteTab) : null;

  const shareTitle = params.get("share_title") ?? undefined;
  const shareText = params.get("share_text") ?? undefined;
  const shareUrl = params.get("share_url") ?? undefined;
  const shareTarget = shareTitle || shareText || shareUrl ? { title: shareTitle, text: shareText, url: shareUrl } : null;
  const musicDeepLink = params.get("deeplink")?.trim() || null;

  const parsedHash = parseHashRoute(source.hash ?? "");

  const subAppContext = resolveSubAppContext({
    hostname: source.hostname,
    pathname: source.pathname,
    search: source.search,
  });

  const extras = {
    ...(shareTarget ? { shareTarget } : {}),
    ...(parsedHash.linkToken ? { linkToken: parsedHash.linkToken } : {}),
    ...(musicDeepLink ? { musicDeepLink } : {}),
  };

  if (subAppContext.isSubApp && subAppContext.subApp) {
    const spec = subAppContext.subApp;
    const isMedia = spec.webRoute === "media";
    const subAppTab = !isMedia ? (tabParam || spec.webTab || null) : null;
    return {
      initialRoute: spec.webRoute,
      initialMediaTab: explicitMediaTab ?? parsedHash.mediaTab ?? mapSubAppMediaTab(spec) ?? "discover",
      ...(subAppTab ? { initialSubAppTab: subAppTab } : {}),
      mode: isMedia ? "music" : "hub",
      subAppContext,
      ...extras,
    };
  }

  const initialMediaTab: MediaSuiteTab = explicitMediaTab ?? parsedHash.mediaTab ?? "discover";

  const deepLink = parseProtocolOrHashDeepLink(source.hash ?? "", params);
  if (deepLink?.route) {
    return {
      initialRoute: deepLink.route,
      initialMediaTab,
      mode: deepLink.route === "media" ? "music" : "hub",
      ...(deepLink.pluginSlug ? { initialPluginSlug: deepLink.pluginSlug } : {}),
      ...(deepLink.storeTab ? { initialStoreTab: deepLink.storeTab } : {}),
      ...(deepLink.installRepoUrl ? { initialInstallRepoUrl: deepLink.installRepoUrl } : {}),
      ...extras,
    };
  }

  if (parsedHash.route) {
    const deepLink = parseProtocolOrHashDeepLink(source.hash ?? "", params);
    return {
      initialRoute: parsedHash.route,
      initialMediaTab,
      mode: parsedHash.route === "media" ? "music" : "hub",
      ...(deepLink?.pluginSlug ? { initialPluginSlug: deepLink.pluginSlug } : {}),
      ...(deepLink?.storeTab ? { initialStoreTab: deepLink.storeTab } : {}),
      ...extras,
    };
  }

  if (musicDeepLink) {
    return { initialRoute: "media", initialMediaTab, mode: "music", ...extras };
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

  // Direct pathname routing (preserves HA Ingress prefixes /api/hassio_ingress/<token>/<route>)
  const pathSegs = pathname.split("/").filter(Boolean);
  const directSeg =
    pathSegs[0] === "api" && pathSegs[1] === "hassio_ingress"
      ? (pathSegs[3] ?? "")
      : (pathSegs[0] ?? "");
  if (directSeg === "overview") {
    return { initialRoute: "home", initialMediaTab, mode: "hub", ...extras };
  }
  if (directSeg === "music") {
    return { initialRoute: "media", initialMediaTab: explicitMediaTab ?? parsedHash.mediaTab ?? "discover", mode: "music", ...extras };
  }
  if (directSeg === "cinema" || directSeg === "video" || directSeg === "radio") {
    return { initialRoute: "media", initialMediaTab: explicitMediaTab ?? parsedHash.mediaTab ?? directSeg, mode: "music", ...extras };
  }
  if (directSeg === "shorts") {
    return { initialRoute: "media", initialMediaTab: explicitMediaTab ?? parsedHash.mediaTab ?? "video", mode: "music", ...extras };
  }
  if (directSeg === "wellbeing") {
    return { initialRoute: "settings", initialMediaTab, mode: "hub", ...extras };
  }
  if (ALL_ROUTES.has(directSeg)) {
    return {
      initialRoute: directSeg as AppRouteId,
      initialMediaTab,
      mode: directSeg === "media" ? "music" : "hub",
      ...extras,
    };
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
