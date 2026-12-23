"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { Loader2, X } from "lucide-react";
import type { CreateProjectRequest } from "@/types/api";
import { cn } from "@/lib/utils";

interface CreateProjectDrawerProps {
  open: boolean;
  onClose: () => void;
  onCreate: (payload: CreateProjectRequest) => Promise<void>;
}

export function CreateProjectDrawer({
  open,
  onClose,
  onCreate,
}: CreateProjectDrawerProps) {
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const nameInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (!open) return;
    const prevFocus = document.activeElement as HTMLElement | null;
    const raf = window.requestAnimationFrame(() => nameInputRef.current?.focus());

    const handleKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", handleKey);
    return () => {
      window.cancelAnimationFrame(raf);
      window.removeEventListener("keydown", handleKey);
      prevFocus?.focus();
    };
  }, [open, onClose]);

  if (!open) return null;

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    const trimmed = name.trim();
    if (trimmed.length < 2) {
      setError("Project name must be at least 2 characters.");
      return;
    }
    if (trimmed.length > 120) {
      setError("Project name must be 120 characters or fewer.");
      return;
    }

    setError(null);
    setSubmitting(true);
    try {
      await onCreate({
        name: trimmed,
        description: description.trim() || null,
      });
      setName("");
      setDescription("");
      onClose();
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Failed to create project.",
      );
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-drawer flex justify-end"
      role="dialog"
      aria-modal="true"
      aria-labelledby="create-project-title"
    >
      {/* Backdrop */}
      <button
        type="button"
        aria-label="Close drawer"
        onClick={onClose}
        className="fixed inset-0 bg-ink-primary/40 motion-fade-in cursor-default"
      />

      {/* Drawer panel */}
      <div className="relative z-10 flex h-full w-full max-w-md flex-col bg-canvas hairline-l motion-slide-in-right">
        <div className="flex items-center justify-between px-6 py-5 hairline-b">
          <h2
            id="create-project-title"
            className="editorial-headline text-h3"
          >
            New <span className="editorial-accent">project</span>
          </h2>
          <button
            type="button"
            onClick={onClose}
            className="btn-ghost p-2"
            aria-label="Close new project drawer"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <form
          onSubmit={handleSubmit}
          noValidate
          className="flex flex-1 flex-col justify-between p-6"
        >
          <div className="space-y-5">
            <div>
              <label
                htmlFor="project-name"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Project name
              </label>
              <input
                ref={nameInputRef}
                id="project-name"
                type="text"
                value={name}
                onChange={(e) => {
                  setName(e.target.value);
                  if (error) setError(null);
                }}
                placeholder="e.g. Q1 Regulatory Review"
                className={cn("input-hairline", error && "border-danger")}
                disabled={submitting}
                maxLength={120}
              />
              {error && <p className="mt-1.5 text-xs text-danger">{error}</p>}
            </div>

            <div>
              <label
                htmlFor="project-description"
                className="mb-1.5 block text-xs font-medium text-ink-primary"
              >
                Description{" "}
                <span className="font-normal text-ink-muted">(optional)</span>
              </label>
              <textarea
                id="project-description"
                rows={4}
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                placeholder="Scope, reference documents, or intended agent workflow."
                className="input-hairline resize-y"
                disabled={submitting}
                maxLength={500}
              />
            </div>
          </div>

          <div className="flex items-center justify-end gap-3 hairline-t pt-5 mt-6">
            <button
              type="button"
              onClick={onClose}
              className="btn-secondary"
              disabled={submitting}
            >
              Cancel
            </button>
            <button
              type="submit"
              className="btn-primary"
              disabled={submitting}
            >
              {submitting ? (
                <>
                  <Loader2
                    className="h-4 w-4 animate-spin"
                    aria-hidden="true"
                  />
                  <span>Creating...</span>
                </>
              ) : (
                <span>Create project</span>
              )}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
