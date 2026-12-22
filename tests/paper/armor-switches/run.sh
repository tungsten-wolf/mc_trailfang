#!/bin/bash
# run.sh PAPER_DIR JAR LOG_DIR    PAPER_DIR is a local Paper folder that has already run once.
set -e
paper=$(realpath "$1"); jar=$(realpath "$2"); mkdir -p "$3"; logs=$(realpath "$3")
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes"
server=$paper/server.jar; [ -f "$server" ] || server=$paper/paper.jar
cp=$(find "$paper/versions" "$paper/libraries" -name '*.jar' | tr '\n' ':')
javac -nowarn --release 25 -proc:none -encoding UTF-8 -d "$work/classes" -cp "$cp" "$here"/probe/*.java
cp "$here/paper-plugin.yml" "$work/classes/"
port=$((25700 + RANDOM % 200))
prepare() { # NAME PORT
    mkdir -p "$work/$1/plugins/TrailFang"; cp "$server" "$work/$1/paper.jar"; cp "$paper/eula.txt" "$jar" "$work/$1/"; mv "$work/$1/$(basename "$jar")" "$work/$1/plugins/"
    for d in libraries versions cache; do ln -s "$paper/$d" "$work/$1/$d"; done
    printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nwhite-list=true\nlevel-type=minecraft:flat\n' "$2" > "$work/$1/server.properties"
    jar cf "$work/$1/plugins/SwitchProbe.jar" -C "$work/classes" .
}
stage() { # NAME STAGE CUSTOM_ENCHANTMENTS
    unzip -p "$jar" config.yml | sed "s/custom-enchantments-enabled: .*/custom-enchantments-enabled: $3/" > "$work/$1/plugins/TrailFang/config.yml"
    (cd "$work/$1" && STAGE=$2 java -Xmx2G -jar paper.jar --nogui < /dev/null > "$logs/stage$2.log" 2>&1)
}
prepare restart $port; prepare live $((port + 1))
(stage restart 1 true && stage restart 2 false) & a=$!
stage live 3 true & b=$!
wait $a; wait $b
grep -ahoE 'PROBE (ok|FAIL|done).*' "$logs"/stage[123].log | cut -c1-200
! grep -aqE 'PROBE FAIL' "$logs"/stage[123].log
