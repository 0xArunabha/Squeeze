"""Reusable target-size binary search helpers."""

from __future__ import annotations

from collections.abc import Callable


def fit_quality_to_budget(
    max_bytes: int,
    encode_at_quality: Callable[[int], bytes],
    min_q: int = 20,
    max_q: int = 95,
) -> tuple[bytes, int, bool]:
    """Find the highest quality in [min_q, max_q] whose output fits <= max_bytes.

    Returns (payload, chosen_quality, fitted).
    """
    high_payload = encode_at_quality(max_q)
    if len(high_payload) <= max_bytes:
        return high_payload, max_q, True

    best_payload: bytes | None = None
    best_q = min_q
    lo, hi = min_q, max_q - 1

    while lo <= hi:
        mid = (lo + hi) // 2
        candidate = encode_at_quality(mid)
        if len(candidate) <= max_bytes:
            best_payload = candidate
            best_q = mid
            lo = mid + 1
        else:
            hi = mid - 1

    if best_payload is not None:
        return best_payload, best_q, True

    low_payload = encode_at_quality(min_q)
    return low_payload, min_q, len(low_payload) <= max_bytes
