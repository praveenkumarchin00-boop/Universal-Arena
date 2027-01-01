# Universal Inference — Android

Standalone on-device inference app for Universal-Arena. It does not require Google AI Edge Gallery, a cloud account, or a remote inference service.

## Current runtime support

| Model file | Runtime | Status |
|---|---|---|
| `.litertlm` | LiteRT-LM 0.21.0, CPU | Implemented; LiteRT chat inference has been confirmed on the target phone by the user |
| `.gguf` | llama.cpp, CPU, arm64-v8a | Native adapter compiles and is packaged in CI; actual GGUF inference on the target phone is still unverified |

This is broadening runtime support, not literal support for every model. A model must match the backend's architecture, operators, tokenizer, quantization and device-memory limits. Unsupported models should fail clearly rather than silently falling back to another runtime.

## Implemented

- Android model picker and import into app-private storage.
- One resident model at a time; model loading, generation and unload are serialized on a dedicated executor.
- LiteRT-LM adapter for `.litertlm`.
- llama.cpp JNI adapter for `.gguf`, built for `arm64-v8a`.
- Local chat UI with streamed token display.
- Optional OpenAI-compatible loopback API:
  - `GET /health`
  - `GET /v1/models`
  - `POST /v1/chat/completions` with `stream=false`
- API binds only to `127.0.0.1:8765`; `/v1` endpoints require a random 256-bit bearer token stored in app-private preferences.
- In-app API self-test exercises a real authenticated chat-completion request without copying the token or using Termux.
- No telemetry, cloud inference, sign-in, automatic model download or remote fallback.

## Build

GitHub Actions builds the debug APK with JDK 17, Gradle 8.13 and Android NDK 28.2.13676358:

```sh
gradle :app:assembleDebug
```

Run from this directory. The workflow artifact is named `universal-inference-side-by-side`. The current diagnostic package ID is `ai.universalarena.inference.diag2`; keep it separate from the earlier app installation.

## Use

1. Install the APK artifact from a successful Android workflow.
2. Import a compatible `.litertlm` or `.gguf` file using the in-app picker.
3. Tap **Load model (CPU)** and wait for the ready status.
4. Test a short prompt in the chat UI.
5. Start the localhost API only when a local client needs it.
6. Run **Test local API (no token copying)** to verify authenticated inference inside the app.
7. For an external local client, copy the bearer token and use base URL `http://127.0.0.1:8765/v1`. Keep the token private.

The model is not bundled in the APK. Importing a model copies it into app-private storage, so allow enough free disk space. The app currently targets `arm64-v8a` for the llama.cpp backend.

## Known limitations and remaining validation

- GGUF support has passed the native Android CI build, but has not yet been proven with a real GGUF model on the target phone.
- Model compatibility is backend-dependent; not every GGUF or LiteRT model is guaranteed to load.
- The API currently supports non-streaming chat completions only. Server-sent events (SSE), request cancellation, and a persistent foreground service are not implemented.
- The API runs only while the app process is alive and the server is enabled. Android may stop it when the app is killed or background-restricted.
- CPU is the validated initial execution path. GPU acceleration is not enabled as a supported production path.
- The current HTTP server is a small loopback-only implementation with bounded header/body sizes and per-request authentication; it is not intended as an exposed network server.
- Arena integration still needs an end-to-end test using the phone API, including sequential requests and realistic tournament workloads.
- More runtime adapters (for example ExecuTorch and ONNX Runtime/GenAI) remain future work; they are not currently bundled.

## Release gates

A release can be called complete only after:
1. Android and Python CI pass for the exact release commit.
2. LiteRT import/load/chat/unload and authenticated API self-test pass on the target phone.
3. GGUF import/load/generation/unload are tested on the target phone with a real compatible GGUF model.
4. API authentication, model listing, sequential requests, unload/reload and error handling are tested from an external local client.
5. Universal-Arena's runner completes a real end-to-end run through the phone API.
6. Memory, lifecycle, thermal and long-running stability are checked on-device.

A successful APK build is not proof of all runtime gates. Do not label the project production-ready until the device-side gates pass.
