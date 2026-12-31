# Universal Inference — Android MVP

This is the first standalone Android inference app. It does not depend on Google AI Edge Gallery.

## Implemented in source

- Native Android app (min SDK 24).
- LiteRT-LM Kotlin runtime pinned to 0.21.0.
- Android system file picker to import a compatible .litertlm file into app-private storage.
- File extension validation; GGUF files are rejected rather than silently renamed.
- One resident model at a time, using the CPU backend.
- Background model initialization and streamed token output in the local chat UI.
- Optional OpenAI-style loopback API:
  - GET /health
  - GET /v1/models
  - POST /v1/chat/completions with stream=false
- API binds explicitly to 127.0.0.1:8765, never 0.0.0.0. All /v1 endpoints require a random 256-bit bearer token generated and stored locally by the app.
- No telemetry, cloud inference, sign-in, or remote fallback.

## Build

The GitHub Actions workflow assembles the debug APK with JDK 17 and Gradle 8.13:

```sh
gradle :app:assembleDebug
```

Run from this directory. The APK is a downloadable CI artifact only after a successful workflow run.

## Use

1. Install the debug APK on an Android API 24+ device.
2. Obtain a compatible .litertlm model file from a trusted source. A starter smoke-test option is [Qwen3-0.6B.litertlm](https://huggingface.co/litert-community/Qwen3-0.6B/blob/main/Qwen3-0.6B.litertlm), approximately 614 MB. The model is not bundled in the APK.
3. Tap Import .litertlm model and select the model file.
4. Tap Load model (CPU). The first load can take several seconds and requires enough free RAM.
5. Test a short prompt in local chat.
6. Tap Start localhost API only when a local client needs access.
7. Tap Copy API token and paste it into the api_key field in config.universal-inference.example.json (then save as config.json). Keep this token private.
8. Use base URL http://127.0.0.1:8765/v1. The /health endpoint is unauthenticated; /v1/models and /v1/chat/completions require the bearer token.

Connection checks:

```sh
curl http://127.0.0.1:8765/health
curl http://127.0.0.1:8765/v1/models
```

Chat completion:

```sh
curl http://127.0.0.1:8765/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"local-model","messages":[{"role":"user","content":"Say hello"}],"stream":false}'
```

## Current limitations — not production-ready yet

- LiteRT-LM .litertlm format only. GGUF is not supported; llama.cpp requires a separate adapter. The Qwen3-0.6B file is a small smoke-test model, not frontier-level intelligence.
- API supports non-streaming chat completions only. SSE streaming, cancellation, authentication and persistent foreground service are not implemented. Each API request uses a fresh conversation so Arena competitors do not inherit one another's chat history.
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
