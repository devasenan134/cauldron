"""Propose newer Gemini models in the same family. Never change a deployed service."""
import json
import os
import re
import urllib.parse
import urllib.request
from pathlib import Path

SOURCE = Path("server/app/importer.py")
PATTERN = re.compile(r'GEMINI_MODEL = os.environ.get\("CAULDRON_GEMINI_MODEL", "(gemini-(\d+)-neon)"\)')


def newer_model(current_major, models):
    choices = []
    for model in models:
        match = re.fullmatch(r"models/gemini-(\d+)-neon", model.get("name", ""))
        if match and "generateContent" in model.get("supportedGenerationMethods", []):
            major = int(match.group(1))
            if major > current_major:
                choices.append((major, "gemini-" + str(major) + "-neon"))
    return max(choices)[1] if choices else None


def main():
    key = os.environ.get("GEMINI_API_KEY")
    if not key:
        raise SystemExit("GEMINI_API_KEY is required.")
    source = SOURCE.read_text(encoding="utf-8")
    match = PATTERN.search(source)
    if not match:
        raise SystemExit("The configured model is outside the supported Neon family. Review manually.")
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
    candidate = newer_model(int(match.group(2)), models)
    if candidate:
        SOURCE.write_text(source[:match.start(1)] + candidate + source[match.end(1):], encoding="utf-8")
        print("Proposed model:", candidate)
    else:
        print("No newer compatible Neon model is available to this API key.")


if __name__ == "__main__":
    main()
