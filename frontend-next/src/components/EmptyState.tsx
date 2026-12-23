import type { ReactNode } from "react";
import { cn } from "@/lib/utils";

interface EmptyStateProps {
  icon: ReactNode;
  title: string;
  description: string;
  action?: ReactNode;
  className?: string;
}

export function EmptyState({
  icon,
  title,
  description,
  action,
  className,
}: EmptyStateProps) {
  return (
    <div
      className={cn(
        "hairline-box flex flex-col items-center justify-center bg-surface px-6 py-14 text-center motion-fade-in",
        className,
      )}
    >
      <div className="mb-4 flex h-10 w-10 items-center justify-center hairline-box bg-canvas text-ink-secondary">
        {icon}
      </div>
      <h3 className="text-base font-medium tracking-tight text-ink-primary">
        {title}
      </h3>
      <p className="mt-1.5 max-w-md text-sm leading-relaxed text-ink-secondary">
        {description}
      </p>
      {action && <div className="mt-6">{action}</div>}
    </div>
  );
}
