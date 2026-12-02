"""Batch image compression, resizing, and format conversion."""

from __future__ import annotations

import io
from pathlib import Path

from PIL import Image, ImageOps, features

from squeeze.target_size import fit_quality_to_budget
from squeeze.types import DEFAULT_LOSSY_QUALITY, FileResult, ProcessOptions

try:
    import pillow_heif

    pillow_heif.register_heif_opener()
    HEIF_AVAILABLE = True
except ImportError:
    HEIF_AVAILABLE = False

SUPPORTED_IMAGE_EXTS = {
    ".jpg",
    ".jpeg",
    ".png",
    ".webp",
    ".bmp",
    ".tif",
    ".tiff",
    ".gif",
    ".heic",
    ".heif",
    ".avif",
}

FORMAT_ALIASES = {
    "jpeg": "jpg",
    "tif": "tiff",
}

PIL_FORMAT_NAMES = {
    "jpg": "JPEG",
    "png": "PNG",
    "webp": "WEBP",
    "avif": "AVIF",
    "tiff": "TIFF",
    "bmp": "BMP",
    "gif": "GIF",
}


def normalize_format(fmt: str) -> str:
    cleaned = fmt.lower().lstrip(".")
    return FORMAT_ALIASES.get(cleaned, cleaned)


def is_image_file(path: Path) -> bool:
    return path.suffix.lower() in SUPPORTED_IMAGE_EXTS


def _compute_target_box(
    width: int,
    height: int,
    opts: ProcessOptions,
    scale_factor: float = 1.0,
) -> tuple[int, int] | None:
    target_w = float(width) * scale_factor
    target_h = float(height) * scale_factor

    if opts.max_dim:
        longest = max(target_w, target_h)
        if longest > opts.max_dim:
            ratio = opts.max_dim / longest
            target_w *= ratio
            target_h *= ratio

    if opts.max_width and target_w > opts.max_width:
        ratio = opts.max_width / target_w
        target_w *= ratio
        target_h *= ratio

    if opts.max_height and target_h > opts.max_height:
        ratio = opts.max_height / target_h
        target_w *= ratio
        target_h *= ratio

    new_w = max(1, round(target_w))
    new_h = max(1, round(target_h))
    if new_w >= width and new_h >= height:
        return None
    return new_w, new_h


def _prepare_image(
    src_img: Image.Image,
    opts: ProcessOptions,
    scale_factor: float = 1.0,
) -> tuple[Image.Image, bytes | None]:
    transposed = ImageOps.exif_transpose(src_img)
    if transposed is not src_img:
        working = transposed
    else:
        working = src_img.copy()

    exif_bytes: bytes | None = None
    if opts.keep_exif:
        exif = working.getexif()
        if not exif:
            exif = src_img.getexif()
        if exif:
            # Pixels are physically oriented above, so ensure Orientation tag is normal (1).
            exif[0x0112] = 1
            exif_bytes = exif.tobytes()

    box = _compute_target_box(working.width, working.height, opts, scale_factor=scale_factor)
    if box is not None:
        working = working.resize(box, Image.Resampling.LANCZOS)

    return working, exif_bytes


def _flatten_to_rgb(img: Image.Image) -> Image.Image:
    if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
        rgba = img.convert("RGBA")
        background = Image.new("RGB", rgba.size, (255, 255, 255))
        background.paste(rgba, mask=rgba.split()[3])
        return background
    if img.mode != "RGB":
        return img.convert("RGB")
    return img


def _encode_png(img: Image.Image, quality: int | None, exif_bytes: bytes | None) -> bytes:
    extra: dict[str, object] = {}
    if exif_bytes:
        extra["exif"] = exif_bytes

    def save_lossless(image: Image.Image) -> bytes:
        buf = io.BytesIO()
        image.save(buf, format="PNG", optimize=True, compress_level=9, **extra)
        return buf.getvalue()

    if quality is None or quality >= 95:
        return save_lossless(img)

    # Map quality [1..94] to palette size [16..256] for effective lossy PNG compression.
    colors = max(16, min(256, round(16 + (quality / 94.0) * 240)))
    has_alpha = img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info)
    quant_input = img.convert("RGBA") if has_alpha else _flatten_to_rgb(img)
    method = Image.Quantize.FASTOCTREE if has_alpha else Image.Quantize.MEDIANCUT
    quantized = quant_input.quantize(colors=colors, method=method)

    q_buf = io.BytesIO()
    quantized.save(q_buf, format="PNG", optimize=True, compress_level=9, **extra)
    q_bytes = q_buf.getvalue()

    # Keep lossless if quantization didn't actually save space.
    lossless_bytes = save_lossless(img)
    return q_bytes if len(q_bytes) < len(lossless_bytes) else lossless_bytes


def encode_image_bytes(
    img: Image.Image,
    target_fmt: str,
    quality: int | None,
    exif_bytes: bytes | None = None,
) -> bytes:
    """Encode an in-memory PIL image into the requested format."""
    fmt = normalize_format(target_fmt)
    if fmt == "avif" and not features.check("avif"):
        raise RuntimeError("AVIF encoding is not supported in this Pillow build")

    if fmt == "png":
        return _encode_png(img, quality=quality, exif_bytes=exif_bytes)

    q = DEFAULT_LOSSY_QUALITY if quality is None else max(1, min(100, quality))
    buf = io.BytesIO()
    save_kwargs: dict[str, object] = {}
    if exif_bytes and fmt in ("jpg", "webp", "tiff", "avif"):
        save_kwargs["exif"] = exif_bytes

    out_img = img
    if fmt == "jpg":
        out_img = _flatten_to_rgb(img)
        save_kwargs.update({"quality": q, "optimize": True, "progressive": True})
    elif fmt == "webp":
        if out_img.mode not in ("RGB", "RGBA"):
            out_img = out_img.convert("RGBA" if "A" in out_img.getbands() else "RGB")
        if quality == 100:
            save_kwargs.update({"lossless": True, "method": 6})
        else:
            save_kwargs.update({"quality": q, "method": 6})
    elif fmt == "avif":
        if out_img.mode not in ("RGB", "RGBA"):
            out_img = out_img.convert("RGBA" if "A" in out_img.getbands() else "RGB")
        save_kwargs["quality"] = q
    elif fmt == "tiff":
        save_kwargs["compression"] = "tiff_adobe_deflate"

    pil_fmt = PIL_FORMAT_NAMES.get(fmt)
    if not pil_fmt:
        raise ValueError(f"Unsupported target image format: {target_fmt!r}")

    out_img.save(buf, format=pil_fmt, **save_kwargs)
    return buf.getvalue()


def _encode_with_budget(
    src_img: Image.Image,
    target_fmt: str,
    opts: ProcessOptions,
) -> tuple[bytes, str]:
    assert opts.max_bytes is not None
    max_q = opts.quality if opts.quality is not None else 92
    min_q = 20 if target_fmt != "png" else 10

    for scale in (1.0, 0.85, 0.7, 0.55, 0.4):
        prepared, exif_bytes = _prepare_image(src_img, opts, scale_factor=scale)
        payload, chosen_q, fitted = fit_quality_to_budget(
            opts.max_bytes,
            lambda q, im=prepared, ex=exif_bytes: encode_image_bytes(im, target_fmt, q, ex),
            min_q=min_q,
            max_q=max_q,
        )
        if fitted:
            detail = f"q={chosen_q}" if scale == 1.0 else f"q={chosen_q}, scale={int(scale * 100)}%"
            return payload, detail

    # Return smallest attempt if budget couldn't be strictly reached.
    return payload, f"q={chosen_q}, scale=40% (best effort)"


def write_bytes_atomically(dest: Path, data: bytes) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_name(f".{dest.name}.tmp")
    try:
        tmp.write_bytes(data)
        tmp.replace(dest)
    except Exception:
        if tmp.exists():
            tmp.unlink(missing_ok=True)
        raise


def process_image_file(src: Path, dest: Path, opts: ProcessOptions) -> FileResult:
    """Compress, resize, and/or convert a single image file."""
    input_bytes = src.stat().st_size
    src_fmt = normalize_format(src.suffix)
    target_fmt = normalize_format(opts.to_format) if opts.to_format else src_fmt
    converting = target_fmt != src_fmt

    if opts.dry_run:
        return FileResult(
            sources=[src],
            output=dest,
            input_bytes=input_bytes,
            output_bytes=0,
            action="dry_run",
            detail=f"{src_fmt} -> {target_fmt}",
        )

    with Image.open(src) as img:
        if opts.max_bytes is not None:
            payload, detail = _encode_with_budget(img, target_fmt, opts)
        else:
            prepared, exif_bytes = _prepare_image(img, opts)
            payload = encode_image_bytes(prepared, target_fmt, opts.quality, exif_bytes)
            q_label = opts.quality if opts.quality is not None else (
                "lossless" if target_fmt == "png" else DEFAULT_LOSSY_QUALITY
            )
            detail = f"q={q_label}"

    # Avoid inflating already-optimized same-format files unless explicitly forced.
    if not converting and not opts.force and len(payload) >= input_bytes:
        if src.resolve() != dest.resolve():
            write_bytes_atomically(dest, src.read_bytes())
        return FileResult(
            sources=[src],
            output=dest,
            input_bytes=input_bytes,
            output_bytes=input_bytes,
            action="kept_original",
            detail="already optimal",
        )

    write_bytes_atomically(dest, payload)
    return FileResult(
        sources=[src],
        output=dest,
        input_bytes=input_bytes,
        output_bytes=len(payload),
        action="converted" if converting else "compressed",
        detail=detail,
    )


def images_to_pdf_bytes(sources: list[Path], opts: ProcessOptions) -> bytes:
    """Combine one or more images into a single PDF payload."""
    pages: list[Image.Image] = []
    try:
        for src in sources:
            with Image.open(src) as img:
                prepared, _ = _prepare_image(img, opts)
                pages.append(_flatten_to_rgb(prepared))

        if not pages:
            raise ValueError("No images provided to convert to PDF")

        buf = io.BytesIO()
        first, rest = pages[0], pages[1:]
        first.save(buf, format="PDF", save_all=True, append_images=rest, resolution=150.0)
        return buf.getvalue()
    finally:
        for page in pages:
            page.close()
