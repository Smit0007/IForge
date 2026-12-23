"""Hardware preflight, T4 16GB VRAM estimator, artifact storage, and TrainingProvider abstraction."""

from __future__ import annotations

import abc
import hashlib
import json
import os
import shutil
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

T4_VRAM_GB = 16.0
T4_USABLE_VRAM_GB = 14.5  # Reserve ~1.5GB for CUDA context and fragmentation


def compute_file_sha256(file_path: str | Path) -> str:
    digest = hashlib.sha256()
    with Path(file_path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def verify_file_sha256(file_path: str | Path, expected_sha256: str) -> bool:
    actual = compute_file_sha256(file_path)
    return actual.lower() == expected_sha256.strip().lower()


@dataclass(slots=True)
class HardwarePreflightReport:
    cuda_available: bool
    gpu_model: str | None
    vram_gb: float
    torch_version: str | None
    torch_cuda_version: str | None
    system_ram_gb: float
    free_disk_gb: float
    warnings: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


def run_hardware_preflight(disk_path: str | Path = ".") -> HardwarePreflightReport:
    """Inspect local compute environment without failing when optional GPU packages are absent."""
    warnings: list[str] = []
    cuda_available = False
    gpu_model: str | None = None
    vram_gb = 0.0
    torch_version: str | None = None
    torch_cuda_version: str | None = None

    try:
        import torch  # type: ignore[import-not-found]

        torch_version = getattr(torch, "__version__", None)
        torch_cuda_version = getattr(torch.version, "cuda", None)
        cuda_available = bool(torch.cuda.is_available())
        if cuda_available:
            props = torch.cuda.get_device_properties(0)
            gpu_model = getattr(props, "name", "Unknown CUDA GPU")
            vram_gb = round(float(getattr(props, "total_memory", 0)) / (1024**3), 2)
        else:
            warnings.append("CUDA is not available in the current environment.")
    except ModuleNotFoundError:
        warnings.append("PyTorch is not installed; skipping CUDA probe.")

    system_ram_gb = 0.0
    try:
        import psutil  # type: ignore[import-not-found]

        system_ram_gb = round(psutil.virtual_memory().total / (1024**3), 2)
    except ModuleNotFoundError:
        warnings.append("psutil is not installed; system RAM probe unavailable.")

    disk = shutil.disk_usage(disk_path)
    free_disk_gb = round(disk.free / (1024**3), 2)
    if free_disk_gb < 15.0:
        warnings.append(f"Low free disk space ({free_disk_gb:.1f} GB); recommend >= 20 GB for QLoRA.")

    return HardwarePreflightReport(
        cuda_available=cuda_available,
        gpu_model=gpu_model,
        vram_gb=vram_gb,
        torch_version=torch_version,
        torch_cuda_version=torch_cuda_version,
        system_ram_gb=system_ram_gb,
        free_disk_gb=free_disk_gb,
        warnings=warnings,
    )


def _infer_model_params_billions(base_model: str) -> float:
    lower = base_model.lower()
    for marker, size in (
        ("70b", 70.0),
        ("32b", 32.0),
        ("14b", 14.0),
        ("13b", 13.0),
        ("8b", 8.0),
        ("7b", 7.0),
        ("3b", 3.0),
        ("1.5b", 1.5),
        ("1b", 1.0),
    ):
        if marker in lower:
            return size
    return 7.0


@dataclass(slots=True)
class T4CompatibilityReport:
    compatible: bool
    estimated_vram_gb: float
    usable_vram_gb: float
    diagnostics: list[str]
    recommended_config: dict[str, Any] | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


def estimate_t4_compatibility(
    base_model: str,
    *,
    max_seq_length: int = 2048,
    batch_size: int = 2,
    grad_accum: int = 4,
    lora_r: int = 16,
    load_in_4bit: bool = True,
    available_vram_gb: float = T4_USABLE_VRAM_GB,
) -> T4CompatibilityReport:
    """Estimate VRAM footprint for QLoRA/LoRA SFT on a 16GB Google Colab T4."""
    params_b = _infer_model_params_billions(base_model)
    bytes_per_param = 0.55 if load_in_4bit else 2.0
    weights_gb = params_b * bytes_per_param
    # LoRA adapters + 8-bit paged optimizer states scale modestly with rank
    adapter_and_opt_gb = 0.5 + (lora_r / 16.0) * (0.4 if params_b <= 8.0 else 1.2)
    # Activation memory with gradient checkpointing enabled
    activations_gb = (batch_size * (max_seq_length / 1024.0)) * (params_b / 7.0) * 1.15
    overhead_gb = 1.2

    total_gb = round(weights_gb + adapter_and_opt_gb + activations_gb + overhead_gb, 2)
    compatible = total_gb <= available_vram_gb

    diagnostics = [
        f"Base model ~{params_b:.1f}B params ({'4-bit NF4' if load_in_4bit else 'FP16/BF16'}): {weights_gb:.2f} GB",
        f"LoRA (r={lora_r}) + optimizer states: {adapter_and_opt_gb:.2f} GB",
        f"Activations (batch_size={batch_size}, seq={max_seq_length}): {activations_gb:.2f} GB",
        f"CUDA/framework overhead: {overhead_gb:.2f} GB",
        f"Total estimated: {total_gb:.2f} GB vs usable T4 VRAM: {available_vram_gb:.2f} GB",
    ]

    recommended_config: dict[str, Any] | None = None
    if not compatible:
        rec_seq = min(max_seq_length, 1024)
        rec_batch = 1
        rec_grad_accum = max(grad_accum, batch_size * grad_accum)
        rec_lora_r = min(lora_r, 8)
        recommended_config = {
            "base_model": base_model if params_b <= 8.0 else "Qwen/Qwen2.5-3B-Instruct",
            "load_in_4bit": True,
            "max_seq_length": rec_seq,
            "per_device_train_batch_size": rec_batch,
            "gradient_accumulation_steps": rec_grad_accum,
            "lora_r": rec_lora_r,
            "gradient_checkpointing": True,
            "optim": "paged_adamw_8bit",
        }
        diagnostics.append(
            f"Exceeds T4 budget by {total_gb - available_vram_gb:.2f} GB; "
            f"try 4-bit QLoRA with max_seq_length={rec_seq}, batch_size=1, lora_r={rec_lora_r}."
        )

    return T4CompatibilityReport(
        compatible=compatible,
        estimated_vram_gb=total_gb,
        usable_vram_gb=available_vram_gb,
        diagnostics=diagnostics,
        recommended_config=recommended_config,
    )


@dataclass(slots=True)
class CheckpointMetadata:
    job_id: str
    step: int
    epoch: float
    uri: str
    sha256: str
    created_at: str = field(default_factory=lambda: datetime.now(timezone.utc).isoformat())
    metrics: dict[str, float] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


class ArtifactStorage(abc.ABC):
    """Storage abstraction for dataset artifacts, checkpoints, and exported LoRA adapters."""

    @abc.abstractmethod
    def save_artifact(self, local_path: str | Path, remote_key: str) -> tuple[str, str]:
        """Store a local file and return (uri, sha256)."""

    @abc.abstractmethod
    def verify_artifact(self, uri: str, expected_sha256: str) -> bool:
        """Verify stored artifact integrity against expected SHA-256."""


class LocalArtifactStorage(ArtifactStorage):
    """Filesystem-backed artifact storage for local development and tests."""

    def __init__(self, root_dir: str | Path) -> None:
        self.root_dir = Path(root_dir).resolve()
        self.root_dir.mkdir(parents=True, exist_ok=True)

    def save_artifact(self, local_path: str | Path, remote_key: str) -> tuple[str, str]:
        src = Path(local_path)
        if not src.exists():
            raise FileNotFoundError(f"Source artifact not found: {src}")
        dest = (self.root_dir / remote_key.lstrip("/")).resolve()
        if self.root_dir not in dest.parents and dest != self.root_dir:
            raise ValueError(f"Path traversal detected for remote_key: {remote_key!r}")
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dest)
        return f"local://{dest.as_posix()}", compute_file_sha256(dest)

    def verify_artifact(self, uri: str, expected_sha256: str) -> bool:
        raw = uri.removeprefix("local://")
        path = Path(raw)
        if not path.exists():
            return False
        return verify_file_sha256(path, expected_sha256)


class S3CompatibleArtifactStorage(ArtifactStorage):
    """URI helper for S3-compatible buckets using short-lived env/presigned credentials.

    Permanent credentials are never embedded in notebooks or manifests.
    """

    def __init__(self, bucket: str, prefix: str = "agentforge-dsft") -> None:
        self.bucket = bucket.strip()
        self.prefix = prefix.strip("/")

    def build_uri(self, remote_key: str) -> str:
        key = remote_key.lstrip("/")
        full_key = f"{self.prefix}/{key}" if self.prefix else key
        return f"s3://{self.bucket}/{full_key}"

    def save_artifact(self, local_path: str | Path, remote_key: str) -> tuple[str, str]:
        raise NotImplementedError(
            "Direct S3 upload requires runtime boto3 + short-lived STS/presigned credentials; "
            "use build_uri() and pass a presigned PUT URL to the Colab notebook."
        )

    def verify_artifact(self, uri: str, expected_sha256: str) -> bool:
        raise NotImplementedError(
            "Remote S3 SHA-256 verification should be executed via presigned GET or backend worker."
        )


@dataclass(slots=True)
class TrainingJobSpec:
    job_id: str
    domain: str
    base_model: str
    dataset_version: str
    dataset_sha256: str
    dataset_uri: str
    output_dir: str
    epochs: int = 3
    learning_rate: float = 2e-4
    lora_r: int = 16
    lora_alpha: int = 32
    lora_dropout: float = 0.05
    batch_size: int = 2
    grad_accum: int = 4
    max_seq_length: int = 1024
    load_in_4bit: bool = True
    callback_url: str | None = None


class TrainingProvider(abc.ABC):
    """Provider abstraction decoupling AgentForge from specific GPU training backends."""

    @abc.abstractmethod
    def prepare_job(self, spec: TrainingJobSpec) -> dict[str, Any]:
        """Validate compatibility and prepare job metadata/bundle."""

    @abc.abstractmethod
    def submit_job(self, spec: TrainingJobSpec) -> dict[str, Any]:
        """Submit or return instructions for launching the training job."""

    @abc.abstractmethod
    def get_status(self, job_id: str) -> dict[str, Any]:
        """Return current job status."""

    @abc.abstractmethod
    def cancel_job(self, job_id: str) -> dict[str, Any]:
        """Cancel or mark job as cancelled."""


class ManualColabTrainingProvider(TrainingProvider):
    """Mode A: Prepares a reproducible job bundle & instructions for manual Colab T4 execution."""

    NOTEBOOK_PATH = "ai-service-python/notebooks/agentforge_colab_t4_sft.ipynb"

    def __init__(self, bundle_root: str | Path) -> None:
        self.bundle_root = Path(bundle_root).resolve()
        self.bundle_root.mkdir(parents=True, exist_ok=True)
        self._jobs: dict[str, dict[str, Any]] = {}

    def prepare_job(self, spec: TrainingJobSpec) -> dict[str, Any]:
        compat = estimate_t4_compatibility(
            spec.base_model,
            max_seq_length=spec.max_seq_length,
            batch_size=spec.batch_size,
            grad_accum=spec.grad_accum,
            lora_r=spec.lora_r,
            load_in_4bit=spec.load_in_4bit,
        )
        job_dir = self.bundle_root / spec.job_id
        job_dir.mkdir(parents=True, exist_ok=True)

        manifest = {
            "provider": "manual_colab_t4",
            "mode": "A",
            "job_id": spec.job_id,
            "domain": spec.domain,
            "base_model": spec.base_model,
            "dataset_version": spec.dataset_version,
            "dataset_sha256": spec.dataset_sha256,
            "dataset_uri": spec.dataset_uri,
            "notebook_path": self.NOTEBOOK_PATH,
            "t4_compatibility": compat.to_dict(),
            "hyperparams": {
                "epochs": spec.epochs,
                "learning_rate": spec.learning_rate,
                "lora_r": spec.lora_r,
                "lora_alpha": spec.lora_alpha,
                "lora_dropout": spec.lora_dropout,
                "batch_size": spec.batch_size,
                "grad_accum": spec.grad_accum,
                "max_seq_length": spec.max_seq_length,
                "load_in_4bit": spec.load_in_4bit,
            },
            "callback_url": spec.callback_url,
            "created_at": datetime.now(timezone.utc).isoformat(),
            "status": "READY_FOR_COLAB",
        }
        manifest_path = job_dir / "job_manifest.json"
        manifest_path.write_text(json.dumps(manifest, indent=2), encoding="utf-8")

        instructions = (
            f"# AgentForge Colab T4 Training Instructions ({spec.job_id})\n\n"
            f"1. Open `{self.NOTEBOOK_PATH}` in Google Colab.\n"
            "2. Select **Runtime -> Change runtime type -> T4 GPU**.\n"
            f"3. Set `JOB_ID={spec.job_id}` and `DATASET_SHA256={spec.dataset_sha256}`.\n"
            "4. Provide a short-lived auth token at runtime (never commit secrets).\n"
            "5. Run all cells to train, export adapter, verify SHA-256, and report back.\n"
        )
        instructions_path = job_dir / "colab_instructions.md"
        instructions_path.write_text(instructions, encoding="utf-8")

        manifest["bundle_dir"] = job_dir.as_posix()
        manifest["manifest_path"] = manifest_path.as_posix()
        manifest["instructions_path"] = instructions_path.as_posix()
        self._jobs[spec.job_id] = manifest
        return manifest

    def submit_job(self, spec: TrainingJobSpec) -> dict[str, Any]:
        manifest = self.prepare_job(spec)
        manifest["status"] = "AWAITING_MANUAL_RUN"
        return manifest

    def get_status(self, job_id: str) -> dict[str, Any]:
        job = self._jobs.get(job_id)
        if not job:
            return {"job_id": job_id, "status": "UNKNOWN", "provider": "manual_colab_t4"}
        return {"job_id": job_id, "status": job["status"], "provider": "manual_colab_t4"}

    def cancel_job(self, job_id: str) -> dict[str, Any]:
        if job_id in self._jobs:
            self._jobs[job_id]["status"] = "CANCELLED"
        return {"job_id": job_id, "status": "CANCELLED", "provider": "manual_colab_t4"}


class OfficialColabApiTrainingProvider(TrainingProvider):
    """Mode B stub documenting official Google Colab Enterprise / API integration requirements.

    Does NOT implement unsupported browser automation or remote-control workarounds.
    Required before enabling:
      1. Google Cloud / Colab Enterprise OAuth2 or service account credentials via secret manager.
      2. Official notebook execution runtime template ID and region.
      3. Presigned object storage bucket URI for dataset input and adapter/checkpoint output.
      4. Signed HTTPS callback endpoint for job start/checkpoint/complete/failed events.
    """

    def prepare_job(self, spec: TrainingJobSpec) -> dict[str, Any]:
        raise NotImplementedError(
            "OfficialColabApiTrainingProvider (Mode B) is a stub pending official Colab API "
            "credentials and runtime template configuration. Use ManualColabTrainingProvider (Mode A)."
        )

    def submit_job(self, spec: TrainingJobSpec) -> dict[str, Any]:
        raise NotImplementedError("Mode B requires official Colab Enterprise API configuration.")

    def get_status(self, job_id: str) -> dict[str, Any]:
        raise NotImplementedError("Mode B requires official Colab Enterprise API configuration.")

    def cancel_job(self, job_id: str) -> dict[str, Any]:
        raise NotImplementedError("Mode B requires official Colab Enterprise API configuration.")
