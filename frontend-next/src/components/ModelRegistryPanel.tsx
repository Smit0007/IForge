"use client";

import { useCallback, useEffect, useState, type FormEvent } from "react";
import { Check, Download, Loader2, Plus, X } from "lucide-react";
import {
  AGENT_PIPELINE_ORDER,
  type DatasetExportResponse,
  type ModelProvider,
  type ModelRegistryEntry,
} from "@/types/api";
import {
  activateModel,
  createModel,
  exportDataset,
  getDatasetExports,
  getModels,
} from "@/lib/api";
import { ErrorPanel } from "./ErrorPanel";
import { cn, formatRelativeTime } from "@/lib/utils";

const PROVIDERS: readonly ModelProvider[] = [
  "VLLM",
  "TGI",
  "OPENAI",
  "LOCAL",
] as const;

export function ModelRegistryPanel() {
  const [models, setModels] = useState<ModelRegistryEntry[]>([]);
  const [exportsList, setExportsList] = useState<DatasetExportResponse[]>([]);
  const [latestPreview, setLatestPreview] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [activatingId, setActivatingId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  // Register model form
  const [showRegister, setShowRegister] = useState(false);
  const [name, setName] = useState("");
  const [version, setVersion] = useState("1.0.0");
  const [provider, setProvider] = useState<ModelProvider>("VLLM");
  const [baseModel, setBaseModel] = useState(
    "meta-llama/Llama-3.1-8B-Instruct",
  );
  const [targetAgent, setTargetAgent] = useState("Critic");
  const [endpointUrl, setEndpointUrl] = useState("");
  const [evalScore, setEvalScore] = useState("");
  const [submittingModel, setSubmittingModel] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  // Dataset export state
  const [exportAgent, setExportAgent] = useState("Critic");
  const [exportLimit, setExportLimit] = useState("100");
  const [exporting, setExporting] = useState(false);

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [modelRows, exportRows] = await Promise.all([
        getModels(),
        getDatasetExports(),
      ]);
      setModels(modelRows);
      setExportsList(exportRows);
      if (exportRows[0]?.previewLines?.length) {
        setLatestPreview(exportRows[0].previewLines);
      }
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to load model registry.",
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleActivate = async (entry: ModelRegistryEntry) => {
    if (entry.isDefault && entry.status === "ACTIVE") return;
    const snapshot = models;
    setActivatingId(entry.id);
    setError(null);

    // Optimistic swap
    setModels((prev) =>
      prev.map((m) => {
        if (m.id === entry.id) {
          return { ...m, status: "ACTIVE", isDefault: true };
        }
        if (m.targetAgent === entry.targetAgent) {
          return { ...m, isDefault: false };
        }
        return m;
      }),
    );

    try {
      const updated = await activateModel(entry.id);
      setModels((prev) =>
        prev.map((m) => (m.id === updated.id ? updated : m)),
      );
    } catch (err) {
      setModels(snapshot);
      setError(
        err instanceof Error
          ? `Could not activate "${entry.name}": ${err.message}`
          : `Could not activate "${entry.name}".`,
      );
    } finally {
      setActivatingId(null);
    }
  };

  const handleCreateModel = async (e: FormEvent) => {
    e.preventDefault();
    if (name.trim().length < 2) {
      setFormError("Model name must be at least 2 characters.");
      return;
    }
    if (!baseModel.trim()) {
      setFormError("Base model identifier is required.");
      return;
    }

    const parsedScore = evalScore.trim() ? Number(evalScore.trim()) : null;
    if (
      parsedScore !== null &&
      (!Number.isFinite(parsedScore) || parsedScore < 0 || parsedScore > 1)
    ) {
      setFormError("Eval score must be between 0.00 and 1.00.");
      return;
    }

    setFormError(null);
    setSubmittingModel(true);
    try {
      const created = await createModel({
        name: name.trim(),
        version: version.trim() || "1.0.0",
        provider,
        baseModel: baseModel.trim(),
        targetAgent,
        endpointUrl: endpointUrl.trim() || null,
        evalScore: parsedScore,
        status: "STAGING",
      });
      setModels((prev) => [created, ...prev]);
      setName("");
      setEndpointUrl("");
      setEvalScore("");
      setShowRegister(false);
    } catch (err) {
      setFormError(
        err instanceof Error ? err.message : "Failed to register model.",
      );
    } finally {
      setSubmittingModel(false);
    }
  };

  const handleExportDataset = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    setExporting(true);
    const parsedLimit = Math.max(1, Math.min(5000, Number(exportLimit) || 100));
    try {
      const result = await exportDataset({
        agentName: exportAgent || null,
        limit: parsedLimit,
        format: "jsonl",
      });
      setExportsList((prev) => [result, ...prev]);
      setLatestPreview(result.previewLines ?? []);
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Dataset export failed.",
      );
    } finally {
      setExporting(false);
    }
  };

  return (
    <main className="mx-auto max-w-editorial px-4 py-10 sm:px-6 lg:px-8 space-y-10">
      {/* Page header */}
      <div className="flex flex-col gap-5 sm:flex-row sm:items-end sm:justify-between motion-fade-up">
        <div>
          <h1 className="editorial-headline text-h1">
            Model <span className="editorial-accent">registry</span>
          </h1>
          <p className="mt-2 editorial-body">
            Route specialized agents to fine-tuned QLoRA models served over
            vLLM or TGI, and export SFT datasets from execution traces.
          </p>
        </div>

        <button
          type="button"
          onClick={() => setShowRegister((prev) => !prev)}
          className="btn-primary self-start sm:self-auto"
        >
          {showRegister ? (
            <>
              <X className="h-4 w-4" aria-hidden="true" />
              <span>Close form</span>
            </>
          ) : (
            <>
              <Plus className="h-4 w-4" aria-hidden="true" />
              <span>Register model</span>
            </>
          )}
        </button>
      </div>

      {error && (
        <ErrorPanel
          title="Registry error"
          message={error}
          onRetry={() => void loadAll()}
          onDismiss={() => setError(null)}
        />
      )}

      {/* Inline register model form */}
      {showRegister && (
        <form
          onSubmit={handleCreateModel}
          noValidate
          className="surface-panel p-5 sm:p-6 space-y-4 motion-fade-up"
        >
          <h2 className="text-sm font-medium text-ink-primary">
            Register fine-tuned model
          </h2>

          {formError && (
            <p role="alert" className="text-xs text-danger">
              {formError}
            </p>
          )}

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
            <div>
              <label
                htmlFor="model-name"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Name
              </label>
              <input
                id="model-name"
                type="text"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="critic-qlora-v3"
                className="input-hairline"
                disabled={submittingModel}
              />
            </div>

            <div>
              <label
                htmlFor="model-version"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Version
              </label>
              <input
                id="model-version"
                type="text"
                value={version}
                onChange={(e) => setVersion(e.target.value)}
                placeholder="1.0.0"
                className="input-hairline font-mono"
                disabled={submittingModel}
              />
            </div>

            <div>
              <label
                htmlFor="model-provider"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Provider
              </label>
              <select
                id="model-provider"
                value={provider}
                onChange={(e) => setProvider(e.target.value as ModelProvider)}
                className="input-hairline"
                disabled={submittingModel}
              >
                {PROVIDERS.map((p) => (
                  <option key={p} value={p}>
                    {p}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label
                htmlFor="model-target"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Target agent
              </label>
              <select
                id="model-target"
                value={targetAgent}
                onChange={(e) => setTargetAgent(e.target.value)}
                className="input-hairline"
                disabled={submittingModel}
              >
                {AGENT_PIPELINE_ORDER.map((agent) => (
                  <option key={agent} value={agent}>
                    {agent}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label
                htmlFor="model-base"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Base model
              </label>
              <input
                id="model-base"
                type="text"
                value={baseModel}
                onChange={(e) => setBaseModel(e.target.value)}
                className="input-hairline font-mono text-xs"
                disabled={submittingModel}
              />
            </div>

            <div>
              <label
                htmlFor="model-score"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Eval score <span className="text-ink-muted">(0–1)</span>
              </label>
              <input
                id="model-score"
                type="number"
                step="0.001"
                min="0"
                max="1"
                value={evalScore}
                onChange={(e) => setEvalScore(e.target.value)}
                placeholder="0.915"
                className="input-hairline tabular-nums-ui"
                disabled={submittingModel}
              />
            </div>

            <div className="sm:col-span-2 lg:col-span-3">
              <label
                htmlFor="model-endpoint"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Endpoint URL{" "}
                <span className="font-normal text-ink-muted">(optional)</span>
              </label>
              <input
                id="model-endpoint"
                type="url"
                value={endpointUrl}
                onChange={(e) => setEndpointUrl(e.target.value)}
                placeholder="http://localhost:8001/v1"
                className="input-hairline font-mono text-xs"
                disabled={submittingModel}
              />
            </div>
          </div>

          <div className="flex justify-end gap-3 hairline-t pt-4">
            <button
              type="button"
              onClick={() => setShowRegister(false)}
              className="btn-secondary"
              disabled={submittingModel}
            >
              Cancel
            </button>
            <button
              type="submit"
              className="btn-primary"
              disabled={submittingModel}
            >
              {submittingModel ? (
                <>
                  <Loader2
                    className="h-4 w-4 animate-spin"
                    aria-hidden="true"
                  />
                  <span>Registering...</span>
                </>
              ) : (
                <span>Save model</span>
              )}
            </button>
          </div>
        </form>
      )}

      {/* Registry table */}
      <section aria-labelledby="registry-table-heading" className="space-y-4">
        <div className="flex items-baseline justify-between">
          <h2
            id="registry-table-heading"
            className="text-sm font-medium text-ink-primary"
          >
            Registered models
          </h2>
          <span className="text-xs text-ink-muted tabular-nums-ui">
            {models.length} {models.length === 1 ? "model" : "models"}
          </span>
        </div>

        {loading ? (
          <div className="hairline-box divide-y divide-hairline">
            {Array.from({ length: 3 }).map((_, i) => (
              <div key={i} className="p-5">
                <div className="skeleton-block h-5 w-64 rounded-xs" />
              </div>
            ))}
          </div>
        ) : (
          <div className="hairline-box bg-canvas overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="hairline-b bg-surface text-xs font-medium text-ink-muted">
                  <th className="px-4 py-3">Model</th>
                  <th className="px-4 py-3">Provider</th>
                  <th className="px-4 py-3">Target</th>
                  <th className="px-4 py-3 hidden md:table-cell">Base model</th>
                  <th className="px-4 py-3 text-right">Eval</th>
                  <th className="px-4 py-3 text-right">Routing</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-hairline text-xs">
                {models.map((entry) => {
                  const isCritic = entry.targetAgent === "Critic";
                  const isActiveDefault =
                    entry.status === "ACTIVE" && entry.isDefault;
                  return (
                    <tr
                      key={entry.id}
                      className="transition-colors duration-fast hover:bg-surface"
                    >
                      <td className="px-4 py-3.5">
                        <div className="flex items-center gap-2">
                          <span
                            className={
                              isActiveDefault
                                ? "status-dot-active"
                                : "status-dot"
                            }
                            aria-hidden="true"
                          />
                          <span className="font-medium text-ink-primary">
                            {entry.name}
                          </span>
                          <span className="font-mono text-[11px] text-ink-muted">
                            v{entry.version}
                          </span>
                        </div>
                      </td>
                      <td className="px-4 py-3.5">
                        <span className="badge-status font-mono text-[11px]">
                          {entry.provider}
                        </span>
                      </td>
                      <td className="px-4 py-3.5">
                        <span
                          className={cn(
                            isCritic ? "badge-active" : "badge-status",
                          )}
                        >
                          {entry.targetAgent}
                        </span>
                      </td>
                      <td className="px-4 py-3.5 hidden md:table-cell font-mono text-[11px] text-ink-secondary max-w-[240px] truncate">
                        {entry.baseModel}
                      </td>
                      <td className="px-4 py-3.5 text-right font-mono tabular-nums-ui text-ink-primary">
                        {entry.evalScore !== null
                          ? `${(entry.evalScore * 100).toFixed(1)}%`
                          : "—"}
                      </td>
                      <td className="px-4 py-3.5 text-right">
                        {isActiveDefault ? (
                          <span className="inline-flex items-center gap-1 text-xs font-medium text-ink-primary">
                            <Check
                              className="h-3.5 w-3.5 text-accent"
                              aria-hidden="true"
                            />
                            Active
                          </span>
                        ) : (
                          <button
                            type="button"
                            onClick={() => void handleActivate(entry)}
                            disabled={activatingId === entry.id}
                            className="btn-secondary px-2.5 py-1 text-xs"
                          >
                            {activatingId === entry.id
                              ? "Activating..."
                              : "Activate"}
                          </button>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {/* Dataset export panel */}
      <section
        aria-labelledby="dataset-export-heading"
        className="hairline-box bg-canvas motion-fade-up motion-stagger-2"
      >
        <div className="px-5 py-4 hairline-b bg-surface">
          <h2
            id="dataset-export-heading"
            className="text-sm font-medium text-ink-primary"
          >
            SFT dataset export
          </h2>
          <p className="mt-0.5 text-xs text-ink-secondary">
            Export completed agent executions to JSONL format for QLoRA
            fine-tuning.
          </p>
        </div>

        <div className="p-5 space-y-5">
          <form
            onSubmit={handleExportDataset}
            className="flex flex-col gap-3 sm:flex-row sm:items-end"
          >
            <div className="flex-1 max-w-xs">
              <label
                htmlFor="export-agent"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Agent filter
              </label>
              <select
                id="export-agent"
                value={exportAgent}
                onChange={(e) => setExportAgent(e.target.value)}
                className="input-hairline"
                disabled={exporting}
              >
                <option value="">All agents</option>
                {AGENT_PIPELINE_ORDER.map((agent) => (
                  <option key={agent} value={agent}>
                    {agent}
                  </option>
                ))}
              </select>
            </div>

            <div className="w-full sm:w-32">
              <label
                htmlFor="export-limit"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Max records
              </label>
              <input
                id="export-limit"
                type="number"
                min="1"
                max="5000"
                value={exportLimit}
                onChange={(e) => setExportLimit(e.target.value)}
                className="input-hairline tabular-nums-ui"
                disabled={exporting}
              />
            </div>

            <button
              type="submit"
              disabled={exporting}
              className="btn-primary self-start sm:self-auto"
            >
              {exporting ? (
                <>
                  <Loader2
                    className="h-4 w-4 animate-spin"
                    aria-hidden="true"
                  />
                  <span>Exporting...</span>
                </>
              ) : (
                <>
                  <Download className="h-4 w-4" aria-hidden="true" />
                  <span>Export JSONL</span>
                </>
              )}
            </button>
          </form>

          {latestPreview.length > 0 && (
            <div className="space-y-2">
              <p className="text-xs font-medium text-ink-muted">
                JSONL preview
              </p>
              <pre className="hairline-box bg-surface p-3 text-[11px] font-mono text-ink-secondary overflow-x-auto leading-relaxed">
                {latestPreview.join("\n")}
              </pre>
            </div>
          )}

          {exportsList.length > 0 && (
            <div className="space-y-2">
              <p className="text-xs font-medium text-ink-muted">
                Recent exports
              </p>
              <ul className="hairline-box divide-y divide-hairline">
                {exportsList.map((exp) => (
                  <li
                    key={exp.id}
                    className="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5 text-xs"
                  >
                    <div className="flex items-center gap-2 min-w-0">
                      <span className="badge-status font-mono text-[11px]">
                        {exp.format}
                      </span>
                      <span className="font-medium text-ink-primary">
                        {exp.agentName || "All agents"}
                      </span>
                      {exp.filePath && (
                        <span className="hidden sm:inline font-mono text-[11px] text-ink-muted truncate max-w-[260px]">
                          {exp.filePath}
                        </span>
                      )}
                    </div>
                    <div className="flex items-center gap-3 text-ink-muted tabular-nums-ui">
                      <span>{exp.recordCount} records</span>
                      <span>{formatRelativeTime(exp.createdAt)}</span>
                    </div>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
      </section>
    </main>
  );
}
