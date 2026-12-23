"""Phase 5 smoke tests (stdlib unittest) for Kafka fallback, Prometheus metrics, and rate limiting."""

from __future__ import annotations

import importlib.util
import unittest

from app.events.kafka_client import (
    TOPIC_ANALYTICS_EVENTS,
    TOPIC_DOCUMENT_INGESTION,
    TOPIC_FINETUNING_JOBS,
    EventProducer,
)
from app.observability import ObservabilityMetrics, SlidingWindowRateLimiter, start_span

HAS_FASTAPI = importlib.util.find_spec("fastapi") is not None


class EventProducerFallbackTests(unittest.TestCase):
    def test_in_memory_fallback_tracks_counts_and_ring_buffer(self) -> None:
        producer = EventProducer(bootstrap_servers=None, buffer_size=2)
        self.assertFalse(producer.connected)
        self.assertEqual(producer.mode, "in-memory")

        env1 = producer.publish(TOPIC_DOCUMENT_INGESTION, {"fileId": "f-1"}, key="f-1")
        env2 = producer.publish(TOPIC_FINETUNING_JOBS, {"exportId": "e-1"}, key="e-1")
        env3 = producer.publish(TOPIC_ANALYTICS_EVENTS, {"taskId": "t-1"}, key="t-1")

        self.assertEqual(env1["delivery"], "in-memory")
        self.assertEqual(env2["delivery"], "in-memory")
        self.assertEqual(env3["delivery"], "in-memory")

        metrics = {row["topic"]: row["publishedCount"] for row in producer.get_topic_metrics()}
        self.assertEqual(metrics[TOPIC_DOCUMENT_INGESTION], 1)
        self.assertEqual(metrics[TOPIC_FINETUNING_JOBS], 1)
        self.assertEqual(metrics[TOPIC_ANALYTICS_EVENTS], 1)

        # Ring buffer size is 2, so oldest event (f-1) should be evicted.
        recent = producer.get_recent_events(limit=10)
        self.assertEqual(len(recent), 2)
        self.assertEqual([item["topic"] for item in recent], [TOPIC_FINETUNING_JOBS, TOPIC_ANALYTICS_EVENTS])

    def test_unreachable_broker_falls_back_gracefully(self) -> None:
        producer = EventProducer(bootstrap_servers="127.0.0.1:19092", connect_timeout_ms=250)
        envelope = producer.publish(TOPIC_DOCUMENT_INGESTION, {"fileId": "offline-test"})
        self.assertEqual(envelope["delivery"], "in-memory")
        self.assertFalse(producer.connected)
        self.assertEqual(producer.mode, "in-memory")
        producer.close()


class ObservabilityMetricsTests(unittest.TestCase):
    def test_metrics_summary_and_prometheus_exposition(self) -> None:
        metrics = ObservabilityMetrics()
        metrics.record_request("GET", "/health", 200, 10.0)
        metrics.record_request("POST", "/api/v1/ingest", 500, 100.0)
        metrics.record_rate_limit_hit()
        metrics.record_ingestion(1)
        metrics.inc_active_agent_runs()
        metrics.record_cache_hit("L1_EXACT")
        metrics.record_cache_miss("L2_SEMANTIC")

        kafka_status = {
            "connected": False,
            "topics": [
                {"topic": TOPIC_DOCUMENT_INGESTION, "publishedCount": 3, "lastPublishedAt": None},
            ],
        }
        summary = metrics.summary(service="ai-service-python", kafka_status=kafka_status)
        self.assertEqual(summary["service"], "ai-service-python")
        self.assertEqual(summary["status"], "ok")
        self.assertEqual(summary["requestsTotal"], 2)
        self.assertEqual(summary["errorRate"], 0.5)
        self.assertGreaterEqual(summary["p95LatencyMs"], 100.0)
        self.assertEqual(summary["rateLimitHits"], 1)
        self.assertEqual(summary["ingestionCount"], 1)
        self.assertEqual(summary["activeAgentRuns"], 1)
        self.assertEqual(summary["cacheHits"], 1)
        self.assertFalse(summary["kafkaConnected"])
        self.assertEqual(len(summary["topics"]), 1)

        prom = metrics.render_prometheus(kafka_status=kafka_status)
        self.assertIn("# TYPE agentforge_http_requests_total counter", prom)
        self.assertIn("agentforge_http_requests_total 2", prom)
        self.assertIn("agentforge_rate_limit_hits_total 1", prom)
        self.assertIn('agentforge_cache_hits_total{tier="L1_EXACT"} 1', prom)
        self.assertIn('agentforge_kafka_events_published_total{topic="document.ingestion"} 3', prom)
        self.assertIn("agentforge_kafka_connected 0", prom)

        metrics.dec_active_agent_runs()
        self.assertEqual(metrics.summary()["activeAgentRuns"], 0)

    def test_start_span_noop_fallback(self) -> None:
        with start_span("smoke.test", {"phase": 5}) as span:
            span.set_attribute("ok", True)


class RateLimiterTests(unittest.TestCase):
    def test_sliding_window_enforces_limit_and_recovers(self) -> None:
        limiter = SlidingWindowRateLimiter(max_requests=2, window_seconds=10)
        allowed1, rem1, retry1 = limiter.allow("127.0.0.1", now=0.0)
        allowed2, rem2, retry2 = limiter.allow("127.0.0.1", now=2.0)
        allowed3, rem3, retry3 = limiter.allow("127.0.0.1", now=3.0)

        self.assertEqual((allowed1, rem1, retry1), (True, 1, 0))
        self.assertEqual((allowed2, rem2, retry2), (True, 0, 0))
        self.assertFalse(allowed3)
        self.assertEqual(rem3, 0)
        self.assertGreaterEqual(retry3, 1)

        # After window slides past t=0.0, a new request is allowed.
        allowed4, rem4, retry4 = limiter.allow("127.0.0.1", now=10.1)
        self.assertEqual((allowed4, rem4, retry4), (True, 0, 0))


@unittest.skipUnless(HAS_FASTAPI, "fastapi is not installed in this Python environment")
class FastApiEndpointSmokeTests(unittest.TestCase):
    def test_health_metrics_headers_and_rate_limit(self) -> None:
        from unittest.mock import patch

        from fastapi.testclient import TestClient

        from app.main import SECURITY_HEADERS, create_app
        from app.observability import SlidingWindowRateLimiter

        with patch("app.db.init_pool"), patch("app.db.close_pool"):
            app = create_app()
            app.state.rate_limiter = SlidingWindowRateLimiter(max_requests=2, window_seconds=60)
            client = TestClient(app)

            health = client.get("/health")
            self.assertEqual(health.status_code, 200)
            for header, expected in SECURITY_HEADERS.items():
                self.assertEqual(health.headers.get(header), expected)

            metrics_res = client.get("/metrics")
            self.assertEqual(metrics_res.status_code, 200)
            self.assertIn("text/plain", metrics_res.headers.get("content-type", ""))
            self.assertIn("agentforge_http_requests_total", metrics_res.text)

            # Summary endpoint is rate-limited after 2 hits when limit=2.
            self.assertEqual(client.get("/api/v1/observability/summary").status_code, 200)
            self.assertEqual(client.get("/api/v1/observability/summary").status_code, 200)
            limited = client.get("/api/v1/observability/summary")
            self.assertEqual(limited.status_code, 429)
            self.assertIn("Retry-After", limited.headers)


if __name__ == "__main__":
    unittest.main()
