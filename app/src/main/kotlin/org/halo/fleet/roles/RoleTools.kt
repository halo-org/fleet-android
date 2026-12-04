package org.halo.fleet.roles

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.serialization.Serializable
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.FleetJson
import java.net.URLEncoder

/** A provider and one of its items, from a name such as `linear:default`. */
data class ProviderItem(val provider: String, val item: String)

/** Splits [name] at its first colon, or null when either side would be empty. */
fun splitName(name: String): ProviderItem? {
    val colon = name.indexOf(':')
    if (colon < 1 || colon == name.length - 1) return null
    return ProviderItem(name.substring(0, colon), name.substring(colon + 1))
}

/** What `GET /providers/{name}/tools` lists. */
@Serializable
data class ProviderToolList(val tools: List<ProviderTool> = emptyList(), val toolkits: List<ProviderToolkit> = emptyList())

@Serializable
data class ProviderTool(val name: String, val title: String? = null, val description: String? = null)

/** A toolkit, with the name of each of its tools by alias. */
@Serializable
data class ProviderToolkit(val name: String, val tools: Map<String, String> = emptyMap())

/** A toolkit's tool by its [alias], with the [summary] its provider gives it. */
data class ToolkitTool(val alias: String, val name: String, val summary: String)

/** What a provider says of a role's tool or toolkit. */
sealed interface ToolLookup {
    /** The name has no provider, or Fleet has no route to ask it. */
    data object Unsupported : ToolLookup

    data object Failed : ToolLookup

    /** No provider has that name. */
    data class Unknown(val provider: String) : ToolLookup

    /** The provider does not offer it. */
    data object Missing : ToolLookup

    data class Tool(val tool: ProviderTool) : ToolLookup

    data class Toolkit(val tools: List<ToolkitTool>) : ToolLookup
}

enum class SelectionKind { Tool, Toolkit }

/**
 * Each provider's tools, fetched when first asked for and kept for as long
 * as this lives, which is one visit to a role. A failure is kept too.
 */
class ProviderTools(private val scope: CoroutineScope, private val read: suspend (path: String) -> ApiResponse) {
    private val lists = HashMap<String, Deferred<Result<ProviderToolList>>>()

    suspend fun load(provider: String): ProviderToolList = lists.getOrPut(provider) {
        // A failure is kept as a result, so that it does not cancel the scope.
        scope.async {
            runCatching {
                val data = read("/providers/${pathSegment(provider)}/tools").data
                FleetJson.decodeFromJsonElement(ProviderToolList.serializer(), data!!)
            }
        }
    }.await().getOrThrow()
}

/** Finds the [kind] named [name] among its provider's tools, as [load] lists them. */
suspend fun lookUpTools(load: suspend (provider: String) -> ProviderToolList, kind: SelectionKind, name: String): ToolLookup {
    val parts = splitName(name) ?: return ToolLookup.Unsupported
    val list = try {
        load(parts.provider)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ApiError) {
        return when {
            e.status != 404 -> ToolLookup.Failed
            e.code != "provider_not_found" -> ToolLookup.Unsupported
            else -> ToolLookup.Unknown(parts.provider)
        }
    } catch (_: Exception) {
        return ToolLookup.Failed
    }
    val tools = list.tools.associateBy { it.name }
    if (kind == SelectionKind.Tool) return tools[parts.item]?.let(ToolLookup::Tool) ?: ToolLookup.Missing
    val toolkit = list.toolkits.find { it.name == parts.item } ?: return ToolLookup.Missing
    return ToolLookup.Toolkit(toolkit.tools.map { (alias, tool) -> ToolkitTool(alias, tool, summary(tools[tool])) })
}

/** A tool's title, or else the first line of its description that is not blank. */
private fun summary(tool: ProviderTool?): String =
    tool?.title?.ifEmpty { null }
        ?: tool?.description?.split('\n')?.map(String::trim)?.firstOrNull(String::isNotEmpty)
        ?: ""

/** [text] as one segment of a path, as `encodeURIComponent` writes it. */
fun pathSegment(text: String): String = URLEncoder.encode(text, Charsets.UTF_8)
    .replace("+", "%20")
    .replace("%21", "!")
    .replace("%27", "'")
    .replace("%28", "(")
    .replace("%29", ")")
    .replace("%7E", "~")
