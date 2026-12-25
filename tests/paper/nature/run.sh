#!/bin/bash
# run.sh PAPER_DIR OUT_FILE    PAPER_DIR is a local Paper folder that has already run once. Cuts the arena's piece of land out of the wilderness of seed 808182.
set -e
paper=$(realpath "$1"); out=$(realpath "$2")
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/server/plugins"
server=$paper/server.jar; [ -f "$server" ] || server=$paper/paper.jar
cp=$(find "$paper/versions" "$paper/libraries" -name '*.jar' | tr '\n' ':')
javac -nowarn --release 25 -proc:none -encoding UTF-8 -d "$work/classes" -cp "$cp" "$here"/probe/*.java
cp "$here/paper-plugin.yml" "$work/classes/"
cp "$server" "$work/server/paper.jar"; cp "$paper/eula.txt" "$work/server/"
jar cf "$work/server/plugins/Cut.jar" -C "$work/classes" .
for d in libraries versions cache; do ln -s "$paper/$d" "$work/server/$d"; done
printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nmax-players=1\nlevel-name=practice\nlevel-type=minecraft:flat\ngenerate-structures=false\n' $((25900 + RANDOM % 90)) > "$work/server/server.properties"
(cd "$work/server" && java -Xmx2G -jar paper.jar --nogui < /dev/null > log 2>&1) || true
grep -oh 'CUT done.*' "$work/server/log" || { grep -m5 -E 'ERROR|Exception' "$work/server/log"; exit 1; }
cp "$work/server/nature.dat.gz" "$out"
