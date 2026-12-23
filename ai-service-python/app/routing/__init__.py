"""Domain classification and routing decision audit utilities."""

from app.routing.domain_classifier import (
    SUPPORTED_DOMAINS,
    DomainClassification,
    classify_domain,
    normalize_domain,
)
from app.routing.routing_log import (
    RoutingDecisionLog,
    RoutingDecisionLogger,
    get_routing_logger,
)

__all__ = [
    "SUPPORTED_DOMAINS",
    "DomainClassification",
    "RoutingDecisionLog",
    "RoutingDecisionLogger",
    "classify_domain",
    "get_routing_logger",
    "normalize_domain",
]
