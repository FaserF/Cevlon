// SPDX-License-Identifier: GPL-3.0-only
/**
 * TV Studio types and API client for Cevlon Hub.
 * Defines channel types, default built-in channels, and API functions for TV Studio PWA.
 */
import { apiFetch } from "../../lib/api";

export type CardSize = "S" | "M" | "L";

export interface TVChannel {
  id: string;
  title: string;
  visible: boolean;
  size: CardSize;
  maxItems: number;
  layout: "row" | "grid";
  order: number;
}

export interface TVPinnedApp {
  id: string;
  name: string;
  icon: string;
  pinned: boolean;
  order: number;
}

export interface TVAppearance {
  theme: "light" | "dark";
  contrast: number;
  brightness: number;
  compactTiles: boolean;
  largeText: boolean;
  oled: boolean;
}

export interface TVWallpaper {
  mode: "solid" | "carousel" | "custom";
  interval: number;
  sources: string[];
}

export interface TVDevice {
  device_id: string;
  name: string;
  online: boolean;
  channels: TVChannel[];
  pinned_apps: TVPinnedApp[];
  installed_apps: TVPinnedApp[];
  wallpaper: TVWallpaper | null;
  appearance: TVAppearance;
  updated_at: string;
}

export const DEFAULT_CHANNELS: TVChannel[] = [
  { id: "hero_carousel", title: "Hero Carousel", visible: true, size: "L", maxItems: 5, layout: "row", order: 0 },
  { id: "your_apps", title: "Your Apps", visible: true, size: "M", maxItems: 10, layout: "row", order: 1 },
  { id: "continue_watching", title: "Continue Watching", visible: true, size: "M", maxItems: 12, layout: "row", order: 2 },
  { id: "smart_feed", title: "Smart Feed", visible: true, size: "M", maxItems: 15, layout: "row", order: 3 },
  { id: "jellyfin_recs", title: "Jellyfin Recommendations", visible: true, size: "M", maxItems: 10, layout: "row", order: 4 },
  { id: "seerr_trending", title: "Seerr Trending", visible: true, size: "M", maxItems: 10, layout: "row", order: 5 },
  { id: "music_continue", title: "Music Continue", visible: true, size: "M", maxItems: 8, layout: "row", order: 6 },
  { id: "tv_inputs", title: "TV Inputs", visible: true, size: "S", maxItems: 6, layout: "row", order: 7 },
];

export const DEFAULT_APPEARANCE: TVAppearance = {
  theme: "light",
  contrast: 100,
  brightness: 50,
  compactTiles: false,
  largeText: false,
  oled: false,
};

export const DEFAULT_WALLPAPER: TVWallpaper = {
  mode: "carousel",
  interval: 30,
  sources: [],
};

export function reorderChannels(channels: TVChannel[], fromIndex: number, toIndex: number): TVChannel[] {
  const result = [...channels];
  const [moved] = result.splice(fromIndex, 1);
  result.splice(toIndex, 0, moved);
  return result.map((ch, idx) => ({ ...ch, order: idx }));
}

export function toggleChannelVisibility(channels: TVChannel[], channelId: string): TVChannel[] {
  return channels.map((ch) => (ch.id === channelId ? { ...ch, visible: !ch.visible } : ch));
}

export function updateChannelTitle(channels: TVChannel[], channelId: string, title: string): TVChannel[] {
  return channels.map((ch) => (ch.id === channelId ? { ...ch, title } : ch));
}

export function updateChannelSize(channels: TVChannel[], channelId: string, size: CardSize): TVChannel[] {
  return channels.map((ch) => (ch.id === channelId ? { ...ch, size } : ch));
}

export function updateChannelMaxItems(channels: TVChannel[], channelId: string, maxItems: number): TVChannel[] {
  return channels.map((ch) => (ch.id === channelId ? { ...ch, maxItems } : ch));
}

export function updateChannelLayout(channels: TVChannel[], channelId: string, layout: "row" | "grid"): TVChannel[] {
  return channels.map((ch) => (ch.id === channelId ? { ...ch, layout } : ch));
}

export function reorderPinnedApps(apps: TVPinnedApp[], fromIndex: number, toIndex: number): TVPinnedApp[] {
  const result = [...apps];
  const [moved] = result.splice(fromIndex, 1);
  result.splice(toIndex, 0, moved);
  return result.map((app, idx) => ({ ...app, order: idx }));
}

export function togglePinnedApp(apps: TVPinnedApp[], appId: string): TVPinnedApp[] {
  return apps.map((app) => (app.id === appId ? { ...app, pinned: !app.pinned } : app));
}

export function updateAppearance(appearance: TVAppearance, updates: Partial<TVAppearance>): TVAppearance {
  return { ...appearance, ...updates };
}

export function updateWallpaper(wallpaper: TVWallpaper, updates: Partial<TVWallpaper>): TVWallpaper {
  return { ...wallpaper, ...updates };
}

// API client functions
const API_BASE = "/api/v1/tv-studio";

export async function fetchDevices(): Promise<{ devices: TVDevice[] }> {
  const res = await apiFetch(`${API_BASE}/devices`);
  if (!res.ok) throw new Error(`Failed to fetch devices: ${res.statusText}`);
  return res.json();
}

export async function fetchDeviceState(deviceId: string): Promise<TVDevice> {
  const res = await apiFetch(`${API_BASE}/${deviceId}/state`);
  if (!res.ok) throw new Error(`Failed to fetch device state: ${res.statusText}`);
  return res.json();
}

export async function applyDeviceUpdates(
  deviceId: string,
  updates: Partial<Omit<TVDevice, "device_id" | "updated_at">>
): Promise<{ ok: boolean; pushed_live: boolean; saved: boolean }> {
  const res = await apiFetch(`${API_BASE}/${deviceId}/apply`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(updates),
  });
  if (!res.ok) throw new Error(`Failed to apply updates: ${res.statusText}`);
  return res.json();
}

export async function captureDeviceScreenshot(deviceId: string): Promise<{ url: string }> {
  const res = await apiFetch(`${API_BASE}/${deviceId}/screenshot`);
  if (!res.ok) throw new Error(`Failed to capture screenshot: ${res.statusText}`);
  const blob = await res.blob();
  return { url: URL.createObjectURL(blob) };
}
