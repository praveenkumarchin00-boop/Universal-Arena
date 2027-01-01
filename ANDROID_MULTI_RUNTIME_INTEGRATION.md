# Multi-runtime Android inference integration spike

## Status
This isolated branch is based on `feat/android-inference-engine`. It does not change that branch or the existing NanoHTTPD diagnostic PR. This is an integration design spike, not a claim that additional runtimes are implemented or tested.

Selected upstream: [PolyEngineInfer](https://github.com/FilipFan/PolyEngineInfer), Apache-2.0. Its source has separate Android modules for llama.cpp, LiteRT-LM, ONNX Runtime GenAI, ExecuTorch, and a common inference API.

## Why it is a useful base
Its common interface provides asynchronous model load/unload and token-stream generation. Its app routes GGUF to llama.cpp, TASK/LiteRT-LM to LiteRT, PTE to ExecuTorch, and ONNX models to the ONNX engine. This is a better starting point than writing all runtimes from scratch.

## Compatibility findings that block a blind copy
1. Upstream currently declares minSdk 34; the existing Arena app declares minSdk 24. Do not raise the existing app's minimum Android version without a deliberate decision.
2. Upstream's LiteRT-LM dependency is older than the existing app's 0.21.0 dependency. Reconcile APIs and lifecycle; do not blindly downgrade the working path.
3. Upstream is a Compose chat app, not an OpenAI-compatible local server. Its UI helper is not an appropriate server lifecycle.
4. ONNX Runtime GenAI uses a separately downloaded AAR. Pin and verify it in CI; do not depend on an unverified build-time download.
5. Native llama.cpp and ExecuTorch libraries increase APK size and memory pressure. Target arm64-v8a first for the user's phone.
6. File extension is only a routing hint. Validate model/tokenizer/runtime compatibility and memory. Never claim literal universal model support.

## Target architecture
Keep the existing Arena Python runner and OpenAI-compatible API contract. Place an engine registry behind the API:

| Model format | Engine | Initial target |
|---|---|---|
| GGUF | llama.cpp | CPU first; acceleration only after device validation |
| .litertlm / .task | LiteRT-LM | Preserve current 0.21.0 path and adapt behind the common interface |
| .pte | ExecuTorch | CPU first |
| ONNX model directory | ONNX Runtime GenAI | Pin AAR and test model/tokenizer directory handling |

Initially keep one model resident on the 8 GB phone. Serialize engine calls on a dedicated dispatcher. Expose capabilities and structured load errors.

## Local API requirements
- Bind only to `127.0.0.1`, never `0.0.0.0`.
- Keep bearer authentication for `/v1/models` and `/v1/chat/completions`; retain `/health` for diagnostics.
- Keep requests stateless by using a fresh conversation/session per request where supported.
- Make non-streaming reliable before adding SSE streaming and cancellation.
- Use a foreground service with a visible notification before claiming background persistence.
- Never log API tokens or prompt contents.
- Return explicit errors for unsupported formats, missing tokenizers, load failures, OOM, and timeouts.

## Integration sequence
1. Preserve the current NanoHTTPD + LiteRT implementation as the baseline.
2. Add the common API/model types and adapt existing LiteRT without changing its dependency.
3. Add llama.cpp as the first additional backend; test a small GGUF end-to-end through the authenticated endpoint.
4. Add ExecuTorch and ONNX in separate increments, with capability checks and reproducible tests.
5. Add model selection, unload/reload, and structured diagnostics.
6. Run the Arena runner against the phone API; do not merge before device tests pass.

## Acceptance gates
- Android CI assembles arm64-v8a.
- Tests cover routing, unsupported formats, and API error mapping.
- Phone tests verify health, auth, model listing, inference per backend, sequential requests, and unload/reload.
- API stays loopback-only and rejects invalid bearer tokens.
- Arena completes a short two-competitor run without timeout or cross-contamination.
- Existing LiteRT model continues to work.

## Licensing
Retain applicable Apache-2.0 copyright, LICENSE, and NOTICE material for copied/adapted upstream code. Record the exact upstream commit SHA in third-party notices. Do not copy upstream signing keys, test keystores, or credentials.

## Current limitation
This branch records the integration boundary only. No additional runtime has yet been copied, built, or verified on the user's phone. CI compilation alone is not proof of local inference compatibility.
