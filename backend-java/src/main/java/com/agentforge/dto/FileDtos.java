package com.agentforge.dto;

import com.agentforge.entity.FileStatus;
import com.agentforge.entity.ProjectFile;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public final class FileDtos {

    private FileDtos() {
    }

    public record FileResponse(
            UUID id,
            UUID projectId,
            String filename,
            String originalFilename,
            String contentHash,
            String mimeType,
            long sizeBytes,
            FileStatus status,
            int chunkCount,
            Instant createdAt
    ) {
        public static FileResponse from(ProjectFile file) {
            return new FileResponse(
                    file.getId(),
                    file.getProject().getId(),
                    file.getFilename(),
                    file.getOriginalFilename(),
                    file.getContentHash(),
                    file.getMimeType(),
                    file.getSizeBytes(),
                    file.getStatus(),
                    file.getChunkCount(),
                    file.getCreatedAt()
            );
        }
    }

    public record IngestResponse(
            UUID fileId,
            UUID projectId,
            String status,
            int chunkCount,
            String message
    ) {
    }

    public record DocumentChunkResponse(
            UUID id,
            UUID projectId,
            UUID fileId,
            int chunkIndex,
            String content,
            int tokenCount,
            Double score,
            Map<String, Object> metadata,
            Instant createdAt
    ) {
    }
}
