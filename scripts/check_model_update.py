"""Propose newer Gemini models in the same family. Never change a deployed service.

Only numbered names (gemini-4-neon) say which is newer. For one without a number (gemini-helium) this
only checks that Google still offers it.
"""
import json
import os
import re
import urllib.parse
import urllib.request
from pathlib import Path

SOURCE = Path("server/app/importer.py")
PATTERN = re.compile(r'GEMINI_MODEL = os.environ.get\("CAULDRON_GEMINI_MODEL"\) or "([a-z0-9.-]+)"')
NUMBERED = re.compile(r"gemini-(\d+)-([a-z-]+)")


def usable(models):
    return {m.get("name", "").removeprefix("models/") for m in models if "generateContent" in m.get("supportedGenerationMethods", [])}


def newer_model(current, models):
    numbered = NUMBERED.fullmatch(current)
    if not numbered:
        return None
    choices = []
    for name in usable(models):
        match = NUMBERED.fullmatch(name)
        if match and match.group(2) == numbered.group(2) and int(match.group(1)) > int(numbered.group(1)):
            choices.append((int(match.group(1)), name))
    return max(choices)[1] if choices else None


def main():
    key = os.environ.get("GEMINI_API_KEY")
    if not key:
        raise SystemExit("GEMINI_API_KEY is required.")
    source = SOURCE.read_text(encoding="utf-8")
    match = PATTERN.search(source)
    if not match:
        raise SystemExit("Couldn't find the default model in importer.py. Review manually.")
    models = []
    token = ""
    while True:
        query = urllib.parse.urlencode({"pageToken": token}) if token else ""
        url = "https://generativelanguage.googleapis.com/v1beta/models" + ("?" + query if query else "")
        request = urllib.request.Request(url, headers={"x-goog-api-key": key})
        with urllib.request.urlopen(request, timeout=30) as response:
            page = json.load(response)
        models.extend(page.get("models", []))
        token = page.get("nextPageToken", "")
        if not token:
            break
    current = match.group(1)
    if current not in usable(models):
        raise SystemExit(f"{current} is no longer available to this API key. Choose another.")
    candidate = newer_model(current, models)
    if candidate:
        SOURCE.write_text(source[:match.start(1)] + candidate + source[match.end(1):], encoding="utf-8")
        print("Proposed model:", candidate)
    else:
        print(f"{current} is still available; no newer version of it to propose.")


if __name__ == "__main__":
    main()
