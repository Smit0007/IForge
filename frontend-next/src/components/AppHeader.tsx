"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { LogOut, Moon, Sun, WifiOff } from "lucide-react";
import type { UserResponse } from "@/types/api";
import { isDemoMode } from "@/lib/auth";
import { cn } from "@/lib/utils";

interface AppHeaderProps {
  user?: UserResponse | null;
  onSignOut?: () => void;
  demoMode?: boolean;
  className?: string;
}

export function AppHeader({
  user,
  onSignOut,
  demoMode,
  className,
}: AppHeaderProps) {
  const [dark, setDark] = useState(false);
  const [offlinePreview, setOfflinePreview] = useState(false);

  useEffect(() => {
    const root = document.documentElement;
    const saved = window.localStorage.getItem("agentforge.theme");
    const prefersDark = window.matchMedia(
      "(prefers-color-scheme: dark)",
    ).matches;
    const shouldDark = saved ? saved === "dark" : prefersDark;
    root.classList.toggle("dark", shouldDark);
    root.setAttribute("data-theme", shouldDark ? "dark" : "light");
    setDark(shouldDark);
  }, []);

  useEffect(() => {
    setOfflinePreview(Boolean(demoMode) || isDemoMode());
  }, [demoMode]);

  const toggleTheme = () => {
    const next = !dark;
    const root = document.documentElement;
    root.classList.toggle("dark", next);
    root.setAttribute("data-theme", next ? "dark" : "light");
    window.localStorage.setItem("agentforge.theme", next ? "dark" : "light");
    setDark(next);
  };

  return (
    <header
      className={cn(
        "sticky top-0 z-header h-header bg-canvas/95 hairline-b",
        className,
      )}
    >
      <div className="mx-auto flex h-full max-w-editorial items-center justify-between gap-4 px-4 sm:px-6 lg:px-8">
        <div className="flex items-center gap-4 min-w-0">
          <Link
            href="/"
            className="focus-ring inline-flex items-baseline gap-0.5 text-lg font-semibold tracking-tight text-ink-primary whitespace-nowrap"
          >
            <span>Agent</span>
            <span className="editorial-accent text-[1.18em]">Forge</span>
          </Link>

          {offlinePreview && (
            <span
              className="badge-status hidden sm:inline-flex"
              title="Backend unreachable — displaying local preview state"
            >
              <WifiOff className="h-3 w-3" aria-hidden="true" />
              Offline preview
            </span>
          )}
        </div>

        <nav
          aria-label="Primary navigation"
          className="flex items-center gap-2 sm:gap-3"
        >
          {user ? (
            <>
              <Link href="/" className="btn-ghost hidden sm:inline-flex">
                Projects
              </Link>
              <Link href="/models" className="btn-ghost hidden sm:inline-flex">
                Models
              </Link>
              <Link
                href="/observability"
                className="btn-ghost hidden sm:inline-flex"
              >
                Observability
              </Link>
              <span className="hidden md:inline-block max-w-[180px] truncate text-xs text-ink-muted hairline-l pl-3">
                {user.fullName || user.email}
              </span>
              {onSignOut && (
                <button
                  type="button"
                  onClick={onSignOut}
                  className="btn-ghost text-ink-secondary hover:text-ink-primary"
                  aria-label="Sign out"
                >
                  <LogOut className="h-4 w-4" aria-hidden="true" />
                  <span className="hidden sm:inline">Sign out</span>
                </button>
              )}
            </>
          ) : (
            <Link href="/auth" className="btn-ghost">
              Sign in
            </Link>
          )}

          <button
            type="button"
            onClick={toggleTheme}
            className="btn-secondary px-2.5 py-2"
            aria-label={dark ? "Switch to light theme" : "Switch to dark theme"}
            title={dark ? "Light theme" : "Dark theme"}
          >
            {dark ? (
              <Sun className="h-4 w-4" aria-hidden="true" />
            ) : (
              <Moon className="h-4 w-4" aria-hidden="true" />
            )}
          </button>
        </nav>
      </div>
    </header>
  );
}
