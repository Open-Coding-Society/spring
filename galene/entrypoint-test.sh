#!/bin/sh
# Checks what galene/entrypoint.sh writes, with a stand-in for the galene binary: no ingest group unless
# GALENE_INGEST_GROUP is set, the group H.264 needs when it is, and a refusal for a name that isn't plain.
# Run from the repo: sh galene/entrypoint-test.sh
set -eu

here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
key=$(printf 'k%.0s' $(seq 1 43))
failures=0

# Runs the entrypoint in its own folder with the given extra settings; fails when the entrypoint does.
run() {
    dir="$work/$1"
    mkdir -p "$dir"
    printf '#!/bin/sh\nexit 0\n' > "$dir/galene"
    chmod +x "$dir/galene"
    shift
    env -i PATH="$PATH" GALENE_DIR="$dir" GALENE_KEY="$key" GALENE_URL=https://galene.example.test \
        GALENE_TURN=192.0.2.1:1194 "$@" sh "$here/entrypoint.sh" > "$dir/out.txt" 2>&1
}

check() {
    if eval "$2"; then
        echo "ok   $1"
    else
        echo "FAIL $1"
        failures=$((failures + 1))
    fi
}

run unset
check "no ingest group when GALENE_INGEST_GROUP is unset" '[ -f "$work/unset/groups/ocs.json" ] && [ ! -d "$work/unset/groups/ocs" ]'

run empty GALENE_INGEST_GROUP=
check "no ingest group when GALENE_INGEST_GROUP is empty" '[ -f "$work/empty/groups/ocs.json" ] && [ ! -d "$work/empty/groups/ocs" ]'

run set GALENE_INGEST_GROUP=ocs-ingest
check "the ingest group is ocs/ocs-ingest" '[ -f "$work/set/groups/ocs/ocs-ingest.json" ]'
check "it accepts H.264" 'grep -q "\"h264\"" "$work/set/groups/ocs/ocs-ingest.json"'
check "it takes the same key" 'grep -q "\"k\": \"$key\"" "$work/set/groups/ocs/ocs-ingest.json"'
check "the main group keeps its codecs" '! grep -q "codecs" "$work/set/groups/ocs.json"'

if run bad GALENE_INGEST_GROUP='../etc'; then
    check "a name that isn't plain is refused" 'false'
else
    check "a name that isn't plain is refused" '[ ! -e "$work/bad/groups/ocs" ] && grep -q "GALENE_INGEST_GROUP" "$work/bad/out.txt"'
fi

[ "$failures" -eq 0 ] || exit 1
