"use client";

import { useState, type FormEvent } from "react";
import { Loader2, Search, Sparkles } from "lucide-react";
import type { DocumentChunkResponse } from "@/types/api";
import { searchChunks } from "@/lib/api";
import { cn } from "@/lib/utils";

interface KnowledgeChunksPanelProps {
  projectId: string;
}

export function KnowledgeChunksPanel({ projectId }: KnowledgeChunksPanelProps) {
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<DocumentChunkResponse[]>([]);
  const [searched, setSearched] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSearch = async (e: FormEvent) => {
    e.preventDefault();
    const trimmed = query.trim();
    if (!trimmed) {
      setError("Enter a phrase or question to search indexed chunks.");
      return;
    }

    setError(null);
    setLoading(true);
    setSearched(true);
    try {
      const chunks = await searchChunks(projectId, trimmed, 5);
      setResults(chunks);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : "Semantic chunk search failed.",
      );
      setResults([]);
    } finally {
      setLoading(false);
    }
  };

  return (
    <section
      aria-labelledby="chunks-heading"
      className="space-y-4 hairline-t pt-6"
    >
      <div className="flex items-baseline justify-between gap-2">
        <h2
          id="chunks-heading"
          className="text-sm font-medium text-ink-primary"
        >
          Knowledge chunks
        </h2>
        <span className="text-xs text-ink-muted">pgvector cosine search</span>
      </div>

      <form onSubmit={handleSearch} className="flex flex-col gap-2 sm:flex-row">
        <div className="relative flex-1">
          <Search
            className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-ink-muted"
            aria-hidden="true"
          />
          <input
            type="search"
            value={query}
            onChange={(e) => {
              setQuery(e.target.value);
              if (error) setError(null);
            }}
            placeholder="Search indexed context (e.g. gross margin variance)..."
            aria-label="Search knowledge chunks"
            className={cn("input-hairline pl-9", error && "border-danger")}
            disabled={loading}
          />
        </div>
        <button
          type="submit"
          disabled={loading}
          className="btn-secondary shrink-0"
        >
          {loading ? (
            <>
              <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />
              <span>Searching...</span>
            </>
          ) : (
            <span>Search</span>
          )}
        </button>
      </form>

      {error && (
        <p role="alert" className="text-xs text-danger">
          {error}
        </p>
      )}

      {loading && (
        <div className="space-y-2.5" aria-busy="true">
          <div className="skeleton-block h-16 w-full rounded-xs" />
          <div className="skeleton-block h-16 w-full rounded-xs" />
        </div>
      )}

      {!loading && searched && results.length === 0 && !error && (
        <div className="hairline-box bg-surface px-4 py-6 text-center">
          <Sparkles
            className="mx-auto h-4 w-4 text-ink-muted"
            aria-hidden="true"
          />
          <p className="mt-2 text-xs text-ink-secondary">
            No matching document chunks found for &ldquo;{query.trim()}&rdquo;.
          </p>
        </div>
      )}

      {!loading && results.length > 0 && (
        <ul
          className="hairline-box divide-y divide-hairline bg-canvas"
          aria-live="polite"
        >
          {results.map((chunk) => {
            const filename =
              typeof chunk.metadata?.filename === "string"
                ? chunk.metadata.filename
                : null;
            return (
              <li
                key={chunk.id}
                className="px-4 py-3.5 space-y-1.5 motion-fade-up"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2 text-xs">
                    {filename && (
                      <span className="font-medium text-ink-primary truncate max-w-[220px]">
                        {filename}
                      </span>
                    )}
                    <span className="font-mono text-[11px] text-ink-muted tabular-nums-ui">
                      chunk #{chunk.chunkIndex}
                    </span>
                    <span className="font-mono text-[11px] text-ink-muted tabular-nums-ui">
                      {chunk.tokenCount} tok
                    </span>
                  </div>
                  {chunk.score !== null && (
                    <span className="badge-active font-mono text-[11px] tabular-nums-ui">
                      {(chunk.score * 100).toFixed(0)}% match
                    </span>
                  )}
                </div>
                <p className="text-xs leading-relaxed text-ink-secondary">
                  {chunk.content}
                </p>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
