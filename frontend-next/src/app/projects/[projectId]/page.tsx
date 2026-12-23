"use client";

import { use, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import type { UserResponse } from "@/types/api";
import { clearStoredSession, getStoredUser, isDemoMode } from "@/lib/auth";
import { AppHeader } from "@/components/AppHeader";
import { ProjectWorkspace } from "@/components/ProjectWorkspace";

interface ProjectPageProps {
  params: Promise<{ projectId: string }>;
}

export default function ProjectPage({ params }: ProjectPageProps) {
  const { projectId } = use(params);
  const router = useRouter();
  const [user, setUser] = useState<UserResponse | null>(null);
  const [demoMode, setDemoMode] = useState(false);

  useEffect(() => {
    setUser(getStoredUser());
    setDemoMode(isDemoMode());
  }, []);

  const handleSignOut = () => {
    clearStoredSession();
    setUser(null);
    router.push("/auth");
  };

  return (
    <div className="min-h-dvh bg-canvas text-ink-primary flex flex-col">
      <AppHeader user={user} onSignOut={handleSignOut} demoMode={demoMode} />
      <ProjectWorkspace projectId={projectId} />
    </div>
  );
}
