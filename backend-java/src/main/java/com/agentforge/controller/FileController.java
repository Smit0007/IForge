package com.agentforge.controller;

import com.agentforge.dto.FileDtos.DocumentChunkResponse;
import com.agentforge.dto.FileDtos.FileResponse;
import com.agentforge.security.UserPrincipal;
import com.agentforge.service.FileStorageService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
public class FileController {

    private final FileStorageService fileStorageService;

    public FileController(FileStorageService fileStorageService) {
        this.fileStorageService = fileStorageService;
    }

    @GetMapping("/files")
    public ResponseEntity<List<FileResponse>> list(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fileStorageService.listByProject(projectId, principal.getId()));
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FileResponse> upload(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestParam("file") MultipartFile file
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fileStorageService.store(projectId, principal.getId(), file));
    }

    @GetMapping("/files/{fileId}")
    public ResponseEntity<FileResponse> get(
            @PathVariable UUID projectId,
            @PathVariable UUID fileId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fileStorageService.getById(projectId, fileId, principal.getId()));
    }

    @DeleteMapping("/files/{fileId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID projectId,
            @PathVariable UUID fileId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        fileStorageService.delete(projectId, fileId, principal.getId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/chunks")
    public ResponseEntity<List<DocumentChunkResponse>> searchChunks(
            @PathVariable UUID projectId,
            @RequestParam(name = "q", defaultValue = "") String query,
            @RequestParam(name = "limit", defaultValue = "8") int limit,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fileStorageService.searchChunks(projectId, principal.getId(), query, limit));
    }
}
