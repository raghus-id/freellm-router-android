package dev.openfreellm.router.data.catalog

import dev.openfreellm.router.data.model.LlmModel
import dev.openfreellm.router.data.model.ModelSource
import dev.openfreellm.router.data.model.ProviderProtocol
import dev.openfreellm.router.data.model.ProviderSpec
import dev.openfreellm.router.data.model.RoutingProfile
import dev.openfreellm.router.data.model.RoutingStrategy

/**
 * Built-in catalog derived from the MIT-licensed FreeLLMAPI provider registry
 * (https://github.com/tashfeenahmed/freellmapi).
 *
 * Includes keyless zero-setup providers (Kilo Gateway, OVH AI Endpoints, AI Horde),
 * top recurring free-tier labs (Google, Groq, Cerebras, OpenRouter, Mistral, NVIDIA NIM,
 * Cohere, Cloudflare, Zhipu, HuggingFace, Ollama Cloud, and 15+ gateways), plus unlimited
 * Custom OpenAI-compatible endpoints (Ollama, LM Studio, vLLM, etc.).
 */
object ProviderCatalog {

    val providers: List<ProviderSpec> = listOf(
        ProviderSpec(
            id = "google",
            displayName = "Google Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            protocol = ProviderProtocol.GOOGLE_GEMINI,
            signupUrl = "https://aistudio.google.com/apikey",
            freeTierSummary = "Gemini 2.5 Pro/Flash/Lite · up to 1M context · no card",
            monthlyTokenEstimateMillions = 135,
            timeoutMs = 60_000L,
            keyPrefixHints = listOf("AIza")
        ),
        ProviderSpec(
            id = "groq",
            displayName = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            signupUrl = "https://console.groq.com/keys",
            freeTierSummary = "Ultra-fast LPU · 30 RPM · 500K–1M TPD · no card",
            monthlyTokenEstimateMillions = 90,
            keyPrefixHints = listOf("gsk_")
        ),
        ProviderSpec(
            id = "cerebras",
            displayName = "Cerebras",
            baseUrl = "https://api.cerebras.ai/v1",
            signupUrl = "https://cloud.cerebras.ai/",
            freeTierSummary = "Wafer-scale speed · 30 RPM · 1M TPD free pool",
            monthlyTokenEstimateMillions = 120,
            keyPrefixHints = listOf("csk-")
        ),
        ProviderSpec(
            id = "openrouter",
            displayName = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            signupUrl = "https://openrouter.ai/settings/keys",
            freeTierSummary = "20+ :free frontier models · 20 RPM · 200 RPD",
            monthlyTokenEstimateMillions = 60,
            extraHeaders = mapOf(
                "HTTP-Referer" to "https://github.com/tashfeenahmed/freellmapi",
                "X-Title" to "FreeLLMAPI Android"
            ),
            keyPrefixHints = listOf("sk-or-v1-", "sk-or-")
        ),
        ProviderSpec(
            id = "mistral",
            displayName = "Mistral",
            baseUrl = "https://api.mistral.ai/v1",
            signupUrl = "https://console.mistral.ai/api-keys",
            freeTierSummary = "Experiment tier · ~1B tokens/month shared pool",
            monthlyTokenEstimateMillions = 500,
            keyPrefixHints = listOf("mist_")
        ),
        ProviderSpec(
            id = "nvidia",
            displayName = "NVIDIA NIM",
            baseUrl = "https://integrate.api.nvidia.com/v1",
            signupUrl = "https://build.nvidia.com/",
            freeTierSummary = "40 RPM · DeepSeek, Llama, Qwen, Nemotron endpoints",
            monthlyTokenEstimateMillions = 120,
            timeoutMs = 120_000L,
            keyPrefixHints = listOf("nvapi-")
        ),
        ProviderSpec(
            id = "cohere",
            displayName = "Cohere",
            baseUrl = "https://api.cohere.ai/compatibility/v1",
            protocol = ProviderProtocol.COHERE_COMPAT,
            signupUrl = "https://dashboard.cohere.com/api-keys",
            freeTierSummary = "Trial key · 20 RPM · 1,000 calls/month",
            monthlyTokenEstimateMillions = 5
        ),
        ProviderSpec(
            id = "cloudflare",
            displayName = "Cloudflare Workers AI",
            baseUrl = "https://api.cloudflare.com/client/v4/accounts",
            protocol = ProviderProtocol.CLOUDFLARE_WORKERS_AI,
            signupUrl = "https://dash.cloudflare.com/",
            freeTierSummary = "10,000 Neurons/day free (key format: accountId:apiToken)",
            monthlyTokenEstimateMillions = 45
        ),
        ProviderSpec(
            id = "zhipu",
            displayName = "Z.ai (Zhipu GLM)",
            baseUrl = "https://api.z.ai/api/paas/v4",
            signupUrl = "https://z.ai/",
            freeTierSummary = "GLM-4.5-Flash / GLM-4.7-Flash · recurring free quota",
            monthlyTokenEstimateMillions = 30,
            timeoutMs = 60_000L
        ),
        ProviderSpec(
            id = "huggingface",
            displayName = "HuggingFace Router",
            baseUrl = "https://router.huggingface.co/v1",
            signupUrl = "https://huggingface.co/settings/tokens",
            freeTierSummary = "Monthly Inference Providers free credit · no card",
            monthlyTokenEstimateMillions = 10,
            keyPrefixHints = listOf("hf_")
        ),
        ProviderSpec(
            id = "ollama",
            displayName = "Ollama Cloud",
            baseUrl = "https://ollama.com/v1",
            signupUrl = "https://ollama.com/",
            freeTierSummary = "Free GPU session caps · frontier open-weight models",
            monthlyTokenEstimateMillions = 40,
            timeoutMs = 120_000L
        ),
        ProviderSpec(
            id = "kilo",
            displayName = "Kilo Gateway",
            baseUrl = "https://api.kilo.ai/api/gateway/v1",
            keyless = true,
            signupUrl = "https://kilo.ai/",
            freeTierSummary = "Keyless anonymous :free routes · 200 req/hr per IP",
            monthlyTokenEstimateMillions = 30,
            validateUrl = "https://api.kilo.ai/api/gateway/models"
        ),
        ProviderSpec(
            id = "ovh",
            displayName = "OVH AI Endpoints",
            baseUrl = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1",
            keyless = true,
            signupUrl = "https://endpoints.ai.cloud.ovh.net/",
            freeTierSummary = "Keyless anonymous tier · 2 RPM per IP per model",
            monthlyTokenEstimateMillions = 20
        ),
        ProviderSpec(
            id = "aihorde",
            displayName = "AI Horde",
            baseUrl = "https://oai.aihorde.net/v1",
            keyless = true,
            signupUrl = "https://aihorde.net/register",
            freeTierSummary = "Community volunteer inference · works with key 0000000000",
            monthlyTokenEstimateMillions = 15,
            timeoutMs = 120_000L
        ),
        ProviderSpec(
            id = "llm7",
            displayName = "LLM7",
            baseUrl = "https://api.llm7.io/v1",
            keyless = true,
            signupUrl = "https://llm7.io/",
            freeTierSummary = "100 req/hr free aggregator · works anonymously or with token",
            monthlyTokenEstimateMillions = 25
        ),
        ProviderSpec(
            id = "pollinations",
            displayName = "Pollinations",
            baseUrl = "https://gen.pollinations.ai/v1",
            signupUrl = "https://enter.pollinations.ai/",
            freeTierSummary = "Recurring shared pollen tier · publishable key",
            monthlyTokenEstimateMillions = 20
        ),
        ProviderSpec(
            id = "routeway",
            displayName = "Routeway",
            baseUrl = "https://api.routeway.ai/v1",
            signupUrl = "https://routeway.ai/",
            freeTierSummary = ":free models at $0 · no card required",
            monthlyTokenEstimateMillions = 15,
            extraHeaders = mapOf("User-Agent" to "Mozilla/5.0 FreeLLMAPI/1.0")
        ),
        ProviderSpec(
            id = "anyapi",
            displayName = "AnyAPI",
            baseUrl = "https://api.anyapi.ai/v1",
            signupUrl = "https://anyapi.ai/",
            freeTierSummary = "100K tokens/day recurring free tier · no card",
            monthlyTokenEstimateMillions = 3
        ),
        ProviderSpec(
            id = "powertokens",
            displayName = "PowerTokens",
            baseUrl = "https://api.powertokens.ai/v1",
            signupUrl = "https://powertokens.ai/",
            freeTierSummary = "0-credit GLM-4.7-Flash free endpoint",
            monthlyTokenEstimateMillions = 10
        ),
        ProviderSpec(
            id = "orcarouter",
            displayName = "OrcaRouter",
            baseUrl = "https://api.orcarouter.ai/v1",
            signupUrl = "https://orcarouter.ai/",
            freeTierSummary = "Recurring $0 *-free routes & orcarouter/free",
            monthlyTokenEstimateMillions = 15,
            keyPrefixHints = listOf("sk-orca-")
        ),
        ProviderSpec(
            id = "unorouter",
            displayName = "UnoRouter",
            baseUrl = "https://api.unorouter.com/v1",
            signupUrl = "https://unorouter.com/",
            freeTierSummary = ":free model pool · no card required",
            monthlyTokenEstimateMillions = 10
        ),
        ProviderSpec(
            id = "xkiro",
            displayName = "xKiro",
            baseUrl = "https://api.xkiro.com/v1",
            signupUrl = "https://xkiro.com/",
            freeTierSummary = "5M free tokens/day across Mistral, DeepSeek, MiniMax",
            monthlyTokenEstimateMillions = 150,
            validateUrl = "https://api.xkiro.com/v1/usage"
        ),
        ProviderSpec(
            id = "sealion",
            displayName = "SEA-LION",
            baseUrl = "https://api.sea-lion.ai/v1",
            signupUrl = "https://sea-lion.ai/",
            freeTierSummary = "AI Singapore · 10 RPM recurring free · no card",
            monthlyTokenEstimateMillions = 20
        ),
        ProviderSpec(
            id = "navy",
            displayName = "NavyAI",
            baseUrl = "https://api.navy/v1",
            signupUrl = "https://api.navy/",
            freeTierSummary = "150K tokens/day · 20 RPM free plan",
            monthlyTokenEstimateMillions = 5,
            extraHeaders = mapOf("User-Agent" to "FreeLLMAPI/1.0")
        ),
        ProviderSpec(
            id = "requesty",
            displayName = "Requesty",
            baseUrl = "https://router.requesty.ai/v1",
            signupUrl = "https://requesty.ai/",
            freeTierSummary = "OpenAI-compatible free router models · no card",
            monthlyTokenEstimateMillions = 10
        ),
        ProviderSpec(
            id = "modelscope",
            displayName = "ModelScope",
            baseUrl = "https://api-inference.modelscope.cn/v1",
            signupUrl = "https://modelscope.cn/my/myaccesstoken",
            freeTierSummary = "~125 req/day free · Qwen3, DeepSeek, GLM",
            monthlyTokenEstimateMillions = 25
        ),
        ProviderSpec(
            id = "longcat",
            displayName = "LongCat",
            baseUrl = "https://api.longcat.chat/openai/v1",
            signupUrl = "https://longcat.chat/",
            freeTierSummary = "Daily free quota · global email signup",
            monthlyTokenEstimateMillions = 15
        ),
        ProviderSpec(
            id = "volcengine",
            displayName = "Volcengine Ark",
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            signupUrl = "https://console.volcengine.com/ark",
            freeTierSummary = "2M tokens/day/model recurring developer reward",
            monthlyTokenEstimateMillions = 60
        ),
        ProviderSpec(
            id = "custom",
            displayName = "Custom (OpenAI-Compatible)",
            baseUrl = "",
            signupUrl = "",
            freeTierSummary = "Any local or remote OpenAI API (Ollama, LM Studio, vLLM, llama.cpp)",
            monthlyTokenEstimateMillions = 0,
            timeoutMs = 120_000L
        )
    )

    private val providerMap: Map<String, ProviderSpec> = providers.associateBy { it.id }

    fun getProvider(platformId: String): ProviderSpec? = providerMap[platformId.lowercase()]

    fun detectPlatformFromKey(rawKey: String): String? {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return null
        return providers.firstOrNull { spec ->
            spec.keyPrefixHints.any { prefix -> trimmed.startsWith(prefix) }
        }?.id
    }

    fun defaultModels(): List<LlmModel> = listOf(
        // Google Gemini
        LlmModel(
            platform = "google", modelId = "gemini-2.5-pro", displayName = "Gemini 2.5 Pro",
            intelligenceRank = 1, speedRank = 6, sizeLabel = "Frontier",
            rpmLimit = 5, rpdLimit = 100, tpmLimit = 250_000, monthlyTokenBudget = "~12M",
            contextWindow = 1_048_576, supportsVision = true, supportsTools = true, supportsReasoning = true, priority = 1
        ),
        LlmModel(
            platform = "google", modelId = "gemini-2.5-flash", displayName = "Gemini 2.5 Flash",
            intelligenceRank = 3, speedRank = 3, sizeLabel = "Large",
            rpmLimit = 10, rpdLimit = 250, tpmLimit = 250_000, monthlyTokenBudget = "~25M",
            contextWindow = 1_048_576, supportsVision = true, supportsTools = true, supportsReasoning = true, priority = 2
        ),
        LlmModel(
            platform = "google", modelId = "gemini-2.5-flash-lite", displayName = "Gemini 2.5 Flash-Lite",
            intelligenceRank = 6, speedRank = 2, sizeLabel = "Medium",
            rpmLimit = 15, rpdLimit = 1000, tpmLimit = 250_000, monthlyTokenBudget = "~120M",
            contextWindow = 1_048_576, supportsVision = true, supportsTools = true, priority = 3
        ),
        // Cerebras (fastest wafer-scale inference)
        LlmModel(
            platform = "cerebras", modelId = "qwen-3-coder-480b", displayName = "Qwen3-Coder 480B",
            intelligenceRank = 2, speedRank = 1, sizeLabel = "Frontier",
            rpmLimit = 30, tpmLimit = 60_000, tpdLimit = 1_000_000, monthlyTokenBudget = "~30M",
            contextWindow = 131_072, supportsTools = true, priority = 4
        ),
        LlmModel(
            platform = "cerebras", modelId = "llama-4-maverick-17b-128e-instruct", displayName = "Llama 4 Maverick",
            intelligenceRank = 3, speedRank = 1, sizeLabel = "Frontier",
            rpmLimit = 30, tpmLimit = 60_000, tpdLimit = 1_000_000, monthlyTokenBudget = "~30M",
            contextWindow = 131_072, supportsTools = true, priority = 5
        ),
        LlmModel(
            platform = "cerebras", modelId = "qwen-3-235b-a22b", displayName = "Qwen3 235B",
            intelligenceRank = 2, speedRank = 1, sizeLabel = "Frontier",
            rpmLimit = 30, tpmLimit = 60_000, tpdLimit = 1_000_000, monthlyTokenBudget = "~30M",
            contextWindow = 65_536, supportsTools = true, supportsReasoning = true, priority = 6
        ),
        LlmModel(
            platform = "cerebras", modelId = "gpt-oss-120b", displayName = "GPT-OSS 120B",
            intelligenceRank = 3, speedRank = 1, sizeLabel = "Large",
            rpmLimit = 30, tpmLimit = 60_000, tpdLimit = 1_000_000, monthlyTokenBudget = "~30M",
            contextWindow = 131_072, supportsTools = true, priority = 7
        ),
        // Groq (ultra-low latency LPU)
        LlmModel(
            platform = "groq", modelId = "llama-3.3-70b-versatile", displayName = "Llama 3.3 70B (Groq)",
            intelligenceRank = 5, speedRank = 2, sizeLabel = "Large",
            rpmLimit = 30, rpdLimit = 1000, tpmLimit = 12_000, tpdLimit = 500_000, monthlyTokenBudget = "~15M",
            contextWindow = 131_072, supportsTools = true, priority = 8
        ),
        LlmModel(
            platform = "groq", modelId = "meta-llama/llama-4-scout-17b-16e-instruct", displayName = "Llama 4 Scout (Groq)",
            intelligenceRank = 6, speedRank = 2, sizeLabel = "Medium",
            rpmLimit = 30, rpdLimit = 1000, tpmLimit = 30_000, tpdLimit = 1_000_000, monthlyTokenBudget = "~30M",
            contextWindow = 131_072, supportsVision = true, supportsTools = true, priority = 9
        ),
        LlmModel(
            platform = "groq", modelId = "qwen/qwen3-32b", displayName = "Qwen3 32B (Groq)",
            intelligenceRank = 5, speedRank = 2, sizeLabel = "Medium",
            rpmLimit = 60, rpdLimit = 1000, tpmLimit = 6_000, tpdLimit = 500_000, monthlyTokenBudget = "~15M",
            contextWindow = 131_072, supportsTools = true, supportsReasoning = true, priority = 10
        ),
        LlmModel(
            platform = "groq", modelId = "openai/gpt-oss-120b", displayName = "GPT-OSS 120B (Groq)",
            intelligenceRank = 3, speedRank = 2, sizeLabel = "Large",
            rpmLimit = 30, rpdLimit = 1000, tpmLimit = 8_000, tpdLimit = 200_000, monthlyTokenBudget = "~6M",
            contextWindow = 131_072, supportsTools = true, priority = 11
        ),
        // OpenRouter :free
        LlmModel(
            platform = "openrouter", modelId = "deepseek/deepseek-r1-0528:free", displayName = "DeepSeek R1 0528 (free)",
            intelligenceRank = 1, speedRank = 9, sizeLabel = "Frontier",
            rpmLimit = 20, rpdLimit = 200, monthlyTokenBudget = "~6M",
            contextWindow = 163_840, supportsTools = false, supportsReasoning = true, priority = 12
        ),
        LlmModel(
            platform = "openrouter", modelId = "deepseek/deepseek-chat-v3-0324:free", displayName = "DeepSeek V3 (free)",
            intelligenceRank = 2, speedRank = 8, sizeLabel = "Frontier",
            rpmLimit = 20, rpdLimit = 200, monthlyTokenBudget = "~6M",
            contextWindow = 131_072, supportsTools = true, priority = 13
        ),
        LlmModel(
            platform = "openrouter", modelId = "qwen/qwen3-coder:free", displayName = "Qwen3 Coder (free)",
            intelligenceRank = 2, speedRank = 8, sizeLabel = "Frontier",
            rpmLimit = 20, rpdLimit = 200, monthlyTokenBudget = "~6M",
            contextWindow = 262_144, supportsTools = true, priority = 14
        ),
        LlmModel(
            platform = "openrouter", modelId = "moonshotai/kimi-k2:free", displayName = "Kimi K2 (free)",
            intelligenceRank = 2, speedRank = 8, sizeLabel = "Frontier",
            rpmLimit = 20, rpdLimit = 200, monthlyTokenBudget = "~6M",
            contextWindow = 131_072, supportsTools = true, priority = 15
        ),
        LlmModel(
            platform = "openrouter", modelId = "z-ai/glm-4.5-air:free", displayName = "GLM-4.5 Air (free)",
            intelligenceRank = 4, speedRank = 7, sizeLabel = "Large",
            rpmLimit = 20, rpdLimit = 200, monthlyTokenBudget = "~6M",
            contextWindow = 131_072, supportsTools = true, priority = 16
        ),
        LlmModel(
            platform = "openrouter", modelId = "meta-llama/llama-3.3-70b-instruct:free", displayName = "Llama 3.3 70B (OR)",
            intelligenceRank = 5, speedRank = 7, sizeLabel = "Large",
            rpmLimit = 20, rpdLimit = 200, monthlyTokenBudget = "~6M",
            contextWindow = 131_072, supportsTools = true, priority = 17
        ),
        // Mistral Experiment tier (~1B tokens/month)
        LlmModel(
            platform = "mistral", modelId = "mistral-large-latest", displayName = "Mistral Large",
            intelligenceRank = 4, speedRank = 6, sizeLabel = "Large",
            rpmLimit = 2, tpmLimit = 500_000, monthlyTokenBudget = "~100M",
            contextWindow = 131_072, supportsTools = true, priority = 18
        ),
        LlmModel(
            platform = "mistral", modelId = "magistral-medium-latest", displayName = "Magistral Medium",
            intelligenceRank = 3, speedRank = 7, sizeLabel = "Large",
            rpmLimit = 2, tpmLimit = 500_000, monthlyTokenBudget = "~100M",
            contextWindow = 40_000, supportsTools = true, supportsReasoning = true, priority = 19
        ),
        LlmModel(
            platform = "mistral", modelId = "codestral-latest", displayName = "Codestral",
            intelligenceRank = 5, speedRank = 5, sizeLabel = "Medium",
            rpmLimit = 2, tpmLimit = 500_000, monthlyTokenBudget = "~100M",
            contextWindow = 256_000, supportsTools = true, priority = 20
        ),
        LlmModel(
            platform = "mistral", modelId = "pixtral-large-latest", displayName = "Pixtral Large",
            intelligenceRank = 5, speedRank = 6, sizeLabel = "Large",
            rpmLimit = 2, tpmLimit = 500_000, monthlyTokenBudget = "~100M",
            contextWindow = 131_072, supportsVision = true, supportsTools = true, priority = 21
        ),
        // NVIDIA NIM
        LlmModel(
            platform = "nvidia", modelId = "deepseek-ai/deepseek-r1", displayName = "DeepSeek R1 (NIM)",
            intelligenceRank = 1, speedRank = 8, sizeLabel = "Frontier",
            rpmLimit = 40, monthlyTokenBudget = "~40M",
            contextWindow = 128_000, supportsTools = false, supportsReasoning = true, priority = 22
        ),
        LlmModel(
            platform = "nvidia", modelId = "meta/llama-3.3-70b-instruct", displayName = "Llama 3.3 70B (NIM)",
            intelligenceRank = 5, speedRank = 5, sizeLabel = "Large",
            rpmLimit = 40, monthlyTokenBudget = "~40M",
            contextWindow = 131_072, supportsTools = true, priority = 23
        ),
        LlmModel(
            platform = "nvidia", modelId = "qwen/qwen3-235b-a22b", displayName = "Qwen3 235B (NIM)",
            intelligenceRank = 2, speedRank = 7, sizeLabel = "Frontier",
            rpmLimit = 40, monthlyTokenBudget = "~40M",
            contextWindow = 131_072, supportsTools = true, supportsReasoning = true, priority = 24
        ),
        // Z.ai / Zhipu
        LlmModel(
            platform = "zhipu", modelId = "glm-4.5-flash", displayName = "GLM-4.5 Flash",
            intelligenceRank = 4, speedRank = 4, sizeLabel = "Large",
            tpdLimit = 1_000_000, monthlyTokenBudget = "~30M",
            contextWindow = 131_072, supportsTools = true, supportsReasoning = true, priority = 25
        ),
        // Cohere
        LlmModel(
            platform = "cohere", modelId = "command-a-03-2025", displayName = "Command A",
            intelligenceRank = 4, speedRank = 7, sizeLabel = "Large",
            rpmLimit = 20, rpdLimit = 33, monthlyTokenBudget = "~2M",
            contextWindow = 256_000, supportsTools = true, priority = 26
        ),
        // Cloudflare Workers AI
        LlmModel(
            platform = "cloudflare", modelId = "@cf/meta/llama-3.3-70b-instruct-fp8-fast", displayName = "Llama 3.3 70B (CF)",
            intelligenceRank = 5, speedRank = 5, sizeLabel = "Large",
            monthlyTokenBudget = "~30M", contextWindow = 131_072, supportsTools = true, priority = 27
        ),
        // HuggingFace Router
        LlmModel(
            platform = "huggingface", modelId = "Qwen/Qwen2.5-72B-Instruct", displayName = "Qwen 2.5 72B (HF)",
            intelligenceRank = 5, speedRank = 7, sizeLabel = "Large",
            monthlyTokenBudget = "~5M", contextWindow = 131_072, supportsTools = true, priority = 28
        ),
        // Ollama Cloud
        LlmModel(
            platform = "ollama", modelId = "kimi-k2-thinking", displayName = "Kimi K2 Thinking (Ollama)",
            intelligenceRank = 2, speedRank = 8, sizeLabel = "Frontier",
            monthlyTokenBudget = "~40M", contextWindow = 131_072, supportsTools = true, supportsReasoning = true, priority = 29
        ),
        // Keyless zero-setup models (work immediately out of the box!)
        LlmModel(
            platform = "ovh", modelId = "Meta-Llama-3_3-70B-Instruct", displayName = "Llama 3.3 70B (OVH Keyless)",
            intelligenceRank = 5, speedRank = 6, sizeLabel = "Large",
            rpmLimit = 2, monthlyTokenBudget = "~10M", contextWindow = 131_072, supportsTools = true, priority = 30
        ),
        LlmModel(
            platform = "ovh", modelId = "gpt-oss-120b", displayName = "GPT-OSS 120B (OVH Keyless)",
            intelligenceRank = 3, speedRank = 6, sizeLabel = "Large",
            rpmLimit = 2, monthlyTokenBudget = "~10M", contextWindow = 131_072, supportsTools = true, priority = 31
        ),
        LlmModel(
            platform = "llm7", modelId = "gpt-4.1-mini", displayName = "LLM7 Default (Keyless)",
            intelligenceRank = 6, speedRank = 5, sizeLabel = "Medium",
            rpmLimit = 10, monthlyTokenBudget = "~15M", contextWindow = 128_000, supportsTools = true, priority = 32
        ),
        LlmModel(
            platform = "kilo", modelId = "z-ai/glm-4.5-air:free", displayName = "GLM-4.5 Air (Kilo Keyless)",
            intelligenceRank = 4, speedRank = 7, sizeLabel = "Large",
            rpmLimit = 10, monthlyTokenBudget = "~15M", contextWindow = 131_072, supportsTools = true, priority = 33
        ),
        // Additional free gateways
        LlmModel(
            platform = "xkiro", modelId = "deepseek-chat", displayName = "DeepSeek Chat (xKiro)",
            intelligenceRank = 3, speedRank = 6, sizeLabel = "Large",
            tpdLimit = 5_000_000, monthlyTokenBudget = "~150M", contextWindow = 131_072, supportsTools = true, priority = 34
        ),
        LlmModel(
            platform = "orcarouter", modelId = "orcarouter/free", displayName = "OrcaRouter Free Auto",
            intelligenceRank = 5, speedRank = 6, sizeLabel = "Large",
            monthlyTokenBudget = "~15M", contextWindow = 128_000, supportsTools = true, priority = 35
        ),
        LlmModel(
            platform = "powertokens", modelId = "glm-4.7-flash", displayName = "GLM-4.7 Flash (PowerTokens)",
            intelligenceRank = 4, speedRank = 6, sizeLabel = "Large",
            monthlyTokenBudget = "~10M", contextWindow = 131_072, supportsTools = true, priority = 36
        ),
        LlmModel(
            platform = "sealion", modelId = "aisingapore/Gemma-SEA-LION-v3-9B-IT", displayName = "SEA-LION v3 9B",
            intelligenceRank = 8, speedRank = 4, sizeLabel = "Small",
            rpmLimit = 10, monthlyTokenBudget = "~20M", contextWindow = 8_192, supportsTools = false, priority = 37
        ),
        LlmModel(
            platform = "modelscope", modelId = "Qwen/Qwen3-235B-A22B", displayName = "Qwen3 235B (ModelScope)",
            intelligenceRank = 2, speedRank = 7, sizeLabel = "Frontier",
            rpdLimit = 125, monthlyTokenBudget = "~25M", contextWindow = 131_072, supportsTools = true, priority = 38
        ),
        LlmModel(
            platform = "pollinations", modelId = "openai", displayName = "Pollinations Chat",
            intelligenceRank = 6, speedRank = 6, sizeLabel = "Medium",
            monthlyTokenBudget = "~20M", contextWindow = 128_000, supportsTools = true, priority = 39
        )
    )

    fun defaultProfiles(): List<RoutingProfile> = listOf(
        RoutingProfile(
            name = "default",
            description = "Full free-tier pool using active global routing strategy",
            strategyOverride = null
        ),
        RoutingProfile(
            name = "coding",
            description = "Top code generation & agentic tool-calling models",
            strategyOverride = RoutingStrategy.SMARTEST,
            modelKeys = listOf(
                "cerebras/qwen-3-coder-480b",
                "openrouter/qwen/qwen3-coder:free",
                "google/gemini-2.5-pro",
                "mistral/codestral-latest",
                "openrouter/deepseek/deepseek-chat-v3-0324:free",
                "groq/llama-3.3-70b-versatile"
            ),
            requireTools = true
        ),
        RoutingProfile(
            name = "vision",
            description = "Multimodal models supporting image & screenshot attachments",
            strategyOverride = RoutingStrategy.BALANCED,
            requireVision = true
        ),
        RoutingProfile(
            name = "speed",
            description = "Ultra-fast sub-second LPU/wafer-scale models for instant chat",
            strategyOverride = RoutingStrategy.FASTEST,
            modelKeys = listOf(
                "cerebras/llama-4-maverick-17b-128e-instruct",
                "cerebras/gpt-oss-120b",
                "groq/llama-3.3-70b-versatile",
                "groq/meta-llama/llama-4-scout-17b-16e-instruct",
                "google/gemini-2.5-flash-lite"
            )
        )
    )
}
