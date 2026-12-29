// SPDX-License-Identifier: GPL-3.0-only

/**
 * Returns a normalized http/https URL string, or null if invalid or using an unsafe scheme
 * (e.g. `javascript:`, `data:`, `vbscript:`).
 */
export function sanitizeHttpUrl(
  raw: string | null | undefined,
  options?: { preserveRelative?: boolean },
): string | null {
  if (typeof raw !== "string") return null;
  const trimmed = raw.trim();
  if (!trimmed) return null;
  if (options?.preserveRelative) {
    if (trimmed.startsWith("/") && !trimmed.startsWith("//")) return trimmed;
    try {
      const parsed = new URL(trimmed);
      if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
      return parsed.toString();
    } catch {
      return null;
    }
  }
  try {
    const base = typeof window !== "undefined" ? window.location.href : "https://example.invalid/";
    const parsed = new URL(trimmed, base);
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
    return parsed.href;
  } catch {
    return null;
  }
}

export function safeExternalLinkProps(raw: string | null | undefined): {
  href: string;
  target: "_blank";
  rel: "noopener noreferrer";
} | null {
  const safe = sanitizeHttpUrl(raw);
  if (!safe) return null;
  return { href: safe, target: "_blank", rel: "noopener noreferrer" };
}
