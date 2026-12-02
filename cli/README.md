# squeeze-cli

One-command batch image and PDF converter/compressor.

## Running

```powershell
# Directly from this repo
.\bin\squeeze.cmd --help

# Or via uv / virtual environment Python
uv run --no-sync python -m squeeze.cli --help
```

To use `squeeze` from anywhere in PowerShell/CMD, add `c:\Users\risho\OneDrive\Desktop\coding\squeeze\cli\bin` to your Windows User `PATH` (or add `function squeeze { & "c:\Users\risho\OneDrive\Desktop\coding\squeeze\cli\bin\squeeze.ps1" @args }` to your PowerShell `$PROFILE`).

> **Note for Windows Smart App Control:** This uses `.cmd`/`.ps1` wrappers invoking `.venv\Scripts\python.exe -m squeeze.cli` directly so no unsigned `.exe` script shim is required.

## Examples

```powershell
# Compress images in a folder (writes to ./squeeze_out)
squeeze ./photos -q 80 --max-width 1920

# Convert PNG/HEIC photos to WebP recursively
squeeze ./photos -r --to webp

# Compress a PDF under 2 MB
squeeze report.pdf --max-size 2mb

# Combine images into one PDF
squeeze *.jpg --to pdf -o scan.pdf

# Export PDF pages as PNGs
squeeze slides.pdf --to png --dpi 150
```
