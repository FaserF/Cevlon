#!/usr/bin/env node
/**
 * Builds the Installer PWA into installer-site/dist/
 * 1) Copies required scripts and assets
 * 2) Generates manifest.webmanifest
 * 3) Generates sw.js
 * 4) Generates rpi-imager-os-list.json
 */
import fs from "node:fs";
import path from "node:path";
import { execSync } from "node:child_process";

const __dirname = path.dirname(new URL("file://" + __filename).pathname);
const DIST_DIR = path.join(__dirname, "dist");
const TEMPLATE_DIR = path.join(__dirname, "templates");

function ensureDir(dir) {
  if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true });
}

function copyFile(src, dest) {
  if (fs.existsSync(src)) fs.copyFileSync(src, dest);
}

function generateManifest() {
  const manifest = {
    name: "Cevlon Installer",
    short_name: "Cevlon",
    description: "Install Cevlon on your device",
    start_url: "/",
    display: "standalone",
    background_color: "#ffffff",
    theme_color: "#1d4ed8",
    icons: [
      {
        src: "icons/icon-192x192.png",
        sizes: "192x192",
        type: "image/png"
      },
      {
        src: "icons/icon-512x512.png",
        sizes: "512x512",
        type: "image/png"
      }
    ],
    lang: "en"
  };
  const manifestContent = JSON.stringify(manifest, null, 2);
  fs.writeFileSync(path.join(DIST_DIR, "manifest.webmanifest"), manifestContent);
}

function generateServiceWorker() {
  const swContent = 
`/* Service Worker for Cevlon Installer */
const CACHE_NAME = 'cevlon-installer-v1';
const ASSETS_TO_CACHE = [
  '/',
  '/index.html',
  '/installer.css',
  '/installer.js',
  '/icons/icon-192x192.png',
  '/icons/icon-512x512.png',
  '/manifest.webmanifest',
  '/install-linux.sh',
  '/macos-opencore-dualboot.sh'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => {
        return cache.addAll(ASSETS_TO_CACHE);
      })
  );
});

self.addEventListener('fetch', (event) => {
  event.respondWith(
    caches.match(event.request)
      .then((response) => {
        return response || fetch(event.request);
      })
  );
});`;
  fs.writeFileSync(path.join(DIST_DIR, "sw.js"), swContent);
}

function generateRpiImagerOsList() {
  const rpiImagerOsList = {
    "Cevlon": {
      "name": "Cevlon",
      "url": "https://github.com/FaserF/cevlon/releases/download/v0.8.9/cevlon-x86_64.img.zst",
      "type": "img",
      "osType": "Linux",
      "version": "0.8.9"
    }
  };
  const osListContent = JSON.stringify(rpiImagerOsList, null, 2);
  fs.writeFileSync(path.join(DIST_DIR, "rpi-imager-os-list.json"), osListContent);
}

execSync("mkdir -p " + DIST_DIR);

// Copy install scripts
copyFile(path.join(__dirname, "install-linux.sh"), path.join(DIST_DIR, "install-linux.sh"));
copyFile(path.join(__dirname, "macos-opencore-dualboot.sh"), path.join(DIST_DIR, "macos-opencore-dualboot.sh"));

// Generate manifest, service worker, and RPi Imager OS list
generateManifest();
generateServiceWorker();
generateRpiImagerOsList();

console.log("Built Cevlon Installer PWA -> installer-site/dist/");