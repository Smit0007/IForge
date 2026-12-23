"""Application configuration loaded from environment variables."""

from functools import lru_cache
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime settings for the AgentForge AI service."""

    model_config = SettingsConfigDict(
        env_file=".env",
        extra="ignore",
        populate_by_name=True,
    )

    service_name: str = "ai-service-python"
    port: int = 8000
    database_url: str = "postgresql://agentforge:agentforge_dev@localhost:5432/agentforge"
    db_pool_min: int = 1
    db_pool_max: int = 8

    # Internal service-to-service auth & proxy trust
    internal_api_key: str | None = Field(default=None, alias="AI_SERVICE_INTERNAL_KEY")
    trusted_proxies: str = Field(default="", alias="TRUSTED_PROXIES")

    openai_api_key: str | None = None
    openai_embedding_model: str = "text-embedding-3-small"
    openai_chat_model: str = "gpt-4o-mini"

    gemini_api_key: str | None = Field(default=None, alias="GEMINI_API_KEY")
    gemini_chat_model: str = Field(default="gemini-flash-lite-latest", alias="GEMINI_CHAT_MODEL")
    gemini_embedding_model: str = Field(default="gemini-embedding-001", alias="GEMINI_EMBEDDING_MODEL")

    embedding_dim: int = 1536
    chunk_size: int = 900
    chunk_overlap: int = 150
    upload_dir: str = "/app/uploads"
    exports_dir: str = "exports"
    vllm_timeout_seconds: float = 15.0

    # Kafka event bus (optional; falls back to in-memory ring buffer when unset/unreachable)
    kafka_bootstrap_servers: str | None = None
    kafka_client_id: str = "ai-service-python"
    kafka_connect_timeout_ms: int = 1500
    kafka_topic_ingestion: str = "document.ingestion"
    kafka_topic_finetuning: str = "finetuning.jobs"
    kafka_topic_analytics: str = "analytics.events"

    # Sliding-window rate limiting
    rate_limit_enabled: bool = True
    rate_limit_requests: int = 120
    rate_limit_window_seconds: int = 60

    # OpenTelemetry (lazy-loaded when installed)
    otel_service_name: str = "ai-service-python"
    otel_exporter_otlp_endpoint: str | None = None

    cors_allowed_origins: str = "http://localhost:3000,http://localhost:8080"

    @property
    def cors_origins(self) -> list[str]:
        return [o.strip() for o in self.cors_allowed_origins.split(",") if o.strip()]

    @property
    def trusted_proxy_set(self) -> frozenset[str]:
        return frozenset(p.strip() for p in self.trusted_proxies.split(",") if p.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
