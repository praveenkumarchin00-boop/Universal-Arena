# OpenWeights Adoption Audit for Universal-Arena

**Audit date:** 2027-01-02  
**Upstream:** https://github.com/ExperimentalMachines/openweights  
**Audited source-search snapshot:** b545334168046a6dfbdccc47e2b843b1ac3ea91e  
**Universal-Arena baseline:** feat/android-inference-engine  
**Decision:** Adopt OpenWeights as the Android application and inference foundation, subject to a clean build and physical-device validation. Preserve Universal-Arena's tournament engine and integrate it into the adopted app.

---

## 1. Executive decision

OpenWeights is the strongest foundation identified because it already combines a native Android app, two local inference runtimes, model discovery and downloads, device-fit estimation, context management, tool calling, local document tools, memory, task plans, and an established test/build structure.

It is **not** a complete implementation of Universal-Arena. Its engine router is a **file-format router**, not an intelligence router; it deliberately keeps one model loaded at a time; and its agent loop is a single active model calling tools. Its own tool-calling research explicitly lists MCP discovery, browser automation, sub-agents and vector memory as not implemented in that assessment.

Therefore:
- Reuse OpenWeights for Android UI, chat, model store, engine abstractions, GGUF/ExecuTorch inference, device profiling and existing tools.
- Reuse Universal-Arena's tournament algorithm, strategy cards, rubric, prompts, state format and local-only runner semantics.
- Build the missing model registry/router, model-switching scheduler, multi-model Arena coordinator, reviewer/evaluator and in-app Arena UI.
- Port the existing LiteRT-LM adapter only after a focused compatibility spike.
- Do not combine LocalMind, Cortex and PhoneClaw into a multi-project app. Use them as references, not as extra foundations.

## 2. What was inspected

### OpenWeights
README, Apache-2.0 LICENSE, ARCHITECTURE.md, CONTEXT.md, ROADMAP.md, InferenceEngine.kt, RoutingInferenceEngine.kt, AgentRunner.kt, Tool.kt, TurnRunner.kt, EngineModule.kt, ModelFormat.kt, FitEstimator.kt, tool-calling research, ExecuTorch research and documented build requirements.

### Universal-Arena on feat/android-inference-engine
README, UNIVERSAL.md, bracket.py, universal_runner.py, both example configuration files, Android inference README, MainActivity.kt, LocalModelEngine.kt and test_universal_runner.py.

No changes were made to upstream OpenWeights. This audit is being committed only to a new branch in the user's Universal-Arena repository.

---

## 3. OpenWeights implementation map

| Area | Source-backed status | Notes |
|---|---|---|
| Native Android UI | Implemented | Kotlin + Jetpack Compose |
| Chat and history | Implemented | Room persistence, branches/edit/regenerate, context folding |
| GGUF inference | Implemented | llama.cpp; limited by pinned build's architecture support |
| ExecuTorch inference | Implemented | Compiled PTE files for named model families |
| Runtime selection | Implemented | RoutingInferenceEngine dispatches by file format |
| Model discovery | Implemented | Hugging Face GGUF and supported ExecuTorch exports |
| Model downloads | Implemented | Resumable, checksum-verified download worker |
| Model fit estimation | Implemented | GGUF header-based estimate; compiled model estimate is more limited |
| Device/thermal awareness | Implemented | CPU feature selection, thermal thread policy and memory estimates |
| Tool calling | Implemented | AgentRunner + TurnRunner, permission modes and visible tool steps |
| Plans/goals/memory | Implemented in the app's scope | Not equivalent to multi-agent collaboration or vector RAG |
| Multimodal | Model/runtime dependent | GGUF projectors and named ExecuTorch vision exports; ExecuTorch audio not documented as shipped |
| MCP discovery/client | Not implemented in inspected tool-calling assessment | Research document explicitly lists MCP discovery as No |
| Multi-agent delegation | Not implemented in inspected tool-calling assessment | No general planner/researcher/reviewer coordinator found |
| Capability-based model routing | Not implemented | Existing router chooses runtime by suffix, not model by task/quality |
| Local OpenAI-compatible server | Not found in inspected README/docs/code search | No documented server endpoint for external Arena runner |
| LiteRT-LM PTE-free format | Not supported by current OpenWeights format enum | Universal-Arena has a separate LiteRT-LM implementation |
| ONNX Runtime / MNN adapters | Not in current engine registrations | Optional later adapters |

### Source-level findings

**A. Runtime router is not an intelligent model router.**  
RoutingInferenceEngine receives a map of ModelFormat to InferenceEngine factories. It selects the runtime from the model file extension. When switching formats, it unloads the previous backend before loading the next. This is a useful extension seam, but it does not select models based on task type, reasoning quality, tool reliability, context, quantisation, speed or benchmark score.

**B. The agent is a single-model tool loop.**  
TurnRunner owns one injected InferenceEngine. AgentRunner handles one round of tool calls from that model and returns a continuation/finished/exhausted decision. The model is called again after tool results. This is useful for ordinary chat/agent mode, but it is not a general multi-model coordinator.

**C. Do not misread the roadmap's sub-agent description.**  
The roadmap describes sequential sub-agents as a desired pattern because only one model is resident. However, the tool-calling research explicitly lists sub-agents as not implemented in that assessment. Treat this feature as a gap until code and tests demonstrate it.

**D. Tool ecosystem is useful but bounded.**  
The app documents 17 tools, with three internet-facing tools separately identified and switchable. File operations are restricted to a user-granted workspace. The QuickJS script tool is isolated. This is a stronger security baseline than blindly exposing shell access to a local model.

**E. Privacy is not the same as no network ever.**  
OpenWeights says inference runs on-device and has no telemetry/accounts, but model discovery/downloads and selected web tools use the network. The final product must retain explicit per-feature network controls and a true local-only inference mode. No cloud inference fallback may be added silently.

---

## 4. Build and device compatibility

OpenWeights documents:
- JDK 21
- Android SDK platform 37
- NDK r29
- CMake 4.1.2
- minSdk 31 (Android 12)
- targetSdk 36 / compileSdk 37
- arm64-v8a only
- ./gradlew verify for formatting, static analysis, lint, host tests and debug assembly.

The user's current Android device is newer than the documented Android minimum. That alone does **not** prove compatibility: exact device, GPU/driver, memory headroom, thermal behaviour, model imports and generation still need a physical test. OpenWeights' documentation distinguishes real-device measurements from emulator/host tests.

Before large integration, build and install the unmodified upstream app. Test one small GGUF and one supported PTE model, short conversation, unload/switch, background/foreground and repeat. Record memory, throughput, thermal state and stability.

---

## 5. Universal-Arena assets to preserve

### Tournament engine
The existing bracket.py owns:
- 15 reasoning modes, 12 workflows and 12 strategies (2,160 possible cards).
- Unique, balanced strategy-card allocation.
- Seeded pairings and bye handling.
- Competitor spawn, paired attacks, defences, revisions and independent judging.
- Weighted scoring: correctness 30, completeness 25, specificity 15, robustness 20, clarity 10.
- Fatal-flaw rule, elimination, final baseline comparison, resumable JSON state.
- Persistent .arena run workspace.

### Existing local runner
universal_runner.py:
- Uses standard-library Python and local OpenAI-compatible chat-completions endpoints.
- Rejects public cloud endpoints and arbitrary public hostnames.
- Supports model role assignment for spawn, attack, defend, judge and final.
- Supports round-robin model assignment for competitors and deterministic assignment for other roles.
- Runs sequential requests to reduce memory pressure.
- Supplies task, relevant competitor outputs, attacks, defences and rubric to each job.
- Requires a strict JSON file-bundle response and retries malformed bundles once.
- Prevents reading paths outside the Arena run folder.
- Has tests for endpoint restrictions, role assignment, path safety, output validation and a local HTTP-server end-to-end run.

### Existing Android inference MVP
The separate Android MVP has LiteRT-LM 0.21.0, .litertlm import, CPU inference, one resident model, loopback OpenAI-compatible endpoints on 127.0.0.1:8765 and bearer-token authentication. It supports non-streaming completions only and is a separate simple Activity, not the intended final product. It does not currently supply GGUF in that app, SSE, cancellation or robust background lifecycle.

---

## 6. Precise gap matrix

| Requirement | OpenWeights starting point | Work required |
|---|---|---|
| One polished Android chat app | Strong existing app | Adopt and customise |
| Local GGUF inference | Implemented | Reuse |
| Compiled ExecuTorch models | Implemented for named families | Reuse; maintain compatibility table |
| LiteRT-LM models | Not in current engine router | Port existing adapter; implement/verify tool-call and streaming semantics |
| ONNX Runtime / GenAI | Not integrated | Optional later adapter |
| MNN | Not integrated | Optional later adapter |
| Model discovery/download | Hugging Face GGUF + supported PTE | Reuse |
| Model capability registry | Partial metadata only | Add format, architecture, params, quantisation, context, modalities, tool support, benchmarks, memory estimate |
| Model quality/strength ranking | No task-level ranking | Add measured evaluation corpus and task-specific scores; never rank solely by parameter count |
| Task-based intelligent routing | File-format routing only | Add ModelSelector and transparent routing reasons |
| Model switching | Runtime router switches formats; model lifecycle exists | Add serialised model scheduler for switching between model files and releasing memory |
| Multi-model collaboration | No general delegation layer | Build Arena coordinator with planner/researcher/critic/reviewer roles and sequential load/unload |
| Arena bracket integration | Python tournament exists outside app | Port tournament state machine and job scheduling into Android/Kotlin |
| Strategy cards and rubric | Existing Arena files | Preserve exact semantics and add compatibility tests |
| Persistent/resumable Arena runs | Python JSON state and .arena files | Port state schema and resume behaviour; keep export/import compatibility |
| External OpenAI-compatible API | Not documented in OpenWeights | Not required if Arena runs in-process; add only if external clients remain required |
| Local-only mode | On-device inference; selected network tools | Add global network lockout for assistant tools; downloads/search remain explicitly user-triggered |
| Privacy controls | Existing tool permissions/workspace boundary | Preserve and extend for Arena file inputs/outputs |
| Device safety | Strong memory/thermal groundwork | Add Arena job budgets, context budgeting, cancellation and low-memory recovery |
| Final APK/device validation | Upstream app is published; custom build not tested here | Build fork, install on target phone, test actual models and Arena vertical slice |

---

## 7. Recommended integration architecture

Do not connect the new app to the old localhost API as the primary architecture. An in-process integration avoids a server toggle, bearer-token copying, localhost lifecycle failures and unnecessary HTTP serialisation.

1. **OpenWeights Android app:** UI, chat, history, model manager, downloads, settings and existing tools.
2. **InferenceEngine adapters:** existing llama.cpp and ExecuTorch; optional LiteRT-LM adapter; future ONNX/MNN adapters.
3. **ModelRegistry:** local model inventory and metadata. Each model record includes runtime, format, architecture/family, parameter count, size, quantisation, context, modalities, tool-call capability, measured speed/quality, RAM estimate and compatibility state.
4. **ModelSelector:** hard compatibility filters first, then task-specific measured quality, context fit, memory, speed and thermal budget. It must explain why it selected a model.
5. **ModelSessionScheduler:** serialises model loading/generation/unloading. Default policy: one resident model. Optional parallel mode only when device headroom is measured.
6. **ArenaCoordinator:** run state, phases, job queue, retry limits, cancellation and resume.
7. **ArenaPromptAdapter:** reuses existing Arena prompt templates, rubric and output contract.
8. **ArenaEvaluator:** validates JSON bundles, required files, rubric outputs and fatal-flaw handling.
9. **Arena UI:** new run, competitor count, model/role policy, live phase, pause/resume/cancel, results and export.

### One-phone execution pattern

A tournament must not try to keep every model loaded. It should:
1. Select the best compatible model for the next job.
2. Load it if it is not already resident.
3. Run exactly one job.
4. Persist output and job state.
5. Unload it if the next job needs another model.
6. Continue, with explicit cancellation and resume.

Different strategy cards create different prompted competitors when only one model is installed. They are not different model architectures. With several installed models, the selector can distribute roles among them. Parallel generations are a later optimisation, not a baseline promise.

### Preserve Arena semantics

The port must preserve same task text for every competitor, unique strategy cards and seeded deterministic pairings, exact attack/defence/revision/judge phases, existing rubric weights and fatal-flaw rule, JSON state that resumes after process death, exact output paths and file-bundle validation, and final comparison against the rejected baseline when supplied.

Do not replace the tournament with a vague “ask a few agents and merge their answers” shortcut.

---

## 8. Implementation sequence and acceptance gates

### Gate 0 — Upstream baseline
- Pin an exact OpenWeights commit.
- Build unmodified debug APK using documented toolchain.
- Install and test on target Android device.
- Confirm one GGUF and one supported PTE model can load, chat, unload and switch.
- Record memory, throughput, thermal and crash results.

**Pass condition:** repeatable build and physical-device smoke test. No custom code yet.

### Gate 1 — Adopted app and identity
- Fork/copy OpenWeights under user's repository ownership; preserve Apache-2.0 notices and third-party notices.
- Add Universal-Arena branding and app identity only after checking application ID/release implications.
- Keep upstream changes isolated and documented.

**Pass condition:** branded debug APK builds and retains baseline model/chat functionality.

### Gate 2 — Arena in-process vertical slice
- Implement a Kotlin Arena job runner using existing InferenceEngine.
- Start with 2 competitors and one model.
- Preserve bracket state schema, prompts and rubric.
- Run spawn → attack → defend → judge → champion.
- Persist after every job and resume after app process restart.

**Pass condition:** complete two-competitor run on phone, without Termux or localhost API, with outputs and scores matching Python runner on deterministic fixtures.

### Gate 3 — Model registry and routing
- Add per-model metadata and compatibility checks.
- Add model roles: general, planner, researcher, coder, critic, reviewer, judge.
- Add capability scores based on reproducible local evaluations (tool-use, instruction following, reasoning, coding, context, vision/audio where relevant).
- Add model-selection explanation and manual override.
- Integrate Arena role-model policies and round-robin assignment.

**Pass condition:** app selects only compatible models, explains selection, and safely switches models without retaining stale weights.

### Gate 4 — LiteRT-LM adapter
- Port existing Universal-Arena LiteRT-LM code behind common interface.
- Validate cancellation, stop reasons, token accounting, fresh conversation isolation, context limits, tool-call parsing and memory release.
- Do not advertise it as a complete runtime until it passes the same engine contract tests.

**Pass condition:** LiteRT-LM can be selected by the same registry/router and participate in Arena without a separate app or localhost server.

### Gate 5 — Quality, privacy and production
- Add adversarial tests for malformed outputs, repeated tool calls, low memory, thermal throttling, process death, storage exhaustion and corrupted models.
- Enforce explicit local-only mode and explicit consent for every network-facing tool.
- Add model download provenance/checksum and clear license notices.
- Run full ./gradlew verify, instrumented tests and target-device tests.
- Produce signed/release-ready APK only after these gates pass.

---

## 9. Risks and decisions

### Main risks
1. **Upstream build complexity:** JDK 21, SDK 37, NDK r29 and native dependencies. Establish build reproducibility before changing code.
2. **Model family mismatch:** GGUF is broad but constrained by the pinned llama.cpp build; ExecuTorch PTE files are compiled exports with explicit family/template support. No app supports literally every model.
3. **Arena prompt size:** attacks, defences and judging include several full solution files. Context budgeting and explicit overflow handling are essential.
4. **Small-model quality:** tournament mechanics cannot manufacture capability that the selected model lacks. A small model can repeat the same weak answer across many strategy cards.
5. **Thermal/memory limits:** sequential execution is the safe default; long tournaments need pause/resume and resource budgets.
6. **License inventory:** OpenWeights is Apache-2.0, Universal-Arena is MIT, but bundled native runtimes, model weights, tokenizers, prompt templates and downloaded models need their own license review.
7. **Upstream drift:** pin the base commit and merge upstream deliberately; do not build against moving main.

### Decisions
- Adopt OpenWeights as base: **YES, after Gate 0 passes.**
- Continue old standalone Android UI as main product: **NO.** Preserve useful LiteRT-LM adapter/API code for porting.
- Use LocalMind as another frontend: **NO**, not in first implementation.
- Merge old Universal-Arena branches into OpenWeights directly: **NO.** Port reusable logic with tests.
- Keep Python/Termux as required runtime: **NO.** It may remain a developer test harness; user-facing app must run Arena in-process.
- Support every model simultaneously: **NO.** Support as many formats/families as practical through adapters and a truthful compatibility registry.
- Run several models in parallel by default: **NO.** Sequential scheduling is the default on the phone.

---

## 10. Links

- OpenWeights: https://github.com/ExperimentalMachines/openweights
- Architecture: https://github.com/ExperimentalMachines/openweights/blob/main/docs/ARCHITECTURE.md
- Roadmap: https://github.com/ExperimentalMachines/openweights/blob/main/docs/ROADMAP.md
- Tool-calling research: https://github.com/ExperimentalMachines/openweights/blob/main/docs/research/tool-calling.md
- Universal-Arena: https://github.com/praveenkumarchin00-boop/Universal-Arena
- Universal-Arena local runner: https://github.com/praveenkumarchin00-boop/Universal-Arena/blob/feat/android-inference-engine/skills/arena/universal_runner.py
- Universal-Arena Android MVP: https://github.com/praveenkumarchin00-boop/Universal-Arena/tree/feat/android-inference-engine/android-inference

**Bottom line:** OpenWeights is the best reuse candidate, not a finished Universal-Arena replacement. The shortest sensible route is to validate its unmodified Android build, then bring Arena into its process and add task-based model selection. This avoids rebuilding the chat/model-management stack while preserving the unique work already invested in Universal-Arena.
