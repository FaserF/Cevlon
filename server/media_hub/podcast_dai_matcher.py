# SPDX-License-Identifier: GPL-3.0-only
"""MP3 frame SHA-256 cross-episode dynamically inserted ad (DAI) detector."""

from __future__ import annotations

import hashlib
from dataclasses import dataclass


@dataclass(frozen=True)
class AdSpan:
    start_byte: int
    end_byte: int
    frame_count: int


def hash_fixed_chunks(data: bytes, chunk_size: int = 2048) -> list[str]:
    """Hash fixed-size byte chunks of an audio stream for cross-episode matching."""
    if chunk_size <= 0 or not data:
        return []
    out: list[str] = []
    for offset in range(0, len(data) - chunk_size + 1, chunk_size):
        out.append(hashlib.sha256(data[offset : offset + chunk_size]).hexdigest()[:16])
    return out


def detect_repeated_ad_spans(
    episode_a: bytes,
    episode_b: bytes,
    *,
    chunk_size: int = 2048,
    min_run_chunks: int = 4,
) -> list[AdSpan]:
    """Detect contiguous byte spans repeated across two episodes of the same podcast."""
    hashes_a = hash_fixed_chunks(episode_a, chunk_size)
    hashes_b = hash_fixed_chunks(episode_b, chunk_size)
    if not hashes_a or not hashes_b:
        return []
    set_b = set(hashes_b)
    spans: list[AdSpan] = []
    run_start: int | None = None
    run_len = 0
    for idx, h in enumerate(hashes_a):
        if h in set_b:
            if run_start is None:
                run_start = idx
                run_len = 1
            else:
                run_len += 1
        else:
            if run_start is not None and run_len >= min_run_chunks:
                spans.append(AdSpan(run_start * chunk_size, (run_start + run_len) * chunk_size, run_len))
            run_start = None
            run_len = 0
    if run_start is not None and run_len >= min_run_chunks:
        spans.append(AdSpan(run_start * chunk_size, (run_start + run_len) * chunk_size, run_len))
    return spans
