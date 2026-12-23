"""Dataset validation, deduplication, PII redaction, and split-isolation pipeline for DSFT."""

from __future__ import annotations

import hashlib
import json
import random
import re
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Iterable

from app.finetune.exporter import redact_pii

PIPELINE_VERSION = "1.0.0"
VALID_ROLES = frozenset({"system", "user", "assistant", "tool"})
_TOKEN_SPLIT_RE = re.compile(r"[a-z0-9]+")


def _normalize_text(text: str) -> str:
    return re.sub(r"\s+", " ", (text or "").strip().lower())


def _canonical_messages_text(messages: list[dict[str, str]]) -> str:
    return "\n".join(f"{m['role']}:{_normalize_text(m['content'])}" for m in messages)


def _sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def _shingle_set(text: str, k: int = 3) -> set[str]:
    tokens = _TOKEN_SPLIT_RE.findall(_normalize_text(text))
    if not tokens:
        return set()
    if len(tokens) < k:
        return {" ".join(tokens)}
    return {" ".join(tokens[i : i + k]) for i in range(len(tokens) - k + 1)}


def jaccard_similarity(a: set[str], b: set[str]) -> float:
    if not a or not b:
        return 0.0
    union = len(a | b)
    return len(a & b) / union if union else 0.0


@dataclass(slots=True)
class DatasetPipelineConfig:
    dataset_id: str = "ds-unnamed"
    dataset_version: str = "v1"
    domain: str = "general"
    source: str = "manual-upload"
    near_dup_threshold: float = 0.85
    shingle_size: int = 3
    min_quality_score: float = 0.0
    min_assistant_chars: int = 1
    train_ratio: float = 0.8
    val_ratio: float = 0.1
    test_ratio: float = 0.1
    seed: int = 42
    redact_pii_enabled: bool = True

    def validate(self) -> None:
        total = self.train_ratio + self.val_ratio + self.test_ratio
        if abs(total - 1.0) > 1e-6:
            raise ValueError(f"Split ratios must sum to 1.0, got {total:.4f}")
        if not (0.0 < self.near_dup_threshold <= 1.0):
            raise ValueError("near_dup_threshold must be in (0.0, 1.0]")
        if self.min_assistant_chars < 1:
            raise ValueError("min_assistant_chars must be >= 1")


@dataclass(slots=True)
class RejectedRecord:
    line_no: int
    reason: str
    detail: str = ""


@dataclass(slots=True)
class DatasetStats:
    total_lines: int = 0
    valid_count: int = 0
    rejected_count: int = 0
    exact_duplicates_removed: int = 0
    near_duplicates_removed: int = 0
    pii_redacted_count: int = 0
    rejection_reasons: dict[str, int] = field(default_factory=dict)
    split_counts: dict[str, int] = field(default_factory=lambda: {"train": 0, "val": 0, "test": 0})
    avg_user_chars: float = 0.0
    avg_assistant_chars: float = 0.0
    avg_tokens_estimate: float = 0.0

    def record_rejection(self, reason: str) -> None:
        self.rejected_count += 1
        self.rejection_reasons[reason] = self.rejection_reasons.get(reason, 0) + 1


@dataclass(slots=True)
class DatasetPipelineResult:
    train: list[dict[str, Any]]
    val: list[dict[str, Any]]
    test: list[dict[str, Any]]
    rejected: list[RejectedRecord]
    stats: DatasetStats
    sha256: str
    lineage: dict[str, Any]

    def to_manifest_dict(self) -> dict[str, Any]:
        return {
            "sha256": self.sha256,
            "lineage": self.lineage,
            "stats": asdict(self.stats),
            "rejected_sample": [asdict(r) for r in self.rejected[:25]],
        }

    def write_splits(self, output_dir: str | Path) -> dict[str, Path]:
        out = Path(output_dir)
        out.mkdir(parents=True, exist_ok=True)
        paths: dict[str, Path] = {}
        for split_name, records in (("train", self.train), ("val", self.val), ("test", self.test)):
            target = out / f"{split_name}.jsonl"
            with target.open("w", encoding="utf-8") as handle:
                for rec in records:
                    handle.write(json.dumps(rec, ensure_ascii=False, sort_keys=True) + "\n")
            paths[split_name] = target
        manifest_path = out / "manifest.json"
        manifest_path.write_text(json.dumps(self.to_manifest_dict(), indent=2), encoding="utf-8")
        paths["manifest"] = manifest_path
        return paths


def validate_record_schema(obj: Any) -> tuple[bool, str, str]:
    if not isinstance(obj, dict):
        return False, "invalid_schema", "Record must be a JSON object"
    messages = obj.get("messages")
    if not isinstance(messages, list) or len(messages) < 2:
        return False, "invalid_schema", "'messages' must be a list with at least 2 items"
    has_assistant = False
    for idx, msg in enumerate(messages):
        if not isinstance(msg, dict):
            return False, "invalid_schema", f"messages[{idx}] must be an object"
        role = msg.get("role")
        content = msg.get("content")
        if role not in VALID_ROLES:
            return False, "invalid_role", f"messages[{idx}] has unsupported role: {role!r}"
        if not isinstance(content, str) or not content.strip():
            return False, "empty_content", f"messages[{idx}] has empty content"
        if role == "assistant":
            has_assistant = True
    if not has_assistant:
        return False, "missing_assistant", "Conversation must include at least one assistant message"
    return True, "ok", ""


def verify_split_isolation(
    train: Iterable[dict[str, Any]],
    val: Iterable[dict[str, Any]],
    test: Iterable[dict[str, Any]],
) -> bool:
    """Return True iff train, val, and test have zero exact canonical content overlap."""
    sets = [
        {_sha256_text(_canonical_messages_text(r["messages"])) for r in split}
        for split in (train, val, test)
    ]
    return not ((sets[0] & sets[1]) or (sets[0] & sets[2]) or (sets[1] & sets[2]))


def _extract_quality_score(obj: dict[str, Any]) -> float | None:
    raw = obj.get("quality_score")
    if raw is None and isinstance(obj.get("metadata"), dict):
        raw = obj["metadata"].get("quality_score")
    if raw is None:
        return None
    try:
        return float(raw)
    except (TypeError, ValueError):
        return None


def _serialize_canonical(records: list[dict[str, Any]]) -> str:
    return "\n".join(json.dumps(r, ensure_ascii=False, sort_keys=True) for r in records)


def run_dataset_pipeline(
    raw_lines: Iterable[str],
    config: DatasetPipelineConfig | None = None,
) -> DatasetPipelineResult:
    cfg = config or DatasetPipelineConfig()
    cfg.validate()

    stats = DatasetStats()
    rejected: list[RejectedRecord] = []
    accepted: list[dict[str, Any]] = []
    seen_hashes: set[str] = set()
    accepted_shingles: list[set[str]] = []
    user_chars_total = 0
    assistant_chars_total = 0

    for line_no, raw in enumerate(raw_lines, start=1):
        stats.total_lines += 1
        stripped = (raw or "").strip()
        if not stripped:
            stats.record_rejection("empty_line")
            rejected.append(RejectedRecord(line_no, "empty_line", "Blank line"))
            continue

        try:
            obj = json.loads(stripped)
        except json.JSONDecodeError as exc:
            stats.record_rejection("malformed_json")
            rejected.append(RejectedRecord(line_no, "malformed_json", str(exc)))
            continue

        ok, reason, detail = validate_record_schema(obj)
        if not ok:
            stats.record_rejection(reason)
            rejected.append(RejectedRecord(line_no, reason, detail))
            continue

        score = _extract_quality_score(obj)
        if score is not None and score < cfg.min_quality_score:
            stats.record_rejection("below_quality_threshold")
            rejected.append(
                RejectedRecord(
                    line_no,
                    "below_quality_threshold",
                    f"quality_score={score} < {cfg.min_quality_score}",
                )
            )
            continue

        cleaned_messages: list[dict[str, str]] = []
        pii_found = False
        for msg in obj["messages"]:
            original = msg["content"]
            scrubbed = redact_pii(original) if cfg.redact_pii_enabled else original
            if scrubbed != original:
                pii_found = True
            cleaned_messages.append({"role": msg["role"], "content": scrubbed.strip()})

        assistant_text = "\n".join(m["content"] for m in cleaned_messages if m["role"] == "assistant")
        if len(assistant_text) < cfg.min_assistant_chars:
            stats.record_rejection("assistant_too_short")
            rejected.append(
                RejectedRecord(
                    line_no,
                    "assistant_too_short",
                    f"len={len(assistant_text)} < {cfg.min_assistant_chars}",
                )
            )
            continue

        canonical = _canonical_messages_text(cleaned_messages)
        content_hash = _sha256_text(canonical)
        if content_hash in seen_hashes:
            stats.exact_duplicates_removed += 1
            stats.record_rejection("exact_duplicate")
            rejected.append(RejectedRecord(line_no, "exact_duplicate", content_hash[:12]))
            continue

        shingles = _shingle_set(canonical, k=cfg.shingle_size)
        is_near_dup = False
        if cfg.near_dup_threshold < 1.0 and shingles:
            for existing in accepted_shingles:
                if jaccard_similarity(shingles, existing) >= cfg.near_dup_threshold:
                    is_near_dup = True
                    break
        if is_near_dup:
            stats.near_duplicates_removed += 1
            stats.record_rejection("near_duplicate")
            rejected.append(
                RejectedRecord(line_no, "near_duplicate", f">= {cfg.near_dup_threshold:.2f} Jaccard")
            )
            continue

        seen_hashes.add(content_hash)
        accepted_shingles.append(shingles)
        if pii_found:
            stats.pii_redacted_count += 1

        user_text = "\n".join(m["content"] for m in cleaned_messages if m["role"] == "user")
        user_chars_total += len(user_text)
        assistant_chars_total += len(assistant_text)

        metadata = dict(obj.get("metadata") or {})
        metadata.update(
            {
                "content_hash": content_hash,
                "domain": metadata.get("domain") or cfg.domain,
                "pii_redacted": pii_found,
                "dataset_id": cfg.dataset_id,
                "dataset_version": cfg.dataset_version,
            }
        )
        record: dict[str, Any] = {"messages": cleaned_messages, "metadata": metadata}
        if score is not None:
            record["quality_score"] = score
        accepted.append(record)

    # Deterministic shuffled split using unique content hashes (zero leakage)
    rng = random.Random(cfg.seed)
    indexed = list(accepted)
    rng.shuffle(indexed)

    n = len(indexed)
    n_train = int(n * cfg.train_ratio)
    n_val = int(n * cfg.val_ratio)
    train = indexed[:n_train]
    val = indexed[n_train : n_train + n_val]
    test = indexed[n_train + n_val :]
    if n >= 3 and len(val) == 0 and cfg.val_ratio > 0:
        val = [train.pop()]
    if n >= 3 and len(test) == 0 and cfg.test_ratio > 0:
        test = [train.pop()]

    if not verify_split_isolation(train, val, test):  # pragma: no cover - defensive invariant
        raise RuntimeError("Split isolation check failed: leakage detected across splits")

    stats.valid_count = n
    stats.split_counts = {"train": len(train), "val": len(val), "test": len(test)}
    if n > 0:
        stats.avg_user_chars = round(user_chars_total / n, 2)
        stats.avg_assistant_chars = round(assistant_chars_total / n, 2)
        stats.avg_tokens_estimate = round((user_chars_total + assistant_chars_total) / (4.0 * n), 2)

    sha256 = _sha256_text(_serialize_canonical(accepted))
    lineage = {
        "dataset_id": cfg.dataset_id,
        "dataset_version": cfg.dataset_version,
        "domain": cfg.domain,
        "source": cfg.source,
        "pipeline_version": PIPELINE_VERSION,
        "created_at": datetime.now(timezone.utc).isoformat(),
        "sha256": sha256,
        "config": asdict(cfg),
    }

    return DatasetPipelineResult(
        train=train,
        val=val,
        test=test,
        rejected=rejected,
        stats=stats,
        sha256=sha256,
        lineage=lineage,
    )


def run_dataset_pipeline_file(
    input_path: str | Path,
    config: DatasetPipelineConfig | None = None,
) -> DatasetPipelineResult:
    path = Path(input_path)
    if not path.exists():
        raise FileNotFoundError(f"Dataset file not found: {path}")
    with path.open("r", encoding="utf-8") as handle:
        return run_dataset_pipeline(handle, config=config)
