# FreeLLMAPI Android (Open Source Edition)

A native Kotlin + Jetpack Compose Android application for **[tashfeenahmed/freellmapi](https://github.com/tashfeenahmed/freellmapi)** — bringing **all pro/power features completely free** (MIT licensed, zero paywalls, zero subscriptions, zero ads).

## Highlights & Free Power Features

- **On-Device Local OpenAI + Anthropic HTTP Gateway (`GatewayForegroundService`)**
  - Serves `POST /v1/chat/completions` (streaming SSE & JSON), `POST /v1/messages` (Anthropic Messages wire format for Claude Code & Anthropic SDKs), `GET /v1/models`, and `GET /health` right from Android (`http://127.0.0.1:3001/v1` or LAN `0.0.0.0`).
  - Protected by a unified `freellmapi-...` Bearer API key, with persistent foreground notification and WakeLock support.
- **29 Built-In Free Providers + Unlimited Custom OpenAI Endpoints**
  - Google Gemini (native `v1beta` SSE + multimodal vision + thinking traces), Groq, Cerebras, OpenRouter (`:free`), Mistral, NVIDIA NIM, Cohere, Cloudflare Workers AI, Z.ai (Zhipu GLM), HuggingFace Router, Ollama Cloud, plus keyless zero-setup providers (OVH AI Endpoints, LLM7, Kilo Gateway, AI Horde) and unlimited Custom OpenAI-compatible servers (Ollama, LM Studio, vLLM).
- **Direct Live Model Auto-Discovery & Open Catalog Sync (Free)**
  - One-tap **Live Discover** queries each configured provider's `/models` endpoint directly so newly launched free models appear immediately with zero waiting period.
  - Also supports syncing from the public FreeLLMAPI catalog snapshot or any custom/community JSON catalog URL.
- **Bandit Smart Routing Engine (All 7 Strategies + Named Profiles)**
  - `Balanced`, `Smartest`, `Fastest`, `Reliable`, `Manual Chain`, `Custom Weights` (interactive sliders), and `Auto-Decision` (prompt classifier).
  - Thompson Sampling exploration, Peak-Hours reliability shift, headroom quota guardrails, exponential 429/5xx cooldowns, sticky sessions, and mid-chat context handoff.
- **Fusion Mode (Multi-Model Parallel Synthesis)**
  - Fans prompts out to 2–4 diverse free models in parallel and synthesizes one cohesive answer via a judge model, with collapsible panelist draft inspection.
- **Prompt Compression Pipeline**
  - Opt-in fail-open compressor (whitespace compaction preserving code fences, log/line deduplication, stale history trimming) with live tokens-saved reporting.
- **Hardware-Backed AES-256-GCM Key Vault**
  - Encrypts provider keys at rest using `AndroidKeyStore`, supports multi-key rotation (`Smart Bandit`, `Round Robin`, `Quota-Aware`), live key health probes, and bulk `.env` auto-detect import.
- **Native Playground & Live Analytics**
  - Streaming chat, thinking trace viewer, image & file attachments, persistent SQLite conversation history, Remote FreeLLMAPI Companion mode, 24h–90d KPI dashboard, p50/p95 latency, provider breakdown chart, and failover log inspector.

## Building

```bash
gradle testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
