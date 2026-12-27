#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
/**
 * Builds the zero-dependency Cevlon Web Installer PWA into installer-site/dist/.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const DIST_DIR = path.join(__dirname, "dist");
const TEMPLATE_TVOS = path.resolve(ROOT, "..", "repo-template", "linux-tvos");

fs.rmSync(DIST_DIR, { recursive: true, force: true });
fs.mkdirSync(DIST_DIR, { recursive: true });

for (const name of ["index.html", "installer.css", "installer.js"]) {
  const src = path.join(__dirname, name);
  if (!fs.existsSync(src)) throw new Error(`Missing installer-site asset: ${name}`);
  fs.copyFileSync(src, path.join(DIST_DIR, name));
}

const scriptPairs = [
  [path.join(TEMPLATE_TVOS, "packaging", "install-linux.sh"), "install-linux.sh"],
  [path.join(TEMPLATE_TVOS, "image", "macos-opencore-dualboot.sh"), "macos-opencore-dualboot.sh"],
];
for (const [src, destName] of scriptPairs) {
  const dst = path.join(DIST_DIR, destName);
  if (fs.existsSync(src)) {
    fs.copyFileSync(src, dst);
    fs.chmodSync(dst, 0o755);
  }
}

const manifest = {
  name: "Cevlon TV OS Installer",
  short_name: "Cevlon Setup",
  description: "Guided installer for iMac12,2 OpenCore dual-boot, Universal x86_64 TV OS, Debian/Ubuntu .deb, HA add-on, Windows TV Mode & Switch.",
  start_url: "./",
  display: "standalone",
  background_color: "#070a0f",
  theme_color: "#38bdf8",
  lang: "en",
};
fs.writeFileSync(path.join(DIST_DIR, "manifest.webmanifest"), `${JSON.stringify(manifest, null, 2)}\n`, "utf-8");

const sw = `const CACHE_NAME = "cevlon-installer-v1";
const ASSETS = ["./", "./index.html", "./installer.css", "./installer.js", "./manifest.webmanifest"];
self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE_NAME).then((c) => c.addAll(ASSETS)));
});
self.addEventListener("fetch", (e) => {
  e.respondWith(caches.match(e.request).then((r) => r || fetch(e.request)));
});
`;
fs.writeFileSync(path.join(DIST_DIR, "sw.js"), sw, "utf-8");

const imager = {
  os_list: [
    {
      name: "Cevlon TV OS (x86_64 UEFI)",
      description: "Minimal Debian 13 TV OS with 1:1 Google TV Launcher, OpenCore iMac12,2 & PC auto-detect, BlueZ, PipeWire & OTA.",
      url: "https://github.com/FaserF/cevlon/releases/latest",
      devices: ["x86_64"],
    },
  ],
};
fs.writeFileSync(path.join(DIST_DIR, "rpi-imager-os-list.json"), `${JSON.stringify(imager, null, 2)}\n`, "utf-8");

console.log(`Built Cevlon Installer PWA -> ${path.relative(ROOT, DIST_DIR)}/`);
