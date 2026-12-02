"""Shared types, size parsing, and formatting utilities for Squeeze."""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from pathlib import Path

DEFAULT_LOSSY_QUALITY = 75

_SIZE_RE = re.compile(r"^\s*(\d+(?:\.\d+)?)\s*([kmgt]?i?b?)?\s*$", re.IGNORECASE)
_UNIT_MULTIPLIERS = {
    "": 1,
    "b": 1,
    "k": 1024,
    "kb": 1000,
    "kib": 1024,
    "m": 1024 * 1024,
    "mb": 1000 * 1000,
    "mib": 1024 * 1024,
    "g": 1024 * 1024 * 1024,
    "gb": 1000 * 1000 * 1000,
    "gib": 1024 * 1024 * 1024,
}


def parse_size(value: str) -> int:
    """Parse a human-readable size string (e.g. '500kb', '2mb', '1.5m') into bytes."""
    match = _SIZE_RE.match(value)
    if not match:
        raise ValueError(f"Invalid size specification: {value!r} (expected e.g. 500kb, 2mb)")
    amount = float(match.group(1))
    unit = (match.group(2) or "").lower()
    if unit not in _UNIT_MULTIPLIERS:
        raise ValueError(f"Unsupported size unit in {value!r}")
    total = int(amount * _UNIT_MULTIPLIERS[unit])
    if total <= 0:
        raise ValueError(f"Size limit must be positive, got {value!r}")
    return total


def format_size(num_bytes: int) -> str:
    """Format byte count into a readable string."""
    if num_bytes < 1024:
        return f"{num_bytes} B"
    value = float(num_bytes)
    for unit in ("KB", "MB", "GB", "TB"):
        value /= 1024.0
        if value < 1024.0 or unit == "TB":
            return f"{value:.2f} {unit}" if value < 10 else f"{value:.1f} {unit}"
    return f"{num_bytes} B"


@dataclass(slots=True)
class ProcessOptions:
    """Configuration options controlling image and PDF processing."""

    to_format: str | None = None
    quality: int | None = None
    max_width: int | None = None
    max_height: int | None = None
    max_dim: int | None = None
    max_bytes: int | None = None
    pdf_preset: str = "ebook"
    dpi: int = 150
    keep_exif: bool = False
    in_place: bool = False
    merge: bool = False
    split: bool = False
    pages: str | None = None
    recursive: bool = False
    force: bool = False
    dry_run: bool = False


@dataclass(slots=True)
class FileResult:
    """Result record for one processed input or merged output."""

    sources: list[Path] = field(default_factory=list)
    output: Path | None = None
    input_bytes: int = 0
    output_bytes: int = 0
    action: str = "compressed"
    detail: str = ""

    @property
    def saved_bytes(self) -> int:
        return self.input_bytes - self.output_bytes

    @property
    def saved_pct(self) -> float:
        if self.input_bytes <= 0:
            return 0.0
        return (self.saved_bytes / self.input_bytes) * 100.0
