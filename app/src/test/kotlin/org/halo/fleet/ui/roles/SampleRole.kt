package org.halo.fleet.ui.roles

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.roles.ProviderTool
import org.halo.fleet.roles.ToolLookup
import org.halo.fleet.roles.ToolkitTool
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.RoleSummary

/** Roles as Fleet gives them, with every part a role can have, for tests and screenshots. */
object SampleRole {

    val reviewer: JsonObject = Json.parseToJsonElement(
        """{
            "name": "reviewer", "version": "12", "title": "Code reviewer",
            "description": "Reviews a change for correctness, tests and style, and suggests smaller commits.",
            "hidden": false,
            "model": {"name": "openai:gpt-6-astra", "config": {"effort": "high"}},
            "tools": {
                "read": {"name": "tools:read", "config": {"limit": 2000}},
                "bash": {"name": "tools:bash"},
                "search": {"name": "linear:search_issues", "hidden": true}
            },
            "toolkits": {"linear": {"name": "linear:default", "config": {"team": "fleet"}}},
            "workspace": {"name": "sprites:default", "id": "42", "config": {"cwd": "/work"}},
            "parameters": {
                "effort": {"title": "Reasoning effort", "description": "How hard the model thinks before it answers.",
                    "schema": {"oneOf": [{"const": "low", "title": "Low"}, {"const": "high", "title": "High"}], "default": "high"},
                    "target": {"type": "model", "path": ["effort"]}},
                "branch": {"schema": {"type": "string", "pattern": "^[a-z]+$"},
                    "target": {"type": "tool", "tool": "read", "path": ["branch"]}},
                "notes": {"title": "Notes", "schema": {"type": "string", "contentMediaType": "text/markdown"},
                    "target": {"type": "workspace", "path": ["config", "notes"]}}
            },
            "compaction": {"threshold": 150000, "instructions": "Keep decisions and open questions."},
            "system_prompt": "You review code changes\nfor a small team.\n\n<instructions>\n## Each review\n\n- [x] Read the diff\n- [ ] Run the tests with `make test`\n\nSay what breaks, **briefly**.\n</instructions>\n"
        }""",
    ) as JsonObject

    val reviewerWithNotes: JsonObject = JsonObject(
        reviewer + ("workspace" to Json.parseToJsonElement(
            """{"name": "sprites:default", "id": "42", "config": {"cwd": "/work", "notes": "Prefer small commits. Keep each change focused on one thing, and explain why in its message."}}""",
        )),
    )

    /** What providers say when the read tool and the linear toolkit are opened. */
    val lookups: Map<ToolKey, ToolLookup?> = mapOf(
        ToolKey(org.halo.fleet.roles.SelectionKind.Tool, "tools:read") to ToolLookup.Tool(
            ProviderTool("read", "Read file", "Reads a UTF-8 file or an image in the workspace."),
        ),
        ToolKey(org.halo.fleet.roles.SelectionKind.Toolkit, "linear:default") to ToolLookup.Toolkit(
            listOf(
                ToolkitTool("create_issue", "create_issue", "Create issue"),
                ToolkitTool("find", "search_issues", "Searches issues by text."),
            ),
        ),
    )

    val list: List<RoleSummary> = FleetJson.decodeFromString(
        ListSerializer(RoleSummary.serializer()),
        """[
            {"name": "assistant", "title": "Assistant", "description": "Follows the script in each message."},
            {"name": "reviewer", "title": "Code reviewer", "description": "Reviews a change for correctness, tests and style, and suggests smaller commits."},
            {"name": "helper", "title": "Helper", "description": "Shares its parent's workspace.", "hidden": true},
            {"name": "release", "title": "Release manager", "description": "Prepares release notes and tags a release."},
            {"name": "triage"}
        ]""",
    )
}
