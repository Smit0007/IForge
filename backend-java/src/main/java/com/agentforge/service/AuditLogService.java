package com.agentforge.service;

import com.agentforge.entity.AuditLog;
import com.agentforge.repository.AuditLogRepository;
import com.agentforge.security.CorrelationIdFilter;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditLogService {

    private static final Logger log = LoggerFactory.getLogger(AuditLogService.class);

    public static final String ACTION_AUTH_REGISTER = "AUTH_REGISTER";
    public static final String ACTION_AUTH_LOGIN = "AUTH_LOGIN";
    public static final String ACTION_AUTH_LOGOUT = "AUTH_LOGOUT";
    public static final String ACTION_AUTH_REFRESH_REUSE_DETECTED = "AUTH_REFRESH_REUSE_DETECTED";
    public static final String ACTION_MODEL_CREATE = "MODEL_CREATE";
    public static final String ACTION_MODEL_ACTIVATE = "MODEL_ACTIVATE";

    private final AuditLogRepository auditLogRepository;

    public AuditLogService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
            UUID userId,
            String action,
            String resourceType,
            String resourceId,
            String ipAddress,
            String outcome,
            Map<String, Object> details
    ) {
        try {
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            AuditLog entry = new AuditLog(
                    userId,
                    action,
                    resourceType,
                    resourceId,
                    ipAddress,
                    correlationId,
                    outcome,
                    details != null ? details : Map.of()
            );
            auditLogRepository.save(entry);
        } catch (Exception ex) {
            log.warn("Failed to persist audit log action={} resource={} error={}", action, resourceType, ex.getMessage());
        }
    }
}
