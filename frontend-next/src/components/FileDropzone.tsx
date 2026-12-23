"use client";

import { useRef, useState, type ChangeEvent, type DragEvent } from "react";
import { FileText, Trash2, UploadCloud } from "lucide-react";
import type { FileResponse } from "@/types/api";
import { StatusBadge } from "./StatusBadge";
import { cn, formatBytes, formatRelativeTime } from "@/lib/utils";

const MAX_FILE_BYTES = 25 * 1024 * 1024; // 25 MB
const ALLOWED_EXTENSIONS = [
  ".pdf",
  ".csv",
  ".xlsx",
  ".xls",
  ".txt",
  ".md",
];

interface FileDropzoneProps {
  files: FileResponse[];
  onUpload: (file: File, onProgress: (pct: number) => void) => Promise<void>;
  onDelete: (fileId: string) => Promise<void>;
}

export function FileDropzone({ files, onUpload, onDelete }: FileDropzoneProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [dragging, setDragging] = useState(false);
  const [uploadingName, setUploadingName] = useState<string | null>(null);
  const [progress, setProgress] = useState(0);
  const [error, setError] = useState<string | null>(null);

  const validateFile = (file: File): string | null => {
    const lower = file.name.toLowerCase();
    const validExt = ALLOWED_EXTENSIONS.some((ext) => lower.endsWith(ext));
    if (!validExt) {
      return `Unsupported file type. Allowed: ${ALLOWED_EXTENSIONS.join(", ")}.`;
    }
    if (file.size === 0) {
      return "Cannot upload an empty file.";
    }
    if (file.size > MAX_FILE_BYTES) {
      return `File exceeds the ${formatBytes(MAX_FILE_BYTES)} size limit.`;
    }
    return null;
  };

  const processFile = async (file: File) => {
    const validationError = validateFile(file);
    if (validationError) {
      setError(validationError);
      return;
    }

    setError(null);
    setUploadingName(file.name);
    setProgress(5);
    try {
      await onUpload(file, (pct) => setProgress(pct));
    } catch (err) {
      setError(err instanceof Error ? err.message : "Upload failed.");
    } finally {
      setUploadingName(null);
      setProgress(0);
    }
  };

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragging(false);
    const file = e.dataTransfer.files?.[0];
    if (file) void processFile(file);
  };

  const handleFileChange = (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file) void processFile(file);
    e.target.value = "";
  };

  return (
    <section aria-labelledby="files-heading" className="space-y-4">
      <div className="flex items-baseline justify-between">
        <h2
          id="files-heading"
          className="text-sm font-medium text-ink-primary"
        >
          Context documents
        </h2>
        <span className="text-xs text-ink-muted tabular-nums-ui">
          {files.length} {files.length === 1 ? "file" : "files"}
        </span>
      </div>

      {/* Dropzone */}
      <div
        onDragOver={(e) => {
          e.preventDefault();
          setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={handleDrop}
        className={cn(
          "hairline-box bg-surface p-6 text-center transition-colors duration-fast",
          dragging && "border-accent bg-accent-tint",
        )}
      >
        <input
          ref={inputRef}
          type="file"
          accept={ALLOWED_EXTENSIONS.join(",")}
          onChange={handleFileChange}
          className="sr-only"
          aria-label="Upload reference document"
        />
        <UploadCloud
          className="mx-auto h-5 w-5 text-ink-secondary"
          aria-hidden="true"
        />
        <p className="mt-2.5 text-sm text-ink-primary">
          Drop a document here or{" "}
          <button
            type="button"
            onClick={() => inputRef.current?.click()}
            disabled={Boolean(uploadingName)}
            className="focus-ring font-medium underline decoration-accent underline-offset-4 hover:text-ink-primary disabled:opacity-50"
          >
            browse files
          </button>
        </p>
        <p className="mt-1 text-xs text-ink-muted">
          PDF, CSV, XLSX, XLS, TXT, or MD up to 25 MB
        </p>

        {uploadingName && (
          <div className="mt-4 text-left space-y-1.5" aria-live="polite">
            <div className="flex items-center justify-between text-xs">
              <span className="truncate font-medium text-ink-primary">
                Uploading {uploadingName}
              </span>
              <span className="tabular-nums-ui text-ink-muted">
                {progress}%
              </span>
            </div>
            <div className="h-1 w-full overflow-hidden bg-subtle hairline-box">
              <div
                className="h-full origin-left bg-accent transition-transform duration-fast ease-out-expo"
                style={{ transform: `scaleX(${progress / 100})` }}
              />
            </div>
          </div>
        )}
      </div>

      {error && (
        <p role="alert" className="text-xs text-danger">
          {error}
        </p>
      )}

      {/* Uploaded file list */}
      {files.length > 0 && (
        <ul className="hairline-box divide-y divide-hairline bg-canvas">
          {files.map((file) => (
            <li
              key={file.id}
              className="flex items-center justify-between gap-3 px-4 py-3 motion-fade-in"
            >
              <div className="flex items-center gap-3 min-w-0">
                <FileText
                  className="h-4 w-4 shrink-0 text-ink-muted"
                  aria-hidden="true"
                />
                <div className="min-w-0">
                  <p className="truncate text-sm font-medium text-ink-primary">
                    {file.originalFilename}
                  </p>
                  <p className="text-xs text-ink-muted tabular-nums-ui">
                    {formatBytes(file.sizeBytes)}
                    {typeof file.chunkCount === "number" && file.chunkCount > 0 && (
                      <>
                        {" "}
                        · {file.chunkCount}{" "}
                        {file.chunkCount === 1 ? "chunk" : "chunks"}
                      </>
                    )}{" "}
                    · {formatRelativeTime(file.createdAt)}
                  </p>
                </div>
              </div>
              <div className="flex shrink-0 items-center gap-2">
                <StatusBadge status={file.status} />
                <button
                  type="button"
                  onClick={() => void onDelete(file.id)}
                  className="btn-ghost p-1.5 text-ink-muted hover:text-danger"
                  aria-label={`Delete ${file.originalFilename}`}
                >
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
