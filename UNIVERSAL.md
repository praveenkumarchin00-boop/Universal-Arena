# Universal local execution

This fork keeps the original Arena tournament state machine and prompt templates. The optional
`universal_runner.py` replaces Claude Code's Agent-tool calls with sequential requests to local
OpenAI-compatible chat-completions servers.

## What is preserved

- The original 15 reasoning modes, 12 workflows and 12 strategies.
- Unique, balanced strategy-card dealing.
- Seeded single-elimination pairings and bye handling.
- Competitor spawn, paired attacks, defences and revisions, independent judging, weighted scoring,
  fatal-flaw rule, elimination and final baseline comparison.
- The original JSON state file, prompt templates, rubric and resume behaviour.

The runner does not modify `bracket.py` or the original skill templates. It reads the generated
briefs, supplies the referenced local files as text, asks the model for a JSON file bundle, and
writes the requested outputs into the Arena run folder.

## Privacy boundary

The runner accepts only plain HTTP endpoints on `localhost`, loopback IPs, or private/link-local
LAN IPs. Public cloud endpoints and arbitrary hostnames are rejected. The task, prompts, local
documents, competitor outputs and judging records are sent only to the configured local model
server. This runner does not implement web search or webpage fetching.

Do not expose your local inference server to the public internet. Keep its bind address on
`127.0.0.1` unless you intentionally need a trusted private-LAN connection.

## Android / Termux setup

1. Install Python in Termux: `pkg update && pkg install python`.
2. Put this repository on the phone (for example, clone it with Git in Termux).
3. Build and install the standalone app described in [android-inference/README.md](android-inference/README.md). It uses LiteRT-LM directly and does not require Google AI Edge Gallery.
4. Import a compatible `.litertlm` model, load it, and explicitly start its localhost API. The API base URL is `http://127.0.0.1:8765/v1`.
5. Tap Copy API token in the Android app. Copy `config.universal-inference.example.json` to `config.json`, paste the token into `api_key`, and set the model ID to the exact value returned by authenticated `GET /v1/models`.
6. Run the connection-only check first: `python skills/arena/universal_runner.py --config config.json --check-connection`. It probes `/v1/models` only and sends no prompt or private files. Start with 2 competitors, then 4 if latency and memory are acceptable.
7. Keep one model loaded on an 8 GB phone. The current Android MVP supports one LiteRT-LM model at a time and uses a conservative output limit. Its API currently supports `stream=false` only. Do not run multiple resident models or large Arena brackets on the phone.

Example:

```sh
cd Universal-Arena
python skills/arena/bracket.py init --agents 2 --seed 7 --task-file task.md --dir .arena/local-test
python skills/arena/universal_runner.py --config config.json --dir .arena/local-test
```

Resume after interruption by running the same `universal_runner.py` command again. Existing output
files are retained and completed jobs are skipped. Use `--max-jobs 2` to process two jobs and pause.

## Model diversity and resource limits

A 100-competitor tournament means 100 strategy-card competitors, not 100 simultaneously loaded
models. With one local model, the 100 competitors are different prompted instances of that model.
With multiple configured models, spawn jobs are assigned round-robin across the configured
`spawn` model list. All model requests are sequential; the runner never starts concurrent
generations. This is intended for memory-constrained Android devices.

A phone with 8 GB RAM should begin with 4 competitors and short tasks. Large judging prompts can
exceed a small model's context window. The runner stops with an explicit error rather than silently
truncating source material. Increase `max_prompt_characters` only when the selected model really
supports the required context length.

## Standalone Android inference app

The first native app implementation is in [android-inference/](android-inference/). It runs LiteRT-LM directly, imports local `.litertlm` model files, streams chat output in-app, and exposes an optional loopback API at `127.0.0.1:8765`. It is independent of the Google AI Edge Gallery app.

The API MVP supports `GET /health`, `GET /v1/models`, and non-streaming `POST /v1/chat/completions`. It is not device-validated until installed and tested on the target phone. The API is only available while the app is alive and the user has turned it on. Keep it bound to loopback.

## Model configuration

Each model entry has:

- `name`: unique local name used by `role_models`.
- `base_url`: local OpenAI-compatible API base URL, ending in `/v1`.
- `model`: model identifier expected by that server.
- Optional `temperature`, `max_tokens` and `timeout_seconds`.

The `role_models` lists select which local model(s) perform spawn, attack, defend, judge and final
comparison. The judge can be assigned a different model from the competitors. A model name is a
server identifier; it does not download or load a model by itself.

## Important limitations

- The inference server must already be running and must implement
  `POST /v1/chat/completions`.
- The model must follow the JSON output contract. The runner retries once to repair a malformed
  file bundle, then stops without marking the job complete.
- This runner executes local inference only. A separate privacy-filtered web-search gateway is a
  future integration and is not silently enabled here.
- The runner is an orchestration adapter, not proof that a small mobile model will match frontier
  hosted models. Quality depends on the selected local models, context window and quantization.

## Tests

```sh
python -m unittest discover -s tests -v
```
