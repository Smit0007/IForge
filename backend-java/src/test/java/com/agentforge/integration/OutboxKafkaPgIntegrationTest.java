package com.agentforge.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.agentforge.service.OutboxEventPublisher;
import com.agentforge.service.OutboxRelayService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end Testcontainers verification of Flyway V1–V5 migrations on pgvector
 * and real durable Outbox -> Kafka delivery.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "app.kafka.enabled=true",
        "app.kafka.outbox-poll-ms=60000",
        "app.ai-service.allow-simulated-fallback=false"
})
class OutboxKafkaPgIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres")
    )
            .withDatabaseName("agentforge_test")
            .withUsername("agentforge")
            .withPassword("agentforge_test");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(
            DockerImageName.parse("apache/kafka:3.8.0")
    );

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("app.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    private OutboxEventPublisher outboxEventPublisher;

    @Autowired
    private OutboxRelayService outboxRelayService;

    @Test
    void publishesViaOutboxAndDeliversToKafkaWithEventIdHeader() {
        String topic = "document.ingestion";
        String key = "file-" + UUID.randomUUID();
        outboxEventPublisher.publishDocumentIngestion(key, Map.of("test", "wave4", "key", key));

        outboxRelayService.relayPendingEvents();

        assertTrue(outboxEventPublisher.isKafkaConnected(), "Expected Kafka broker reachable after ack");
        assertEquals(1L, outboxEventPublisher.getPublishedCounts().get(topic));

        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "wave4-verify-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(10));
            boolean found = false;
            for (ConsumerRecord<String, String> record : records) {
                if (key.equals(record.key()) && record.headers().lastHeader("X-Event-Id") != null) {
                    found = true;
                    break;
                }
            }
            assertTrue(found, "Expected Kafka record with matching key and X-Event-Id header");
        }
    }
}
