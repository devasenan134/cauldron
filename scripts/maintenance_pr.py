"""Open a review-only maintenance PR and email the designated maintainer."""
import argparse
import json
import os
import smtplib
import subprocess
from email.message import EmailMessage


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def settings():
    names = ("MAINTENANCE_EMAIL_TO", "SMTP_HOST", "SMTP_PORT", "SMTP_USER", "SMTP_PASSWORD", "SMTP_FROM")
    missing = [name for name in names if not os.environ.get(name)]
    config = {name: os.environ.get(name, "") for name in names}
    config["CAULDRON_MAINTAINER"] = os.environ.get("CAULDRON_MAINTAINER") or "devasenan134"
    if missing:
        print("::warning::Email delivery needs configuration: " + ", ".join(missing))
    return config


def notify(config, title, url):
    if not all(config[name] for name in ("MAINTENANCE_EMAIL_TO", "SMTP_HOST", "SMTP_PORT",
                                         "SMTP_USER", "SMTP_PASSWORD", "SMTP_FROM")):
        print("GitHub review requested. SMTP email was not sent.")
        return
    message = EmailMessage()
    message["From"] = config["SMTP_FROM"]
    message["To"] = config["MAINTENANCE_EMAIL_TO"]
    message["Subject"] = title + " requires approval"
    message.set_content("Please review and approve this pull request before merging.\n\n" + url)
    port = int(config["SMTP_PORT"])
    connection = (smtplib.SMTP_SSL(config["SMTP_HOST"], port, timeout=30) if port == 465
                  else smtplib.SMTP(config["SMTP_HOST"], port, timeout=30))
    with connection as smtp:
        if port != 465:
            smtp.starttls()
        smtp.login(config["SMTP_USER"], config["SMTP_PASSWORD"])
        smtp.send_message(message)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--kind", choices=("vulnerability", "model"))
    parser.add_argument("--title")
    parser.add_argument("--body")
    parser.add_argument("--notify-pr")
    args = parser.parse_args()
    config = settings()
    if args.check:
        return
    if args.notify_pr:
        run("gh", "pr", "edit", args.notify_pr, "--add-reviewer", config["CAULDRON_MAINTAINER"])
        notify(config, "Dependency update", args.notify_pr)
        return
    if not all((args.kind, args.title, args.body)):
        parser.error("--kind, --title and --body are required")
    prs = json.loads(run("gh", "pr", "list", "--state", "open", "--limit", "100", "--json", "title,url"))
    if any(pr["title"] == args.title for pr in prs):
        print("An open review already exists for this update.")
        return
    branch = f"automation/{args.kind}-{os.environ['GITHUB_RUN_ID']}-{os.environ.get('GITHUB_RUN_ATTEMPT', '1')}"
    run("git", "switch", "-c", branch)
    run("git", "config", "user.name", "github-actions[bot]")
    run("git", "config", "user.email", "41898282+github-actions[bot]@users.noreply.github.com")
    run("git", "commit", "-m", args.title)
    run("git", "push", "--set-upstream", "origin", branch)
    url = run("gh", "pr", "create", "--base", "main", "--head", branch, "--title", args.title,
              "--body", args.body, "--reviewer", config["CAULDRON_MAINTAINER"])
    notify(config, args.title, url)
    print("Review requested and approval email sent:", url)


if __name__ == "__main__":
    main()
