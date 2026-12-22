#!/bin/bash
# run.sh PAPER_DIR JAR PLAN LOG    PAPER_DIR is a local Paper folder that has already run once.
set -e
paper=$(realpath "$1"); jar=$(realpath "$2"); plan=$(realpath "$3"); log=$(realpath -m "$4")
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/server/plugins" "$work/classes"
server=$paper/server.jar; [ -f "$server" ] || server=$paper/paper.jar
cp "$server" "$work/server/paper.jar"; cp "$paper/eula.txt" "$work/server/"
for d in libraries versions cache; do ln -s "$paper/$d" "$work/server/$d"; done
port=$((25700 + RANDOM % 200))
printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nwhite-list=true\nlevel-type=minecraft:flat\n' $port > "$work/server/server.properties"
cp=$(find "$paper/versions" "$paper/libraries" -name '*.jar' | tr '\n' ':')
javac -nowarn --release 25 -proc:none -encoding UTF-8 -d "$work/classes" -cp "$cp" "$here"/probe/*.java
cp "$here/paper-plugin.yml" "$work/classes/"
jar cf "$work/server/plugins/Lanes.jar" -C "$work/classes" .
cp "$jar" "$work/server/plugins/"; cp "$plan" "$work/server/plan.txt"
cd "$work/server" && java -Xmx3G -jar paper.jar --nogui < /dev/null > "$log" 2>&1
grep -oE 'PROBE \w+ +\w+ +n[0-9].*at250 [-0-9/]+' "$log"
