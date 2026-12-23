package com.agentforge.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentforge.dto.FineTuningDtos.AdapterResponse;
import com.agentforge.dto.FineTuningDtos.ColabInstructionsResponse;
import com.agentforge.dto.FineTuningDtos.CreateDatasetRequest;
import com.agentforge.dto.FineTuningDtos.CreateDomainRequest;
import com.agentforge.dto.FineTuningDtos.DatasetResponse;
import com.agentforge.dto.FineTuningDtos.DomainResponse;
import com.agentforge.dto.FineTuningDtos.RegisterEvaluationRequest;
import com.agentforge.dto.FineTuningDtos.SubmitTrainingJobRequest;
import com.agentforge.dto.FineTuningDtos.TrainingJobResponse;
import com.agentforge.entity.finetuning.FtDataset;
import com.agentforge.entity.finetuning.FtDatasetVersion;
import com.agentforge.entity.finetuning.FtDomain;
import com.agentforge.entity.finetuning.FtModelAdapter;
import com.agentforge.entity.finetuning.FtModelEvaluation;
import com.agentforge.entity.finetuning.FtTrainingJob;
import com.agentforge.exception.BadRequestException;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.repository.finetuning.FtDatasetRepository;
import com.agentforge.repository.finetuning.FtDatasetVersionRepository;
import com.agentforge.repository.finetuning.FtDomainRepository;
import com.agentforge.repository.finetuning.FtModelAdapterRepository;
import com.agentforge.repository.finetuning.FtModelDeploymentRepository;
import com.agentforge.repository.finetuning.FtModelEvaluationRepository;
import com.agentforge.repository.finetuning.FtTrainingJobRepository;
import com.agentforge.repository.finetuning.FtTrainingMetricRepository;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FineTuningServiceTest {

    @Mock private FtDomainRepository domainRepository;
    @Mock private FtDatasetRepository datasetRepository;
    @Mock private FtDatasetVersionRepository datasetVersionRepository;
    @Mock private FtTrainingJobRepository trainingJobRepository;
    @Mock private FtTrainingMetricRepository trainingMetricRepository;
    @Mock private FtModelAdapterRepository adapterRepository;
    @Mock private FtModelEvaluationRepository evaluationRepository;
    @Mock private FtModelDeploymentRepository deploymentRepository;
    @Mock private EventPublisher eventPublisher;
    private RecordingAuditLogService auditLogService;

    private static class RecordingAuditLogService extends AuditLogService {
        String lastAction;
        String lastResourceType;
        String lastResourceId;
        String lastOutcome;

        RecordingAuditLogService() {
            super(null);
        }

        @Override
        public void record(UUID userId, String action, String resourceType, String resourceId,
                           String ipAddress, String outcome, Map<String, Object> details) {
            this.lastAction = action;
            this.lastResourceType = resourceType;
            this.lastResourceId = resourceId;
            this.lastOutcome = outcome;
        }
    }

    private FineTuningService service;

    @BeforeEach
    void setUp() {
        auditLogService = new RecordingAuditLogService();
        service = new FineTuningService(
                domainRepository, datasetRepository, datasetVersionRepository,
                trainingJobRepository, trainingMetricRepository, adapterRepository,
                evaluationRepository, deploymentRepository, eventPublisher, auditLogService
        );
    }

    @Test
    void createDomainAndEnforceTenantIsolation() {
        UUID tenantId = UUID.randomUUID();
        UUID otherTenantId = UUID.randomUUID();
        UUID domainId = UUID.randomUUID();

        when(domainRepository.findByTenantIdAndSlug(tenantId, "legal")).thenReturn(Optional.empty());
        when(domainRepository.save(any(FtDomain.class))).thenAnswer(inv -> {
            FtDomain d = inv.getArgument(0);
            d.setId(domainId);
            return d;
        });

        DomainResponse created = service.createDomain(
                tenantId, tenantId, new CreateDomainRequest("Legal", "Legal Assistant", "Contracts", null, Map.of())
        );
        assertEquals("legal", created.slug());
        assertEquals("ACTIVE", created.status());

        when(domainRepository.findByIdAndTenantId(domainId, otherTenantId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.getDomain(otherTenantId, domainId));
    }

    @Test
    void createDatasetPublishesOutboxEvent() {
        UUID tenantId = UUID.randomUUID();
        UUID domainId = UUID.randomUUID();
        UUID datasetId = UUID.randomUUID();
        FtDomain domain = new FtDomain(tenantId, "finance", "Finance", null, null, Map.of(), tenantId);
        domain.setId(domainId);

        when(domainRepository.findByIdAndTenantId(domainId, tenantId)).thenReturn(Optional.of(domain));
        when(datasetRepository.findByTenantIdAndDomainIdAndName(tenantId, domainId, "earnings-qa")).thenReturn(Optional.empty());
        when(datasetRepository.save(any(FtDataset.class))).thenAnswer(inv -> {
            FtDataset ds = inv.getArgument(0);
            ds.setId(datasetId);
            return ds;
        });

        DatasetResponse response = service.createDataset(
                tenantId, tenantId, new CreateDatasetRequest(domainId, "earnings-qa", "Q&A pairs", "jsonl")
        );
        assertEquals(datasetId, response.id());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_DATASET_CREATED), eq(datasetId.toString()), any());
    }

    @Test
    void submitStartCompleteJobAndColabInstructions() {
        UUID tenantId = UUID.randomUUID();
        UUID domainId = UUID.randomUUID();
        UUID dvId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        FtDomain domain = new FtDomain(tenantId, "med", "Medical", null, "llama-3", Map.of(), tenantId);
        domain.setId(domainId);
        FtDatasetVersion dv = new FtDatasetVersion(tenantId, UUID.randomUUID(), 1, "s3://bucket/data.jsonl", null, 100, 5000, Map.of(), tenantId);
        dv.setId(dvId);

        when(domainRepository.findByIdAndTenantId(domainId, tenantId)).thenReturn(Optional.of(domain));
        when(datasetVersionRepository.findByIdAndTenantId(dvId, tenantId)).thenReturn(Optional.of(dv));
        when(trainingJobRepository.save(any(FtTrainingJob.class))).thenAnswer(inv -> {
            FtTrainingJob j = inv.getArgument(0);
            if (j.getId() == null) j.setId(jobId);
            return j;
        });

        TrainingJobResponse submitted = service.submitTrainingJob(
                tenantId, tenantId, new SubmitTrainingJobRequest(domainId, dvId, "job-1", null, "COLAB_MODE_A", Map.of("lr", 2e-4), null)
        );
        assertEquals("SUBMITTED", submitted.status());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_JOB_SUBMITTED), eq(jobId.toString()), any());

        FtTrainingJob storedJob = new FtTrainingJob(tenantId, domainId, dvId, "job-1", "llama-3", "COLAB_MODE_A", Map.of("lr", 2e-4), null, tenantId);
        storedJob.setId(jobId);
        when(trainingJobRepository.findByIdAndTenantId(jobId, tenantId)).thenReturn(Optional.of(storedJob));

        TrainingJobResponse started = service.startJob(tenantId, jobId);
        assertEquals("RUNNING", started.status());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_JOB_STARTED), eq(jobId.toString()), any());

        ColabInstructionsResponse colab = service.getColabInstructions(tenantId, jobId);
        assertTrue(colab.datasetStorageUri().contains("s3://bucket/data.jsonl"));
        assertEquals(6, colab.steps().size());

        TrainingJobResponse completed = service.completeJob(tenantId, jobId);
        assertEquals("COMPLETED", completed.status());
        assertEquals(100, completed.progressPercent());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_JOB_COMPLETED), eq(jobId.toString()), any());
    }

    @Test
    void promoteAdapterRejectedWhenEvaluationFailedOrMissing() {
        UUID tenantId = UUID.randomUUID();
        UUID domainId = UUID.randomUUID();
        UUID adapterId = UUID.randomUUID();

        FtModelAdapter adapter = new FtModelAdapter(tenantId, domainId, null, "legal-lora", "1.0.0", "llama-3", "LORA", "s3://adapters/1", null, Map.of(), tenantId);
        adapter.setId(adapterId);

        when(adapterRepository.findByIdAndTenantId(adapterId, tenantId)).thenReturn(Optional.of(adapter));
        when(evaluationRepository.findTopByAdapterIdAndTenantIdOrderByCreatedAtDesc(adapterId, tenantId)).thenReturn(Optional.empty());
        assertThrows(BadRequestException.class, () -> service.promoteAdapter(tenantId, tenantId, adapterId, "go live", "127.0.0.1"));

        FtModelEvaluation failedEval = new FtModelEvaluation(tenantId, adapterId, null, "llama-3",
                new BigDecimal("0.70"), new BigDecimal("0.65"), new BigDecimal("-0.05"), "FAILED", false, Map.of(), "regression", tenantId);
        when(evaluationRepository.findTopByAdapterIdAndTenantIdOrderByCreatedAtDesc(adapterId, tenantId)).thenReturn(Optional.of(failedEval));
        assertThrows(BadRequestException.class, () -> service.promoteAdapter(tenantId, tenantId, adapterId, "go live", "127.0.0.1"));
    }

    @Test
    void promoteAndRollbackAdapterEmitsEventsAndAuditLogs() {
        UUID tenantId = UUID.randomUUID();
        UUID domainId = UUID.randomUUID();
        UUID adapterId = UUID.randomUUID();

        FtDomain domain = new FtDomain(tenantId, "legal", "Legal", null, "llama-3", Map.of(), tenantId);
        domain.setId(domainId);
        FtModelAdapter adapter = new FtModelAdapter(tenantId, domainId, null, "legal-lora", "1.0.0", "llama-3", "LORA", "s3://adapters/1", null, Map.of(), tenantId);
        adapter.setId(adapterId);
        FtModelEvaluation passedEval = new FtModelEvaluation(tenantId, adapterId, null, "llama-3",
                new BigDecimal("0.70"), new BigDecimal("0.85"), new BigDecimal("0.15"), "PASSED", true, Map.of(), "good", tenantId);

        when(adapterRepository.findByIdAndTenantId(adapterId, tenantId)).thenReturn(Optional.of(adapter));
        when(evaluationRepository.findTopByAdapterIdAndTenantIdOrderByCreatedAtDesc(adapterId, tenantId)).thenReturn(Optional.of(passedEval));
        when(domainRepository.findByIdAndTenantId(domainId, tenantId)).thenReturn(Optional.of(domain));
        when(adapterRepository.save(any(FtModelAdapter.class))).thenAnswer(inv -> inv.getArgument(0));
        when(domainRepository.save(any(FtDomain.class))).thenAnswer(inv -> inv.getArgument(0));
        when(deploymentRepository.findTopByTenantIdAndDomainIdAndStatusOrderByDeployedAtDesc(tenantId, domainId, "ACTIVE"))
                .thenReturn(Optional.empty());

        AdapterResponse promoted = service.promoteAdapter(tenantId, tenantId, adapterId, "approved", "127.0.0.1");
        assertEquals("ACTIVE", promoted.status());
        assertEquals(adapterId, domain.getActiveAdapterId());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_MODEL_PROMOTED), eq(adapterId.toString()), any());
        assertEquals("FT_MODEL_PROMOTE", auditLogService.lastAction);
        assertEquals("FT_MODEL_ADAPTER", auditLogService.lastResourceType);
        assertEquals(adapterId.toString(), auditLogService.lastResourceId);
        assertEquals("SUCCESS", auditLogService.lastOutcome);

        AdapterResponse rolledBack = service.rollbackAdapter(tenantId, tenantId, adapterId, "revert", "127.0.0.1");
        assertEquals("ACTIVE", rolledBack.status());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_MODEL_ROLLBACK), eq(adapterId.toString()), any());
        assertEquals("FT_MODEL_ROLLBACK", auditLogService.lastAction);
        assertEquals("FT_MODEL_ADAPTER", auditLogService.lastResourceType);
        assertEquals(adapterId.toString(), auditLogService.lastResourceId);
        assertEquals("SUCCESS", auditLogService.lastOutcome);
    }

    @Test
    void registerEvaluationComputesDeltaAndPublishesEvent() {
        UUID tenantId = UUID.randomUUID();
        UUID adapterId = UUID.randomUUID();
        UUID evalId = UUID.randomUUID();
        FtModelAdapter adapter = new FtModelAdapter(tenantId, UUID.randomUUID(), null, "a", "1", "llama-3", "LORA", "s3://a", null, Map.of(), tenantId);
        adapter.setId(adapterId);

        when(adapterRepository.findByIdAndTenantId(adapterId, tenantId)).thenReturn(Optional.of(adapter));
        when(evaluationRepository.save(any(FtModelEvaluation.class))).thenAnswer(inv -> {
            FtModelEvaluation e = inv.getArgument(0);
            e.setId(evalId);
            return e;
        });

        var resp = service.registerEvaluation(tenantId, tenantId, new RegisterEvaluationRequest(
                adapterId, null, "llama-3", new BigDecimal("0.60"), new BigDecimal("0.82"), "PASSED", true, Map.of(), "ok"
        ));
        assertEquals(new BigDecimal("0.22"), resp.deltaScore());
        assertEquals("APPROVED", adapter.getStatus());
        verify(eventPublisher).publish(eq(FineTuningService.TOPIC_EVALUATION_COMPLETED), eq(evalId.toString()), any());
    }
}
