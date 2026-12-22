package com.example.data

import androidx.compose.runtime.Immutable

@Immutable
data class FlushConfig(
    val enabled: Boolean = true,
    val tokens: Int = 40000,
    val minTokens: Int = 5000,
    val defaultTokens: Int = 40000,
)

@Immutable
data class RequestConfig(
    val timeout: Int = 180,
    val idleTimeout: Int = 30,
    val maxRetries: Int = 10,
    val retryMode: String = "exponential",
    val retryMax: Int = 30,
    val retryStatic: Int = 5,
    val mode: String = "stream",
    val waitTimeout: Int = 25,
    val reasoningEffort: String = "medium",
    val fallbackTransparency: Boolean = false,
)

@Immutable
data class ThinkingConfig(
    val enabled: Boolean = false,
    val effort: String = "medium",
    val mode: String = "expanded",
)

@Immutable
data class ToolPermissionItem(
    val name: String,
    val status: String, // "always" | "ask" | "blocked"
)

@Immutable
data class HooksConfig(
    val maxToolRetries: Int = 3,
    val maxIter: Int = 20,
    val permissions: List<ToolPermissionItem> = emptyList(),
    val bashPatterns: List<String> = emptyList(),
)

@Immutable
data class SkillItem(
    val name: String,
    val description: String = "",
)

@Immutable
data class SkillsConfig(
    val agentName: String = "main",
    val global: List<SkillItem> = emptyList(),
    val installed: List<SkillItem> = emptyList(),
)

@Immutable
data class WebToolsConfig(
    val enabled: Boolean = false,
    val provider: String = "google_grounding",
    val fallbackEnabled: Boolean = false,
    val fallbackChain: List<String> = listOf("duckduckgo_search", "tavily_search", "google_grounding"),
    val hasGoogleKey: Boolean = false,
    val googleKeyMasked: String = "",
    val hasTavilyKey: Boolean = false,
    val tavilyKeyMasked: String = "",
)

@Immutable
data class ConnectorsStatus(
    val status: String = "in_development",
    val label: String = "Em desenvolvimento",
    val detail: String = "",
)

@Immutable
data class AgentToolItem(
    val name: String,
    val description: String = "",
    val enabled: Boolean = true,
)

@Immutable
data class AgentToolsConfig(
    val agentName: String = "main",
    val items: List<AgentToolItem> = emptyList(),
)

@Immutable
data class SubagentsConfig(
    val primary: String = "",
    val fallbacks: List<String> = emptyList(),
)

@Immutable
data class AvailableModelItem(
    val ref: String,
    val provider: String,
    val id: String,
)

@Immutable
data class RemoteTermAiConfig(
    val flush: FlushConfig = FlushConfig(),
    val request: RequestConfig = RequestConfig(),
    val thinking: ThinkingConfig = ThinkingConfig(),
    val hooks: HooksConfig = HooksConfig(),
    val skills: SkillsConfig = SkillsConfig(),
    val webTools: WebToolsConfig = WebToolsConfig(),
    val connectors: ConnectorsStatus = ConnectorsStatus(),
    val tools: AgentToolsConfig = AgentToolsConfig(),
    val subagents: SubagentsConfig = SubagentsConfig(),
    val availableModels: List<AvailableModelItem> = emptyList(),
)

@Immutable
data class RemoteConfigState(
    val config: RemoteTermAiConfig? = null,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
)
