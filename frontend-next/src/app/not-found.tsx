import Link from "next/link";
import { ArrowLeft } from "lucide-react";
import { AppHeader } from "@/components/AppHeader";

export default function NotFound() {
  return (
    <div className="min-h-dvh bg-canvas text-ink-primary flex flex-col">
      <AppHeader />
      <main className="mx-auto flex flex-1 max-w-editorial items-center px-4 py-16 sm:px-6 lg:px-8">
        <div className="hairline-box bg-surface p-8 max-w-lg w-full space-y-5 motion-fade-up">
          <h1 className="editorial-headline text-h2">
            Page not <span className="editorial-accent">found</span>
          </h1>
          <p className="text-sm leading-relaxed text-ink-secondary">
            The workspace or resource you requested does not exist or may have
            been removed.
          </p>
          <div className="pt-2">
            <Link href="/" className="btn-primary">
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
              Return to dashboard
            </Link>
          </div>
        </div>
      </main>
    </div>
  );
}
