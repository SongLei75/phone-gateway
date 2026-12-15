#!/usr/bin/env python3
"""Developer-only: compile one credential-free iOS Shortcuts plist asset with Cherri."""
import argparse
import json
import plistlib
import re
import subprocess
import tempfile
from pathlib import Path
from textwrap import indent

ROOT = Path(__file__).resolve().parent
ASSET = ROOT.parents[1] / "android/app/src/main/assets/pg-control.plist"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cherri", required=True, help="Path to installed Cherri compiler")
    args = parser.parse_args()
    protocol = ROOT.parents[2] / "core/protocol"
    wire = json.loads((protocol / "wire.json").read_text())
    protocol_js = (protocol / "wire.js").read_text()
    scripts = ("chacha20poly1305.min", "hmac", "menu", "sim", "sms", "bridge")
    js = f"const PG = {json.dumps(wire)};\n{protocol_js}\n" + "\n".join((ROOT / f"{name}.js").read_text() for name in scripts)
    html = "<!doctype html><html><head><meta charset=utf-8></head><body><script>" + js + "</script></body></html>"
    # Expand source fragments at build time. Runtime has a single native workflow.
    source = re.sub(r"^( *)// @part ([a-z-]+)$",
                    lambda m: indent((ROOT / f"{m[2]}.cherri").read_text().rstrip(), m[1]),
                    (ROOT / "pg.cherri.in").read_text(), flags=re.MULTILINE)
    # Two local navigation steps, then at most one request per returned message.
    values = {**wire, "FLOW_STEPS": max(5, wire["SMS_LIST_MAX"] + 2)}
    source = re.sub(r"__WIRE_([A-Z_]+)__", lambda m: str(values[m[1]]), source)
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "PG Control.cherri"
        path.write_text(source)
        subprocess.run([args.cherri, str(path), "--skip-sign", "--no-ansi"], check=True)
        unsigned = path.with_name("PG Control_unsigned.shortcut")
        workflow = plistlib.loads(unsigned.read_bytes())
        requests = [action["WFWorkflowActionParameters"] for action in workflow["WFWorkflowActions"]
                    if action["WFWorkflowActionIdentifier"] == "is.workflow.actions.downloadurl"
                    and action.get("WFWorkflowActionParameters", {}).get("WFHTTPMethod") == "POST"]
        if len(requests) != 1 or requests[0].get("WFHTTPBodyType") != "JSON":
            raise ValueError("Expected exactly one JSON POST action")
        fields = requests[0]["WFJSONValues"]["Value"]["WFDictionaryFieldValueItems"]
        expected = {"type", "id", "timestamp", "command", "signature"}
        if len(fields) != len(expected) or {item["WFKey"]["Value"]["string"] for item in fields} != expected:
            raise ValueError("Unexpected JSON request fields")
        for item in fields:
            key = item["WFKey"]["Value"]["string"]
            value = item["WFValue"]["Value"]
            if key == "timestamp":
                if value.get("string") != "\ufffc":
                    raise ValueError("Unexpected JSON timestamp variable encoding")
                item["WFItemType"] = 3  # JSON number, not a string containing digits
            else:
                item["WFItemType"] = 0  # JSON text
        actions = workflow["WFWorkflowActions"]
        # Revyl verified the nested command-repeat case: Repeat Item becomes
        # empty, while explicit Get Item from List + Dictionary coercion works.
        expected = {"module": ["name"], "selected": ["id", "actions"]}
        fields = {name: [] for name in expected}
        indices = []
        for action in workflow["WFWorkflowActions"]:
            params = action.get("WFWorkflowActionParameters", {})
            kind = action["WFWorkflowActionIdentifier"]
            if kind == "is.workflow.actions.getvalueforkey":
                value = params.get("WFInput", {}).get("Value", {})
                name = value.get("VariableName")
                if name in expected:
                    coercion = [{"Type": "WFCoercionVariableAggrandizement",
                                 "CoercionItemClass": "WFDictionaryContentItem"}]
                    if value.get("Aggrandizements") != coercion:
                        raise ValueError(f"Missing Dictionary coercion on {name}")
                    fields[name].append(params.get("WFDictionaryKey"))
                if name == "Repeat Item":
                    raise ValueError("Nested Repeat Item is not stable in iOS")
            if kind == "is.workflow.actions.getitemfromlist":
                value = params.get("WFInput", {}).get("Value", {})
                if value.get("VariableName") in {"modules"}:
                    indices.append(value["VariableName"])
        if any(sorted(fields[name]) != sorted(keys) for name, keys in expected.items()):
            raise ValueError(f"Missing explicit item dictionary fields: {fields}")
        if indices != ["modules", "modules"]:
            raise ValueError(f"Missing explicit indexed list item reads: {indices}")
        menus = [a for a in workflow["WFWorkflowActions"] if a["WFWorkflowActionIdentifier"] == "is.workflow.actions.choosefromlist"]
        if len(menus) != 1 or menus[0]["WFWorkflowActionParameters"]["WFInput"]["Value"].get("VariableName") != "labels":
            raise ValueError("Menu must display ordered labels, not internal commands")
        # Dynamic getValue(dictionary, selectedLabel) is not supported by Cherri;
        # keep display labels and command values in aligned lists instead.
        if any(a["WFWorkflowActionIdentifier"] == "is.workflow.actions.getvalueforkey"
               and a.get("WFWorkflowActionParameters", {}).get("WFInput", {}).get("Value", {}).get("VariableName") == "menu"
               for a in actions):
            raise ValueError("Menu command lookup must not use a dynamic dictionary key")
        index_inputs = [a["WFWorkflowActionParameters"].get("WFInput", {}).get("Value", {}).get("VariableName")
                        for a in actions if a["WFWorkflowActionIdentifier"] == "is.workflow.actions.getitemfromlist"]
        if not {"labels", "commands"}.issubset(index_inputs):
            raise ValueError("Expected parallel label and command lists for menu selection")
        raw = plistlib.dumps(workflow, fmt=plistlib.FMT_XML, sort_keys=False)
        for marker in (b"__PG_GATEWAY_URL__", b"__PG_SENDER_KEY__", b"__PG_HTML_TEXT__"):
            if raw.count(marker) != 1:
                raise ValueError(f"Template marker count != 1: {marker!r} (found {raw.count(marker)})")
        ASSET.parent.mkdir(parents=True, exist_ok=True)
        ASSET.write_bytes(raw)
        (ASSET.parent / "pg-control.html").write_text(html)
        print(f"Wrote credential-free template ({len(actions)} actions, {len(raw)} bytes) to {ASSET}")


if __name__ == "__main__":
    main()
