package com.davnozdu.openvision.translate

import com.davnozdu.openvision.speech.Weights

/** Hy-MT3 1.8B of Tencent, Apache-2.0. Why this one: docs/superpowers/specs/2026-12-27-offline-translator-design.md. */
object TranslatorModel : Weights(
    "Translator", "https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/resolve/02969629feae5b30a9c084179517a5de188f8862/Hy-MT3-1.8B-Q4_K_M.gguf", 1_348_432_160L,
    "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942", "translator/hy-mt3-1.8b-q4_k_m.gguf")
