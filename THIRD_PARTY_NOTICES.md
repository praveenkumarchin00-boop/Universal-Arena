# Third-party notices

## PolyEngineInfer

The multi-runtime integration research and any source adaptations based on PolyEngineInfer must retain the upstream Apache License 2.0 terms and attribution.

- Project: https://github.com/FilipFan/PolyEngineInfer
- Audited upstream commit: `d1f47fc974ddfbd667d4a2a195a34631ccce439b`
- License: Apache-2.0 (retain a copy of the upstream `LICENSE` when distributing adapted source or binaries)
- Upstream NOTICE: Copyright 2025 The PolyEngineInfer Authors.

## llama.cpp

PolyEngineInfer's Android llama.cpp module uses the ggml-org/llama.cpp Git submodule.

- Project: https://github.com/ggml-org/llama.cpp
- Upstream submodule commit used by the audited PolyEngineInfer revision: `bda62193b2a6bebbf515c3c389303094a44458c1`
- Preserve the license and notices from that exact llama.cpp revision when importing or distributing it. Do not treat the parent project's Apache-2.0 license as a substitute for dependency licensing.

## Other runtime dependencies

ExecuTorch, LiteRT-LM, and ONNX Runtime GenAI have their own licenses and distribution terms. Before packaging each backend, retain the license/notice files corresponding to the exact dependency versions actually shipped. This file is an attribution checklist, not a substitute for those full license texts.
