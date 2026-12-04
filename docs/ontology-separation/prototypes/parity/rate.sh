#!/bin/bash
# rate.sh <worktree> <label> <n> : n replays; per run: steps, race, misses, first-miss kinds
P=/private/tmp/claude-501/-Users-darylroberts-Desktop-Code-orc/83e2b300-64ff-4ff3-9908-1d8838a21f3a/scratchpad/parity
W=$1; L=$2; N=$3; cd $W
for k in $(seq 1 $N); do
  rm -rf $P/t1/misses
  PARITY_HOME=$P PARITY_MODE=replay PARITY_RECORDING=$P/t1/recording.edn PARITY_OUT=$P/t1/rate/$L-$k PARITY_SCENARIO=$P/scenario-t1.edn PARITY_EQUIV=$P/equiv.edn LLM_PROVIDER=openrouter OPENROUTER_API_KEY=replay-has-no-key \
    clojure -M:dev:test $P/driver.clj > $P/t1/rate/$L-$k.log 2>&1
  [ -d $P/t1/misses ] && mv $P/t1/misses $P/t1/rate/$L-$k-misses
  echo "$L $k: $(grep '^PARITY step' $P/t1/rate/$L-$k.log | awk '{print $4}' | tr '\n' ' ')| $(grep '^PARITY RACE' $P/t1/rate/$L-$k.log | cut -c1-60) | $(grep -o ':misses [0-9]*' $P/t1/rate/$L-$k.log | head -1) | kinds: $( [ -d $P/t1/rate/$L-$k-misses ] && python3 $P/classify_misses.py $P/t1/rate/$L-$k-misses || echo none)"
done
