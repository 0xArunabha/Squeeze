"""Command-line entrypoint for Squeeze."""

from __future__ import annotations

import argparse
import glob
import io
import os
import sys
from pathlib import Path

from squeeze import __version__
from squeeze.images import (
    SUPPORTED_IMAGE_EXTS,
    is_image_file,
    normalize_format,
    process_image_file,
)
from squeeze.pdfs import (
    PDF_PRESETS,
    compress_pdf_file,
    image_to_compressed_pdf,
    is_pdf_file,
    merge_to_pdf,
    pdf_to_images,
    split_pdf_file,
)
from squeeze.types import FileResult, ProcessOptions, format_size, parse_size

DEFAULT_OUT_DIR_NAME = "squeeze_out"
TARGET_IMAGE_FORMATS = {"jpg", "png", "webp", "avif", "tiff", "bmp"}
TARGET_ALL_FORMATS = TARGET_IMAGE_FORMATS | {"pdf"}


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="squeeze",
        description="One-command batch image and PDF converter/compressor.",
    )
    parser.add_argument(
        "inputs",
        nargs="+",
        help="Input files, directories, or glob patterns (e.g. *.jpg ./photos report.pdf).",
    )
    parser.add_argument(
        "--to",
        dest="to_format",
        help="Target format: jpg, png, webp, avif, tiff, bmp, or pdf.",
    )
    parser.add_argument(
        "-o",
        "--output",
        type=Path,
        help="Output directory or file (for --merge or single-file output).",
    )
    parser.add_argument(
        "-q",
        "--quality",
        type=int,
        help="Compression quality 1-100 (default: 75 for lossy images; lossless for PNG unless set).",
    )
    parser.add_argument("--max-width", type=int, help="Maximum output width in pixels.")
    parser.add_argument("--max-height", type=int, help="Maximum output height in pixels.")
    parser.add_argument("--max-dim", type=int, help="Maximum longest side in pixels.")
    parser.add_argument(
        "--max-size",
        help="Target maximum file size (e.g. 500kb, 2mb). Auto-tunes quality to fit.",
    )
    parser.add_argument(
        "--preset",
        choices=tuple(PDF_PRESETS.keys()),
        default="ebook",
        help="PDF compression preset (default: ebook).",
    )
    parser.add_argument(
        "--dpi",
        type=int,
        default=150,
        help="DPI when exporting PDF pages to images (default: 150).",
    )
    parser.add_argument(
        "--pages",
        help="1-based page selection for PDFs, e.g. '1-3,5'.",
    )
    parser.add_argument(
        "--merge",
        action="store_true",
        help="Merge all input images/PDFs into a single PDF.",
    )
    parser.add_argument(
        "--split",
        action="store_true",
        help="Split PDFs into single-page PDF files.",
    )
    parser.add_argument(
        "-r",
        "--recursive",
        action="store_true",
        help="Scan directories recursively.",
    )
    parser.add_argument(
        "--in-place",
        action="store_true",
        help="Overwrite original files in place (only for same-format compression).",
    )
    parser.add_argument(
        "--keep-exif",
        action="store_true",
        help="Preserve EXIF metadata on images (default strips EXIF after auto-orienting).",
    )
    parser.add_argument(
        "--force",
        action="store_true",
        help="Write output even if compressed result is larger than original.",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Preview planned outputs without modifying any files.",
    )
    parser.add_argument(
        "--quiet",
        action="store_true",
        help="Only print errors and the final summary.",
    )
    parser.add_argument(
        "-v",
        "--version",
        action="version",
        version=f"%(prog)s {__version__}",
    )
    return parser


def _is_supported_file(path: Path) -> bool:
    return path.is_file() and (is_image_file(path) or is_pdf_file(path))


def _iter_dir_files(directory: Path, recursive: bool) -> list[Path]:
    found: list[Path] = []
    if recursive:
        for root, dirnames, filenames in os.walk(directory):
            dirnames[:] = sorted(d for d in dirnames if d != DEFAULT_OUT_DIR_NAME)
            for name in sorted(filenames):
                candidate = Path(root) / name
                if _is_supported_file(candidate):
                    found.append(candidate)
    else:
        for entry in sorted(directory.iterdir()):
            if _is_supported_file(entry):
                found.append(entry)
    return found


def discover_inputs(raw_inputs: list[str], recursive: bool) -> tuple[list[Path], dict[Path, Path]]:
    """Expand files, globs, and directories into ordered unique files + relative root map."""
    collected: list[Path] = []
    seen: set[Path] = set()
    root_map: dict[Path, Path] = {}

    for raw in raw_inputs:
        has_glob = any(ch in raw for ch in ("*", "?", "["))
        matches = [Path(p) for p in sorted(glob.glob(raw, recursive=recursive))] if has_glob else [Path(raw)]
        if has_glob and not matches:
            raise FileNotFoundError(f"No files matched pattern: {raw}")

        for item in matches:
            if not item.exists():
                raise FileNotFoundError(f"Input path not found: {item}")
            if item.is_dir():
                dir_base = item.resolve()
                for child in _iter_dir_files(dir_base, recursive=recursive):
                    resolved = child.resolve()
                    if resolved not in seen:
                        seen.add(resolved)
                        collected.append(resolved)
                        root_map[resolved] = dir_base
            elif _is_supported_file(item):
                resolved = item.resolve()
                if resolved not in seen:
                    seen.add(resolved)
                    collected.append(resolved)
                    root_map[resolved] = resolved.parent
            else:
                raise ValueError(
                    f"Unsupported file type: {item} "
                    f"(supported: {', '.join(sorted(SUPPORTED_IMAGE_EXTS | {'.pdf'}))})"
                )

    return collected, root_map


def _default_output_root(sources: list[Path], root_map: dict[Path, Path]) -> Path:
    bases = [root_map[s] for s in sources]
    try:
        common = Path(os.path.commonpath([str(b) for b in bases]))
    except ValueError:
        common = Path.cwd()
    return common / DEFAULT_OUT_DIR_NAME


def _resolve_batch_dest(
    src: Path,
    target_ext: str,
    out_dir: Path,
    root_map: dict[Path, Path],
    opts: ProcessOptions,
) -> Path:
    if opts.in_place:
        return src
    base = root_map[src]
    try:
        rel = src.relative_to(base)
    except ValueError:
        rel = Path(src.name)
    return (out_dir / rel).with_suffix(f".{target_ext}")


def _validate_options(args: argparse.Namespace, source_count: int) -> tuple[ProcessOptions, str | None]:
    to_fmt = normalize_format(args.to_format) if args.to_format else None
    if to_fmt is not None and to_fmt not in TARGET_ALL_FORMATS:
        raise ValueError(
            f"Unsupported --to format {args.to_format!r}. Choose from: {', '.join(sorted(TARGET_ALL_FORMATS))}"
        )

    if args.quality is not None and not (1 <= args.quality <= 100):
        raise ValueError("--quality must be between 1 and 100")

    max_bytes = parse_size(args.max_size) if args.max_size else None

    merge = args.merge
    if (
        source_count > 1
        and args.output
        and args.output.suffix.lower() == ".pdf"
        and to_fmt in (None, "pdf")
    ):
        merge = True

    if args.in_place and (merge or args.split or to_fmt is not None):
        raise ValueError("--in-place can only be used for same-format compression (not --to, --merge, or --split)")

    if merge and args.split:
        raise ValueError("--merge and --split cannot be used together")

    opts = ProcessOptions(
        to_format=to_fmt,
        quality=args.quality,
        max_width=args.max_width,
        max_height=args.max_height,
        max_dim=args.max_dim,
        max_bytes=max_bytes,
        pdf_preset=args.preset,
        dpi=args.dpi,
        keep_exif=args.keep_exif,
        in_place=args.in_place,
        merge=merge,
        split=args.split,
        pages=args.pages,
        recursive=args.recursive,
        force=args.force,
        dry_run=args.dry_run,
    )
    return opts, to_fmt


def _print_results(results: list[FileResult], quiet: bool, dry_run: bool) -> int:
    errors = [r for r in results if r.action == "error"]
    if not quiet:
        for res in results:
            label = res.output.name if res.output else ", ".join(s.name for s in res.sources)
            if res.action == "error":
                print(f"  [ERR]  {label}: {res.detail}", file=sys.stderr)
            elif res.action == "dry_run":
                print(f"  [PLAN] {res.sources[0].name} -> {res.output} ({res.detail})")
            elif res.action == "kept_original":
                print(f"  [KEEP] {label}: {format_size(res.input_bytes)} ({res.detail})")
            else:
                if res.input_bytes > 0:
                    delta = f"{-res.saved_pct:+.1f}%"
                    size_str = f"{format_size(res.input_bytes)} -> {format_size(res.output_bytes)} ({delta})"
                else:
                    size_str = f"-> {format_size(res.output_bytes)}"
                detail = f" [{res.detail}]" if res.detail else ""
                print(f"  [OK]   {label}: {size_str}{detail}")

    if dry_run:
        print(f"Dry run complete: {len(results)} planned operation(s).")
        return 1 if errors else 0

    ok_results = [r for r in results if r.action != "error"]
    total_in = sum(r.input_bytes for r in ok_results)
    total_out = sum(r.output_bytes for r in ok_results)
    saved = total_in - total_out
    pct = (saved / total_in * 100.0) if total_in > 0 else 0.0

    print(
        f"\nProcessed {len(ok_results)} item(s)"
        + (f", {len(errors)} error(s)" if errors else "")
        + f": {format_size(total_in)} -> {format_size(total_out)} "
        + (f"(saved {format_size(saved)}, -{pct:.1f}%)" if saved >= 0 else f"(+{format_size(-saved)})")
    )
    return 1 if errors else 0


def run_cli(argv: list[str] | None = None) -> int:
    actual_argv = list(sys.argv[1:] if argv is None else argv)
    if actual_argv[:1] == ["send"]:
        from .transfer import run_send_cli

        return run_send_cli(actual_argv[1:])
    if actual_argv[:1] == ["pull"]:
        from .transfer import run_pull_cli

        return run_pull_cli(actual_argv[1:])

    parser = build_parser()
    args = parser.parse_args(actual_argv)

    try:
        sources, root_map = discover_inputs(args.inputs, recursive=args.recursive)
        opts, to_fmt = _validate_options(args, source_count=len(sources))
    except (ValueError, FileNotFoundError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 2

    if not sources:
        print("No supported image or PDF files found.", file=sys.stderr)
        return 2

    default_out_dir = _default_output_root(sources, root_map)
    explicit_out = args.output
    results: list[FileResult] = []

    if opts.merge:
        if explicit_out and explicit_out.suffix.lower() == ".pdf":
            dest = explicit_out
        else:
            out_dir = explicit_out if explicit_out else default_out_dir
            dest = out_dir / "merged.pdf"
        try:
            results.append(merge_to_pdf(sources, dest, opts))
        except Exception as exc:
            results.append(FileResult(sources=sources, output=dest, action="error", detail=str(exc)))
        return _print_results(results, quiet=args.quiet, dry_run=opts.dry_run)

    # Single-file explicit output path (e.g. `squeeze photo.png -o photo.webp`)
    single_explicit_file = (
        len(sources) == 1
        and explicit_out is not None
        and explicit_out.suffix != ""
        and not explicit_out.is_dir()
        and not opts.split
        and not (is_pdf_file(sources[0]) and to_fmt in TARGET_IMAGE_FORMATS)
    )

    out_dir = explicit_out if (explicit_out and not single_explicit_file) else default_out_dir

    for src in sources:
        try:
            if is_image_file(src):
                src_ext = normalize_format(src.suffix)
                target_ext = to_fmt or src_ext
                dest = (
                    explicit_out
                    if single_explicit_file and explicit_out is not None
                    else _resolve_batch_dest(src, target_ext, out_dir, root_map, opts)
                )
                if target_ext == "pdf":
                    results.append(image_to_compressed_pdf(src, dest, opts))
                else:
                    results.append(process_image_file(src, dest, opts))

            elif is_pdf_file(src):
                if opts.split:
                    target_dir = explicit_out if explicit_out else out_dir
                    results.extend(split_pdf_file(src, target_dir, opts))
                elif to_fmt in TARGET_IMAGE_FORMATS:
                    target_dir = explicit_out if explicit_out else out_dir
                    results.extend(pdf_to_images(src, target_dir, to_fmt, opts))
                elif to_fmt in (None, "pdf"):
                    dest = (
                        explicit_out
                        if single_explicit_file and explicit_out is not None
                        else _resolve_batch_dest(src, "pdf", out_dir, root_map, opts)
                    )
                    results.append(compress_pdf_file(src, dest, opts))
                else:
                    raise ValueError(f"Cannot convert PDF to {to_fmt!r}")

        except Exception as exc:
            results.append(FileResult(sources=[src], output=src, action="error", detail=str(exc)))

    return _print_results(results, quiet=args.quiet, dry_run=opts.dry_run)


def main() -> None:
    # Ensure UTF-8 console output on Windows where legacy codepages can choke on filenames.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(run_cli())


if __name__ == "__main__":
    main()
