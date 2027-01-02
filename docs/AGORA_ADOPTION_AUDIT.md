# Agora Adoption and Universal-Arena Compatibility Audit

**Audit date:** 2027-01-02  
**Upstream:** https://github.com/newo-ether/Agora  
**Audited source revision:** GitHub search results resolved to `ae2a5e7fb7e5f48500bb2ae8581bf77ffd2db005`; architecture and implementation files were also read from upstream `master`. Re-check the exact upstream HEAD before pinning or forking.  
**Target project:** Universal-Arena Android application.

## Executive decision

Use **Agora as the Android application foundation** and port Universal-Arena as a separate orchestration feature. Do not continue expanding the current custom Android chat/model-manager MVP unless a concrete missing runtime requires an adapter.

Agora already supplies most of the expensive product surface: Compose UI, conversation persistence, provider protocol adapters, streaming, model settings, local llama.cpp inference, agent tool loop, subagents, scheduled Tasks/Loops, MCP, memory/RAG, and foreground/headless generation ownership.

However, Agora does **not** currently provide the required automatic task-to-model router or the Universal-Arena tournament engine. Those are the two focused additions.

## 1. Requirement-by-requirement fit

| Requirement | Agora evidence | Assessment |
| --- | --- | --- |
| Android-native chat application | Kotlin, Jetpack Compose, Room, DataStore, WorkManager | Existing; reuse |
| Local offline model inference | Native llama.cpp GGUF provider and local embeddings | Existing for GGUF-supported architectures |
| Online model providers | OpenAI, Anthropic, Gemini, DeepSeek, Qwen/DashScope, OpenRouter, Groq, Ollama, custom endpoints | Existing; credentials/endpoints are user configured |
| Self-hosted models | Ollama and custom OpenAI/Anthropic/Google protocol endpoints | Existing |
| Model catalogue and selection | Provider/model registry, model sync, per-conversation model identity | Existing; user selection is the normal path |
| Different models for subagents | Subagent model allowlist and recommended model setting | Existing, but not automatic |
| Agent collaboration | Spawn, send, wait, list, stop and optional delete subagents | Existing |
| Bounded parallel agent execution | Configurable maximum subagent total and concurrency; shared execution coordinator | Existing foundation; tournament scheduler still needed |
| Automatically select model by task | No task classifier/router found. Subagent tool requires explicit `model_id`; recommendation is described as a hint only | Missing; implement |
| Multi-round debate/rebuttal | Agent tool loop and subagents can be orchestrated by a parent model | Partial; explicit Arena rounds/state machine missing |
| Bracket, strategy cards, seeded pairing/byes | No equivalent found in inspected source/docs | Missing; port Arena engine |
| Independent weighted judging and fatal-flaw elimination | No equivalent found | Missing; port Arena scoring |
| Persistent tournament resume | Agora persists conversations and automation state, but not Arena-specific tournament state | Missing; add Arena-owned state |
| One-resident-model memory discipline | Local inference/provider ownership exists, but general multi-provider orchestration is not an Arena sequential unload scheduler | Must verify and implement policy for local models |
| Strict local-only/no-cloud-fallback mode | Local provider exists, but app also supports cloud providers and network tools | Need explicit Arena execution policy and clear consent |

## 2. Source-level findings

### 2.1 Provider/model execution

- `GenerationRequestBuilder` captures a selected model ID, resolves its provider through `ProviderRegistry`, validates provider configuration, and verifies local model file existence for the local provider.
- `GenerationAgentLoop` runs the ordinary tool-capable generation loop.
- `TaskExecutionEngine` runs headless generations while reusing the process-scoped provider registry, local inference engine, repositories and generation manager.
- `ARCHITECTURE.md` documents provider adapters for OpenAI-compatible endpoints, Anthropic, Gemini, Ollama and on-device llama.cpp.
- The normal generation request is bound to a concrete selected model ID. This is not task-based auto-routing.

### 2.2 Subagents are real and useful

The inspected `SubagentToolProvider` exposes:
- `agent_spawn`
- `agent_send_message`
- `agent_wait`
- `agent_list`
- `agent_stop`
- `agent_delete` (when enabled)

The spawn tool schema requires `name`, `model_id`, and `task`. Its description explicitly says the recommended model is a hint only and that `model_id` is still required. `SubagentManager.spawn` validates the chosen model against both the admitted allowlist and the current settings before creating a child conversation and launching it through `TaskExecutionEngine`.

The Settings → Subagents implementation has:
- an enable switch;
- a configured subagent model allowlist;
- a recommended subagent model;
- maximum total subagents;
- maximum concurrent subagents;
- grouped or individual result presentation.

This is a strong base for Arena roles and competitor workers. It is not yet a tournament: the parent model currently decides when and how to call tools, and no deterministic bracket/strategy allocation/scoring authority is supplied by the subagent framework.

### 2.3 Automatic task-based model routing is absent

The source-level evidence is decisive:
- the generation admission captures a specific `modelId`;
- subagent spawn requires an explicit `model_id`;
- `subagentRecommendedModel` is only a descriptive hint, not an enforced selector;
- no general classifier → capability registry → model ranking → execution policy was found.

Do not advertise Agora as already meeting automatic model switching. Implement a deterministic router before model execution and use it for both ordinary requests and Arena role assignment.

## 3. Proposed implementation architecture

### A. Model capability registry

Build a registry from the currently enabled and configured models. Store only non-secret metadata:
- provider and model ID;
- local/cloud/self-hosted classification;
- model family and supported modalities;
- context limit and tool-calling support;
- measured or configured reasoning/coding/vision strengths;
- latency and cost estimates where available;
- local model file size, quantisation and estimated RAM/context cost;
- availability and user privacy restrictions.

Never infer capabilities solely from model names when a provider/model catalogue or explicit configuration is available. Allow user overrides.

### B. Task classifier and policy router

Classify each request into one or more task classes:
- quick conversation;
- complex reasoning;
- coding/debugging;
- research/web;
- long-document analysis;
- summarisation;
- vision/audio;
- structured extraction;
- Arena planner/competitor/attacker/defender/judge/final synthesis.

Rank only models that satisfy hard constraints first. Then score eligible models using capability fit, context capacity, quality evidence, latency, cost and device memory. Keep privacy and offline-only requirements as hard filters, not soft score weights.

Fallback order:
1. another eligible model under the same policy;
2. ask the user if no eligible model is available.

Never silently fall back from local-only to cloud. Record the selected model and selection reason for every run.

### C. Arena orchestration service

Implement a deterministic Arena controller independent of Compose UI and independent of the model that is being judged. It should:
1. create a durable run and seed;
2. allocate unique, balanced strategy cards;
3. spawn competitors with the same task and distinct strategy cards;
4. assign role-specific models through the model router;
5. schedule attacks, defences and revisions;
6. collect results through subagent receipts;
7. judge with a separately selected judge model;
8. apply the existing weighted rubric and fatal-flaw rule;
9. advance/eliminate through seeded brackets and byes;
10. compare the champion with the baseline;
11. persist each transition and resume without replaying completed side effects.

Use Agora subagents as execution workers, but keep bracket state, scoring and progression in a deterministic Arena-owned controller. The parent LLM must not be the authority for scores, eliminations or resume state.

### D. Device memory policy

For local GGUF models:
- default to one loaded local model at a time;
- estimate model weights + context/KV cache + native/runtime overhead;
- unload before loading the next local role model;
- enforce a user-configurable safety reserve;
- reject or reduce context when memory estimates exceed safe limits;
- never start multiple large local model loads just because subagent concurrency is greater than one.

Cloud subagents may run concurrently within configured limits. Local-model Arena stages should be queued and sequential by default.

### E. Privacy and consent

Provide an Arena execution mode selector:
- **Local only:** local models and local tools only; no cloud fallback.
- **Configured providers:** only explicitly enabled providers.
- **Mixed:** local/cloud routing allowed under user-defined policy.

Before a task containing private documents is sent to a cloud provider, the UI must make the destination clear. Arena artifacts and prompts remain in app-managed storage unless the user explicitly exports them.

## 4. Porting strategy

1. Fork/pin Agora upstream at a verified commit; comply with its current GPL-3.0 licensing and preserve notices. Do not use old MIT licence claims for v2.2.0+.
2. Build the unmodified upstream app first and verify install/start/chat/local GGUF/provider connections.
3. Create a Universal-Arena feature module or isolated package with its own domain types, repository, controller, scoring and tests.
4. Add task router/capability registry behind an interface; route ordinary chats only after explicit opt-in initially.
5. Connect Arena workers to Agora's subagent APIs with explicit model assignments from the router.
6. Port the existing Python tournament mechanics and fixtures into Kotlin; preserve deterministic seeded outputs.
7. Add local-only policy, sequential local-model scheduling and durable resume.
8. Build, run tests, install on the iQOO Neo 10R and verify local GGUF plus at least one configured online provider.

## 5. Reuse versus replace

| Existing Universal-Arena work | Decision |
| --- | --- |
| Python bracket and strategy-card algorithm | Preserve as behavioral specification and test oracle; port to Kotlin |
| Weighted scoring and fatal-flaw rule | Preserve exactly |
| Attacks/defences/revisions/judging workflow | Preserve exactly |
| JSON checkpoint/resume concepts | Reuse concepts; implement durable Arena repository |
| Android LiteRT/llama.cpp MVP chat UI and provider API | Stop expanding; keep as reference/adapter source only |
| Current custom model registry and role assignment | Reuse capability/role concepts; map to Agora model identities |
| OpenWeights submodule | Do not integrate its duplicate chat/UI stack into Agora. Re-evaluate individual runtimes only if Agora lacks a required runtime |

## 6. Risks and unresolved checks

- Confirm exact upstream HEAD and CI before creating the fork.
- Confirm the upstream build process and APK signing/package metadata.
- Inspect subagent result size, total/concurrent limits, child lifecycle and recovery behavior under tournament-scale loads.
- Verify local llama.cpp unload/reload behavior and actual RAM on the target phone.
- Confirm whether current local provider supports all desired GGUF model architectures; no single runtime supports literally every model.
- Validate provider-specific tool calling before assigning models to roles that must call tools.
- Verify whether Arena concurrency can be safely limited to one local inference job without blocking cloud tasks.
- No claim of physical-device validation is made by this audit.

## 7. Primary source files inspected

- `ARCHITECTURE.md`
- `app/src/main/java/com/newoether/agora/viewmodel/GenerationRequestBuilder.kt`
- `app/src/main/java/com/newoether/agora/viewmodel/GenerationAgentLoop.kt`
- `app/src/main/java/com/newoether/agora/automation/TaskExecutionEngine.kt`
- `app/src/main/java/com/newoether/agora/tool/SubagentToolProvider.kt`
- `app/src/main/java/com/newoether/agora/automation/SubagentManager.kt`
- `app/src/main/java/com/newoether/agora/viewmodel/SubagentMessageQueue.kt`
- `app/src/main/java/com/newoether/agora/ui/settings/SettingsSubagentPage.kt`
- `development/generation-tool-inputs.md`
- `development/agent-loop-parity.md`
- `development/message-generation.md`

## Final recommendation

**Proceed with Agora as the Android base.** Do not continue the custom chat/model UI or merge the OpenWeights UI stack. The unique work worth building is (1) a hard-policy, task-aware automatic model router and (2) the deterministic Universal-Arena tournament controller, using Agora's existing provider and subagent infrastructure as workers.
