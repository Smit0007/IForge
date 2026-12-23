import type {
  CacheTier,
  ExecutionStatus,
  FileStatus,
  TaskStatus,
} from "@/types/api";
import { cn } from "@/lib/utils";

type AnyStatus = TaskStatus | FileStatus | ExecutionStatus;

const LABELS: Record<AnyStatus, string> = {
  PENDING: "Pending",
  RUNNING: "Running",
  COMPLETED: "Completed",
  FAILED: "Failed",
  CANCELLED: "Cancelled",
  UPLOADED: "Uploaded",
  INDEXING: "Indexing",
  INDEXED: "Indexed",
  STARTED: "Started",
};

interface StatusBadgeProps {
  status: AnyStatus;
  className?: string;
}

export function StatusBadge({ status, className }: StatusBadgeProps) {
  const isActive = status === "RUNNING" || status === "INDEXING" || status === "STARTED";
  const isSuccess = status === "COMPLETED" || status === "INDEXED";
  const isDanger = status === "FAILED";

  return (
    <span
      className={cn(
        isActive || isSuccess ? "badge-active" : "badge-status",
        isDanger && "border-danger-border bg-danger-tint text-danger",
        className,
      )}
    >
      <span
        className={cn(
          isActive || isSuccess ? "status-dot-active" : "status-dot",
          isActive && "animate-pulse",
          isDanger && "bg-danger",
        )}
        aria-hidden="true"
      />
      <span>{LABELS[status] ?? status}</span>
    </span>
  );
}

interface CacheTierBadgeProps {
  tier: CacheTier;
  className?: string;
}

const CACHE_LABELS: Record<CacheTier, string> = {
  NONE: "No cache",
  L1_EXACT: "L1 Exact",
  L2_SEMANTIC: "L2 Semantic",
  L3_ARTIFACT: "L3 Artifact",
};

export function CacheTierBadge({ tier, className }: CacheTierBadgeProps) {
  const isHit = tier !== "NONE";
  return (
    <span
      className={cn(
        isHit ? "badge-active" : "badge-status",
        "font-mono text-[11px]",
        className,
      )}
    >
      {CACHE_LABELS[tier]}
    </span>
  );
}
