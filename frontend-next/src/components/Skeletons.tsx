import { cn } from "@/lib/utils";

export function DashboardSkeleton() {
  return (
    <div
      className="mx-auto max-w-editorial px-4 py-10 sm:px-6 lg:px-8"
      aria-busy="true"
      aria-label="Loading projects"
    >
      <div className="mb-8 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-3">
          <div className="skeleton-block h-10 w-64 rounded-xs" />
          <div className="skeleton-block h-4 w-80 max-w-full rounded-xs" />
        </div>
        <div className="skeleton-block h-9 w-36 rounded-xs" />
      </div>

      <div className="mb-6 flex flex-col gap-3 sm:flex-row">
        <div className="skeleton-block h-9 flex-1 rounded-xs" />
        <div className="skeleton-block h-9 w-52 rounded-xs" />
      </div>

      <div className="hairline-box divide-y divide-hairline">
        {Array.from({ length: 4 }).map((_, i) => (
          <div
            key={i}
            className="flex items-center justify-between gap-4 px-5 py-5"
          >
            <div className="space-y-2.5 flex-1">
              <div className="skeleton-block h-5 w-48 rounded-xs" />
              <div className="skeleton-block h-4 w-96 max-w-full rounded-xs" />
            </div>
            <div className="hidden sm:flex items-center gap-6">
              <div className="skeleton-block h-4 w-16 rounded-xs" />
              <div className="skeleton-block h-4 w-16 rounded-xs" />
              <div className="skeleton-block h-4 w-20 rounded-xs" />
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

export function WorkspaceSkeleton() {
  return (
    <div
      className="mx-auto max-w-editorial px-4 py-10 sm:px-6 lg:px-8"
      aria-busy="true"
      aria-label="Loading project workspace"
    >
      <div className="mb-6 skeleton-block h-4 w-32 rounded-xs" />
      <div className="mb-8 space-y-3">
        <div className="skeleton-block h-10 w-72 max-w-full rounded-xs" />
        <div className="skeleton-block h-4 w-96 max-w-full rounded-xs" />
      </div>

      <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
        <div className="lg:col-span-7 space-y-6">
          <div className="skeleton-block h-32 w-full rounded-xs" />
          <div className="space-y-3">
            {Array.from({ length: 3 }).map((_, i) => (
              <div key={i} className="skeleton-block h-20 w-full rounded-xs" />
            ))}
          </div>
        </div>
        <div className="lg:col-span-5">
          <div className={cn("skeleton-block h-80 w-full rounded-xs")} />
        </div>
      </div>
    </div>
  );
}
