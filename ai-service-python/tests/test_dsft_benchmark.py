"""Unit tests for Workstream 4: Evaluation & Promotion Gate."""

from __future__ import annotations

import json
import unittest

from app.finetune.benchmark import (
    EVALUATION_DIMENSIONS,
    BenchmarkExample,
    PromotionThresholds,
    run_benchmark,
)


def _make_example(
    example_id: str,
    *,
    prompt: str = "Explain dependency injection.",
    expected_answer: str = "Provide dependencies from outside.",
    split: str = "test",
    is_training_data: bool = False,
    domain_accuracy: float = 0.85,
    instruction_following: float = 0.88,
    output_consistency: float = 0.84,
    reasoning_quality: float = 0.82,
    hallucination_rate: float = 0.02,
    rag_groundedness: float = 0.88,
    citation_correctness: float = 0.86,
    latency_ms: float = 420.0,
    token_consumption: float = 512.0,
) -> BenchmarkExample:
    return BenchmarkExample(
        example_id=example_id,
        prompt=prompt,
        expected_answer=expected_answer,
        split=split,
        is_training_data=is_training_data,
        domain_accuracy=domain_accuracy,
        instruction_following=instruction_following,
        output_consistency=output_consistency,
        reasoning_quality=reasoning_quality,
        hallucination_rate=hallucination_rate,
        rag_groundedness=rag_groundedness,
        citation_correctness=citation_correctness,
        latency_ms=latency_ms,
        token_consumption=token_consumption,
    )


class TestDsftBenchmark(unittest.TestCase):
    def test_benchmark_pass_with_human_approval(self) -> None:
        base = [_make_example("ex-1", domain_accuracy=0.80), _make_example("ex-2", domain_accuracy=0.82)]
        adapter = [_make_example("ex-1", domain_accuracy=0.90), _make_example("ex-2", domain_accuracy=0.92)]

        report = run_benchmark(
            dataset_version="ds-v1.0.0",
            base_model="Qwen/Qwen2.5-7B-Instruct",
            adapter_id="adapter-se-001",
            adapter_version="v1.0.0",
            base_examples=base,
            adapter_examples=adapter,
            human_approved=True,
        )

        self.assertTrue(report.can_promote)
        self.assertEqual(report.rejection_reasons, [])
        self.assertEqual(report.sample_count, 2)
        self.assertEqual(set(report.per_dimension_comparison.keys()), set(EVALUATION_DIMENSIONS))
        self.assertEqual(report.adapter_metrics["domain_accuracy"], 0.91)
        self.assertEqual(report.deltas["domain_accuracy"], 0.1)
        self.assertGreaterEqual(report.deltas["regression_delta"], 0.0)

        parsed = json.loads(report.to_json())
        self.assertEqual(parsed["dataset_version"], "ds-v1.0.0")
        self.assertEqual(parsed["base_model"], "Qwen/Qwen2.5-7B-Instruct")
        self.assertEqual(parsed["adapter_id"], "adapter-se-001")
        self.assertEqual(parsed["adapter_version"], "v1.0.0")
        self.assertTrue(parsed["timestamp"])
        self.assertTrue(parsed["can_promote"])

    def test_benchmark_unapproved_rejection(self) -> None:
        base = [_make_example("ex-1")]
        adapter = [_make_example("ex-1", domain_accuracy=0.92)]

        report = run_benchmark(
            dataset_version="ds-v1.0.0",
            base_model="Qwen/Qwen2.5-7B-Instruct",
            adapter_id="adapter-se-002",
            adapter_version="v1.0.1",
            base_examples=base,
            adapter_examples=adapter,
            human_approved=False,
        )

        self.assertFalse(report.can_promote)
        self.assertTrue(any("human approval" in reason.lower() for reason in report.rejection_reasons))

    def test_benchmark_regression_rejection(self) -> None:
        base = [_make_example("ex-1", reasoning_quality=0.90)]
        adapter = [_make_example("ex-1", reasoning_quality=0.75)]  # -0.15 regression

        report = run_benchmark(
            dataset_version="ds-v1.0.0",
            base_model="Qwen/Qwen2.5-7B-Instruct",
            adapter_id="adapter-se-003",
            adapter_version="v1.0.2",
            base_examples=base,
            adapter_examples=adapter,
            thresholds=PromotionThresholds(max_regression_tolerance=0.02),
            human_approved=True,
        )

        self.assertFalse(report.can_promote)
        self.assertEqual(report.deltas["regression_delta"], -0.15)
        self.assertTrue(any("regression" in reason.lower() for reason in report.rejection_reasons))

    def test_benchmark_hallucination_rejection(self) -> None:
        base = [_make_example("ex-1", hallucination_rate=0.01)]
        adapter = [_make_example("ex-1", hallucination_rate=0.09)]

        report = run_benchmark(
            dataset_version="ds-v1.0.0",
            base_model="Qwen/Qwen2.5-7B-Instruct",
            adapter_id="adapter-se-004",
            adapter_version="v1.0.3",
            base_examples=base,
            adapter_examples=adapter,
            thresholds=PromotionThresholds(max_hallucination_rate=0.05),
            human_approved=True,
        )

        self.assertFalse(report.can_promote)
        self.assertTrue(any("hallucination_rate" in reason for reason in report.rejection_reasons))

    def test_benchmark_enforces_identical_dataset(self) -> None:
        base = [_make_example("ex-1", prompt="Prompt A"), _make_example("ex-2", prompt="Prompt B")]
        mismatched = [_make_example("ex-1", prompt="Prompt A"), _make_example("ex-3", prompt="Prompt C")]

        with self.assertRaisesRegex(ValueError, "Dataset mismatch"):
            run_benchmark(
                dataset_version="ds-v1.0.0",
                base_model="Qwen/Qwen2.5-7B-Instruct",
                adapter_id="adapter-se-005",
                adapter_version="v1.0.4",
                base_examples=base,
                adapter_examples=mismatched,
                human_approved=True,
            )

    def test_benchmark_rejects_training_data(self) -> None:
        train_example = [_make_example("ex-train", split="train", is_training_data=True)]

        with self.assertRaisesRegex(ValueError, "Training data detected"):
            run_benchmark(
                dataset_version="ds-v1.0.0",
                base_model="Qwen/Qwen2.5-7B-Instruct",
                adapter_id="adapter-se-006",
                adapter_version="v1.0.5",
                base_examples=train_example,
                adapter_examples=train_example,
                human_approved=True,
            )


if __name__ == "__main__":
    unittest.main()
