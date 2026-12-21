#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
unset ORC_REPLAY_STORAGE
local_adapter=
case "${1:-workflows}" in
  workflows) probe="$PWD/development/bench/upgrade_replay.clj" ;;
  files)
    probe="$PWD/development/bench/upgrade_replay.clj"
    export ORC_REPLAY_STORAGE=files
    local_adapter="\"$PWD/components/file-store-local/src\""
    ;;
  history) probe="$PWD/development/bench/trace_history.clj" ;;
  *) echo "Expected workflows, files or history" >&2; exit 2 ;;
esac
scratch=$(mktemp -d)
echo "Rehearsal directory $scratch"
deps=$(cat <<EDN
{:paths [${local_adapter}] :deps {obneyai/orc-service {:git/url "https://github.com/ObneyAI/orc.git" :git/sha "7baf0371a23a6671da52ec6f490fcfae152b0144" :deps/root "projects/orc-service"}
  cat/schema-util {:git/url "https://github.com/ObneyAI/grain.git" :git/sha "dfb3c6aea1190f91b045a74ae49c228cb6dbe852" :deps/root "components/schema-util"}
  obneyai/grain-core-v2 {:git/url "https://github.com/ObneyAI/grain.git" :git/sha "dfb3c6aea1190f91b045a74ae49c228cb6dbe852" :deps/root "projects/grain-core-v2"}
  obneyai/grain-control-plane {:git/url "https://github.com/ObneyAI/grain.git" :git/sha "dfb3c6aea1190f91b045a74ae49c228cb6dbe852" :deps/root "projects/grain-control-plane"}
  obneyai/grain-event-store-sqlite-v3 {:git/url "https://github.com/ObneyAI/grain.git" :git/sha "dfb3c6aea1190f91b045a74ae49c228cb6dbe852" :deps/root "projects/grain-event-store-sqlite-v3"}
  obneyai/grain-event-store-postgres-v3 {:git/url "https://github.com/ObneyAI/grain.git" :git/sha "dfb3c6aea1190f91b045a74ae49c228cb6dbe852" :deps/root "projects/grain-event-store-postgres-v3"}}}
EDN
)
legacy() (
  cd "$scratch"
  CLJ_CACHE="$scratch" clojure -Sdeps "$deps" -J--add-opens=java.base/java.nio=ALL-UNNAMED \
    -J--add-opens=java.base/sun.nio.ch=ALL-UNNAMED -M "$probe" "$1" "$scratch/store"
)
legacy write
clojure -M:dev:test "$probe" upgrade "$scratch/store"
legacy rollback
