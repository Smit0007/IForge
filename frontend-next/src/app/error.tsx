"use client";

import { useEffect } from "react";
import Link from "next/link";
import { ArrowLeft, RotateCcw } from "lucide-react";
import { AppHeader } from "@/components/AppHeader";

interface GlobalErrorProps {
  error: Error & { digest?: string };
  reset: () => void;
}

export default function ErrorBoundary({ error, reset }: GlobalErrorProps) {
  useEffect(() => {
    console.error("AgentForge route error:", error);
  }, [error]);

  return (
    <div className="min-h-dvh bg-canvas text-ink-primary flex flex-col">
      <AppHeader />
      <main className="mx-auto flex flex-1 max-w-editorial items-center px-4 py-16 sm:px-6 lg:px-8">
        <div className="hairline-box bg-surface p-8 max-w-lg w-full space-y-5 motion-fade-up">
          <h1 className="editorial-headline text-h2">
            Unexpected <span className="editorial-accent">error</span>
          </h1>
          <p className="text-sm leading-relaxed text-ink-secondary">
            {error.message ||
              "Something interrupted rendering this view. Retry or return to your projects."}
          </p>
          <div className="flex flex-wrap items-center gap-3 pt-2">
            <button type="button" onClick={reset} className="btn-primary">
              <RotateCcw className="h-4 w-4" aria-hidden="true" />
              Try again
            </button>
            <Link href="/" className="btn-secondary">
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
              Back to projects
            </Link>
          </div>
        </div>
      </main>
    </div>
  );
}
