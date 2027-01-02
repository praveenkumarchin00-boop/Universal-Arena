# Universal Inference - Android MVP

This is the standalone Android inference app. It does not depend on Google AI Edge Gallery.

## Side-by-side installation safety

The side-by-side build uses application ID `ai.universalarena.inference.next`. It installs as a separate Android app and does not replace the earlier `ai.universalarena.inference` installation. Keep the original app installed until the new app has been tested. Android app-private model files and API tokens are not shared between the two apps; import the compatible model file again into the new app.

## Implemented in source

- Native Android app (min SDK 24).
- LiteRT-LM Kotlin runtime pinned to 0.21.0; llama.cpp GGUF runtime pinned through a Git submodule.
- Android system file picker to import compatible .litertlm and .gguf files into app-private storage.
- File extension validation; LiteRT-LM and GGUF files are routed to their matching runtime adapters.
- One resident model at a time, using the CPU backend.
- Background model initialization and streamed token output in the local chat UI.
- Optional OpenAI-style loopback API:
  - GET /health
  - GET /v1/models
  - POST /v1/chat/completions with stream=false
- API binds explicitly to 127.0.0.1:8765, never 0.0.0.0. All /v1 endpoints require a random 256-bit bearer token generated and stored locally by the app.
- Regenerate API token control to invalidate a previously exposed token.
- No telemetry, cloud inference, sign-in, or remote fallback.

## Build

The GitHub Actions workflow assembles the debug APK with JDK 17 and Gradle 8.13:

```sh
gradle :app:assembleDebug
```

Run from this directory. The APK is a downloadable CI artifact only after a successful workflow run. The artifact is named `universal-inference-side-by-side`.

## Use

1. Install the side-by-side debug APK; do not uninstall the original app.
2. Obtain a compatible .litertlm or GGUF model file from a trusted source. A starter smoke-test option is [Qwen3-0.6B.litertlm](https://huggingface.co/litert-community/Qwen3-0.6B/blob/main/Qwen3-0.6B.litertlm), approximately 614 MB. The model is not bundled in the APK.
3. In the new app, tap Import .litertlm / .gguf model and select the model file. The new app has separate private storage; the old app's imported copy is not automatically shared.
4. Tap Load model (CPU). The first load can take several seconds and requires enough free RAM.
5. Test a short prompt in local chat.
6. Tap Regenerate API token once, then Start localhost API only when a local client needs access.
7. Tap Copy API token and keep it private.
8. Use base URL http://127.0.0.1:8765/v1. The /health endpoint is unauthenticated; /v1/models and /v1/chat/completions require the bearer token.

## Current limitations - not production-ready yet

- LiteRT-LM .litertlm and llama.cpp GGUF adapters are included. GGUF native build is currently arm64-v8a only. The Qwen3-0.6B file is a small smoke-test model, not frontier-level intelligence.
- API supports non-streaming chat completions only. SSE streaming, cancellation and persistent foreground service are not implemented. Each API request uses a fresh conversation so Arena competitors do not inherit one another's chat history.
- The API is available only while the app process is alive and the server toggle is enabled. Android may stop it when the app is killed or background-restricted.
- CPU is the initial backend. GPU must be separately tested on the actual phone and may require compatible OpenCL support.
- Model import copies the complete file into app-private storage; make sure the phone has sufficient free space.
- This MVP is a single-user localhost tool, not a network server. Do not change the bind address to 0.0.0.0.
- No model is bundled or automatically downloaded.

## Validation gates

1. CI must successfully resolve the pinned LiteRT-LM artifact and assemble the APK.
2. Install and test import, model load, generation and unload on the target iQOO device.
3. Test the API using localhost health, model-list and chat requests.
4. Harden lifecycle, HTTP parsing, streaming and cancellation before long-running use.
5. Connect Universal-Arena only after device-side API tests pass.
6. Add a llama.cpp/GGUF adapter as a separate backend, not by renaming model files.

A committed source tree is not proof that the app has compiled or run on a phone. Check the workflow status and perform device validation before treating this MVP as ready.
