"""Resilience primitives: CircuitBreaker and exponential backoff retry."""

from __future__ import annotations

import random
import threading
import time
from typing import Callable, TypeVar

T = TypeVar("T")

STATE_CLOSED = "CLOSED"
STATE_OPEN = "OPEN"
STATE_HALF_OPEN = "HALF_OPEN"


class CircuitOpenError(RuntimeError):
    """Raised when a call is rejected because the circuit breaker is OPEN."""


class CircuitBreaker:
    """Thread-safe circuit breaker supporting CLOSED -> OPEN -> HALF_OPEN -> CLOSED."""

    def __init__(
        self,
        failure_threshold: int = 3,
        recovery_timeout_seconds: float = 30.0,
        *,
        name: str = "default",
        clock: Callable[[], float] | None = None,
    ) -> None:
        self.name = name
        self.failure_threshold = max(1, int(failure_threshold))
        self.recovery_timeout_seconds = max(0.0, float(recovery_timeout_seconds))
        self._clock = clock or time.monotonic
        self._lock = threading.Lock()
        self._state: str = STATE_CLOSED
        self._failure_count: int = 0
        self._opened_at: float | None = None

    def _refresh_state_locked(self) -> str:
        if (
            self._state == STATE_OPEN
            and self._opened_at is not None
            and (self._clock() - self._opened_at) >= self.recovery_timeout_seconds
        ):
            self._state = STATE_HALF_OPEN
        return self._state

    @property
    def state(self) -> str:
        with self._lock:
            return self._refresh_state_locked()

    @property
    def failure_count(self) -> int:
        with self._lock:
            return self._failure_count

    def allow_request(self) -> bool:
        with self._lock:
            current = self._refresh_state_locked()
            return current in (STATE_CLOSED, STATE_HALF_OPEN)

    def record_success(self) -> None:
        with self._lock:
            self._failure_count = 0
            self._opened_at = None
            self._state = STATE_CLOSED

    def record_failure(self) -> None:
        with self._lock:
            current = self._refresh_state_locked()
            self._failure_count += 1
            if current == STATE_HALF_OPEN or self._failure_count >= self.failure_threshold:
                self._state = STATE_OPEN
                self._opened_at = self._clock()

    def reset(self) -> None:
        with self._lock:
            self._state = STATE_CLOSED
            self._failure_count = 0
            self._opened_at = None

    def call(self, fn: Callable[..., T], *args, **kwargs) -> T:
        if not self.allow_request():
            raise CircuitOpenError(f"Circuit breaker '{self.name}' is OPEN")
        try:
            result = fn(*args, **kwargs)
        except Exception:
            self.record_failure()
            raise
        self.record_success()
        return result


def retry_with_backoff(
    fn: Callable[[], T],
    *,
    max_attempts: int = 3,
    base_delay_seconds: float = 0.1,
    max_delay_seconds: float = 2.0,
    jitter: float = 0.2,
    retry_on: tuple[type[BaseException], ...] = (Exception,),
    sleep_fn: Callable[[float], None] = time.sleep,
) -> T:
    """Invoke ``fn`` with exponential backoff and random jitter on transient failures."""
    attempts = max(1, int(max_attempts))
    last_exc: BaseException | None = None
    for attempt in range(1, attempts + 1):
        try:
            return fn()
        except retry_on as exc:
            last_exc = exc
            if attempt >= attempts:
                raise
            delay = min(max_delay_seconds, base_delay_seconds * (2 ** (attempt - 1)))
            if jitter > 0:
                delay = delay * (1.0 + random.uniform(-jitter, jitter))
            sleep_fn(max(0.0, delay))
    assert last_exc is not None
    raise last_exc
