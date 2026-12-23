package com.agentforge.service;

import com.agentforge.config.StorageProperties;
import com.agentforge.dto.FileDtos.DocumentChunkResponse;
import com.agentforge.dto.FileDtos.FileResponse;
import com.agentforge.dto.FileDtos.IngestResponse;
import com.agentforge.entity.FileStatus;
import com.agentforge.entity.Project;
import com.agentforge.entity.ProjectFile;
import com.agentforge.exception.BadRequestException;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.repository.ProjectFileRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(FileStorageService.class);

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "pdf", "docx", "pptx", "csv", "xlsx", "xls", "html", "htm", "json", "xml", "txt", "md"
    );
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "text/csv",
            "application/csv",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/html",
            "application/json",
            "application/xml",
            "text/xml",
            "text/plain",
            "text/markdown",
            "application/octet-stream"
    );

    private final StorageProperties storageProperties;
    private final ProjectFileRepository fileRepository;
    private final ProjectService projectService;
    private final AiServiceClient aiServiceClient;
    private final Path rootDir;

    public FileStorageService(
            StorageProperties storageProperties,
            ProjectFileRepository fileRepository,
            ProjectService projectService,
            AiServiceClient aiServiceClient
    ) {
        this.storageProperties = storageProperties;
        this.fileRepository = fileRepository;
        this.projectService = projectService;
        this.aiServiceClient = aiServiceClient;
        this.rootDir = Paths.get(storageProperties.uploadDir()).toAbsolutePath().normalize();
    }

    @Transactional(readOnly = true)
    public List<FileResponse> listByProject(UUID projectId, UUID userId) {
        projectService.findOwnedProject(projectId, userId);
        return fileRepository.findAllByProjectIdOrderByCreatedAtDesc(projectId).stream()
                .map(FileResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public FileResponse getById(UUID projectId, UUID fileId, UUID userId) {
        ProjectFile file = findOwnedFileInProject(projectId, fileId, userId);
        return FileResponse.from(file);
    }

    @Transactional(readOnly = true)
    public List<DocumentChunkResponse> searchChunks(UUID projectId, UUID userId, String query, int limit) {
        projectService.findOwnedProject(projectId, userId);
        return aiServiceClient.searchChunks(projectId, query, limit);
    }

    @Transactional
    public FileResponse store(UUID projectId, UUID userId, MultipartFile multipartFile) {
        Project project = projectService.findOwnedProject(projectId, userId);
        validateFile(multipartFile);

        String rawOriginal = StringUtils.hasText(multipartFile.getOriginalFilename())
                ? multipartFile.getOriginalFilename()
                : "upload.txt";
        String originalFilename = Paths.get(rawOriginal).getFileName().toString();
        String extension = extractExtension(originalFilename);
        String storedFilename = UUID.randomUUID() + "." + extension;
        String mimeType = resolveMimeType(multipartFile.getContentType(), extension);

        Path projectDir = rootDir.resolve(projectId.toString()).normalize();
        if (!projectDir.startsWith(rootDir)) {
            throw new BadRequestException("Invalid storage path");
        }

        Path destination = projectDir.resolve(storedFilename).normalize();
        if (!destination.startsWith(projectDir)) {
            throw new BadRequestException("Invalid filename");
        }

        String contentHash;
        try {
            Files.createDirectories(projectDir);
            try (InputStream in = multipartFile.getInputStream()) {
                Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            contentHash = sha256Hex(destination);
        } catch (IOException ex) {
            log.error("Failed to store file {} for project {}", originalFilename, projectId, ex);
            throw new BadRequestException("Failed to store uploaded file");
        }

        ProjectFile entity = new ProjectFile(
                project,
                storedFilename,
                originalFilename,
                contentHash,
                mimeType,
                multipartFile.getSize(),
                destination.toString(),
                FileStatus.UPLOADED
        );
        entity = fileRepository.save(entity);

        Optional<IngestResponse> ingest = aiServiceClient.triggerIngest(
                projectId,
                entity.getId(),
                entity.getStoragePath(),
                entity.getOriginalFilename(),
                entity.getMimeType()
        );
        if (ingest.isPresent()) {
            IngestResponse result = ingest.get();
            entity.setStatus(resolveFileStatus(result.status()));
            entity.setChunkCount(Math.max(0, result.chunkCount()));
            entity = fileRepository.save(entity);
        }

        return FileResponse.from(entity);
    }

    @Transactional
    public void delete(UUID projectId, UUID fileId, UUID userId) {
        ProjectFile file = findOwnedFileInProject(projectId, fileId, userId);
        try {
            Path path = Paths.get(file.getStoragePath());
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("Could not delete file on disk: {}", file.getStoragePath(), ex);
        }
        fileRepository.delete(file);
    }

    private ProjectFile findOwnedFileInProject(UUID projectId, UUID fileId, UUID userId) {
        return fileRepository.findByIdAndProjectIdAndProjectUserId(fileId, projectId, userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "File not found: " + fileId + " in project " + projectId
                ));
    }

    private FileStatus resolveFileStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return FileStatus.UPLOADED;
        }
        try {
            return FileStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return FileStatus.UPLOADED;
        }
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Uploaded file must not be empty");
        }
        if (file.getSize() > storageProperties.maxFileSizeBytes()) {
            throw new BadRequestException(
                    "File exceeds maximum allowed size of " + storageProperties.maxFileSizeBytes() + " bytes"
            );
        }

        String originalName = file.getOriginalFilename();
        String extension = extractExtension(originalName != null ? originalName : "");
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BadRequestException(
                    "Unsupported file type '." + extension + "'. Allowed: PDF, DOCX, PPTX, CSV, XLSX, XLS, HTML, JSON, XML, TXT, MD"
            );
        }

        String contentType = file.getContentType();
        if (StringUtils.hasText(contentType)
                && !ALLOWED_MIME_TYPES.contains(contentType.toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("Unsupported MIME type: " + contentType);
        }

        try (InputStream in = file.getInputStream()) {
            byte[] header = new byte[8];
            int bytesRead = in.readNBytes(header, 0, header.length);
            validateMagicBytes(header, bytesRead, extension);
        } catch (IOException ex) {
            throw new BadRequestException("Failed to inspect uploaded file header");
        }
    }

    static void validateMagicBytes(byte[] header, int bytesRead, String extension) {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        switch (ext) {
            case "pdf" -> {
                if (!startsWith(header, bytesRead, (byte) 0x25, (byte) 0x50, (byte) 0x44, (byte) 0x46)) {
                    throw new BadRequestException("Invalid PDF file: missing %PDF magic header");
                }
            }
            case "xlsx", "docx", "pptx" -> {
                if (!startsWith(header, bytesRead, (byte) 0x50, (byte) 0x4B, (byte) 0x03, (byte) 0x04)) {
                    throw new BadRequestException(
                            "Invalid " + ext.toUpperCase(Locale.ROOT) + " file: missing ZIP/OOXML magic header"
                    );
                }
            }
            case "xls" -> {
                if (!startsWith(header, bytesRead, (byte) 0xD0, (byte) 0xCF, (byte) 0x11, (byte) 0xE0)) {
                    throw new BadRequestException("Invalid XLS file: missing OLE2 magic header");
                }
            }
            case "csv", "txt", "md", "html", "htm", "json", "xml" -> {
                if (startsWith(header, bytesRead, (byte) 0x4D, (byte) 0x5A)
                        || startsWith(header, bytesRead, (byte) 0x7F, (byte) 0x45, (byte) 0x4C, (byte) 0x46)) {
                    throw new BadRequestException(
                            "Executable binary content is not allowed for ." + ext + " uploads"
                    );
                }
            }
            default -> {
                // Other extensions already rejected by ALLOWED_EXTENSIONS check
            }
        }
    }

    private static boolean startsWith(byte[] data, int length, byte... prefix) {
        if (data == null || length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private String extractExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        if (idx < 0 || idx == filename.length() - 1) {
            return "";
        }
        return filename.substring(idx + 1).toLowerCase(Locale.ROOT);
    }

    private String resolveMimeType(String declaredType, String extension) {
        if (StringUtils.hasText(declaredType) && !"application/octet-stream".equalsIgnoreCase(declaredType)) {
            return declaredType;
        }
        return switch (extension) {
            case "pdf" -> "application/pdf";
            case "csv" -> "text/csv";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "xls" -> "application/vnd.ms-excel";
            case "md" -> "text/markdown";
            default -> "text/plain";
        };
    }

    private String sha256Hex(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
