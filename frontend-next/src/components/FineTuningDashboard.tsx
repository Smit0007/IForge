"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  AlertTriangle,
  Check,
  Database,
  FileUp,
  Layers,
  Loader2,
  Play,
  Plus,
  RotateCcw,
  ShieldCheck,
  Square,
  X,
} from "lucide-react";
import type {
  FtDatasetVersionResponse,
  FtDomainResponse,
  FtEvaluationReportResponse,
  FtLoraConfig,
  FtModelAdapterResponse,
  FtTrainingJobResponse,
} from "@/types/api";
import {
  cancelFtTrainingJob,
  createFtDomain,
  createFtTrainingJob,
  listFtAdapters,
  listFtDatasetVersions,
  listFtDomains,
  listFtEvaluations,
  listFtTrainingJobs,
  promoteFtAdapter,
  rollbackFtAdapter,
  submitFtEvaluationDecision,
  uploadFtDataset,
} from "@/lib/api";
import { ErrorPanel } from "./ErrorPanel";
import { cn, formatRelativeTime } from "@/lib/utils";

type TabId = "domains" | "datasets" | "training" | "evaluation" | "registry";

const TABS: readonly { id: TabId; label: string }[] = [
  { id: "domains", label: "Domains" },
  { id: "datasets", label: "Datasets" },
  { id: "training", label: "Training" },
  { id: "evaluation", label: "Evaluation" },
  { id: "registry", label: "Model Registry" },
] as const;

const COLAB_NOTEBOOK_PATH =
  "ai-service-python/notebooks/agentforge_colab_t4_sft.ipynb";

export function FineTuningDashboard() {
  const [activeTab, setActiveTab] = useState<TabId>("domains");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [domains, setDomains] = useState<FtDomainResponse[]>([]);
  const [datasets, setDatasets] = useState<FtDatasetVersionResponse[]>([]);
  const [jobs, setJobs] = useState<FtTrainingJobResponse[]>([]);
  const [evaluations, setEvaluations] = useState<FtEvaluationReportResponse[]>(
    [],
  );
  const [adapters, setAdapters] = useState<FtModelAdapterResponse[]>([]);

  // Domains form
  const [showNewDomain, setShowNewDomain] = useState(false);
  const [domainSlug, setDomainSlug] = useState("");
  const [domainName, setDomainName] = useState("");
  const [domainDesc, setDomainDesc] = useState("");
  const [creatingDomain, setCreatingDomain] = useState(false);

  // Dataset upload form
  const [uploadDomainId, setUploadDomainId] = useState("");
  const [uploadVersion, setUploadVersion] = useState("v1.0.0");
  const [uploadFile, setUploadFile] = useState<File | null>(null);
  const [uploading, setUploading] = useState(false);

  // Training job form
  const [jobDomainId, setJobDomainId] = useState("");
  const [jobDatasetVersionId, setJobDatasetVersionId] = useState("");
  const [jobBaseModel, setJobBaseModel] = useState(
    "meta-llama/Llama-3.1-8B-Instruct",
  );
  const [loraConfig, setLoraConfig] = useState<FtLoraConfig>({
    method: "QLORA_4BIT",
    rank: 16,
    alpha: 32,
    dropout: 0.05,
    learningRate: 0.0002,
    epochs: 3,
    batchSize: 2,
  });
  const [submittingJob, setSubmittingJob] = useState(false);
  const [busyId, setBusyId] = useState<string | null>(null);

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [doms, dsvs, jbs, evals, adps] = await Promise.all([
        listFtDomains(),
        listFtDatasetVersions(),
        listFtTrainingJobs(),
        listFtEvaluations(),
        listFtAdapters(),
      ]);
      setDomains(doms);
      setDatasets(dsvs);
      setJobs(jbs);
      setEvaluations(evals);
      setAdapters(adps);
      if (doms.length > 0) {
        setUploadDomainId((prev) => prev || doms[0].id);
        setJobDomainId((prev) => prev || doms[0].id);
      }
      if (dsvs.length > 0) {
        setJobDatasetVersionId((prev) => prev || dsvs[0].id);
      }
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : "Failed to load fine-tuning workspace.",
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleCreateDomain = async (e: FormEvent) => {
    e.preventDefault();
    if (!domainSlug.trim() || !domainName.trim()) return;
    setCreatingDomain(true);
    setError(null);
    try {
      const created = await createFtDomain({
        slug: domainSlug.trim(),
        name: domainName.trim(),
        description: domainDesc.trim() || null,
      });
      setDomains((prev) => [created, ...prev]);
      setDomainSlug("");
      setDomainName("");
      setDomainDesc("");
      setShowNewDomain(false);
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to create domain.",
      );
    } finally {
      setCreatingDomain(false);
    }
  };

  const handleUploadDataset = async (e: FormEvent) => {
    e.preventDefault();
    if (!uploadDomainId || !uploadFile) return;
    setUploading(true);
    setError(null);
    try {
      const created = await uploadFtDataset(
        uploadDomainId,
        uploadVersion.trim() || "v1.0.0",
        uploadFile,
      );
      setDatasets((prev) => [created, ...prev]);
      setUploadFile(null);
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to upload JSONL dataset.",
      );
    } finally {
      setUploading(false);
    }
  };

  const handleSubmitJob = async (e: FormEvent) => {
    e.preventDefault();
    if (!jobDomainId || !jobDatasetVersionId) return;
    setSubmittingJob(true);
    setError(null);
    try {
      const created = await createFtTrainingJob({
        domainId: jobDomainId,
        datasetVersionId: jobDatasetVersionId,
        baseModel: jobBaseModel.trim(),
        loraConfig,
      });
      setJobs((prev) => [created, ...prev]);
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to submit training job.",
      );
    } finally {
      setSubmittingJob(false);
    }
  };

  const handleCancelJob = async (jobId: string) => {
    setBusyId(jobId);
    setError(null);
    try {
      const updated = await cancelFtTrainingJob(jobId);
      setJobs((prev) => prev.map((j) => (j.id === jobId ? updated : j)));
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to cancel training job.",
      );
    } finally {
      setBusyId(null);
    }
  };

  const handleEvalDecision = async (
    evalId: string,
    decision: "APPROVED" | "REJECTED",
  ) => {
    setBusyId(evalId);
    setError(null);
    try {
      const updated = await submitFtEvaluationDecision(evalId, { decision });
      setEvaluations((prev) =>
        prev.map((ev) => (ev.id === evalId ? updated : ev)),
      );
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : "Failed to record evaluation decision.",
      );
    } finally {
      setBusyId(null);
    }
  };

  const handlePromote = async (adapterId: string) => {
    setBusyId(adapterId);
    setError(null);
    try {
      await promoteFtAdapter(adapterId);
      await loadAll();
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to promote adapter.",
      );
    } finally {
      setBusyId(null);
    }
  };

  const handleRollback = async (adapterId: string) => {
    setBusyId(adapterId);
    setError(null);
    try {
      await rollbackFtAdapter(adapterId);
      await loadAll();
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to rollback adapter.",
      );
    } finally {
      setBusyId(null);
    }
  };

  return (
    <main className="mx-auto w-full max-w-editorial flex-1 px-4 py-8 sm:px-6 lg:px-8">
      <div className="flex flex-col gap-4 pb-6 hairline-b sm:flex-row sm:items-end sm:justify-between">
        <div>
          <p className="text-[11px] font-medium uppercase tracking-[0.14em] text-ink-muted">
            DSFT Control Plane
          </p>
          <h1 className="mt-1 text-3xl font-semibold tracking-tight text-ink-primary sm:text-4xl">
            Domain{" "}
            <span className="editorial-accent text-[1.12em]">Fine-Tuning</span>
          </h1>
          <p className="mt-2 max-w-2xl text-sm text-ink-secondary">
            Manage domains, validated JSONL datasets, Google Colab T4 QLoRA
            runs, evaluation gates, and adapter promotion lineage.
          </p>
        </div>

        <button
          type="button"
          onClick={() => void loadAll()}
          className="btn-secondary self-start sm:self-auto"
          disabled={loading}
        >
          {loading ? (
            <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
          ) : (
            <RotateCcw className="h-4 w-4" aria-hidden="true" />
          )}
          Refresh
        </button>
      </div>

      {/* Tab Navigation */}
      <nav
        aria-label="Fine-tuning sections"
        className="mt-6 flex flex-wrap gap-1 hairline-b"
      >
        {TABS.map((tab) => {
          const active = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              onClick={() => setActiveTab(tab.id)}
              className={cn(
                "focus-ring -mb-px px-4 py-2.5 text-sm font-medium transition-colors border-b-2",
                active
                  ? "border-accent text-ink-primary"
                  : "border-transparent text-ink-muted hover:text-ink-primary",
              )}
              aria-current={active ? "page" : undefined}
            >
              {tab.label}
            </button>
          );
        })}
      </nav>

      {error && (
        <div className="mt-6">
          <ErrorPanel message={error} onRetry={() => void loadAll()} />
        </div>
      )}

      {loading ? (
        <div className="mt-12 flex items-center gap-2 text-sm text-ink-muted">
          <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
          Loading fine-tuning workspace…
        </div>
      ) : (
        <div className="mt-8 space-y-6">
          {/* 1. DOMAINS TAB */}
          {activeTab === "domains" && (
            <section className="space-y-4">
              <div className="flex items-center justify-between">
                <h2 className="text-lg font-medium text-ink-primary">
                  Supported &amp; Custom Domains ({domains.length})
                </h2>
                <button
                  type="button"
                  onClick={() => setShowNewDomain((v) => !v)}
                  className="btn-primary"
                >
                  {showNewDomain ? (
                    <X className="h-4 w-4" aria-hidden="true" />
                  ) : (
                    <Plus className="h-4 w-4" aria-hidden="true" />
                  )}
                  {showNewDomain ? "Close" : "New domain"}
                </button>
              </div>

              {showNewDomain && (
                <form
                  onSubmit={handleCreateDomain}
                  className="hairline bg-canvas p-5 space-y-4"
                >
                  <div className="grid gap-4 sm:grid-cols-2">
                    <label className="block space-y-1.5 text-xs text-ink-secondary">
                      <span>Slug</span>
                      <input
                        className="input-editorial w-full"
                        placeholder="e.g. cybersecurity"
                        value={domainSlug}
                        onChange={(e) => setDomainSlug(e.target.value)}
                        required
                      />
                    </label>
                    <label className="block space-y-1.5 text-xs text-ink-secondary">
                      <span>Display name</span>
                      <input
                        className="input-editorial w-full"
                        placeholder="e.g. Cybersecurity"
                        value={domainName}
                        onChange={(e) => setDomainName(e.target.value)}
                        required
                      />
                    </label>
                  </div>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Description</span>
                    <input
                      className="input-editorial w-full"
                      placeholder="Scope of tasks and evaluation criteria"
                      value={domainDesc}
                      onChange={(e) => setDomainDesc(e.target.value)}
                    />
                  </label>
                  <button
                    type="submit"
                    className="btn-primary"
                    disabled={creatingDomain}
                  >
                    {creatingDomain && (
                      <Loader2
                        className="h-4 w-4 animate-spin"
                        aria-hidden="true"
                      />
                    )}
                    Create domain
                  </button>
                </form>
              )}

              <div className="overflow-x-auto hairline">
                <table className="w-full text-left text-sm">
                  <thead className="hairline-b text-[11px] uppercase tracking-[0.08em] text-ink-muted">
                    <tr>
                      <th className="px-4 py-3 font-medium">Domain</th>
                      <th className="px-4 py-3 font-medium">Type</th>
                      <th className="px-4 py-3 font-medium">Active Adapter</th>
                      <th className="px-4 py-3 font-medium">Datasets</th>
                      <th className="px-4 py-3 font-medium">Created</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[rgba(128,128,128,0.2)]">
                    {domains.map((dom) => (
                      <tr key={dom.id} className="align-top">
                        <td className="px-4 py-3">
                          <div className="font-medium text-ink-primary">
                            {dom.name}
                          </div>
                          <div className="text-xs text-ink-muted font-mono">
                            {dom.slug}
                          </div>
                          {dom.description && (
                            <p className="mt-1 text-xs text-ink-secondary max-w-md">
                              {dom.description}
                            </p>
                          )}
                        </td>
                        <td className="px-4 py-3 text-xs text-ink-secondary">
                          {dom.isBuiltIn ? "Built-in" : "Custom"}
                        </td>
                        <td className="px-4 py-3 text-xs font-mono">
                          {dom.activeAdapterVersion ? (
                            <span className="inline-flex items-center gap-1.5 text-accent">
                              <ShieldCheck
                                className="h-3.5 w-3.5"
                                aria-hidden="true"
                              />
                              v{dom.activeAdapterVersion}
                            </span>
                          ) : (
                            <span className="text-ink-muted">Base model</span>
                          )}
                        </td>
                        <td className="px-4 py-3 text-xs text-ink-secondary">
                          {dom.datasetCount}
                        </td>
                        <td className="px-4 py-3 text-xs text-ink-muted">
                          {formatRelativeTime(dom.createdAt)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          )}

          {/* 2. DATASETS TAB */}
          {activeTab === "datasets" && (
            <section className="space-y-6">
              <form
                onSubmit={handleUploadDataset}
                className="hairline p-5 space-y-4"
              >
                <div className="flex items-center gap-2 text-sm font-medium text-ink-primary">
                  <FileUp className="h-4 w-4 text-accent" aria-hidden="true" />
                  Upload JSONL Dataset Version
                </div>
                <div className="grid gap-4 sm:grid-cols-3">
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Domain</span>
                    <select
                      className="input-editorial w-full"
                      value={uploadDomainId}
                      onChange={(e) => setUploadDomainId(e.target.value)}
                      required
                    >
                      {domains.map((d) => (
                        <option key={d.id} value={d.id}>
                          {d.name}
                        </option>
                      ))}
                    </select>
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Version tag</span>
                    <input
                      className="input-editorial w-full font-mono"
                      value={uploadVersion}
                      onChange={(e) => setUploadVersion(e.target.value)}
                      placeholder="v1.0.0"
                      required
                    />
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>JSONL file</span>
                    <input
                      type="file"
                      accept=".jsonl,.json"
                      className="input-editorial w-full text-xs"
                      onChange={(e) =>
                        setUploadFile(e.target.files?.[0] ?? null)
                      }
                      required
                    />
                  </label>
                </div>
                <button
                  type="submit"
                  className="btn-primary"
                  disabled={uploading || !uploadFile}
                >
                  {uploading ? (
                    <Loader2
                      className="h-4 w-4 animate-spin"
                      aria-hidden="true"
                    />
                  ) : (
                    <Database className="h-4 w-4" aria-hidden="true" />
                  )}
                  Upload &amp; Validate
                </button>
              </form>

              <div className="overflow-x-auto hairline">
                <table className="w-full text-left text-sm">
                  <thead className="hairline-b text-[11px] uppercase tracking-[0.08em] text-ink-muted">
                    <tr>
                      <th className="px-4 py-3 font-medium">Domain / Version</th>
                      <th className="px-4 py-3 font-medium">Status</th>
                      <th className="px-4 py-3 font-medium">Valid / Total</th>
                      <th className="px-4 py-3 font-medium">Rejected</th>
                      <th className="px-4 py-3 font-medium">Dedup / PII</th>
                      <th className="px-4 py-3 font-medium">SHA-256</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[rgba(128,128,128,0.2)]">
                    {datasets.map((dsv) => (
                      <tr key={dsv.id}>
                        <td className="px-4 py-3">
                          <div className="font-mono text-xs text-ink-primary">
                            {dsv.domainSlug} · {dsv.version}
                          </div>
                          <div className="text-[11px] text-ink-muted">
                            {formatRelativeTime(dsv.createdAt)}
                          </div>
                        </td>
                        <td className="px-4 py-3">
                          <span className="badge-status">{dsv.status}</span>
                        </td>
                        <td className="px-4 py-3 font-mono text-xs">
                          {dsv.validCount} / {dsv.recordCount}
                        </td>
                        <td className="px-4 py-3 font-mono text-xs text-ink-secondary">
                          {dsv.rejectedCount}
                        </td>
                        <td className="px-4 py-3 font-mono text-xs text-ink-secondary">
                          {dsv.duplicateCount} dup · {dsv.piiRedactedCount} pii
                        </td>
                        <td className="px-4 py-3 font-mono text-[11px] text-ink-muted">
                          {dsv.checksumSha256.slice(0, 12)}…
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          )}

          {/* 3. TRAINING TAB */}
          {activeTab === "training" && (
            <section className="space-y-6">
              <div className="hairline p-5 space-y-2 border-l-2 border-l-accent">
                <h2 className="text-sm font-medium text-ink-primary">
                  Mode A — Google Colab T4 Manual Training
                </h2>
                <p className="text-xs text-ink-secondary leading-relaxed">
                  Submit a job below to freeze the dataset version and LoRA
                  config, then open{" "}
                  <code className="font-mono text-ink-primary">
                    {COLAB_NOTEBOOK_PATH}
                  </code>{" "}
                  in Google Colab (T4 16GB GPU). Provide a short-lived auth
                  token via Colab Secrets / env input (never hardcode secrets).
                  The notebook verifies the dataset SHA-256, runs 4-bit QLoRA
                  SFT, uploads periodic checkpoints, and reports completion.
                </p>
              </div>

              <form
                onSubmit={handleSubmitJob}
                className="hairline p-5 space-y-4"
              >
                <div className="grid gap-4 sm:grid-cols-3">
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Domain</span>
                    <select
                      className="input-editorial w-full"
                      value={jobDomainId}
                      onChange={(e) => setJobDomainId(e.target.value)}
                      required
                    >
                      {domains.map((d) => (
                        <option key={d.id} value={d.id}>
                          {d.name}
                        </option>
                      ))}
                    </select>
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Dataset version</span>
                    <select
                      className="input-editorial w-full"
                      value={jobDatasetVersionId}
                      onChange={(e) => setJobDatasetVersionId(e.target.value)}
                      required
                    >
                      {datasets.map((ds) => (
                        <option key={ds.id} value={ds.id}>
                          {ds.domainSlug} · {ds.version}
                        </option>
                      ))}
                    </select>
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Base model</span>
                    <input
                      className="input-editorial w-full font-mono text-xs"
                      value={jobBaseModel}
                      onChange={(e) => setJobBaseModel(e.target.value)}
                      required
                    />
                  </label>
                </div>

                <div className="grid gap-4 sm:grid-cols-4">
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Method</span>
                    <select
                      className="input-editorial w-full"
                      value={loraConfig.method}
                      onChange={(e) =>
                        setLoraConfig((prev) => ({
                          ...prev,
                          method: e.target.value as FtLoraConfig["method"],
                        }))
                      }
                    >
                      <option value="QLORA_4BIT">QLoRA 4-bit</option>
                      <option value="LORA">LoRA (FP16)</option>
                    </select>
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>LoRA Rank (r)</span>
                    <input
                      type="number"
                      className="input-editorial w-full font-mono"
                      value={loraConfig.rank}
                      onChange={(e) =>
                        setLoraConfig((prev) => ({
                          ...prev,
                          rank: Number(e.target.value),
                        }))
                      }
                    />
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>LoRA Alpha</span>
                    <input
                      type="number"
                      className="input-editorial w-full font-mono"
                      value={loraConfig.alpha}
                      onChange={(e) =>
                        setLoraConfig((prev) => ({
                          ...prev,
                          alpha: Number(e.target.value),
                        }))
                      }
                    />
                  </label>
                  <label className="block space-y-1.5 text-xs text-ink-secondary">
                    <span>Epochs</span>
                    <input
                      type="number"
                      min={1}
                      max={10}
                      className="input-editorial w-full font-mono"
                      value={loraConfig.epochs}
                      onChange={(e) =>
                        setLoraConfig((prev) => ({
                          ...prev,
                          epochs: Number(e.target.value),
                        }))
                      }
                    />
                  </label>
                </div>

                <button
                  type="submit"
                  className="btn-primary"
                  disabled={submittingJob}
                >
                  {submittingJob ? (
                    <Loader2
                      className="h-4 w-4 animate-spin"
                      aria-hidden="true"
                    />
                  ) : (
                    <Play className="h-4 w-4" aria-hidden="true" />
                  )}
                  Submit training job
                </button>
              </form>

              <div className="overflow-x-auto hairline">
                <table className="w-full text-left text-sm">
                  <thead className="hairline-b text-[11px] uppercase tracking-[0.08em] text-ink-muted">
                    <tr>
                      <th className="px-4 py-3 font-medium">Job</th>
                      <th className="px-4 py-3 font-medium">Config</th>
                      <th className="px-4 py-3 font-medium">Status</th>
                      <th className="px-4 py-3 font-medium">Progress</th>
                      <th className="px-4 py-3 font-medium">Last Checkpoint</th>
                      <th className="px-4 py-3 font-medium">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[rgba(128,128,128,0.2)]">
                    {jobs.map((job) => {
                      const canCancel =
                        job.status === "PENDING" ||
                        job.status === "PREPARING" ||
                        job.status === "RUNNING";
                      return (
                        <tr key={job.id}>
                          <td className="px-4 py-3">
                            <div className="font-mono text-xs text-ink-primary">
                              {job.domainSlug} · {job.datasetVersion}
                            </div>
                            <div className="text-[11px] text-ink-muted font-mono">
                              {job.baseModel}
                            </div>
                          </td>
                          <td className="px-4 py-3 text-xs font-mono text-ink-secondary">
                            {job.loraConfig.method} r={job.loraConfig.rank} α=
                            {job.loraConfig.alpha}
                          </td>
                          <td className="px-4 py-3">
                            <span className="badge-status">{job.status}</span>
                          </td>
                          <td className="px-4 py-3 text-xs font-mono">
                            {job.progressPercent}%
                          </td>
                          <td className="px-4 py-3 text-xs font-mono text-ink-muted">
                            {job.lastCheckpoint ?? "—"}
                          </td>
                          <td className="px-4 py-3">
                            {canCancel ? (
                              <button
                                type="button"
                                className="btn-secondary px-2.5 py-1 text-xs"
                                disabled={busyId === job.id}
                                onClick={() => void handleCancelJob(job.id)}
                              >
                                <Square
                                  className="h-3 w-3"
                                  aria-hidden="true"
                                />
                                Cancel
                              </button>
                            ) : (
                              <span className="text-xs text-ink-muted">—</span>
                            )}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </section>
          )}

          {/* 4. EVALUATION TAB */}
          {activeTab === "evaluation" && (
            <section className="space-y-6">
              {evaluations.map((ev) => (
                <article key={ev.id} className="hairline p-5 space-y-4">
                  <div className="flex flex-wrap items-start justify-between gap-4">
                    <div>
                      <h3 className="text-base font-medium text-ink-primary">
                        {ev.domainSlug} · Adapter v{ev.adapterVersion}
                      </h3>
                      <p className="text-xs text-ink-muted font-mono">
                        {ev.baseModel} · Dataset {ev.datasetVersion} ·{" "}
                        {formatRelativeTime(ev.evaluatedAt)}
                      </p>
                    </div>
                    <div className="flex items-center gap-2">
                      <span className="badge-status">
                        {ev.decision}
                      </span>
                      <button
                        type="button"
                        className="btn-primary px-3 py-1.5 text-xs"
                        disabled={
                          busyId === ev.id || ev.decision === "APPROVED"
                        }
                        onClick={() =>
                          void handleEvalDecision(ev.id, "APPROVED")
                        }
                      >
                        <Check className="h-3.5 w-3.5" aria-hidden="true" />
                        Approve
                      </button>
                      <button
                        type="button"
                        className="btn-secondary px-3 py-1.5 text-xs"
                        disabled={
                          busyId === ev.id || ev.decision === "REJECTED"
                        }
                        onClick={() =>
                          void handleEvalDecision(ev.id, "REJECTED")
                        }
                      >
                        <X className="h-3.5 w-3.5" aria-hidden="true" />
                        Reject
                      </button>
                    </div>
                  </div>

                  {ev.regressionFlags.length > 0 && (
                    <div className="flex items-center gap-2 text-xs text-amber-500">
                      <AlertTriangle
                        className="h-4 w-4 shrink-0"
                        aria-hidden="true"
                      />
                      Regression flags: {ev.regressionFlags.join(", ")}
                    </div>
                  )}

                  <div className="overflow-x-auto hairline">
                    <table className="w-full text-left text-xs">
                      <thead className="hairline-b uppercase tracking-[0.08em] text-ink-muted">
                        <tr>
                          <th className="px-3 py-2 font-medium">Dimension</th>
                          <th className="px-3 py-2 font-medium">Base</th>
                          <th className="px-3 py-2 font-medium">Adapter</th>
                          <th className="px-3 py-2 font-medium">Delta</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[rgba(128,128,128,0.2)] font-mono">
                        {ev.metrics.map((m) => (
                          <tr key={m.dimension}>
                            <td className="px-3 py-2 text-ink-primary">
                              {m.dimension}
                            </td>
                            <td className="px-3 py-2 text-ink-secondary">
                              {m.baseScore}
                            </td>
                            <td className="px-3 py-2 text-ink-primary">
                              {m.adapterScore}
                            </td>
                            <td
                              className={cn(
                                "px-3 py-2",
                                m.regressed ? "text-amber-500" : "text-accent",
                              )}
                            >
                              {m.delta >= 0 ? `+${m.delta}` : m.delta}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </article>
              ))}
            </section>
          )}

          {/* 5. MODEL REGISTRY TAB */}
          {activeTab === "registry" && (
            <section className="space-y-4">
              <div className="flex items-center gap-2 text-sm font-medium text-ink-primary">
                <Layers className="h-4 w-4 text-accent" aria-hidden="true" />
                Adapter Versions &amp; Lineage ({adapters.length})
              </div>
              <div className="overflow-x-auto hairline">
                <table className="w-full text-left text-sm">
                  <thead className="hairline-b text-[11px] uppercase tracking-[0.08em] text-ink-muted">
                    <tr>
                      <th className="px-4 py-3 font-medium">Domain / Version</th>
                      <th className="px-4 py-3 font-medium">Lineage</th>
                      <th className="px-4 py-3 font-medium">Status</th>
                      <th className="px-4 py-3 font-medium">Eval Gate</th>
                      <th className="px-4 py-3 font-medium">Actions</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[rgba(128,128,128,0.2)]">
                    {adapters.map((adp) => (
                      <tr key={adp.id}>
                        <td className="px-4 py-3">
                          <div className="font-mono text-xs text-ink-primary">
                            {adp.domainSlug} · v{adp.version}
                          </div>
                          <div className="text-[11px] text-ink-muted font-mono">
                            {adp.baseModel}
                          </div>
                        </td>
                        <td className="px-4 py-3 font-mono text-xs text-ink-secondary">
                          dataset {adp.datasetVersion}
                          {adp.parentAdapterVersion
                            ? ` · parent v${adp.parentAdapterVersion}`
                            : ""}
                        </td>
                        <td className="px-4 py-3">
                          <span className="badge-status">{adp.status}</span>
                        </td>
                        <td className="px-4 py-3 text-xs">
                          {adp.evalApproved ? (
                            <span className="text-accent">Approved</span>
                          ) : (
                            <span className="text-ink-muted">Pending</span>
                          )}
                        </td>
                        <td className="px-4 py-3">
                          <div className="flex items-center gap-2">
                            {adp.status !== "ACTIVE" && adp.evalApproved && (
                              <button
                                type="button"
                                className="btn-primary px-2.5 py-1 text-xs"
                                disabled={busyId === adp.id}
                                onClick={() => void handlePromote(adp.id)}
                              >
                                Promote
                              </button>
                            )}
                            {adp.status === "ARCHIVED" && (
                              <button
                                type="button"
                                className="btn-secondary px-2.5 py-1 text-xs"
                                disabled={busyId === adp.id}
                                onClick={() => void handleRollback(adp.id)}
                              >
                                <RotateCcw
                                  className="h-3 w-3"
                                  aria-hidden="true"
                                />
                                Rollback
                              </button>
                            )}
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          )}
        </div>
      )}
    </main>
  );
}
