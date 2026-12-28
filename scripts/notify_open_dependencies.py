"""Remind the maintainer about unapproved Dependabot pull requests."""
import json

from maintenance_pr import notify, run, settings


def main():
    config = settings()
    reviewer = config["CAULDRON_MAINTAINER"]
    prs = json.loads(run("gh", "pr", "list", "--state", "open", "--app", "dependabot", "--limit", "100",
                         "--json", "url,reviewRequests,reviewDecision"))
    pending = []
    for pr in prs:
        if pr.get("reviewDecision") == "APPROVED":
            continue
        if not any(r.get("login") == reviewer for r in pr.get("reviewRequests", [])):
            run("gh", "pr", "edit", pr["url"], "--add-reviewer", reviewer)
        pending.append(pr["url"])
        print("Review pending:", pr["url"])
    if pending:
        notify(config, "Dependency updates", "\n".join(pending))


if __name__ == "__main__":
    main()
