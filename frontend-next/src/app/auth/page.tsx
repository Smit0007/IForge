"use client";

import { useRouter } from "next/navigation";
import { AppHeader } from "@/components/AppHeader";
import { AuthView } from "@/components/AuthView";

export default function AuthPage() {
  const router = useRouter();

  return (
    <div className="min-h-dvh bg-canvas text-ink-primary flex flex-col">
      <AppHeader />
      <AuthView
        onSuccess={() => {
          router.push("/");
        }}
      />
    </div>
  );
}
