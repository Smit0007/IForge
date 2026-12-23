"""Standalone Cloud GPU QLoRA fine-tuning script (HF transformers + PEFT + bitsandbytes + TRL).

Example (config validation without GPU):
    python -m app.finetune.train_qlora --dataset exports/critic.jsonl --dry-run

Example (Cloud GPU training):
    python -m app.finetune.train_qlora \
        --dataset exports/critic.jsonl \
        --base-model meta-llama/Llama-3.1-8B-Instruct \
        --output-dir outputs/critic-qlora-v1 \
        --epochs 3 --lr 2e-4 --lora-r 16 --lora-alpha 32
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="AgentForge Cloud GPU QLoRA SFT trainer")
    parser.add_argument("--dataset", required=True, help="Path to exported JSONL SFT dataset")
    parser.add_argument(
        "--base-model",
        default="meta-llama/Llama-3.1-8B-Instruct",
        help="Hugging Face base model ID",
    )
    parser.add_argument(
        "--output-dir",
        default="./outputs/critic-qlora",
        help="Directory to write LoRA adapter weights and tokenizer",
    )
    parser.add_argument("--epochs", type=int, default=3, help="Number of training epochs")
    parser.add_argument("--lr", type=float, default=2e-4, help="Learning rate")
    parser.add_argument("--lora-r", type=int, default=16, help="LoRA rank r")
    parser.add_argument("--lora-alpha", type=int, default=32, help="LoRA scaling alpha")
    parser.add_argument("--lora-dropout", type=float, default=0.05, help="LoRA dropout rate")
    parser.add_argument("--batch-size", type=int, default=4, help="Per-device train batch size")
    parser.add_argument("--grad-accum", type=int, default=4, help="Gradient accumulation steps")
    parser.add_argument("--max-seq-length", type=int, default=2048, help="Max token sequence length")
    parser.add_argument("--dry-run", action="store_true", help="Validate config and dataset without GPU")
    return parser


def build_training_config(args: argparse.Namespace) -> dict[str, Any]:
    return {
        "base_model": args.base_model,
        "dataset": args.dataset,
        "output_dir": args.output_dir,
        "quantization": {
            "load_in_4bit": True,
            "bnb_4bit_quant_type": "nf4",
            "bnb_4bit_use_double_quant": True,
            "bnb_4bit_compute_dtype": "bfloat16",
        },
        "lora_config": {
            "r": args.lora_r,
            "lora_alpha": args.lora_alpha,
            "lora_dropout": args.lora_dropout,
            "bias": "none",
            "task_type": "CAUSAL_LM",
            "target_modules": [
                "q_proj",
                "k_proj",
                "v_proj",
                "o_proj",
                "gate_proj",
                "up_proj",
                "down_proj",
            ],
        },
        "trainer": {
            "num_train_epochs": args.epochs,
            "learning_rate": args.lr,
            "per_device_train_batch_size": args.batch_size,
            "gradient_accumulation_steps": args.grad_accum,
            "max_seq_length": args.max_seq_length,
            "lr_scheduler_type": "cosine",
            "warmup_ratio": 0.03,
            "logging_steps": 10,
            "save_strategy": "epoch",
            "bf16": True,
            "optim": "paged_adamw_8bit",
        },
    }


def validate_dataset(dataset_path: Path) -> tuple[bool, int, str]:
    if not dataset_path.exists():
        return False, 0, f"Dataset file not found: {dataset_path}"
    valid_rows = 0
    with dataset_path.open("r", encoding="utf-8") as handle:
        for line_no, raw in enumerate(handle, start=1):
            stripped = raw.strip()
            if not stripped:
                continue
            try:
                obj = json.loads(stripped)
            except json.JSONDecodeError as exc:
                return False, valid_rows, f"Invalid JSON on line {line_no}: {exc}"
            messages = obj.get("messages")
            if not isinstance(messages, list) or len(messages) < 2:
                return False, valid_rows, f"Line {line_no} missing valid 'messages' list"
            valid_rows += 1
    if valid_rows == 0:
        return False, 0, "Dataset file contains 0 valid records"
    return True, valid_rows, "ok"


def _validate_hyperparams(args: argparse.Namespace) -> None:
    if args.epochs < 1:
        raise ValueError("--epochs must be >= 1")
    if args.lr <= 0:
        raise ValueError("--lr must be > 0")
    if args.lora_r < 1 or args.lora_alpha < 1:
        raise ValueError("--lora-r and --lora-alpha must be >= 1")
    if not (0.0 <= args.lora_dropout < 1.0):
        raise ValueError("--lora-dropout must be in [0.0, 1.0)")


def run_training(args: argparse.Namespace) -> None:
    """Execute QLoRA fine-tuning on a CUDA GPU using transformers, peft, bitsandbytes, and trl."""
    import torch
    from datasets import load_dataset
    from peft import LoraConfig, prepare_model_for_kbit_training
    from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig, TrainingArguments
    from trl import SFTTrainer

    cfg = build_training_config(args)
    quant_cfg = cfg["quantization"]
    lora_dict = cfg["lora_config"]
    trainer_cfg = cfg["trainer"]

    bnb_config = BitsAndBytesConfig(
        load_in_4bit=quant_cfg["load_in_4bit"],
        bnb_4bit_quant_type=quant_cfg["bnb_4bit_quant_type"],
        bnb_4bit_use_double_quant=quant_cfg["bnb_4bit_use_double_quant"],
        bnb_4bit_compute_dtype=torch.bfloat16,
    )

    tokenizer = AutoTokenizer.from_pretrained(args.base_model, trust_remote_code=True)
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token

    model = AutoModelForCausalLM.from_pretrained(
        args.base_model,
        quantization_config=bnb_config,
        device_map="auto",
        trust_remote_code=True,
    )
    model.config.use_cache = False
    model = prepare_model_for_kbit_training(model)

    peft_config = LoraConfig(
        r=lora_dict["r"],
        lora_alpha=lora_dict["lora_alpha"],
        lora_dropout=lora_dict["lora_dropout"],
        bias=lora_dict["bias"],
        task_type=lora_dict["task_type"],
        target_modules=lora_dict["target_modules"],
    )

    dataset = load_dataset("json", data_files=args.dataset, split="train")

    def _format_example(example: dict[str, Any]) -> str:
        messages = example.get("messages", [])
        if hasattr(tokenizer, "apply_chat_template"):
            return tokenizer.apply_chat_template(messages, tokenize=False, add_generation_prompt=False)
        return "\n".join(f"{m['role']}: {m['content']}" for m in messages)

    training_args = TrainingArguments(
        output_dir=args.output_dir,
        num_train_epochs=trainer_cfg["num_train_epochs"],
        learning_rate=trainer_cfg["learning_rate"],
        per_device_train_batch_size=trainer_cfg["per_device_train_batch_size"],
        gradient_accumulation_steps=trainer_cfg["gradient_accumulation_steps"],
        lr_scheduler_type=trainer_cfg["lr_scheduler_type"],
        warmup_ratio=trainer_cfg["warmup_ratio"],
        logging_steps=trainer_cfg["logging_steps"],
        save_strategy=trainer_cfg["save_strategy"],
        bf16=trainer_cfg["bf16"],
        optim=trainer_cfg["optim"],
        report_to="none",
    )

    trainer = SFTTrainer(
        model=model,
        train_dataset=dataset,
        peft_config=peft_config,
        tokenizer=tokenizer,
        args=training_args,
        max_seq_length=trainer_cfg["max_seq_length"],
        formatting_func=_format_example,
    )

    trainer.train()
    output_path = Path(args.output_dir)
    output_path.mkdir(parents=True, exist_ok=True)
    trainer.model.save_pretrained(output_path)
    tokenizer.save_pretrained(output_path)


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    _validate_hyperparams(args)

    cfg = build_training_config(args)
    dataset_path = Path(args.dataset)

    if args.dry_run:
        exists_ok, count, detail = validate_dataset(dataset_path)
        payload = {
            "mode": "dry-run",
            "dataset_valid": exists_ok,
            "record_count": count,
            "dataset_status": detail,
            "config": cfg,
        }
        print(json.dumps(payload, indent=2))
        return 0

    ok, count, detail = validate_dataset(dataset_path)
    if not ok:
        print(f"Dataset validation failed: {detail}", file=sys.stderr)
        return 1
    print(f"Starting QLoRA training on {count} records -> {args.output_dir}")
    run_training(args)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
