export interface AppIdentity {
  displayName: string;
  shortName: string;
  subtitle: string;
  description: string;
  slug: string;
  serviceId: string;
  imageRepo: string;
  repoSlug: string;
  packageId: string;
  repoUrl?: string;
  pagesUrl?: string;
  releasesUrl?: string;
  changelogUrl?: string;
  version?: string;
  uriScheme?: string;
}

declare global {
  // Injected from repo-root app-identity.json by Vite define config
  var __APP_IDENTITY__: AppIdentity | undefined;
}

const DEFAULT_IDENTITY: AppIdentity = {
  displayName: "Cevlon",
  shortName: "Cevlon",
  subtitle: "Unified Smart Home, Media & AI Hub",
  description: "Unified Super-App Hub for Media, Live Radio, Smart Home, TV Remote, and AI.",
  slug: "cevlon",
  serviceId: "cevlon-hub",
  imageRepo: "ghcr.io/faserf/cevlon-hub",
  repoSlug: "FaserF/cevlon",
  packageId: "de.fabiseitz.launcher",
  repoUrl: "https://github.com/FaserF/cevlon",
  pagesUrl: "https://faserf.github.io/Cevlon/",
  releasesUrl: "https://github.com/FaserF/cevlon/releases",
  changelogUrl: "https://github.com/FaserF/cevlon/blob/main/CHANGELOG.md",
  version: "0.10.1-dev0",
  uriScheme: "cevlon",
};

export const APP_IDENTITY: AppIdentity =
  typeof globalThis.__APP_IDENTITY__ !== "undefined" ? globalThis.__APP_IDENTITY__ : DEFAULT_IDENTITY;
