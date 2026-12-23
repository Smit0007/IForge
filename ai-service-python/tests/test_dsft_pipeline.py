"""Unit tests for DSFT dataset pipeline, T4 preflight estimator, and TrainingProvider."""

from __future__ import annotations

import json
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.finetune.dataset_pipeline import (
    DatasetPipelineConfig,
    run_dataset_pipeline,
    verify_split_isolation,
)
from app.finetune.training_provider import (
    LocalArtifactStorage,
    ManualColabTrainingProvider,
    OfficialColabApiTrainingProvider,
    TrainingJobSpec,
    compute_file_sha256,
    estimate_t4_compatibility,
    run_hardware_preflight,
)


def _jsonl_row(user: str, assistant: str, quality_score: float | None = None) -> str:
    obj: dict = {
        "messages": [
            {"role": "system", "content": "You are a helpful domain assistant."},
            {"role": "user", "content": user},
            {"role": "assistant", "content": assistant},
        ]
    }
    if quality_score is not None:
        obj["quality_score"] = quality_score
    return json.dumps(obj)


class DatasetPipelineTests(unittest.TestCase):
    def test_validation_rejects_empty_malformed_and_invalid_schema(self) -> None:
        lines = [
            "",
            "{not valid json",
            json.dumps({"messages": [{"role": "user", "content": "only one"}]}),
            json.dumps(
                {
                    "messages": [
                        {"role": "wizard", "content": "hi"},
                        {"role": "assistant", "content": "hello"},
                    ]
                }
            ),
            json.dumps({"messages": [{"role": "user", "content": "hi"}, {"role": "system", "content": "ok"}]}),
            _jsonl_row("What is 2+2?", "2+2 equals 4."),
        ]
        res = run_dataset_pipeline(lines, DatasetPipelineConfig(train_ratio=1.0, val_ratio=0.0, test_ratio=0.0))
        self.assertEqual(res.stats.valid_count, 1)
        self.assertEqual(res.stats.rejected_count, 5)
        self.assertEqual(res.stats.rejection_reasons["empty_line"], 1)
        self.assertEqual(res.stats.rejection_reasons["malformed_json"], 1)
        self.assertEqual(res.stats.rejection_reasons["invalid_role"], 1)
        self.assertEqual(res.stats.rejection_reasons["missing_assistant"], 1)

    def test_exact_and_near_dedup_plus_pii_redaction(self) -> None:
        lines = [
            _jsonl_row(
                "Contact alice@example.com for the quarterly revenue audit report details.",
                "We reviewed the quarterly revenue audit report and verified all numbers.",
            ),
            # Exact duplicate
            _jsonl_row(
                "Contact alice@example.com for the quarterly revenue audit report details.",
                "We reviewed the quarterly revenue audit report and verified all numbers.",
            ),
            # Near duplicate
            _jsonl_row(
                "Contact bob@example.com for the quarterly revenue audit report details today.",
                "We reviewed the quarterly revenue audit report and verified all numbers.",
            ),
            # Distinct record
            _jsonl_row(
                "Explain binary search time complexity on sorted arrays.",
                "Binary search runs in O(log n) time and O(1) iterative space.",
            ),
        ]
        cfg = DatasetPipelineConfig(near_dup_threshold=0.80, train_ratio=1.0, val_ratio=0.0, test_ratio=0.0)
        res = run_dataset_pipeline(lines, cfg)
        self.assertEqual(res.stats.exact_duplicates_removed, 1)
        self.assertEqual(res.stats.near_duplicates_removed, 1)
        self.assertEqual(res.stats.valid_count, 2)
        self.assertEqual(res.stats.pii_redacted_count, 1)
        self.assertIn("[REDACTED_EMAIL]", json.dumps(res.train))
        self.assertNotIn("alice@example.com", json.dumps(res.train))

    def test_quality_threshold_and_split_isolation(self) -> None:
        lines = [
            _jsonl_row(f"Question number {i} about distributed systems.", f"Detailed answer {i} for systems.", quality_score=0.9)
            for i in range(10)
        ] + [
            _jsonl_row("Low quality question.", "Bad.", quality_score=0.2),
        ]
        cfg = DatasetPipelineConfig(
            dataset_id="ds-sys",
            dataset_version="v2",
            domain="software_engineering",
            min_quality_score=0.5,
            near_dup_threshold=0.95,
            train_ratio=0.7,
            val_ratio=0.2,
            test_ratio=0.1,
            seed=7,
        )
        res = run_dataset_pipeline(lines, cfg)
        self.assertEqual(res.stats.valid_count, 10)
        self.assertEqual(res.stats.rejection_reasons["below_quality_threshold"], 1)
        self.assertTrue(verify_split_isolation(res.train, res.val, res.test))
        self.assertEqual(len(res.sha256), 64)
        self.assertEqual(res.lineage["dataset_id"], "ds-sys")
        self.assertEqual(res.lineage["domain"], "software_engineering")

        with TemporaryDirectory() as tmp:
            paths = res.write_splits(tmp)
            self.assertTrue(paths["train"].exists())
            self.assertTrue(paths["val"].exists())
            self.assertTrue(paths["test"].exists())
            self.assertTrue(paths["manifest"].exists())


class TrainingProviderTests(unittest.TestCase):
    def test_hardware_preflight_runs_without_gpu(self) -> None:
        report = run_hardware_preflight(".")
        self.assertGreater(report.free_disk_gb, 0.0)
        self.assertIsInstance(report.warnings, list)

    def test_t4_compatibility_estimator(self) -> None:
        ok_report = estimate_t4_compatibility(
            "Qwen/Qwen2.5-3B-Instruct",
            max_seq_length=1024,
            batch_size=1,
            lora_r=16,
            load_in_4bit=True,
        )
        self.assertTrue(ok_report.compatible)
        self.assertIsNone(ok_report.recommended_config)

        big_report = estimate_t4_compatibility(
            "meta-llama/Llama-3.1-70B-Instruct",
            max_seq_length=4096,
            batch_size=4,
            lora_r=32,
            load_in_4bit=False,
        )
        self.assertFalse(big_report.compatible)
        self.assertIsNotNone(big_report.recommended_config)
        self.assertTrue(big_report.recommended_config["load_in_4bit"])

    def test_manual_colab_provider_and_mode_b_stub(self) -> None:
        with TemporaryDirectory() as tmp:
            provider = ManualColabTrainingProvider(tmp)
            spec = TrainingJobSpec(
                job_id="job-123",
                domain="finance",
                base_model="Qwen/Qwen2.5-3B-Instruct",
                dataset_version="v1",
                dataset_sha256="a" * 64,
                dataset_uri="local:///tmp/train.jsonl",
                output_dir=tmp,
            )
            manifest = provider.submit_job(spec)
            self.assertEqual(manifest["mode"], "A")
            self.assertEqual(manifest["status"], "AWAITING_MANUAL_RUN")
            self.assertTrue(Path(manifest["manifest_path"]).exists())
            self.assertTrue(Path(manifest["instructions_path"]).exists())
            self.assertEqual(provider.get_status("job-123")["status"], "AWAITING_MANUAL_RUN")
            self.assertEqual(provider.cancel_job("job-123")["status"], "CANCELLED")

            stub = OfficialColabApiTrainingProvider()
            with self.assertRaises(NotImplementedError):
                stub.submit_job(spec)

    def test_local_artifact_storage_sha256(self) -> None:
        with TemporaryDirectory() as tmp:
            src = Path(tmp) / "adapter.bin"
            src.write_bytes(b"agentforge-adapter-bytes")
            storage = LocalArtifactStorage(Path(tmp) / "store")
            uri, digest = storage.save_artifact(src, "job-1/adapter.bin")
            self.assertEqual(digest, compute_file_sha256(src))
            self.assertTrue(storage.verify_artifact(uri, digest))
            self.assertFalse(storage.verify_artifact(uri, "0" * 64))


if __name__ == "__main__":
    unittest.main()
