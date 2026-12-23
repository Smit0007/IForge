"use client";

import { useEffect, useState } from "react";
import type { AuthResponse, UserResponse } from "@/types/api";
import {
  clearStoredSession,
  getAccessToken,
  getStoredUser,
  isDemoMode,
} from "@/lib/auth";
import { fetchMe } from "@/lib/api";
import { AppHeader } from "@/components/AppHeader";
import { AuthView } from "@/components/AuthView";
import { ProjectDashboard } from "@/components/ProjectDashboard";
import { DashboardSkeleton } from "@/components/Skeletons";

export default function HomePage() {
  const [ready, setReady] = useState(false);
  const [user, setUser] = useState<UserResponse | null>(null);
  const [demoMode, setDemoMode] = useState(false);

  useEffect(() => {
    const token = getAccessToken();
    const storedUser = getStoredUser();
    if (!token) {
      setReady(true);
      return;
    }

    if (storedUser) {
      setUser(storedUser);
    }

    fetchMe()
      .then((me) => {
        setUser(me);
        setDemoMode(isDemoMode());
      })
      .catch(() => {
        clearStoredSession();
        setUser(null);
      })
      .finally(() => {
        setReady(true);
      });
  }, []);

  const handleAuthSuccess = (auth: AuthResponse) => {
    setUser(auth.user);
    setDemoMode(isDemoMode());
  };

  const handleSignOut = () => {
    clearStoredSession();
    setUser(null);
    setDemoMode(false);
  };

  return (
    <div className="min-h-dvh bg-canvas text-ink-primary flex flex-col">
      <AppHeader user={user} onSignOut={handleSignOut} demoMode={demoMode} />
      {!ready ? (
        <DashboardSkeleton />
      ) : user ? (
        <ProjectDashboard />
      ) : (
        <AuthView onSuccess={handleAuthSuccess} />
      )}
    </div>
  );
}
