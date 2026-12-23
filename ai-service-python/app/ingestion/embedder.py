"""Embedding generator using OpenAI -> Gemini -> deterministic offline fallback."""

from __future__ import annotations

import hashlib
import json
import logging
import math
import re
import urllib.error
import urllib.parse
import urllib.request

from app.config import get_settings

logger = logging.getLogger(__name__)

_TOKEN_RE = re.compile(r"[a-z0-9]+")
_GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"


def normalize_and_resize(vec: list[float], dim: int) -> list[float]:
    """Pad with zeros or truncate ``vec`` to ``dim``, then L2-normalize."""
    if dim <= 0:
        return []
    resized = [float(v) for v in vec[:dim]]
    if len(resized) < dim:
        resized.extend([0.0] * (dim - len(resized)))
    norm = math.sqrt(sum(v * v for v in resized))
    if norm == 0.0:
        resized[0] = 1.0
        return resized
    return [v / norm for v in resized]


def gemini_embed_text(
    text: str,
    *,
    api_key: str | None = None,
    model: str = "text-embedding-004",
    dim: int = 1536,
    timeout_seconds: float = 15.0,
) -> list[float] | None:
    """Embed a single text using Gemini ``embedContent`` via stdlib ``urllib.request``.

    Returns an L2-normalized vector resized to ``dim``, or ``None`` if the API
    key is unset or the request fails.
    """
    key = (api_key or "").strip()
    if not key:
        return None

    encoded_model = urllib.parse.quote(model.strip() or "text-embedding-004", safe="")
    url = f"{_GEMINI_API_BASE}/{encoded_model}:embedContent"
    payload = {
        "model": f"models/{model.strip() or 'text-embedding-004'}",
        "content": {"parts": [{"text": text}]},
    }
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "x-goog-api-key": key,
        },
        method="POST",
    )

    try:
        with urllib.request.urlopen(req, timeout=timeout_seconds) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        values = (data.get("embedding") or {}).get("values")
        if not isinstance(values, list) or not values:
            return None
        return normalize_and_resize([float(v) for v in values], dim)
    except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, json.JSONDecodeError, ValueError, OSError) as exc:
        logger.warning("Gemini embedContent call failed (model=%s): %s", model, exc)
        return None


def embed_texts(texts: list[str]) -> list[list[float]]:
    """Generate L2-normalized embeddings for a batch of texts.

    Fallback order:
    1. OpenAI (``OPENAI_API_KEY``)
    2. Gemini (``GEMINI_API_KEY``)
    3. Deterministic offline hash vector fallback
    """
    if not texts:
        return []

    settings = get_settings()
    if settings.openai_api_key:
        try:
            from openai import OpenAI

            client = OpenAI(api_key=settings.openai_api_key)
            resp = client.embeddings.create(
                model=settings.openai_embedding_model,
                input=texts,
            )
            return [normalize_and_resize(list(item.embedding), settings.embedding_dim) for item in resp.data]
        except Exception as exc:
            logger.warning("OpenAI embedding call failed; trying Gemini fallback: %s", exc)

    if settings.gemini_api_key:
        gemini_vectors: list[list[float]] = []
        failed = False
        for text in texts:
            vec = gemini_embed_text(
                text,
                api_key=settings.gemini_api_key,
                model=settings.gemini_embedding_model,
                dim=settings.embedding_dim,
            )
            if vec is None:
                failed = True
                break
            gemini_vectors.append(vec)
        if not failed and len(gemini_vectors) == len(texts):
            return gemini_vectors
        logger.warning("Gemini embedding fallback failed; using local hash vectors.")

    return [deterministic_embedding(t, dim=settings.embedding_dim) for t in texts]


def embed_query(text: str) -> list[float]:
    """Generate a single embedding vector for a search query."""
    return embed_texts([text])[0]


def deterministic_embedding(text: str, dim: int = 1536) -> list[float]:
    """Produce a deterministic L2-normalized feature-hash vector offline.

    Hashes lowercased tokens and character trigrams into `dim` buckets so
    lexically similar queries and chunks achieve high cosine similarity
    without requiring external API keys.
    """
    vec = [0.0] * dim
    tokens = _TOKEN_RE.findall(text.lower())
    if not tokens:
        vec[0] = 1.0
        return vec

    features: list[tuple[str, float]] = []
    for tok in tokens:
        features.append((f"w:{tok}", 1.5))
        if len(tok) >= 3:
            for i in range(len(tok) - 2):
                features.append((f"g:{tok[i:i+3]}", 0.5))

    for feat, weight in features:
        digest = hashlib.blake2b(feat.encode("utf-8"), digest_size=8).digest()
        val = int.from_bytes(digest, "little", signed=False)
        bucket = val % dim
        sign = 1.0 if ((val >> 63) & 1) == 0 else -1.0
        vec[bucket] += sign * weight

    norm = math.sqrt(sum(v * v for v in vec))
    if norm == 0.0:
        vec[0] = 1.0
        return vec
    return [v / norm for v in vec]
