"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useState } from "react";
import {
  ArrowUpRight,
  FolderOpen,
  Plus,
  Search,
  Trash2,
} from "lucide-react";
import type { CreateProjectRequest, ProjectResponse } from "@/types/api";
import { createProject, deleteProject, listProjects } from "@/lib/api";
import { CacheAnalyticsPanel } from "./CacheAnalyticsPanel";
import { CreateProjectDrawer } from "./CreateProjectDrawer";
import { EmptyState } from "./EmptyState";
import { ErrorPanel } from "./ErrorPanel";
import { DashboardSkeleton } from "./Skeletons";
import { cn, formatRelativeTime } from "@/lib/utils";

type ProjectFilter = "ALL" | "ACTIVE" | "EMPTY";

export function ProjectDashboard() {
  const [projects, setProjects] = useState<ProjectResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState<ProjectFilter>("ALL");
  const [drawerOpen, setDrawerOpen] = useState(false);

  const loadProjects = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await listProjects();
      setProjects(data);
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Could not load projects.",
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadProjects();
  }, [loadProjects]);

  const handleCreate = async (payload: CreateProjectRequest) => {
    const tempId = `temp-${Date.now()}`;
    const now = new Date().toISOString();
    const optimistic: ProjectResponse = {
      id: tempId,
      userId: "optimistic",
      name: payload.name,
      description: payload.description ?? null,
      taskCount: 0,
      fileCount: 0,
      createdAt: now,
      updatedAt: now,
    };

    setProjects((prev) => [optimistic, ...prev]);
    setError(null);

    try {
      const created = await createProject(payload);
      setProjects((prev) => prev.map((p) => (p.id === tempId ? created : p)));
    } catch (err) {
      setProjects((prev) => prev.filter((p) => p.id !== tempId));
      setError(
        err instanceof Error ? err.message : "Failed to create project.",
      );
      throw err;
    }
  };

  const handleDelete = async (project: ProjectResponse) => {
    const snapshot = projects;
    setProjects((prev) => prev.filter((p) => p.id !== project.id));
    setError(null);

    try {
      await deleteProject(project.id);
    } catch (err) {
      setProjects(snapshot);
      setError(
        err instanceof Error
          ? `Could not delete "${project.name}": ${err.message}`
          : `Could not delete "${project.name}".`,
      );
    }
  };

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return projects.filter((p) => {
      if (filter === "ACTIVE" && p.taskCount === 0) return false;
      if (filter === "EMPTY" && p.taskCount > 0) return false;
      if (!q) return true;
      return (
        p.name.toLowerCase().includes(q) ||
        (p.description?.toLowerCase().includes(q) ?? false)
      );
    });
  }, [projects, search, filter]);

  if (loading) {
    return <DashboardSkeleton />;
  }

  return (
    <main className="mx-auto max-w-editorial px-4 py-10 sm:px-6 lg:px-8">
      {/* Header */}
      <div className="mb-8 flex flex-col gap-5 sm:flex-row sm:items-end sm:justify-between motion-fade-up">
        <div>
          <h1 className="editorial-headline text-h1">
            Your <span className="editorial-accent">projects</span>
          </h1>
          <p className="mt-2 editorial-body">
            Manage document workspaces, submit multi-agent tasks, and inspect
            execution streams.
          </p>
        </div>

        <button
          type="button"
          onClick={() => setDrawerOpen(true)}
          className="btn-primary self-start sm:self-auto"
        >
          <Plus className="h-4 w-4" aria-hidden="true" />
          <span>New project</span>
        </button>
      </div>

      {error && (
        <ErrorPanel
          title="Action failed"
          message={error}
          onRetry={() => void loadProjects()}
          onDismiss={() => setError(null)}
          className="mb-6"
        />
      )}

      {/* Global zero-Redis cache analytics */}
      <CacheAnalyticsPanel className="mb-8 motion-fade-up motion-stagger-1" />

      {/* Search & filter toolbar */}
      <div className="mb-6 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between motion-fade-up motion-stagger-1">
        <div className="relative flex-1 max-w-md">
          <Search
            className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-muted"
            aria-hidden="true"
          />
          <input
            type="search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Filter projects by name or description..."
            aria-label="Filter projects"
            className="input-hairline pl-9"
          />
        </div>

        <div
          role="group"
          aria-label="Project status filter"
          className="inline-flex hairline-box bg-canvas p-0.5 self-start sm:self-auto"
        >
          {(
            [
              { id: "ALL", label: "All" },
              { id: "ACTIVE", label: "With tasks" },
              { id: "EMPTY", label: "Empty" },
            ] as const
          ).map((item) => {
            const active = filter === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setFilter(item.id)}
                className={cn(
                  "focus-ring px-3 py-1.5 text-xs font-medium transition-colors duration-fast",
                  active
                    ? "bg-accent text-accent-ink"
                    : "text-ink-secondary hover:text-ink-primary",
                )}
              >
                {item.label}
              </button>
            );
          })}
        </div>
      </div>

      {/* Editorial hairline project list */}
      {filtered.length === 0 ? (
        <EmptyState
          icon={<FolderOpen className="h-5 w-5" aria-hidden="true" />}
          title={
            projects.length === 0
              ? "No projects yet"
              : "No matching projects"
          }
          description={
            projects.length === 0
              ? "Create your first workspace to upload reference documents and dispatch agent tasks."
              : "Adjust your search query or status filter to view more projects."
          }
          action={
            projects.length === 0 ? (
              <button
                type="button"
                onClick={() => setDrawerOpen(true)}
                className="btn-primary"
              >
                <Plus className="h-4 w-4" aria-hidden="true" />
                <span>Create first project</span>
              </button>
            ) : (
              <button
                type="button"
                onClick={() => {
                  setSearch("");
                  setFilter("ALL");
                }}
                className="btn-secondary"
              >
                Clear filters
              </button>
            )
          }
        />
      ) : (
        <div className="hairline-box bg-canvas motion-fade-up motion-stagger-2">
          {/* Desktop column headers */}
          <div className="hidden sm:grid sm:grid-cols-12 items-center gap-4 px-5 py-3 hairline-b bg-surface text-xs font-medium text-ink-muted">
            <div className="col-span-6">Project</div>
            <div className="col-span-2 text-right">Tasks</div>
            <div className="col-span-2 text-right">Documents</div>
            <div className="col-span-2 text-right">Updated</div>
          </div>

          <ul className="divide-y divide-hairline">
            {filtered.map((project, idx) => {
              const isOptimistic = project.id.startsWith("temp-");
              return (
                <li
                  key={project.id}
                  className={cn(
                    "group flex flex-col sm:grid sm:grid-cols-12 sm:items-center gap-3 sm:gap-4 px-5 py-4 transition-colors duration-fast hover:bg-surface",
                    isOptimistic && "opacity-70",
                    idx < 5 && `motion-fade-up motion-stagger-${idx + 1}`,
                  )}
                >
                  <div className="sm:col-span-6 min-w-0">
                    <div className="flex items-center gap-2.5">
                      <span
                        className={
                          project.taskCount > 0
                            ? "status-dot-active"
                            : "status-dot"
                        }
                        aria-hidden="true"
                      />
                      <Link
                        href={`/projects/${project.id}`}
                        className="focus-ring inline-flex items-center gap-1.5 text-sm font-medium text-ink-primary group-hover:underline decoration-accent underline-offset-4 truncate"
                      >
                        <span className="truncate">{project.name}</span>
                        <ArrowUpRight
                          className="h-3.5 w-3.5 shrink-0 text-ink-muted opacity-0 transition-opacity duration-fast group-hover:opacity-100"
                          aria-hidden="true"
                        />
                      </Link>
                      {isOptimistic && (
                        <span className="badge-status">Saving...</span>
                      )}
                    </div>
                    {project.description && (
                      <p className="mt-1 pl-4 text-xs leading-relaxed text-ink-secondary line-clamp-1">
                        {project.description}
                      </p>
                    )}
                  </div>

                  <div className="flex items-center gap-4 pl-4 sm:pl-0 sm:contents text-xs tabular-nums-ui">
                    <div className="sm:col-span-2 sm:text-right text-ink-primary">
                      <span className="sm:hidden text-ink-muted mr-1">
                        Tasks:
                      </span>
                      {project.taskCount}
                    </div>
                    <div className="sm:col-span-2 sm:text-right text-ink-primary">
                      <span className="sm:hidden text-ink-muted mr-1">
                        Files:
                      </span>
                      {project.fileCount}
                    </div>
                    <div className="ml-auto sm:ml-0 sm:col-span-2 flex items-center justify-end gap-2 text-ink-muted">
                      <span>{formatRelativeTime(project.updatedAt)}</span>
                      <button
                        type="button"
                        onClick={() => void handleDelete(project)}
                        disabled={isOptimistic}
                        className="btn-ghost p-1 text-ink-muted hover:text-danger disabled:opacity-40"
                        aria-label={`Delete project ${project.name}`}
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                    </div>
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      )}

      <CreateProjectDrawer
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
        onCreate={handleCreate}
      />
    </main>
  );
}
