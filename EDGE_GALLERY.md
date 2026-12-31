# Google AI Edge Gallery integration

## Status: adapter-ready, app endpoint not yet verified

Universal-Arena can call an OpenAI-compatible local inference endpoint. The standard Google AI Edge Gallery app runs models on-device and has experimental MCP client support, but MCP client support is not an HTTP inference API for other apps. Do not assume that installing Gallery alone creates `/v1/chat/completions`.

The official Gallery repository has an open proposal for an Edge Server / OpenAI-compatible API. Until that feature is merged and present in the installed release, the stock app cannot be selected as a confirmed API endpoint by this runner.

## What works today

- Keep Google AI Edge Gallery as the model runtime and use its downloaded on-device model.
- Universal-Arena's local runner supports an OpenAI-compatible endpoint on the same Android device.
- The runner now has a connection-only diagnostic. It probes `GET /v1/models`, checks the configured model ID, and sends no prompts, documents, or chat history.

## What is still required

A local bridge/API-server build must expose these endpoints on the phone:

- `GET /v1/models` returning an OpenAI-style `{"data":[{"id":"..."}]}` catalogue.
- `POST /v1/chat/completions` accepting chat messages and returning `choices[0].message.content`.

A community-modified Gallery build may provide this interface, but it is not the same thing as the official app. Do not install an APK from an unknown source or overwrite your working Gallery installation just to test this. First verify the source repository, release provenance, signing identity, permissions, and whether it preserves your existing model files. The safer route is to wait for an official server feature or build a small, auditable bridge from the official source.

## Configure after a trusted local API endpoint is available

1. Load a model in the API-enabled Gallery build and enable its local API server.
2. Keep the bind address at `127.0.0.1` (loopback), not `0.0.0.0`.
3. Copy `config.edge-gallery.example.json` to `config.json`.
4. Replace `replace-with-model-id-from-v1-models` with the exact ID returned by `GET /v1/models`.
5. In Termux, run the connection-only check:

```sh
python skills/arena/universal_runner.py --config config.json --check-connection
```

6. Only after it reports `OK`, create a small 4-competitor tournament and run it as described in [UNIVERSAL.md](UNIVERSAL.md).

The connection check does not prove inference works; the first 4-competitor smoke test verifies actual chat completion and JSON output handling.

## MCP is a different direction

Gallery's MCP feature lets the on-device model call tools exposed by an MCP server. It does not, by itself, expose the Gallery model as a callable model endpoint to Universal-Arena. We can later use MCP for local tools (file search, Arena status, safe web retrieval), but it does not replace the inference API needed for tournament competitors.

## Privacy

The sample config uses `127.0.0.1`. Universal-Arena rejects public/cloud endpoints and refuses HTTP redirects. Never expose an unauthenticated inference server to the public internet or an untrusted LAN. The future web-search gateway will be a separate component with an explicit data-minimisation boundary; it is not enabled by this integration.
