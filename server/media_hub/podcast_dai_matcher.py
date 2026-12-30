# SPDX-License-Identifier: GPL-3.0-only
"""Offset-independent sliding-window SHA-256 cross-episode podcast DAI ad detector."""

from __future__ import annotations

import hashlib
from dataclasses import dataclass


@dataclass(frozen=True)
class AdSpan:
    start_byte: int
    end_byte: int
    frame_count: int


def hash_fixed_chunks(data: bytes, chunk_size: int = 2048) -> list[str]:
    """Hash fixed-size byte chunks of an audio stream."""
    if chunk_size <= 0 or not data:
        return []
    out: list[str] = []
    for offset in range(0, len(data) - chunk_size + 1, chunk_size):
        out.append(hashlib.sha256(data[offset : offset + chunk_size]).hexdigest()[:16])
    return out


def _window_hashes(data: bytes, window_size: int, step: int) -> list[tuple[int, str]]:
    if window_size <= 0 or step <= 0 or len(data) < window_size:
        return []
    return [
        (offset, hashlib.sha256(data[offset : offset + window_size]).hexdigest()[:16])
        for offset in range(0, len(data) - window_size + 1, step)
    ]


def detect_repeated_ad_spans(
    episode_a: bytes,
    episode_b: bytes,
    *,
    chunk_size: int = 2048,
    min_run_chunks: int = 4,
) -> list[AdSpan]:
    """
    Detect contiguous byte spans repeated across two episodes even when the ad starts
    at arbitrary unaligned byte offsets. Uses dense sliding hashes on episode B for
    anchor matching, then extends each matched run byte-accurately.
    """
    if chunk_size <= 0 or len(episode_a) < chunk_size or len(episode_b) < chunk_size:
        return []
    min_bytes = max(chunk_size, chunk_size * max(1, min_run_chunks))
    anchor_step = max(64, chunk_size // 8)
    # Build lookup from sparse stride in episode_b? Better: index every anchor_step in B
    # and probe every byte-aligned anchor in A at chunk_size? To guarantee alignment regardless
    # of (offset_b - offset_a) mod step, index every 1-byte offset inside B's first match?
    # For fast bounded memory (<=6 MB), index 64-byte windows? No: use step=1 ONLY on
    # matching 4-byte sync prefixes (fast in C Python bytes.find).
    index_b: dict[bytes, list[int]] = {}
    sig_len = min(16, chunk_size)
    scan_step = max(1, min(64, chunk_size // 32))
    limit_b = len(episode_b) - chunk_size
    for pos_b in range(0, limit_b + 1, scan_step):
        sig = episode_b[pos_b : pos_b + sig_len]
        if len(set(sig)) <= 1:
            continue
        bucket = index_b.get(sig)
        if bucket is None:
            index_b[sig] = [pos_b]
        elif len(bucket) < 32:
            bucket.append(pos_b)

    spans: list[AdSpan] = []
    pos_a = 0
    limit_a = len(episode_a) - min_bytes
    while pos_a <= limit_a:
        matched_span: AdSpan | None = None
        # Probe candidate signatures inside the next scan_step window so we never miss a shifted boundary
        for probe in range(min(scan_step, len(episode_a) - pos_a - sig_len + 1)):
            cur_a = pos_a + probe
            if cur_a > limit_a:
                break
            candidates = index_b.get(episode_a[cur_a : cur_a + sig_len])
            if not candidates:
                continue
            for pos_b in candidates:
                if episode_a[cur_a : cur_a + chunk_size] != episode_b[pos_b : pos_b + chunk_size]:
                    continue
                # Extend backwards and forwards to exact byte boundaries
                back = 0
                while cur_a - back > 0 and pos_b - back > 0 and episode_a[cur_a - back - 1] == episode_b[pos_b - back - 1]:
                    back += 1
                fwd = chunk_size
                while (
                    cur_a + fwd < len(episode_a)
                    and pos_b + fwd < len(episode_b)
                    and episode_a[cur_a + fwd] == episode_b[pos_b + fwd]
                ):
                    fwd += 1
                total = back + fwd
                if total >= min_bytes:
                    start = cur_a - back
                    end = cur_a + fwd
                    matched_span = AdSpan(start, end, total // chunk_size)
                    break
            if matched_span is not None:
                break
        if matched_span is not None:
            spans.append(matched_span)
            pos_a = matched_span.end_byte
        else:
            pos_a += anchor_step
    return spans
