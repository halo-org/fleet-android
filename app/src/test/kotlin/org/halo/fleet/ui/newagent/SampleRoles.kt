package org.halo.fleet.ui.newagent

import kotlinx.serialization.builtins.ListSerializer
import org.halo.fleet.form.FieldDefinition
import org.halo.fleet.form.FieldForm
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.RoleSummary

/** Roles as `GET /roles` lists them, with a parameter of every kind, for screenshots. */
object SampleRoles {

    val all: List<RoleSummary> = FleetJson.decodeFromString(
        ListSerializer(RoleSummary.serializer()),
        """[
            {"name": "assistant", "title": "Assistant", "description": "Follows the script in each message.", "hidden": false, "parameters": {}},
            {"name": "reviewer", "title": "Code reviewer", "description": "Reviews a change for correctness, tests and style, and suggests smaller commits.", "hidden": false,
             "parameters": {
                "effort": {"title": "Reasoning effort", "description": "How hard the model thinks before it answers.",
                           "schema": {"type": "string", "oneOf": [{"const": "low", "title": "Low"}, {"const": "medium", "title": "Medium"}, {"const": "high", "title": "High"}]},
                           "default": "high"},
                "strict": {"title": "Strict", "description": "Block on style problems too.", "schema": {"type": "boolean", "default": false}},
                "max_files": {"title": "Files at most", "schema": {"type": ["integer", "null"], "minimum": 1, "maximum": 500, "default": 50}},
                "temperature": {"title": "Temperature", "schema": {"type": "number", "minimum": 0, "maximum": 2}},
                "paths": {"title": "Paths", "description": "Only review files under these paths.", "schema": {"type": "array", "items": {"type": "string"}}},
                "access": {"title": "Access", "schema": {"type": "array", "uniqueItems": true, "items": {"enum": ["read", "comment", "approve"]}}},
                "notes": {"title": "Notes", "description": "Extra instructions, in Markdown.", "schema": {"type": "string", "contentMediaType": "text/markdown"}},
                "repository": {"title": "Repository", "schema": {"type": "object", "properties": {
                    "url": {"type": "string", "format": "uri", "title": "Address"},
                    "branch": {"type": "string", "title": "Branch", "default": "main"}},
                    "required": ["url"], "additionalProperties": false}},
                "reviewers": {"title": "Reviewers", "schema": {"type": "array", "items": {"type": "object", "properties": {
                    "name": {"type": "string", "title": "Name"},
                    "weight": {"type": "integer", "title": "Weight"}},
                    "required": ["name"], "additionalProperties": false}}},
                "labels": {"title": "Labels", "description": "Labels by name.", "schema": {"type": "object", "additionalProperties": {"type": "object", "properties": {
                    "color": {"type": "string", "title": "Color"}}, "additionalProperties": false}}},
                "token": {"title": "Access token", "schema": {"type": "string", "writeOnly": true}},
                "extra": {"title": "Extra config", "schema": {"type": "object"}, "default": {"retries": 2}}
             }},
            {"name": "researcher", "title": "Researcher", "description": "Searches the web and cites its sources.", "hidden": false, "parameters": {}},
            {"name": "helper", "title": "Helper", "description": "Shares its parent's workspace.", "hidden": false, "parameters": {}},
            {"name": "release", "title": "Release manager", "description": "Prepares release notes and tags a release.", "hidden": false, "parameters": {}}
        ]""",
    )

    val reviewer: RoleSummary = all.single { it.name == "reviewer" }
    val assistant: RoleSummary = all.single { it.name == "assistant" }

    fun form(role: RoleSummary) = FieldForm(role.parameters.map { (name, definition) -> FieldDefinition.fromJson(name, definition) })

    fun page(role: RoleSummary, form: FieldForm = form(role)) = NewAgentPage.Ready(role, all, form)
}
