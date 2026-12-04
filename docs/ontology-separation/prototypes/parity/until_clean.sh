#!/bin/bash
# until_clean.sh <worktree> <mode> <out-prefix> <max-tries> [scenario]
# Runs the driver until a run has no checkpointed-researcher race and no miss
# (replay) or no live call (extend). Every try's log and observations are kept.
P=/private/tmp/claude-501/-Users-darylroberts-Desktop-Code-orc/83e2b300-64ff-4ff3-9908-1d8838a21f3a/scratchpad/parity
W=$1; MODE=$2; OUT=$3; MAX=$4; SC=${5:-$P/scenario-t1.edn}; REC=${REC:-$P/t1/recording.edn}
KEY=${OPENROUTER_API_KEY}; [ "$MODE" = replay ] && KEY=replay-has-no-key
cd "$W" || exit 2
for k in $(seq 1 $MAX); do
  rm -rf $(dirname $REC)/misses
  PARITY_HOME=$P PARITY_MODE=$MODE PARITY_RECORDING=$REC PARITY_OUT=$OUT-try$k PARITY_SCENARIO=$SC PARITY_EQUIV=$EQUIV PARITY_SYNC_ENRICHMENT=$SYNC LLM_PROVIDER=openrouter OPENROUTER_API_KEY=$KEY \
    clojure -M:dev:test $P/driver.clj > $OUT-try$k.log 2>&1
  [ -d $(dirname $REC)/misses ] && mv $(dirname $REC)/misses $OUT-try$k-misses
  steps=$(grep '^PARITY step' $OUT-try$k.log | awk '{print $3, $4}' | tr '\n' ' ')
  race=$(grep '^PARITY RACE' $OUT-try$k.log | cut -c1-220)
  misses=$(grep -o ':misses [0-9]*' $OUT-try$k.log | head -1); live=$(grep -o ':live-calls [0-9]*' $OUT-try$k.log | head -1)
  echo "try $k: $steps| $race | $misses $live"
  if echo "$race" | grep -q "RACE false"; then
    if [ "$MODE" = replay ] && echo "$misses" | grep -q ":misses 0"; then echo "CLEAN $OUT-try$k"; exit 0; fi
    if [ "$MODE" = extend ] && echo "$live" | grep -q ":live-calls 0"; then echo "CLEAN $OUT-try$k"; exit 0; fi
  fi
done
echo "NO CLEAN RUN in $MAX tries"; exit 1
