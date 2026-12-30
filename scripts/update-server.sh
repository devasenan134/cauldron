#!/usr/bin/env bash
# Bring a self-hosted Cauldron up to the newest GitHub release. Run it on the server, by hand or
# from cron (see SELF_HOSTING.md, "Updating"). It does nothing when you're up to date.
#
#   scripts/update-server.sh            update if there's a newer release
#   scripts/update-server.sh --check    only say whether there is
#   scripts/update-server.sh --force    also try a release again that failed here before
#
# It builds the new version while the old one keeps running, backs up the database, switches, and
# goes back to the old version if the new one doesn't come up. Your data/, .env and
# docker-compose.override.yml are never replaced.
#
# Settings (environment):
#   CAULDRON_UPDATE_APK=1   also put the release's Android app in data/apk/, where installed apps look
#                           for updates. Only for the server that app was built for.
#   CAULDRON_REPO           where the releases are (default devasenan134/cauldron)
#   CAULDRON_DIR            the Cauldron folder (default: the one this script is in)
set -euo pipefail

repo=${CAULDRON_REPO:-devasenan134/cauldron}
dir=${CAULDRON_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}
work="${dir:?}/.update"
waits=${CAULDRON_UPDATE_WAITS:-60} # times 2 seconds, for the new version to come up

say() { echo "$(date '+%F %T') $*"; }
fail() { say "$*" >&2; exit 1; }
version_of() { sed -n 's/^ *versionName = "\([0-9.]*\)".*/\1/p' "$1/android/app/build.gradle.kts" | head -1; }
newer() { [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -1)" = "$1" ]; }
get() { curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' --retry 3 --max-time 600 "$@"; }

# The source, without what's yours or was built here.
keep=(--exclude=./data --exclude=./.env --exclude=./docker-compose.override.yml --exclude=./.update --exclude=./.git
      --exclude=node_modules --exclude=.venv --exclude=./web/dist)

put_source() { # from a folder; files the old release had and the new one doesn't go
    local from=${1:?} f
    if [ -f "$work/files" ]; then
        while IFS= read -r f; do
            case "$f" in ./data/*|./.env|./docker-compose.override.yml|./.git/*|./.update/*|*/../*) continue ;; ./?*) ;; *) continue ;; esac
            [ -e "$from/$f" ] || rm -f -- "${dir:?}/${f:?}"
        done < "$work/files"
    fi
    tar -C "$from" "${keep[@]}" -cf - . | tar -C "$dir" -xf -
    (cd "$from" && find . -type f) > "$work/files"
}

put_back() {
    if [ -d "$dir/.git" ]; then git -C "$dir" reset --quiet --hard "${old_commit:?}"; else put_source "$work/old"; fi
}

healthy() {
    local i
    for ((i = 0; i < waits; i++)); do
        if docker compose exec -T cauldron python -c \
            'import urllib.request as u; u.urlopen("http://127.0.0.1:8000/api/health", timeout=5)' </dev/null >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    return 1
}

main() {
    local mode=${1:-} have latest tag container
    old_commit="" old_image="" image_name=""
    case "$mode" in ''|--check|--force) ;; *) fail "usage: $0 [--check|--force]" ;; esac
    for tool in curl python3 tar sort flock docker; do command -v "$tool" >/dev/null || fail "This needs $tool."; done
    cd "$dir"
    [ -f docker-compose.yml ] && [ -f server/app/main.py ] || fail "$dir isn't a Cauldron folder."
    have=$(version_of "$dir")
    [ -n "$have" ] || fail "Can't tell which version is here."

    mkdir -p "$work"
    exec 9> "$work/lock"
    flock -n 9 || { say "Another update is running."; exit 0; }

    get -H 'Accept: application/vnd.github+json' "https://api.github.com/repos/$repo/releases/latest" > "$work/release.json" ||
        fail "Can't ask GitHub for the newest release."
    tag=$(python3 -c 'import json, sys; print(json.load(open(sys.argv[1], encoding="utf-8"))["tag_name"])' "$work/release.json")
    tag=${tag%$'\r'}
    [[ "$tag" =~ ^v([0-9]+(\.[0-9]+)+)$ ]] || fail "Unexpected release name: $tag"
    latest=${BASH_REMATCH[1]}
    if ! newer "$latest" "$have"; then
        [ -z "$mode" ] || say "Up to date ($have)."
        exit 0
    fi
    if [ "$mode" = --check ]; then say "Cauldron $latest is out; this is $have."; exit 0; fi
    if [ "$mode" != --force ] && [ "$(cat "$work/failed" 2>/dev/null)" = "$latest" ]; then
        exit 0 # said so when it happened
    fi
    say "Updating $have to $latest"

    # --- fetch
    rm -rf -- "${work:?}/new" "${work:?}/old"
    mkdir "$work/new" "$work/old"
    if [ -d .git ]; then
        [ -z "$(git status --porcelain --untracked-files=no)" ] || fail "There are changes in $dir that aren't committed: update it by hand."
        old_commit=$(git rev-parse HEAD)
        git fetch --quiet "https://github.com/$repo.git" "refs/tags/$tag"
        git merge-base --is-ancestor HEAD FETCH_HEAD || fail "$dir has commits that aren't in $tag: update it by hand."
    else
        get "https://github.com/$repo/archive/refs/tags/$tag.tar.gz" > "$work/new.tar.gz"
        tar -C "$work/new" --strip-components=1 --no-same-owner -xzf "$work/new.tar.gz"
        rm -- "${work:?}/new.tar.gz"
        [ -f "$work/new/docker-compose.yml" ] && [ -f "$work/new/Dockerfile" ] && [ -f "$work/new/server/app/main.py" ] || fail "The download isn't Cauldron."
        [ "$(version_of "$work/new")" = "$latest" ] || fail "The download isn't version $latest."
        tar "${keep[@]}" -cf - . | tar -C "$work/old" -xf -
    fi
    if [ "${CAULDRON_UPDATE_APK:-}" = 1 ]; then fetch_apk "$latest"; fi

    # --- build, while the old version keeps running
    container=$(docker compose ps -q cauldron)
    if [ -n "$container" ]; then
        old_image=$(docker inspect -f '{{.Image}}' "$container")
        image_name=$(docker inspect -f '{{.Config.Image}}' "$container")
    fi
    trap 'put_back; say "Stopped: $have is still running." >&2' EXIT
    if [ -d .git ]; then git merge --quiet --ff-only FETCH_HEAD; else put_source "$work/new"; fi
    if ! docker compose build </dev/null; then
        trap - EXIT
        put_back
        echo "$latest" > "$work/failed"
        [ -z "$old_image" ] || docker tag "$old_image" "$image_name"
        fail "$latest doesn't build here. $have is still running."
    fi

    # --- back up, then switch
    if [ -n "$container" ] && ! backup "$latest"; then
        trap - EXIT
        put_back
        docker tag "$old_image" "$image_name"
        fail "Couldn't back up the database, so nothing was changed. $have is still running."
    fi
    trap - EXIT
    if ! { docker compose up -d --no-build </dev/null && healthy; }; then
        docker compose logs --tail 40 cauldron > "$work/failed.log" 2>&1 </dev/null || true
        echo "$latest" > "$work/failed"
        put_back
        [ -n "$old_image" ] || fail "$latest didn't start (see $work/failed.log). Nothing was running before, so there's no version to go back to."
        docker tag "$old_image" "$image_name"
        docker compose up -d --no-build </dev/null
        healthy || fail "$latest didn't start, and going back to $have didn't work either. See $work/failed.log and docker compose logs."
        fail "$latest didn't start (see $work/failed.log). Back on $have. A copy of the database from before is data/before-$latest.db."
    fi

    if [ -f "$work/apk" ]; then
        mkdir -p data/apk
        mv "$work/notes.md" "data/apk/cauldron-$latest.md"
        mv "$work/apk" "data/apk/cauldron-$latest.apk"
    fi
    rm -rf -- "${work:?}/new" "${work:?}/old" "${work:?}/failed" "${work:?}/failed.log"
    # The version before is on GitHub; its image only takes up room.
    [ -z "$old_image" ] || docker image rm "$old_image" >/dev/null 2>&1 || true
    say "Now on $latest"
}

backup() { # data/before-<version>.db, and only the last three of those
    docker compose exec -T cauldron python -c '
import os, pathlib, re, sqlite3, sys
os.umask(0o077)
db = pathlib.Path(os.environ.get("CAULDRON_DB", "/data/cauldron.db"))
if db.exists():
    copy = sqlite3.connect(db.with_name(f"before-{sys.argv[1]}.db"))
    sqlite3.connect(db).backup(copy)
    assert copy.execute("PRAGMA quick_check").fetchone()[0] == "ok"
    copy.close()
    mine = [p for p in db.parent.iterdir() if re.fullmatch(r"before-\d+(\.\d+)+\.db", p.name)]
    for old in sorted(mine, key=lambda p: p.stat().st_mtime)[:-3]:
        old.unlink()
' "$1" </dev/null
}

fetch_apk() {
    local url digest
    rm -f -- "${work:?}/apk" "${work:?}/notes.md"
    { read -r url; read -r digest; } < <(python3 - "$work/release.json" "$1" "$work/notes.md" <<'PY'
import json, pathlib, sys
release = json.load(open(sys.argv[1], encoding="utf-8"))
asset = next((a for a in release["assets"] if a["name"] == f"cauldron-{sys.argv[2]}.apk"), {})
pathlib.Path(sys.argv[3]).write_text(release.get("body") or "", encoding="utf-8")
print(asset.get("browser_download_url", ""))
print((asset.get("digest") or "").removeprefix("sha256:"))
PY
    )
    url=${url%$'\r'}; digest=${digest%$'\r'}
    [ -n "$url" ] || { say "This release has no Android app."; return 0; }
    [[ "$url" == "https://github.com/$repo/releases/download/"* && "$digest" =~ ^[0-9a-f]{64}$ ]] || fail "The Android app in this release has no checksum."
    get "$url" > "$work/apk.part"
    [ "$(sha256sum "$work/apk.part" | cut -c1-64)" = "$digest" ] || fail "The Android app didn't download correctly."
    mv "$work/apk.part" "$work/apk"
}

# On one line, so bash has read all of it before the update replaces this file.
main "$@"; exit
