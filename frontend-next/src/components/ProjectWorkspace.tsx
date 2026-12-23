"use client";

import Link from "next/link";
import { useCallback, useEffect, useState, type FormEvent } from "react";
import {
  ArrowLeft,
  ListTodo,
  Loader2,
  Send,
  Trash2,
} from "lucide-react";
import type {
  FileResponse,
  ProjectResponse,
  TaskResponse,
} from "@/types/api";
import {
  createTask,
  deleteFile,
  deleteTask,
  getProject,
  listFiles,
  listTasks,
  uploadFile,
} from "@/lib/api";
import { CacheAnalyticsPanel } from "./CacheAnalyticsPanel";
import { EmptyState } from "./EmptyState";
import { ErrorPanel } from "./ErrorPanel";
import { FileDropzone } from "./FileDropzone";
import { KnowledgeChunksPanel } from "./KnowledgeChunksPanel";
import { WorkspaceSkeleton } from "./Skeletons";
import { StatusBadge } from "./StatusBadge";
import { TaskStreamPreview } from "./TaskStreamPreview";
import { cn, formatRelativeTime } from "@/lib/utils";

interface ProjectWorkspaceProps {
  projectId: string;
}

export function ProjectWorkspace({ projectId }: ProjectWorkspaceProps) {
  const [project, setProject] = useState<ProjectResponse | null>(null);
  const [tasks, setTasks] = useState<TaskResponse[]>([]);
  const [files, setFiles] = useState<FileResponse[]>([]);
  const [selectedTaskId, setSelectedTaskId] = useState<string | null>(null);
  const [objective, setObjective] = useState("");
  const [objectiveError, setObjectiveError] = useState<string | null>(null);
  const [submittingTask, setSubmittingTask] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadWorkspace = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [proj, taskList, fileList] = await Promise.all([
        getProject(projectId),
        listTasks(projectId),
        listFiles(projectId),
      ]);
      setProject(proj);
      setTasks(taskList);
      setFiles(fileList);
      setSelectedTaskId((prev) =>
        prev && taskList.some((t) => t.id === prev)
          ? prev
          : taskList[0]?.id ?? null,
      );
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to load workspace.",
      );
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadWorkspace();
  }, [loadWorkspace]);

  const handleSubmitTask = async (e: FormEvent) => {
    e.preventDefault();
    const trimmed = objective.trim();
    if (trimmed.length < 5) {
      setObjectiveError("Describe the task objective (at least 5 characters).");
      return;
    }

    setObjectiveError(null);
    setError(null);
    setSubmittingTask(true);

    const tempId = `temp-task-${Date.now()}`;
    const now = new Date().toISOString();
    const optimistic: TaskResponse = {
      id: tempId,
      projectId,
      objective: trimmed,
      status: "PENDING",
      finalResult: null,
      totalTokens: 0,
      cacheHits: 0,
      executions: [],
      createdAt: now,
      updatedAt: now,
      completedAt: null,
    };

    setTasks((prev) => [optimistic, ...prev]);
    setSelectedTaskId(tempId);
    setObjective("");

    try {
      const created = await createTask(projectId, { objective: trimmed });
      setTasks((prev) => prev.map((t) => (t.id === tempId ? created : t)));
      setSelectedTaskId(created.id);
    } catch (err) {
      setTasks((prev) => prev.filter((t) => t.id !== tempId));
      setObjective(trimmed);
      setError(
        err instanceof Error ? err.message : "Could not submit task.",
      );
    } finally {
      setSubmittingTask(false);
    }
  };

  const handleDeleteTask = async (task: TaskResponse) => {
    const snapshot = tasks;
    setTasks((prev) => prev.filter((t) => t.id !== task.id));
    if (selectedTaskId === task.id) {
      setSelectedTaskId(snapshot.find((t) => t.id !== task.id)?.id ?? null);
    }
    setError(null);

    try {
      await deleteTask(task.id);
    } catch (err) {
      setTasks(snapshot);
      setSelectedTaskId(task.id);
      setError(
        err instanceof Error ? err.message : "Could not delete task.",
      );
    }
  };

  const handleUploadFile = async (
    file: File,
    onProgress: (pct: number) => void,
  ) => {
    const uploaded = await uploadFile(projectId, file, onProgress);
    setFiles((prev) => [uploaded, ...prev]);
  };

  const handleDeleteFile = async (fileId: string) => {
    const snapshot = files;
    setFiles((prev) => prev.filter((f) => f.id !== fileId));
    setError(null);

    try {
      await deleteFile(projectId, fileId);
    } catch (err) {
      setFiles(snapshot);
      setError(
        err instanceof Error ? err.message : "Could not delete document.",
      );
    }
  };

  if (loading) {
    return <WorkspaceSkeleton />;
  }

  if (!project) {
    return (
      <main className="mx-auto max-w-editorial px-4 py-12 sm:px-6 lg:px-8">
        <ErrorPanel
          title="Project unavailable"
          message={error || "This project could not be found."}
          onRetry={() => void loadWorkspace()}
        />
        <Link href="/" className="btn-secondary mt-6">
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
          Back to projects
        </Link>
      </main>
    );
  }

  const selectedTask =
    tasks.find((t) => t.id === selectedTaskId) ?? tasks[0] ?? null;

  return (
    <main className="mx-auto max-w-editorial px-4 py-8 sm:px-6 sm:py-10 lg:px-8">
      {/* Breadcrumb */}
      <Link
        href="/"
        className="focus-ring inline-flex items-center gap-1.5 text-xs font-medium text-ink-muted hover:text-ink-primary transition-colors duration-fast"
      >
        <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
        <span>All projects</span>
      </Link>

      {/* Workspace heading */}
      <header className="mt-4 mb-8 pb-6 hairline-b motion-fade-up">
        <h1 className="editorial-headline text-h1">
          {(() => {
            const words = project.name.trim().split(/\s+/);
            const last = words.pop() ?? project.name;
            return (
              <>
                {words.length > 0 ? `${words.join(" ")} ` : null}
                <span className="editorial-accent">{last}</span>
              </>
            );
          })()}
        </h1>
        {project.description && (
          <p className="mt-2 editorial-body">{project.description}</p>
        )}
      </header>

      {error && (
        <ErrorPanel
          title="Workspace error"
          message={error}
          onDismiss={() => setError(null)}
          className="mb-6"
        />
      )}

      <div className="grid grid-cols-1 gap-8 lg:grid-cols-12 items-start">
        {/* Left column: task composer + task list + context documents */}
        <div className="lg:col-span-7 space-y-8 min-w-0">
          {/* Task submission form */}
          <section
            aria-labelledby="task-composer-heading"
            className="surface-panel p-5 motion-fade-up motion-stagger-1"
          >
            <h2
              id="task-composer-heading"
              className="text-sm font-medium text-ink-primary"
            >
              Submit task objective
            </h2>
            <form onSubmit={handleSubmitTask} noValidate className="mt-3 space-y-3">
              <textarea
                rows={3}
                value={objective}
                onChange={(e) => {
                  setObjective(e.target.value);
                  if (objectiveError) setObjectiveError(null);
                }}
                placeholder="e.g. Synthesize revenue variance drivers from the uploaded Q4 ledger and flag anomalies above 2%."
                aria-label="Task objective"
                className={cn(
                  "input-hairline resize-y",
                  objectiveError && "border-danger",
                )}
                disabled={submittingTask}
              />
              {objectiveError && (
                <p role="alert" className="text-xs text-danger">
                  {objectiveError}
                </p>
              )}
              <div className="flex flex-wrap items-center justify-between gap-3">
                <p className="text-xs text-ink-muted">
                  Streams planner, researcher, and critic events via SSE.
                </p>
                <button
                  type="submit"
                  disabled={submittingTask}
                  className="btn-primary"
                >
                  {submittingTask ? (
                    <>
                      <Loader2
                        className="h-4 w-4 animate-spin"
                        aria-hidden="true"
                      />
                      <span>Submitting...</span>
                    </>
                  ) : (
                    <>
                      <Send className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Run task</span>
                    </>
                  )}
                </button>
              </div>
            </form>
          </section>

          {/* Task list */}
          <section
            aria-labelledby="tasks-heading"
            className="space-y-4 motion-fade-up motion-stagger-2"
          >
            <div className="flex items-baseline justify-between">
              <h2
                id="tasks-heading"
                className="text-sm font-medium text-ink-primary"
              >
                Tasks
              </h2>
              <span className="text-xs text-ink-muted tabular-nums-ui">
                {tasks.length} {tasks.length === 1 ? "task" : "tasks"}
              </span>
            </div>

            {tasks.length === 0 ? (
              <EmptyState
                icon={<ListTodo className="h-5 w-5" aria-hidden="true" />}
                title="No tasks submitted"
                description="Enter an objective above to launch a multi-agent execution and inspect its live event stream."
              />
            ) : (
              <ul className="hairline-box divide-y divide-hairline bg-canvas">
                {tasks.map((task) => {
                  const selected = selectedTask?.id === task.id;
                  const isTemp = task.id.startsWith("temp-task-");
                  return (
                    <li
                      key={task.id}
                      className={cn(
                        "transition-colors duration-fast",
                        selected ? "bg-surface" : "hover:bg-surface/60",
                        isTemp && "opacity-70",
                      )}
                    >
                      <div className="flex items-start justify-between gap-3 px-4 py-4">
                        <button
                          type="button"
                          onClick={() => setSelectedTaskId(task.id)}
                          className="focus-ring flex-1 text-left min-w-0"
                        >
                          <div className="flex flex-wrap items-center gap-2 mb-1.5">
                            <StatusBadge status={task.status} />
                            <span className="text-xs text-ink-muted tabular-nums-ui">
                              {formatRelativeTime(task.createdAt)}
                            </span>
                            {task.cacheHits > 0 && (
                              <span className="text-xs font-mono text-ink-muted tabular-nums-ui">
                                {task.cacheHits} cache{" "}
                                {task.cacheHits === 1 ? "hit" : "hits"}
                              </span>
                            )}
                          </div>
                          <p className="text-sm leading-snug text-ink-primary">
                            {task.objective}
                          </p>
                        </button>

                        <button
                          type="button"
                          onClick={() => void handleDeleteTask(task)}
                          disabled={isTemp}
                          className="btn-ghost p-1.5 shrink-0 text-ink-muted hover:text-danger disabled:opacity-40"
                          aria-label="Delete task"
                        >
                          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        </button>
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </section>

          {/* File upload & list */}
          <div className="motion-fade-up motion-stagger-3">
            <FileDropzone
              files={files}
              onUpload={handleUploadFile}
              onDelete={handleDeleteFile}
            />
          </div>

          {/* Semantic knowledge chunk search */}
          <div className="motion-fade-up motion-stagger-4">
            <KnowledgeChunksPanel projectId={projectId} />
          </div>
        </div>

        {/* Right column: live SSE stream preview + project cache analytics */}
        <aside className="lg:col-span-5 lg:sticky lg:top-[calc(var(--header-height)+1.5rem)] space-y-6 motion-fade-up motion-stagger-2">
          <TaskStreamPreview task={selectedTask} />
          <CacheAnalyticsPanel projectId={projectId} compact />
        </aside>
      </div>
    </main>
  );
}
