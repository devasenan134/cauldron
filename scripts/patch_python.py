"""Apply compatible Python security fixes to the uv lockfile."""
import json
import subprocess
import tempfile
from pathlib import Path

from packaging.version import InvalidVersion, Version


def main():
    requirements = subprocess.check_output(
        ["uv", "export", "--project", "server", "--frozen", "--no-dev", "--no-hashes",
         "--no-emit-project", "--format", "requirements-txt"], text=True)
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / "requirements.txt"
        path.write_text(requirements, encoding="utf-8")
        audit = subprocess.run(["pip-audit", "-r", str(path), "--no-deps", "--disable-pip",
                                "--format", "json", "--progress-spinner", "off"],
                               capture_output=True, text=True)
    if audit.returncode not in (0, 1) or not audit.stdout:
        raise SystemExit("Python vulnerability audit failed: " + audit.stderr[:500])
    report = json.loads(audit.stdout)
    changes = []
    for dep in report.get("dependencies", []):
        if not dep.get("vulns"):
            continue
        try:
            current = Version(dep["version"])
            candidates = []
            for vuln in dep["vulns"]:
                fixes = [Version(v) for v in vuln.get("fix_versions", [])]
                # Certifi uses calendar versions, so a newer month is a data refresh.
                compatible = lambda v: (v.release[:2] == current.release[:2] or
                                        (dep["name"].lower() == "certifi" and v.major == current.major))
                fixes = [v for v in fixes if not v.is_prerelease and compatible(v) and v > current]
                if not fixes:
                    print("Manual review needed:", dep["name"], vuln["id"])
                    break
                candidates.append(min(fixes))
            else:
                changes.append(dep["name"] + "==" + str(max(candidates)))
        except (InvalidVersion, KeyError):
            print("Manual review needed:", dep.get("name", "unknown"))
    if changes:
        args = ["uv", "lock", "--project", "server"]
        for change in changes:
            args.extend(["--upgrade-package", change])
        subprocess.run(args, check=True)
    else:
        print("No eligible Python patch updates.")


if __name__ == "__main__":
    main()
