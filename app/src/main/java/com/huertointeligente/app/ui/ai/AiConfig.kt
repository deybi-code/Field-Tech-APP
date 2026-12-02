package com.huertointeligente.app.ui.ai

import com.huertointeligente.app.BuildConfig

object AiConfig {
    val GROQ_API_KEY: String get() = BuildConfig.GROQ_API_KEY
    const val TEXT_MODEL = "openai/gpt-oss-120b"
    const val FALLBACK_TEXT_MODEL = "openai/gpt-oss-20b"
    const val VISION_MODEL = "openai/gpt-oss-120b"
}
