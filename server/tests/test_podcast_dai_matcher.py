# SPDX-License-Identifier: GPL-3.0-only
"""Tests for cross-episode podcast DAI ad detection."""

from __future__ import annotations

from server.media_hub.podcast_dai_matcher import detect_repeated_ad_spans, hash_fixed_chunks


def test_detect_repeated_ad_spans_finds_shared_block() -> None:
    ad_block = bytes((i * 37 + 13) % 256 for i in range(10_240))
    ep_a = (b"\x01" * 4096) + ad_block + (b"\x02" * 6144)
    ep_b = (b"\x03" * 2048) + ad_block + (b"\x04" * 4096)
    spans = detect_repeated_ad_spans(ep_a, ep_b, chunk_size=2048, min_run_chunks=4)
    assert len(spans) == 1
    assert spans[0].start_byte == 4096
    assert spans[0].frame_count == 5


def test_detect_repeated_ad_spans_unaligned_offsets() -> None:
    ad_block = bytes((i * 73 + 19) % 256 for i in range(12_000))
    ep_a = bytes((i * 11 + 3) % 251 for i in range(137)) + ad_block + bytes((i * 17 + 5) % 241 for i in range(3000))
    ep_b = bytes((i * 29 + 7) % 239 for i in range(991)) + ad_block + bytes((i * 31 + 11) % 233 for i in range(3000))
    spans = detect_repeated_ad_spans(ep_a, ep_b, chunk_size=2048, min_run_chunks=4)
    assert len(spans) == 1
    assert spans[0].start_byte == 137
    assert spans[0].end_byte == 137 + len(ad_block)


def test_hash_fixed_chunks_empty() -> None:
    assert hash_fixed_chunks(b"") == []
    assert detect_repeated_ad_spans(b"\x01" * 8192, b"\x02" * 8192, chunk_size=2048) == []


def test_detect_repeated_ad_spans_ignores_zero_padding_runs() -> None:
    ad_block = bytes((i * 53 + 29) % 256 for i in range(10_240))
    ep_a = (b"\x01" * 4096) + ad_block + (b"\x02" * 4096)
    ep_b = (b"\x00" * 40_960) + (b"\x03" * 2048) + ad_block + (b"\x04" * 4096)
    spans = detect_repeated_ad_spans(ep_a, ep_b, chunk_size=2048, min_run_chunks=4)
    assert len(spans) == 1
    assert spans[0].start_byte == 4096
    assert spans[0].end_byte == 4096 + len(ad_block)
