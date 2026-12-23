# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Stack
Next.js (`frontend-next/`), paired with Spring Boot (`backend-java/`) and FastAPI (`ai-service-python/`).

## Users
Technical and business teams analyzing documents and running multi-agent workflows.

## Product Purpose
AgentForge is a full-stack multi-agent workbench for ingesting documents (PDF, CSV, Excel, TXT), orchestrating specialized AI agents, and streaming real-time execution and analytics to a unified web interface.

## Positioning
Multi-agent LangGraph orchestration (Supervisor, Research, Data Analysis, Strategy, Critic, and Resolution agents) with real-time SSE agent-transition streaming and a zero-Redis 3-tier caching architecture (L1 in-memory, L2 `pgvector` semantic cache, L3 content-addressed tool/artifact cache).

## Operating Context
Monorepo (`backend-java/`, `ai-service-python/`, `frontend-next/`, `infra/`) deployed via Docker Compose with PostgreSQL (`pgvector`), plus planned QLoRA fine-tuning, vLLM/TGI model routing, Kafka async pipelines, and OpenTelemetry/Prometheus/Grafana observability.

## Capabilities and Constraints
- **Phase 1–3 Core:** JWT auth, project/task CRUD, file upload, SSE proxy (Spring Boot); document parsing & `pgvector` indexing, LangGraph multi-agent orchestration (FastAPI); Auth, project dashboard, task submission, file upload, live SSE agent transitions, and cache hit/miss & cost-savings analytics UI (Next.js).
- **Undecided:** Specific accessibility standard (e.g., WCAG AA) and internationalization requirements are not yet established.

## Brand Commitments
- **Name:** AgentForge
- **Binding Aesthetic & Visual Constraints:**
  - Minimal, editorial, high-contrast black (`#0A0A0A`) and crisp white (`#FFFFFF`) with 1px hairline borders (`rgba(128,128,128,0.2)`). No heavy shadows or generic gradients.
  - Accent: Bright green (`#00E676`) strictly for primary CTAs, active indicators, and focus/hover states.
  - Typography: Inter for all body/UI text; Cormorant Garamond Italic (editorial cursive-style) strictly for 1–2 accent words per major headline.

## Evidence on Hand
- [ROADMAP.md](file:///d:/Project/IForge/docs/ROADMAP.md): 5-phase implementation roadmap defining the monorepo architecture, agent roster, caching tiers, fine-tuning pipeline, and observability stack.
- No existing UI implementation or media assets yet; do not fabricate testimonials, pricing, or benchmarks.

## Product Principles
- **Transparent Orchestration:** Make multi-agent transitions, reasoning, and cache/cost savings visible in real time.
- **Zero-Redis Simplicity:** Keep caching self-contained across L1 memory, L2 `pgvector`, and L3 content-addressed artifacts.
- **Editorial Restraint:** Preserve high-contrast, hairline-bordered clarity without decorative clutter.
