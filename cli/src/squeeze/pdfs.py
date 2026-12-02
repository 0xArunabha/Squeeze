"""Batch PDF compression, merging, splitting, and page-to-image export."""

from __future__ import annotations

import io
from pathlib import Path

from PIL import Image
from pypdf import PdfReader, PdfWriter
import pypdfium2 as pdfium

from squeeze.images import (
    _encode_with_budget,
    _flatten_to_rgb,
    _prepare_image,
    encode_image_bytes,
    images_to_pdf_bytes,
    is_image_file,
    normalize_format,
    write_bytes_atomically,
)
from squeeze.types import FileResult, ProcessOptions

PDF_PRESETS: dict[str, tuple[int | None, int | None]] = {
    "lossless": (None, None),
    "printer": (2400, 88),
    "ebook": (1600, 75),
    "screen": (1100, 58),
}


def is_pdf_file(path: Path) -> bool:
    return path.suffix.lower() == ".pdf"


def parse_page_spec(spec: str, total_pages: int) -> list[int]:
    """Parse 1-based page specification like '1-3,5' into sorted/ordered 0-based indices."""
    indices: list[int] = []
    for raw_part in spec.split(","):
        part = raw_part.strip()
        if not part:
            continue
        if "-" in part:
            start_s, end_s = part.split("-", 1)
            start = int(start_s.strip()) if start_s.strip() else 1
            end = int(end_s.strip()) if end_s.strip() else total_pages
            if start < 1 or end < start or end > total_pages:
                raise ValueError(
                    f"Page range {part!r} out of bounds for {total_pages}-page PDF"
                )
            indices.extend(range(start - 1, end))
        else:
            page_num = int(part)
            if page_num < 1 or page_num > total_pages:
                raise ValueError(
                    f"Page {page_num} out of bounds for {total_pages}-page PDF"
                )
            indices.append(page_num - 1)
    if not indices:
        raise ValueError(f"Empty page specification: {spec!r}")
    return indices


def _resize_pil_max_dim(img: Image.Image, max_dim: int | None) -> Image.Image:
    if not max_dim or max(img.width, img.height) <= max_dim:
        return img
    copy = img.copy()
    copy.thumbnail((max_dim, max_dim), Image.Resampling.LANCZOS)
    return copy


def _raw_stream_len(obj: object) -> int | None:
    data = getattr(obj, "_data", None)
    if isinstance(data, (bytes, bytearray)):
        return len(data)
    return None


def _can_recompress_xobject(raw_obj: object) -> bool:
    if not hasattr(raw_obj, "get"):
        return False
    # Skip masked or soft-masked images to preserve alpha/transparency masks intact.
    if raw_obj.get("/SMask") is not None or raw_obj.get("/Mask") is not None:
        return False
    return True


def _recompress_writer_images(
    writer: PdfWriter,
    max_img_dim: int | None,
    img_quality: int | None,
) -> None:
    if max_img_dim is None and img_quality is None:
        return

    seen_ids: set[int] = set()
    quality = img_quality if img_quality is not None else 75

    for page in writer.pages:
        try:
            images = list(page.images)
        except Exception:
            continue

        for img_file in images:
            ref = img_file.indirect_reference
            if ref is None or ref.idnum in seen_ids:
                continue
            seen_ids.add(ref.idnum)

            try:
                raw_obj = ref.get_object()
            except Exception:
                continue

            if not _can_recompress_xobject(raw_obj):
                continue

            try:
                pil_img = img_file.image
            except Exception:
                continue

            if pil_img is None:
                continue

            # Skip tiny UI/icon graphics or images with alpha channels.
            if pil_img.width < 32 or pil_img.height < 32:
                continue
            if "A" in pil_img.getbands():
                continue

            resized = _resize_pil_max_dim(pil_img, max_img_dim)
            rgb_img = _flatten_to_rgb(resized)

            # Pre-check compressed payload size so we never inflate an embedded image.
            orig_stream_len = _raw_stream_len(raw_obj)
            if orig_stream_len is not None:
                probe_buf = io.BytesIO()
                rgb_img.save(probe_buf, "PDF", quality=quality)
                probe_reader = PdfReader(probe_buf)
                probe_imgs = probe_reader.pages[0].images
                if probe_imgs and probe_imgs[0].indirect_reference is not None:
                    new_obj = probe_imgs[0].indirect_reference.get_object()
                    new_stream_len = _raw_stream_len(new_obj)
                    if new_stream_len is not None and new_stream_len >= orig_stream_len:
                        continue

            try:
                img_file.replace(rgb_img, quality=quality)
            except Exception:
                continue


def _compress_pdf_pass(
    src_bytes: bytes,
    pages_spec: str | None,
    max_img_dim: int | None,
    img_quality: int | None,
) -> bytes:
    reader = PdfReader(io.BytesIO(src_bytes))
    if reader.is_encrypted:
        try:
            reader.decrypt("")
        except Exception as exc:
            raise ValueError("PDF is password-protected and cannot be processed") from exc

    writer = PdfWriter()
    if pages_spec:
        selected = parse_page_spec(pages_spec, len(reader.pages))
        writer.append(reader, pages=selected)
    else:
        writer.append(reader)

    _recompress_writer_images(writer, max_img_dim=max_img_dim, img_quality=img_quality)

    for page in writer.pages:
        try:
            page.compress_content_streams()
        except Exception:
            pass

    try:
        writer.compress_identical_objects(remove_identicals=True, remove_orphans=True)
    except Exception:
        pass

    if reader.metadata:
        clean_meta = {
            k: str(v)
            for k, v in reader.metadata.items()
            if k in ("/Title", "/Author", "/Subject") and v is not None
        }
        if clean_meta:
            writer.add_metadata(clean_meta)

    out_buf = io.BytesIO()
    writer.write(out_buf)
    return out_buf.getvalue()


def _fit_pdf_bytes(
    src_bytes: bytes,
    opts: ProcessOptions,
    pages_spec: str | None = None,
) -> tuple[bytes, str]:
    preset_dim, preset_q = PDF_PRESETS[opts.pdf_preset]
    effective_dim = opts.max_dim if opts.max_dim is not None else preset_dim
    effective_q = opts.quality if opts.quality is not None else preset_q

    if opts.max_bytes is not None:
        attempts = [
            (effective_dim, effective_q),
            (1600, 75),
            (1200, 62),
            (1000, 48),
            (800, 35),
            (640, 24),
        ]
        best_payload: bytes | None = None
        chosen_label = ""
        for dim, q in attempts:
            candidate = _compress_pdf_pass(src_bytes, pages_spec, dim, q)
            if best_payload is None or len(candidate) < len(best_payload):
                best_payload = candidate
                chosen_label = f"dim={dim or 'orig'}, q={q or 'lossless'}"
            if len(candidate) <= opts.max_bytes:
                return candidate, chosen_label
        assert best_payload is not None
        return best_payload, f"{chosen_label} (best effort)"

    payload = _compress_pdf_pass(src_bytes, pages_spec, effective_dim, effective_q)
    label = f"preset={opts.pdf_preset}"
    if opts.quality is not None:
        label += f", q={opts.quality}"
    return payload, label


def compress_pdf_file(src: Path, dest: Path, opts: ProcessOptions) -> FileResult:
    """Compress a PDF file according to preset, explicit options, or target byte budget."""
    input_bytes = src.stat().st_size
    if opts.dry_run:
        return FileResult(
            sources=[src],
            output=dest,
            input_bytes=input_bytes,
            output_bytes=0,
            action="dry_run",
            detail=f"preset={opts.pdf_preset}",
        )

    src_bytes = src.read_bytes()
    payload, chosen_label = _fit_pdf_bytes(src_bytes, opts, pages_spec=opts.pages)

    if not opts.pages and not opts.force and len(payload) >= input_bytes:
        if src.resolve() != dest.resolve():
            write_bytes_atomically(dest, src_bytes)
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
        action="compressed",
        detail=chosen_label,
    )


def split_pdf_file(src: Path, out_dir: Path, opts: ProcessOptions) -> list[FileResult]:
    """Split a PDF into single-page PDF files."""
    reader = PdfReader(src)
    total = len(reader.pages)
    selected = parse_page_spec(opts.pages, total) if opts.pages else list(range(total))
    pad = max(3, len(str(total)))
    results: list[FileResult] = []
    src_bytes = src.stat().st_size

    for idx in selected:
        dest = out_dir / f"{src.stem}_p{idx + 1:0{pad}d}.pdf"
        if opts.dry_run:
            results.append(
                FileResult(
                    sources=[src],
                    output=dest,
                    input_bytes=src_bytes // max(1, len(selected)),
                    output_bytes=0,
                    action="dry_run",
                    detail=f"page {idx + 1}/{total}",
                )
            )
            continue

        writer = PdfWriter()
        writer.add_page(reader.pages[idx])
        preset_dim, preset_q = PDF_PRESETS[opts.pdf_preset]
        effective_dim = opts.max_dim if opts.max_dim is not None else preset_dim
        effective_q = opts.quality if opts.quality is not None else preset_q
        _recompress_writer_images(writer, max_img_dim=effective_dim, img_quality=effective_q)
        try:
            writer.pages[0].compress_content_streams()
        except Exception:
            pass
        buf = io.BytesIO()
        writer.write(buf)
        data = buf.getvalue()
        write_bytes_atomically(dest, data)
        results.append(
            FileResult(
                sources=[src],
                output=dest,
                input_bytes=src_bytes if idx == selected[0] else 0,
                output_bytes=len(data),
                action="split",
                detail=f"page {idx + 1}/{total}",
            )
        )

    return results


def pdf_to_images(src: Path, out_dir: Path, target_fmt: str, opts: ProcessOptions) -> list[FileResult]:
    """Render PDF pages to image files using PDFium + Pillow."""
    fmt = normalize_format(target_fmt)
    doc = pdfium.PdfDocument(src)
    results: list[FileResult] = []
    input_bytes = src.stat().st_size

    try:
        total = len(doc)
        selected = parse_page_spec(opts.pages, total) if opts.pages else list(range(total))
        pad = max(3, len(str(total)))
        scale = max(0.25, opts.dpi / 72.0)

        for pos, page_idx in enumerate(selected):
            dest = out_dir / f"{src.stem}_p{page_idx + 1:0{pad}d}.{fmt}"
            if opts.dry_run:
                results.append(
                    FileResult(
                        sources=[src],
                        output=dest,
                        input_bytes=input_bytes if pos == 0 else 0,
                        output_bytes=0,
                        action="dry_run",
                        detail=f"page {page_idx + 1}/{total} -> {fmt}",
                    )
                )
                continue

            page = doc[page_idx]
            try:
                pil_img = page.render(scale=scale).to_pil()
            finally:
                page.close()

            if opts.max_bytes is not None:
                payload, detail = _encode_with_budget(pil_img, fmt, opts)
            else:
                prepared, _ = _prepare_image(pil_img, opts)
                payload = encode_image_bytes(prepared, fmt, opts.quality)
                detail = f"page {page_idx + 1}/{total}, {opts.dpi}dpi"

            write_bytes_atomically(dest, payload)
            results.append(
                FileResult(
                    sources=[src],
                    output=dest,
                    input_bytes=input_bytes if pos == 0 else 0,
                    output_bytes=len(payload),
                    action="exported",
                    detail=detail,
                )
            )
    finally:
        doc.close()

    return results


def merge_to_pdf(sources: list[Path], dest: Path, opts: ProcessOptions) -> FileResult:
    """Merge any combination of images and PDFs into one output PDF."""
    total_input_bytes = sum(p.stat().st_size for p in sources)
    if opts.dry_run:
        return FileResult(
            sources=sources,
            output=dest,
            input_bytes=total_input_bytes,
            output_bytes=0,
            action="dry_run",
            detail=f"merge {len(sources)} files -> PDF",
        )

    writer = PdfWriter()
    pending_images: list[Path] = []

    def flush_images() -> None:
        if not pending_images:
            return
        img_pdf = images_to_pdf_bytes(pending_images, opts)
        img_reader = PdfReader(io.BytesIO(img_pdf))
        writer.append(img_reader)
        pending_images.clear()

    for src in sources:
        if is_image_file(src):
            pending_images.append(src)
        elif is_pdf_file(src):
            flush_images()
            reader = PdfReader(src)
            if reader.is_encrypted:
                reader.decrypt("")
            if opts.pages:
                selected = parse_page_spec(opts.pages, len(reader.pages))
                writer.append(reader, pages=selected)
            else:
                writer.append(reader)
        else:
            raise ValueError(f"Unsupported file type for PDF merge: {src}")

    flush_images()

    raw_buf = io.BytesIO()
    writer.write(raw_buf)
    merged_bytes = raw_buf.getvalue()
    page_count = len(writer.pages)

    final_bytes, detail_label = _fit_pdf_bytes(merged_bytes, opts)
    write_bytes_atomically(dest, final_bytes)
    return FileResult(
        sources=sources,
        output=dest,
        input_bytes=total_input_bytes,
        output_bytes=len(final_bytes),
        action="merged",
        detail=f"{len(sources)} inputs -> {page_count} pages ({detail_label})",
    )


def image_to_compressed_pdf(src: Path, dest: Path, opts: ProcessOptions) -> FileResult:
    """Convert a single image into a compressed PDF file."""
    input_bytes = src.stat().st_size
    if opts.dry_run:
        return FileResult(
            sources=[src],
            output=dest,
            input_bytes=input_bytes,
            output_bytes=0,
            action="dry_run",
            detail="image -> pdf",
        )
    raw_pdf = images_to_pdf_bytes([src], opts)
    final_pdf, detail = _fit_pdf_bytes(raw_pdf, opts)
    write_bytes_atomically(dest, final_pdf)
    return FileResult(
        sources=[src],
        output=dest,
        input_bytes=input_bytes,
        output_bytes=len(final_pdf),
        action="converted",
        detail=f"image -> pdf ({detail})",
    )
