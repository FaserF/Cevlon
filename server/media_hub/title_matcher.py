# SPDX-License-Identifier: GPL-3.0-only
"""Clean-room fuzzy track matcher using Jaro-Winkler similarity, duration gate, and version tags."""

from __future__ import annotations

import re
from dataclasses import dataclass

MAX_DURATION_DELTA_SEC = 15.0
MIN_TITLE_SCORE = 0.82
MIN_ARTIST_SCORE = 0.65

VERSION_TAGS: tuple[str, ...] = (
    "live",
    "remix",
    "instrumental",
    "acoustic",
    "karaoke",
    "sped up",
    "slowed",
    "nightcore",
    "demo",
    "edit",
    "cover",
    "tribute",
    "acapella",
    "a capella",
    "8d",
    "reverb",
    "extended",
    "mashup",
)

_NOISE_EXACT_RE = re.compile(
    r"^(?:official )?(?:music )?(?:video|audio|lyrics?|visualizer|hd|4k|remaster(?:ed)?(?: \d{4})?|explicit|clean|radio edit|single version)$",
    re.IGNORECASE,
)
_TRAILING_VERSION_RE = re.compile(
    r"^(?:(?:\d{4} )?remaster(?:ed)?(?: \d{4})?|radio edit|single version|explicit|clean)$",
    re.IGNORECASE,
)
_NON_ALNUM_RE = re.compile(r"[^\w\s]+", re.UNICODE)
_WHITESPACE_RE = re.compile(r"\s+")
_ARTIST_JOINERS = frozenset({"and", "x", "feat", "feat.", "ft", "ft."})
_ARTIST_PUNCT_TRANS = str.maketrans({",": "\x00", ";": "\x00", "&": "\x00", "/": "\x00"})


def _is_noise_tag(inner: str) -> bool:
    if not inner:
        return False
    low = inner.lower()
    if low.startswith("feat"):
        rest = low[4:]
        if rest.startswith("."):
            rest = rest[1:]
        return len(rest) >= 2 and rest[0].isspace()
    if low.startswith("ft"):
        rest = low[2:]
        if rest.startswith("."):
            rest = rest[1:]
        return len(rest) >= 2 and rest[0].isspace()
    if inner[0].isspace() or inner[-1].isspace():
        return False
    return bool(_NOISE_EXACT_RE.fullmatch(_WHITESPACE_RE.sub(" ", low)))


def _strip_noise_parens(text: str) -> str:
    """Linear-time stack-based removal of parenthetical/bracketed noise tags."""
    if "(" not in text and "[" not in text:
        return text
    chars = list(text)
    skip_ranges: list[tuple[int, int]] = []
    stack: list[tuple[str, int]] = []
    for idx, ch in enumerate(chars):
        if ch in "([":
            stack.append((ch, idx))
        elif ch in ")]" and stack:
            expected = "(" if ch == ")" else "["
            if stack[-1][0] == expected:
                _, start = stack.pop()
                if _is_noise_tag(text[start + 1 : idx]):
                    skip_ranges.append((start, idx))
    if not skip_ranges:
        return text
    skip_ranges.sort()
    out: list[str] = []
    cursor = 0
    for start, end in skip_ranges:
        if start < cursor:
            continue
        out.append(text[cursor:start])
        out.append(" ")
        cursor = end + 1
    out.append(text[cursor:])
    return "".join(out)


def _strip_trailing_version_suffix(text: str) -> str:
    """Linear-time removal of trailing ' - <version>' suffixes without backtracking."""
    sep_idx = text.rfind("-")
    if sep_idx <= 0 or sep_idx >= len(text) - 1:
        return text
    before = text[:sep_idx]
    after = text[sep_idx + 1 :]
    if not before[-1].isspace() or not after[0].isspace() or after[-1].isspace():
        return text
    suffix = _WHITESPACE_RE.sub(" ", after.strip())
    if _TRAILING_VERSION_RE.fullmatch(suffix):
        return before.rstrip()
    return text


@dataclass(slots=True)
class TitleMatchVerdict:
    accepted: bool
    title_score: float
    artist_score: float
    duration_delta_sec: float | None
    reason: str


def normalize(raw: str) -> str:
    stripped = _strip_noise_parens((raw or "").strip()).strip()
    stripped = _strip_trailing_version_suffix(stripped).lower()
    cleaned = _NON_ALNUM_RE.sub(" ", stripped)
    return _WHITESPACE_RE.sub(" ", cleaned).strip()


def title_segments(raw: str) -> list[str]:
    collapsed = " ".join((raw or "").split())
    parts = [normalize(p) for p in re.split(r" [-|] ", collapsed)]
    full = normalize(raw)
    seen: list[str] = []
    for seg in [full, *parts]:
        if seg and seg not in seen:
            seen.append(seg)
    return seen


def split_artists(raw: str) -> list[str]:
    seen: list[str] = []
    text = raw or ""
    for seg in text.translate(_ARTIST_PUNCT_TRANS).split("\x00"):
        words = seg.split()
        has_trailing_ws = bool(seg) and seg[-1].isspace()
        current: list[str] = []
        for idx, word in enumerate(words):
            if word.lower() in _ARTIST_JOINERS and current and (idx < len(words) - 1 or has_trailing_ws):
                norm = normalize(" ".join(current))
                if norm and norm not in seen:
                    seen.append(norm)
                current = []
            else:
                current.append(word)
        if current:
            norm = normalize(" ".join(current))
            if norm and norm not in seen:
                seen.append(norm)
    return seen


def detect_version_tags(raw: str) -> set[str]:
    low = (raw or "").lower()
    found: set[str] = set()
    for tag in VERSION_TAGS:
        if re.search(rf"\b{re.escape(tag)}\b", low):
            found.add(tag)
    return found


def uploader_has_version_mismatch(target_artist: str, candidate_uploader: str) -> bool:
    """Return True if candidate uploader injects a version tag absent from the target artist name."""
    target_tags = detect_version_tags(target_artist)
    uploader_tags = detect_version_tags(candidate_uploader)
    return bool(uploader_tags - target_tags)


def jaro_winkler(s1: str, s2: str) -> float:
    if s1 == s2:
        return 1.0
    if not s1 or not s2:
        return 0.0
    max_dist = max(0, max(len(s1), len(s2)) // 2 - 1)
    s1_matches = [False] * len(s1)
    s2_matches = [False] * len(s2)
    matches = 0
    for i, ch in enumerate(s1):
        start = max(0, i - max_dist)
        end = min(i + max_dist + 1, len(s2))
        for j in range(start, end):
            if not s2_matches[j] and ch == s2[j]:
                s1_matches[i] = True
                s2_matches[j] = True
                matches += 1
                break
    if matches == 0:
        return 0.0
    transpositions = 0
    k = 0
    for i in range(len(s1)):
        if not s1_matches[i]:
            continue
        while not s2_matches[k]:
            k += 1
        if s1[i] != s2[k]:
            transpositions += 1
        k += 1
    m = float(matches)
    jaro = (m / len(s1) + m / len(s2) + (m - transpositions / 2.0) / m) / 3.0
    prefix = 0
    for i in range(min(4, len(s1), len(s2))):
        if s1[i] == s2[i]:
            prefix += 1
        else:
            break
    return jaro + prefix * 0.1 * (1.0 - jaro)


def evaluate(
    target_title: str,
    target_artist: str,
    target_duration_sec: float | None,
    candidate_title: str,
    candidate_artist: str,
    candidate_duration_sec: float | None,
) -> TitleMatchVerdict:
    t_segs = title_segments(target_title)
    c_segs = title_segments(candidate_title)
    best_title = max((jaro_winkler(ts, cs) for ts in t_segs for cs in c_segs), default=0.0)

    t_artists = split_artists(target_artist)
    c_artists = split_artists(candidate_artist)
    best_artist = max((jaro_winkler(ta, ca) for ta in t_artists for ca in c_artists), default=0.0)

    delta: float | None = None
    if target_duration_sec and candidate_duration_sec and target_duration_sec > 0 and candidate_duration_sec > 0:
        delta = abs(float(target_duration_sec) - float(candidate_duration_sec))
        if delta > MAX_DURATION_DELTA_SEC:
            return TitleMatchVerdict(False, best_title, best_artist, delta, "duration_mismatch")

    if detect_version_tags(target_title) != detect_version_tags(candidate_title):
        return TitleMatchVerdict(False, best_title, best_artist, delta, "version_tag_mismatch")

    if best_title < MIN_TITLE_SCORE:
        return TitleMatchVerdict(False, best_title, best_artist, delta, "title_too_distant")
    if t_artists and best_artist < MIN_ARTIST_SCORE:
        return TitleMatchVerdict(False, best_title, best_artist, delta, "artist_too_distant")

    return TitleMatchVerdict(True, best_title, best_artist, delta, "matched")
