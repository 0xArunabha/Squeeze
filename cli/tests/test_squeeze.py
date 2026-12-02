"""Tests for the Squeeze CLI and processing engine."""

from __future__ import annotations

from pathlib import Path

from PIL import Image
from pypdf import PdfReader
import pytest

from squeeze.cli import run_cli
from squeeze.types import format_size, parse_size


def _make_noisy_image(size: tuple[int, int], mode: str = "RGB") -> Image.Image:
    base = Image.effect_noise(size, 64).convert("L")
    if mode == "RGBA":
        r = base
        g = base.point(lambda p: (p * 2) % 256)
        b = base.point(lambda p: (255 - p))
        a = Image.new("L", size, 255)
        # Transparent corner
        for x in range(min(20, size[0])):
            for y in range(min(20, size[1])):
                a.putpixel((x, y), 0)
        return Image.merge("RGBA", (r, g, b, a))
    r = base
    g = base.point(lambda p: (p + 80) % 256)
    b = base.point(lambda p: (255 - p))
    return Image.merge("RGB", (r, g, b))


def test_parse_and_format_size() -> None:
    assert parse_size("500kb") == 500_000
    assert parse_size("2MB") == 2_000_000
    assert parse_size("1k") == 1024
    assert parse_size("1.5m") == int(1.5 * 1024 * 1024)
    assert format_size(512) == "512 B"
    assert format_size(2048) == "2.00 KB"
    with pytest.raises(ValueError):
        parse_size("abc")
    with pytest.raises(ValueError):
        parse_size("0mb")


def test_image_compress_resize_and_exif_orientation(tmp_path: Path) -> None:
    src = tmp_path / "photo.jpg"
    # Landscape pixel buffer tagged as rotated 90 deg CW (Orientation=6 -> portrait 600x1200)
    img = _make_noisy_image((1200, 600))
    exif = img.getexif()
    exif[0x0112] = 6
    img.save(src, format="JPEG", quality=98, exif=exif.tobytes())

    out_dir = tmp_path / "out"
    rc = run_cli([str(src), "-o", str(out_dir), "--max-dim", "800", "-q", "75"])
    assert rc == 0

    dest = out_dir / "photo.jpg"
    assert dest.exists()
    assert dest.stat().st_size < src.stat().st_size
    with Image.open(dest) as result:
        assert result.size == (400, 800)
        assert not result.getexif()  # EXIF stripped by default

    # Keep EXIF preserves metadata while resetting Orientation to 1
    out_exif = tmp_path / "out_exif"
    rc2 = run_cli([str(src), "-o", str(out_exif), "--keep-exif", "--force"])
    assert rc2 == 0
    with Image.open(out_exif / "photo.jpg") as result_exif:
        assert result_exif.size == (600, 1200)
        assert result_exif.getexif().get(0x0112) == 1


def test_transparent_png_to_jpg_and_webp(tmp_path: Path) -> None:
    src = tmp_path / "icon.png"
    _make_noisy_image((256, 256), mode="RGBA").save(src, format="PNG")

    jpg_out = tmp_path / "icon.jpg"
    assert run_cli([str(src), "--to", "jpg", "-o", str(jpg_out)]) == 0
    with Image.open(jpg_out) as jpg_img:
        assert jpg_img.mode == "RGB"
        assert jpg_img.getpixel((0, 0)) == (255, 255, 255)

    webp_out = tmp_path / "icon.webp"
    assert run_cli([str(src), "--to", "webp", "-o", str(webp_out)]) == 0
    with Image.open(webp_out) as webp_img:
        assert "A" in webp_img.getbands()


def test_image_target_max_size(tmp_path: Path) -> None:
    src = tmp_path / "large.png"
    _make_noisy_image((1200, 1200)).save(src, format="PNG")

    dest = tmp_path / "small.jpg"
    rc = run_cli([str(src), "--to", "jpg", "-o", str(dest), "--max-size", "45kb"])
    assert rc == 0
    assert dest.exists()
    assert dest.stat().st_size <= 45_000


def test_batch_recursive_and_skip_default_out_dir(tmp_path: Path) -> None:
    photos = tmp_path / "photos"
    sub = photos / "sub"
    sub.mkdir(parents=True)
    _make_noisy_image((300, 300)).save(photos / "a.png", format="PNG")
    _make_noisy_image((300, 300)).save(sub / "b.jpg", format="JPEG", quality=95)

    assert run_cli([str(photos), "-r", "--to", "webp"]) == 0
    out_root = photos / "squeeze_out"
    assert (out_root / "a.webp").exists()
    assert (out_root / "sub" / "b.webp").exists()

    # Running again on same folder must ignore squeeze_out rather than re-processing it
    assert run_cli([str(photos), "-r", "--dry-run"]) == 0
    assert not (out_root / "squeeze_out").exists()


def test_merge_images_and_compress_pdf_and_export(tmp_path: Path) -> None:
    p1 = tmp_path / "p1.jpg"
    p2 = tmp_path / "p2.jpg"
    _make_noisy_image((1400, 1800)).save(p1, format="JPEG", quality=98)
    _make_noisy_image((1400, 1800)).save(p2, format="JPEG", quality=98)

    merged = tmp_path / "packet.pdf"
    assert run_cli([str(p1), str(p2), "--to", "pdf", "-o", str(merged), "--preset", "printer"]) == 0
    assert merged.exists()
    assert len(PdfReader(merged).pages) == 2

    compressed = tmp_path / "packet_small.pdf"
    assert run_cli([str(merged), "-o", str(compressed), "--max-size", "80kb"]) == 0
    assert compressed.exists()
    assert compressed.stat().st_size < merged.stat().st_size
    assert compressed.stat().st_size <= 80_000

    # Export PDF pages back to PNGs
    img_dir = tmp_path / "pages"
    assert run_cli([str(merged), "--to", "png", "-o", str(img_dir), "--dpi", "100"]) == 0
    assert (img_dir / "packet_p001.png").exists()
    assert (img_dir / "packet_p002.png").exists()

    # Split page 2 only
    split_dir = tmp_path / "split"
    assert run_cli([str(merged), "--split", "--pages", "2", "-o", str(split_dir)]) == 0
    split_files = list(split_dir.glob("*.pdf"))
    assert len(split_files) == 1
    assert split_files[0].name == "packet_p002.pdf"
    assert len(PdfReader(split_files[0]).pages) == 1


def test_in_place_validation_and_execution(tmp_path: Path) -> None:
    src = tmp_path / "photo.jpg"
    _make_noisy_image((800, 800)).save(src, format="JPEG", quality=98)
    orig_size = src.stat().st_size

    # Disallow --in-place with --to format conversion
    assert run_cli([str(src), "--in-place", "--to", "webp"]) == 2
    assert src.exists()

    # Allow same-format --in-place compression
    assert run_cli([str(src), "--in-place", "-q", "65"]) == 0
    assert src.stat().st_size < orig_size
