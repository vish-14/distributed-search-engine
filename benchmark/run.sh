#!/usr/bin/env bash
# Runs every benchmark in the README, one after another, and prints the results.
# "./benchmark/run.sh latency" repeats only the latency part on existing indexes.
# Needs data/simplewiki.tsv and data/scifact (see README) and ./gradlew :benchmark:installJars.
set -euo pipefail
cd "$(dirname "$0")/.."
java="${JAVA:-java}"
bench() { "$java" -Xmx768m "${flags[@]}" -cp 'benchmark/build/jars/*' dse.bench.Main "$@" 2>&1 | grep -vE 'lucene\.|^INFO|^WARNING: Java vector'; }
flags=()

if [ "${1:-all}" = all ]; then
rm -rf data/index data/index-lucene
echo '## Queries';              bench queries data/simplewiki.tsv data/queries.tsv
echo '## Build, this engine';   bench build data/simplewiki.tsv data/index
echo '## Build, Lucene';        bench build-lucene data/simplewiki.tsv data/index-lucene
fi

# One run varies by about 30% on a laptop. Alternate the variants and report the median run.
for round in 1 2 3; do
  echo "## Latency, round $round"
  flags=();                       bench latency data/index data/queries.tsv
  bench latency-lucene data/index-lucene data/queries.tsv
  flags=(-Ddse.exhaustive=true);  echo 'Without MaxScore';      bench latency data/index data/queries.tsv
  flags=(-Ddse.noSkips=true);     echo 'Without skip pointers'; bench latency data/index data/queries.tsv
done

echo '## Rare word AND "the"'
flags=(); bench rare-queries data/index data/queries.tsv data/rare.tsv
for round in 1 2 3; do
  flags=();                   echo 'With skip pointers';    bench latency data/index data/rare.tsv
  flags=(-Ddse.noSkips=true); echo 'Without skip pointers'; bench latency data/index data/rare.tsv
done
flags=()
[ "${1:-all}" = all ] || exit 0
echo '## Query cache';          bench cache data/index data/queries.tsv
echo '## SciFact';              bench scifact data/scifact
