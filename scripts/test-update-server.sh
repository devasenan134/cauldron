#!/usr/bin/env bash
# Tests update-server.sh with a pretend GitHub and Docker: scripts/test-update-server.sh
set -uo pipefail
script="$(cd "$(dirname "$0")" && pwd)/update-server.sh"
top=$(mktemp -d) || exit 1
trap 'rm -rf -- "${top:?}"' EXIT
failed=0 n=0
ok() { if eval "$2"; then echo "ok    $1"; else echo "FAIL  $1: $2"; failed=1; sed 's/^/      /' "$t/out"; fi; }

source_of() { # a Cauldron of that version
    mkdir -p "$1/server/app" "$1/android/app" "$1/scripts"
    echo "version $2" > "$1/server/app/main.py"
    echo "    versionName = \"$2\"" > "$1/android/app/build.gradle.kts"
    echo services: > "$1/docker-compose.yml"; echo FROM x > "$1/Dockerfile"
    cp "$script" "$1/scripts/"
}

setup() { # version here, version on GitHub; each in a folder of its own
    n=$((n + 1)); t="$top/$n"; mkdir -p "$t/bin" "$t/web/cauldron-$2"
    export CAULDRON_DIR="$t/here" STATE="$t" CAULDRON_UPDATE_WAITS=1 CAULDRON_UPDATE_APK=1 BUILD=0 UP=ok BACKUP=0 BADAPK=
    source_of "$CAULDRON_DIR" "$1"
    mkdir -p "$CAULDRON_DIR/data"; echo mine > "$CAULDRON_DIR/data/cauldron.db"; echo secret > "$CAULDRON_DIR/.env"
    echo mine > "$CAULDRON_DIR/docker-compose.override.yml"; echo mine > "$CAULDRON_DIR/my-notes.txt"
    source_of "$t/web/cauldron-$2" "$2"
    echo new > "$t/web/cauldron-$2/server/app/extra.py"
    mkdir "$t/web/cauldron-$2/data"; echo theirs > "$t/web/cauldron-$2/data/cauldron.db"; echo theirs > "$t/web/cauldron-$2/.env"
    tar -C "$t/web" -czf "$t/web/source.tar.gz" "cauldron-$2"
    printf apk > "$t/web/app.apk"
    echo "{\"tag_name\":\"v$2\",\"body\":\"What's new\",\"assets\":[{\"name\":\"cauldron-$2.apk\",\"digest\":\"sha256:$(printf apk | sha256sum | cut -c1-64)\",\"browser_download_url\":\"https://github.com/devasenan134/cauldron/releases/download/v$2/cauldron-$2.apk\"}]}" > "$t/web/release.json"
    echo "image-$1" > "$STATE/running"; echo "image-$1" > "$STATE/tagged"; : > "$STATE/calls"
    cat > "$t/bin/curl" <<'S'
#!/usr/bin/env bash
case "${*: -1}" in
    */releases/latest) cat "$STATE/web/release.json" ;;
    */archive/*) cat "$STATE/web/source.tar.gz" ;;
    *.apk) cat "$STATE/web/app.apk"; printf '%s' "$BADAPK" ;;
    *) exit 22 ;;
esac
S
    cat > "$t/bin/docker" <<'S'
#!/usr/bin/env bash
echo "$*" >> "$STATE/calls"
here=$(sed 's/version /image-/' server/app/main.py)
case "$*" in
    "compose ps"*) [ ! -s "$STATE/running" ] || echo c1 ;;
    "inspect"*Config*) echo cauldron-cauldron ;;
    "inspect"*) cat "$STATE/running" ;;
    "compose build") [ "$BUILD" = 0 ] || exit 1; echo "$here" > "$STATE/tagged" ;;
    "tag"*) echo "$2" > "$STATE/tagged" ;;
    "compose up"*) cat "$STATE/tagged" > "$STATE/running" ;;
    *exec*sqlite3*) [ "$BACKUP" != real ] || { CAULDRON_DB=data/cauldron.db python3 -c "$7" "$8"; exit; }; exit "$BACKUP" ;;
    *exec*health*) [ "$UP" = ok ] || [ "$(cat "$STATE/running")" != "$UP" ] ;;
esac
S
    printf '#!/usr/bin/env bash\nexit "${LOCKED:-0}"\n' > "$t/bin/flock"
    printf '#!/usr/bin/env bash\n' > "$t/bin/sleep"
    python3 -c '' 2>/dev/null || printf '#!/usr/bin/env bash\nexec python "$@"\n' > "$t/bin/python3"
    chmod +x "$t/bin/"*
}
run() { PATH="$t/bin:$PATH" bash "$CAULDRON_DIR/scripts/update-server.sh" "$@" > "$t/out" 2>&1; code=$?; }
is() { [ "$(cat "$CAULDRON_DIR/server/app/main.py")" = "version $1" ] && [ "$(cat "$STATE/running")" = "image-$1" ] && [ "$(cat "$STATE/tagged")" = "image-$1" ]; }
yours() { [ "$(cat "$CAULDRON_DIR/data/cauldron.db" "$CAULDRON_DIR/docker-compose.override.yml" "$CAULDRON_DIR/my-notes.txt" | sort -u)" = mine ] && [ "$(cat "$CAULDRON_DIR/.env")" = secret ]; }
at() { grep -n "$1" "$STATE/calls" | head -1 | cut -d: -f1; }

setup 0.20.0 0.20.0; run
ok "up to date: nothing happens" '[ $code = 0 ] && [ ! -s "$t/out" ] && [ ! -s "$STATE/calls" ] && is 0.20.0'
setup 0.21.0 0.20.0; run
ok "never goes back a version" '[ $code = 0 ] && [ ! -s "$STATE/calls" ]'
setup 0.9.0 0.10.0; run --check
ok "--check only tells" '[ $code = 0 ] && grep -q "0.10.0 is out" "$t/out" && [ ! -s "$STATE/calls" ]'

setup 0.9.0 0.10.0; run
ok "updates" '[ $code = 0 ] && is 0.10.0 && [ -f "$CAULDRON_DIR/server/app/extra.py" ]'
ok "leaves what's yours" yours
ok "builds, backs up, then switches" '[ "$(at "compose build")" -lt "$(at sqlite3)" ] && [ "$(at sqlite3)" -lt "$(at "compose up")" ]'
ok "hands out the Android app" '[ "$(cat "$CAULDRON_DIR/data/apk/cauldron-0.10.0.apk")" = apk ] && grep -q new "$CAULDRON_DIR/data/apk/cauldron-0.10.0.md"'
echo '{"tag_name":"v0.11.0","body":"","assets":[]}' > "$STATE/web/release.json"
source_of "$STATE/web/cauldron-0.11.0" 0.11.0; tar -C "$STATE/web" -czf "$STATE/web/source.tar.gz" cauldron-0.11.0
run
ok "and again, dropping files that are gone" '[ $code = 0 ] && is 0.11.0 && yours && [ ! -e "$CAULDRON_DIR/server/app/extra.py" ]'

setup 0.9.0 0.10.0; BUILD=1; run
ok "doesn't build: the old one never stopped" '[ $code = 1 ] && is 0.9.0 && yours && ! grep -q "compose up" "$STATE/calls"'
: > "$STATE/calls"; BUILD=0; run
ok "doesn't try that one again by itself" '[ $code = 0 ] && is 0.9.0 && [ ! -s "$STATE/calls" ]'
run --force
ok "--force does" '[ $code = 0 ] && is 0.10.0'
setup 0.9.0 0.10.0; BACKUP=1; run
ok "no backup, no update" '[ $code = 1 ] && is 0.9.0 && ! grep -q "compose up" "$STATE/calls"'
setup 0.9.0 0.10.0; BACKUP=real; db="$CAULDRON_DIR/data"
PATH="$t/bin:$PATH" python3 -c 'import sqlite3, sys; c = sqlite3.connect(sys.argv[1]); c.execute("create table t as select 7 as x"); c.commit()' "$db/new.db"; mv "$db/new.db" "$db/cauldron.db"
i=0; for v in 0.6.0 0.7.0 0.8.0 0.9.0; do i=$((i + 1)); touch -d "2026-01-0$i" "$db/before-$v.db"; done; touch -d 2025-01-01 "$db/before-party.db"
run
ok "the backup is a real copy, the newest three stay" '[ $code = 0 ] && [ "$(PATH="$t/bin:$PATH" python3 -c "import sqlite3, sys; print(sqlite3.connect(sys.argv[1]).execute(\"select x from t\").fetchone()[0])" "$db/before-0.10.0.db" | tr -d "\r")" = 7 ] && [ "$(cd "$db" && echo before-*)" = "before-0.10.0.db before-0.8.0.db before-0.9.0.db before-party.db" ]'
setup 0.9.0 0.10.0; UP=image-0.10.0; run
ok "doesn't start: back to the old one" '[ $code = 1 ] && is 0.9.0 && yours && [ ! -e "$CAULDRON_DIR/data/apk" ] && grep -q "Back on 0.9.0" "$t/out"'
setup 0.9.0 0.10.0; BADAPK=x; run
ok "a damaged Android app stops it" '[ $code = 1 ] && is 0.9.0 && [ ! -s "$STATE/calls" ]'
setup 0.9.0 0.10.0; CAULDRON_UPDATE_APK=; run
ok "no Android app unless asked" '[ $code = 0 ] && is 0.10.0 && [ ! -e "$CAULDRON_DIR/data/apk" ]'
setup 0.9.0 0.10.0; LOCKED=1 run
ok "one at a time" '[ $code = 0 ] && is 0.9.0 && [ ! -s "$STATE/calls" ]'
setup 0.9.0 0.10.0; sed -i 's/v0.10.0/v0.10.0;x/' "$STATE/web/release.json"; run
ok "an odd release name is refused" '[ $code = 1 ] && is 0.9.0'

# A git checkout moves to the release's tag instead.
checkout() {
    setup 0.9.0 0.10.0; far="$t/far"; g() { git -C "$1" -c user.name=t -c user.email=t@example.com -c core.autocrlf=false "${@:2}"; }
    mkdir "$far"; git -C "$far" init -q; source_of "$far" 0.9.0; printf 'data\n.env\n.update\n*.txt\ndocker-compose.override.yml\n' > "$far/.gitignore"
    g "$far" add -A; g "$far" commit -qm old
    mv "$CAULDRON_DIR" "$t/loose"; git -c core.autocrlf=false clone -q "$far" "$CAULDRON_DIR"; git -C "$CAULDRON_DIR" config core.autocrlf false
    cp -r "$t/loose/data" "$t/loose/.env" "$t/loose/my-notes.txt" "$t/loose/docker-compose.override.yml" "$CAULDRON_DIR/"
    source_of "$far" 0.10.0; g "$far" add -A; g "$far" commit -qm new; git -C "$far" tag v0.10.0
    export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0="url.$far.insteadOf" GIT_CONFIG_VALUE_0=https://github.com/devasenan134/cauldron.git
}
checkout; run
ok "a git checkout updates" '[ $code = 0 ] && is 0.10.0 && yours && [ "$(git -C "$CAULDRON_DIR" rev-parse HEAD)" = "$(git -C "$far" rev-parse v0.10.0)" ]'
checkout; UP=image-0.10.0; run
ok "and goes back" '[ $code = 1 ] && is 0.9.0 && yours && [ -z "$(git -C "$CAULDRON_DIR" status --porcelain)" ]'
checkout; echo changed >> "$CAULDRON_DIR/Dockerfile"; run
ok "but not over your own changes" '[ $code = 1 ] && is 0.9.0 && grep -q changed "$CAULDRON_DIR/Dockerfile" && [ ! -s "$STATE/calls" ]'

exit $failed
