"""Multi-format document parser powered by Microsoft MarkItDown with native fallbacks."""

from __future__ import annotations

import csv
import io
import logging
import math
import tempfile
from pathlib import Path
from typing import Any

from openpyxl import load_workbook
from pypdf import PdfReader

logger = logging.getLogger(__name__)

_markitdown_instance: Any | None = None
_markitdown_attempted = False


def _get_markitdown() -> Any | None:
    """Lazily initialize Microsoft MarkItDown once; return None if unavailable."""
    global _markitdown_instance, _markitdown_attempted
    if _markitdown_attempted:
        return _markitdown_instance
    _markitdown_attempted = True
    try:
        from markitdown import MarkItDown

        _markitdown_instance = MarkItDown()
        logger.info("Microsoft MarkItDown parser initialized")
    except Exception as exc:
        logger.warning("MarkItDown unavailable; using native parsers: %s", exc)
        _markitdown_instance = None
    return _markitdown_instance


def _parse_with_markitdown(file_path: Path) -> str | None:
    md = _get_markitdown()
    if md is None:
        return None
    try:
        result = md.convert(str(file_path))
        text = (getattr(result, "text_content", "") or "").strip()
        return text or None
    except Exception as exc:
        logger.warning("MarkItDown failed for %s (%s); falling back to native parser", file_path.name, exc)
        return None


def parse_file(file_path: str | Path, content_type: str = "", filename: str = "") -> str:
    """Extract LLM-friendly Markdown/text from a file path on disk."""
    path = Path(file_path)
    md_text = _parse_with_markitdown(path)
    if md_text:
        return md_text
    data = path.read_bytes()
    return _parse_bytes_native(data, filename=filename or path.name, content_type=content_type)


def parse_bytes(data: bytes, filename: str = "", content_type: str = "") -> str:
    """Extract LLM-friendly Markdown/text from raw bytes via MarkItDown with native fallback."""
    ext = Path(filename).suffix.lower() or ".txt"
    md = _get_markitdown()
    if md is not None:
        try:
            with tempfile.NamedTemporaryFile(suffix=ext, delete=True) as tmp:
                tmp.write(data)
                tmp.flush()
                md_text = _parse_with_markitdown(Path(tmp.name))
                if md_text:
                    return md_text
        except Exception as exc:
            logger.warning("MarkItDown temp-file conversion failed for %s: %s", filename, exc)
    return _parse_bytes_native(data, filename=filename, content_type=content_type)


def _parse_bytes_native(data: bytes, filename: str = "", content_type: str = "") -> str:
    """Fallback native extraction based on extension or MIME type."""
    ext = Path(filename).suffix.lower()
    mime = content_type.lower()

    if ext == ".pdf" or "pdf" in mime:
        return _parse_pdf(data)
    if ext == ".csv" or "csv" in mime:
        return _parse_csv(data)
    if ext in {".xlsx", ".xlsm"} or "spreadsheet" in mime or "excel" in mime:
        return _parse_excel(data)
    return _parse_text(data)


def _parse_pdf(data: bytes) -> str:
    reader = PdfReader(io.BytesIO(data))
    pages: list[str] = []
    for idx, page in enumerate(reader.pages, start=1):
        text = (page.extract_text() or "").strip()
        if text:
            pages.append(f"[Page {idx}]\n{text}")
    return "\n\n".join(pages)


def _parse_csv(data: bytes) -> str:
    text = _parse_text(data)
    reader = csv.reader(io.StringIO(text))
    rows = [" | ".join(cell.strip() for cell in row) for row in reader if any(c.strip() for c in row)]
    return "\n".join(rows)


def _parse_excel(data: bytes) -> str:
    wb = load_workbook(io.BytesIO(data), data_only=True, read_only=True)
    sections: list[str] = []
    try:
        for sheet_name in wb.sheetnames:
            ws = wb[sheet_name]
            lines = [f"[Sheet: {sheet_name}]"]
            for row in ws.iter_rows(values_only=True):
                cells = [str(v).strip() for v in row if v is not None and str(v).strip()]
                if cells:
                    lines.append(" | ".join(cells))
            if len(lines) > 1:
                sections.append("\n".join(lines))
    finally:
        wb.close()
    return "\n\n".join(sections)


def _parse_text(data: bytes) -> str:
    try:
        return data.decode("utf-8").strip()
    except UnicodeDecodeError:
        return data.decode("latin-1", errors="replace").strip()


def estimate_tokens(text: str) -> int:
    """Fast heuristic token estimate (~4 chars/token)."""
    return max(1, math.ceil(len(text) / 4)) if text else 0


def chunk_text(
    text: str,
    chunk_size: int = 900,
    overlap: int = 150,
    base_metadata: dict[str, Any] | None = None,
) -> list[dict[str, Any]]:
    """Split text into overlapping chunks preferring newline/space boundaries."""
    cleaned = text.strip()
    if not cleaned:
        return []

    chunk_size = max(100, chunk_size)
    overlap = max(0, min(overlap, chunk_size // 2))
    step_base = chunk_size - overlap

    chunks: list[dict[str, Any]] = []
    start = 0
    idx = 0
    total_len = len(cleaned)

    while start < total_len:
        end = min(start + chunk_size, total_len)
        if end < total_len:
            newline_pos = cleaned.rfind("\n", start + step_base // 2, end)
            space_pos = cleaned.rfind(" ", start + step_base // 2, end)
            split_at = newline_pos if newline_pos > start else space_pos
            if split_at > start:
                end = split_at

        snippet = cleaned[start:end].strip()
        if snippet:
            meta = dict(base_metadata or {})
            meta.update({"char_start": start, "char_end": end})
            chunks.append(
                {
                    "chunk_index": idx,
                    "content": snippet,
                    "token_count": estimate_tokens(snippet),
                    "metadata": meta,
                }
            )
            idx += 1

        if end >= total_len:
            break
        start = max(start + 1, end - overlap)

    return chunks
