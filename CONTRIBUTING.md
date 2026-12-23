# Contributing to AgentForge

1. Never commit `.env` files, API keys, SMTP passwords, private certificates, or large model binaries (`*.safetensors`, `adapter_export.zip`).
2. Preserve the core constraints: **zero Redis**, **zero Kubernetes**, Docker Compose deployment, and existing RAG/fallback behavior.
3. Keep changes scoped to the relevant service (`backend-java/`, `ai-service-python/`, `frontend-next/`, or `infra/`).
4. Run relevant checks before opening a PR:
   - Java: `mvn -f backend-java/pom.xml test`
   - Python: `cd ai-service-python && python -m unittest discover -s tests -p "test_dsft_*.py" -v`
   - Frontend: `cd frontend-next && npx tsc --noEmit && npm run lint`
