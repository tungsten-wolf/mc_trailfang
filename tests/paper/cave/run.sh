#!/bin/bash
# run.sh PAPER_DIR JAR LOG_FILE [SCENE,SCENE...]    PAPER_DIR is a local Paper folder that has already run once.
set -e
paper=$(realpath "$1"); jar=$(realpath "$2"); log=$(realpath "$3"); scenes=${4:-all}
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/server/plugins"
server=$paper/server.jar; [ -f "$server" ] || server=$paper/paper.jar
cp=$(find "$paper/versions" "$paper/libraries" -name '*.jar' | tr '\n' ':')
javac -nowarn --release 25 -proc:none -encoding UTF-8 -d "$work/classes" -cp "$cp" "$here"/probe/*.java "$here/../raid/probe/Fake.java" 2>&1 | grep -A3 error || true
cp "$here/paper-plugin.yml" "$work/classes/"
cp "$server" "$work/server/paper.jar"; cp "$paper/eula.txt" "$work/server/"; cp "$jar" "$work/server/plugins/"
jar cf "$work/server/plugins/Probe.jar" -C "$work/classes" .
for d in libraries versions cache; do ln -s "$paper/$d" "$work/server/$d"; done
printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nwhite-list=true\nlevel-type=minecraft:flat\nspawn-monsters=false\nspawn-protection=0\nmax-players=200\nview-distance=5\nsimulation-distance=5\n' $((25700 + RANDOM % 200)) > "$work/server/server.properties"
(cd "$work/server" && java -Xmx3G -Dscenes="$scenes" $PROBE_OPTS -jar paper.jar --nogui < /dev/null > "$log" 2>&1)
grep -ohE 'PROBE .*' "$log" | cut -c1-260
grep -q 'PROBE done' "$log"
