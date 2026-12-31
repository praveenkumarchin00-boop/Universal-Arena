# Universal Inference Engine (Android)

## Decision

Universal-Arena will use a standalone Android inference application. Google AI Edge Gallery is optional and is not a runtime dependency.

The app will call inference runtimes directly through adapters. It will not attempt to invent a neural-network runtime from scratch.

## First runtime

**LiteRT-LM Kotlin API** is the first implementation target because it provides a supported Android/JVM Kotlin API and a Gradle/Maven package:

`com.google.ai.edge.litertlm:litertlm-android`

The runtime accepts a local `.litertlm` model file and exposes an Engine/Conversation API with streamed generation. Backend selection (CPU/GPU/NPU) must be capability-checked on the actual device; do not assume every backend is available on every phone.

Official references:
- https://developers.google.com/edge/litert-lm/android
- https://github.com/google-ai-edge/LiteRT-LM

## Runtime roadmap

1. **LiteRT-LM adapter** — initial Android text-generation backend for compatible `.litertlm` models.
2. **llama.cpp adapter** — later backend for compatible GGUF models, subject to Android packaging and device testing.
3. **Other runtimes** — add through the same adapter contract without changing the Arena tournament engine.

A runtime is not a model. Model formats and runtime compatibility must be checked before download/import. The app must never claim that a GGUF file can be loaded by LiteRT-LM or that a `.litertlm` file can be loaded by llama.cpp.

## MVP requirements

- Android-first app, independent of Google AI Edge Gallery.
- Import a model from user-selected storage; later add optional model catalogue/download.
- One resident model at a time by default on the target 8 GB phone.
- Explicit load/unload state and memory-aware refusal of unsafe concurrent loads.
- Streaming text generation and multi-turn conversation.
- Local OpenAI-compatible API:
  - `GET /health`
  - `GET /v1/models`
  - `POST /v1/chat/completions`
- Bind only to `127.0.0.1`; never bind to `0.0.0.0` by default.
- No telemetry, cloud inference, account login, or upload of prompts/files.
- The server is off by default and starts only after an explicit user action.
- Keep the app usable without the server; direct in-app chat should work locally.
- Release model/runtime resources on unload and app shutdown.

## Security requirements

- Loopback-only listener; verify the actual bound address.
- Reject non-loopback bind configuration in the MVP.
- No remote inference fallback.
- No automatic forwarding of prompts, files, conversation history, or model outputs.
- Do not fetch arbitrary URLs from model output.
- Keep downloaded model files in app-managed storage; use Android's Storage Access Framework for import.
- Show the exact local API address and server state in the UI.
- Add request-size, context-size, and generation limits.
- Do not log prompt or response bodies by default.

## Integration with Universal-Arena

Universal-Arena remains a separate orchestration/client layer. It connects to the app's loopback API using the existing OpenAI-compatible local runner. Arena's bracket, strategy cards, attacks, defences, revisions, independent judging, rubric and elimination mechanics remain unchanged.

First integration test:
1. Load one small compatible model.
2. Start the local server.
3. Verify `/health` and `/v1/models`.
4. Send one short chat-completions request.
5. Run a 2-competitor Arena smoke test, then 4 competitors if memory and latency are acceptable.

## Device constraints

The initial target is an Android phone with 8 GB RAM. The app must start with one model resident, conservative context/generation limits, sequential Arena calls, and explicit unload between model changes. Do not promise frontier-model quality or simultaneous multi-model residency on this hardware.

## Build and validation gates

- Pin a tested LiteRT-LM release instead of using a floating `latest.release` in reproducible builds.
- Verify Android min SDK, Kotlin metadata/compiler compatibility, ABI support, and native library packaging against the selected release.
- Add Android CI that assembles a debug APK.
- Run unit tests for adapter lifecycle, model listing, API validation, loopback binding, request limits, and error handling.
- Test on the actual target phone before publishing an installable APK.

## Current status

This file records the approved architecture and implementation requirements. It is not a claim that an Android app, inference server, or APK has already been built.