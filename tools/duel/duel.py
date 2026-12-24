#!/usr/bin/env python3
"""Install and run a single-player Paper practice server and read-only local viewer."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import urllib.request

HERE = Path(__file__).resolve().parent
HOME = HERE / "runtime"
HOST = "127.0.0.1"
PAPER = "paper-26.4-64.jar"
PAPER_SIZE = 55684716
PAPER_SHA = "0836f9303b8a4e5b251c6029965f81447105d6123247a9e53ed9c212a47a6bea"
URL = f"https://fill-data.papermc.io/v1/objects/{PAPER_SHA}/{PAPER}"
AGENT = "TrailFang-Duel/3.49.5 (https://github.com/tungsten-wolf/mc_trailfang)"
EULA = "https://www.minecraft.net/en-us/eula"
MARK = ".trailfang-duel.json"
TF = "TrailFang-3.49.5.jar"
JARS = {
    TF: "e9b556e6c6a51396c63e7d676784fcb61467c5a1c5a6bbd46b8ad2dcbd863d83",
    "GuardLab-1.10.0.jar": "ac6078087c9eb730824c4783a9393adf6ceca9b62f1bc05dc0430fd211b67c47",
}
FIXED = {
    "server-ip": HOST, "max-players": "1", "level-name": "practice",
    "enable-rcon": "false", "enable-query": "false", "management-server-enabled": "false",
    "white-list": "false", "enforce-whitelist": "false",
}


def port(value):
    n = int(value)
    if not 1 <= n <= 65535:
        raise ValueError("invalid TCP port")
    return n


def check(path, expected):
    if not path.is_file() or path.is_symlink():
        raise ValueError(f"파일이 없거나 링크입니다. {path}")
    with path.open("rb") as stream:
        sha = hashlib.file_digest(stream, "sha256").hexdigest()
    if sha != expected:
        raise ValueError(f"SHA-256 불일치. 실행을 중단합니다. {path.name}")


def paper(target, local):
    if local:
        shutil.copyfile(local, target)
    else:
        print(f"PaperMC에서 {PAPER} 다운로드 중…", flush=True)
        request = urllib.request.Request(URL, headers={"User-Agent": AGENT})
        with urllib.request.urlopen(request, timeout=60) as response, target.open("xb") as out:
            while data := response.read(256 * 1024):
                if out.tell() + len(data) > PAPER_SIZE:
                    raise ValueError("Paper 다운로드 크기 초과")
                out.write(data)
    check(target, PAPER_SHA)


def properties(number, offline):
    auth = "false" if offline else "true"
    return {
        **FIXED, "server-port": str(port(number)), "online-mode": auth, "enforce-secure-profile": auth,
        "gamemode": "survival", "difficulty": "normal", "spawn-protection": "0",
        "view-distance": "7", "simulation-distance": "6", "generate-structures": "false",
        "level-type": "minecraft:flat", "log-ips": "false",
        "generator-settings": json.dumps({
            "biome": "minecraft:plains",
            "layers": [{"block": "minecraft:" + block, "height": height}
                       for block, height in (("bedrock", 1), ("dirt", 2), ("grass_block", 1))],
        }, separators=(",", ":")),
    }


def installed(name):
    return name if name == TF else "GuardLab.jar"


def setup(home, local=None, number=25565, offline=False):
    if home.exists() or home.is_symlink():
        raise ValueError(f"기존 폴더는 덮어쓰지 않습니다. 새 경로를 선택하세요. {home}")
    home.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".duel-", dir=home.parent) as tmp:
        stage = Path(tmp) / "server"
        plugins = stage / "plugins"
        (plugins / "GuardLab").mkdir(parents=True)
        (stage / ".gitignore").write_text("*\n", encoding="ascii")
        (plugins / "GuardLab/wild.enabled").touch()
        (plugins / "GuardLab/arena.new").touch()
        for name, sha in JARS.items():
            source = HERE / "plugins" / name
            if name == TF and not source.is_file() and HERE.name == "duel" and HERE.parent.name == "tools":
                source = HERE.parent.parent / "releases" / name
            dest = plugins / installed(name)
            shutil.copyfile(source, dest)
            check(dest, sha)
        config = properties(number, offline)
        (stage / "server.properties").write_text(
            "".join(f"{k}={v}\n" for k, v in config.items()), encoding="ascii")
        (stage / "eula.txt").write_text(f"# {EULA}\neula=false\n", encoding="ascii")
        (stage / MARK).write_text(json.dumps({"port": number, "offline": offline}), encoding="ascii")
        paper(stage / "server.jar", local)
        stage.rename(home)
    print(f"설치 완료 · {home}\nMinecraft 서버 이용 약관을 읽어 주세요. {EULA}", flush=True)


def settings(home):
    if home.is_symlink() or not (home / MARK).is_file():
        raise ValueError("이 도구가 만든 대련 서버 폴더가 아닙니다.")
    info = json.loads((home / MARK).read_text(encoding="ascii"))
    if not isinstance(info, dict) or type(info.get("port")) is not int or type(info.get("offline")) is not bool:
        raise ValueError("설치 정보 오류")
    return info


def validate(home):
    info = settings(home)
    expected = properties(info["port"], info["offline"])
    # Accept the plain ASCII keys emitted by setup and Paper. Reject escaped or
    # duplicate keys and continued lines rather than guessing Java's interpretation.
    actual = {}
    for line in (home / "server.properties").read_text(encoding="latin1").split("\n"):
        if not line.strip() or line.startswith(("#", "!")):
            continue
        key, sep, value = line.partition("=")
        if (not sep or not re.fullmatch(r"[\w.-]+", key, re.ASCII) or key in actual
                or value.endswith("\\") or "\r" in value):
            raise ValueError(f"server.properties 형식 오류 · {key[:40]}")
        actual[key] = value
    for key in (*FIXED, "server-port", "online-mode", "enforce-secure-profile"):
        if actual.get(key) != expected[key]:
            raise ValueError(f"대련 전용 설정이 바뀌었습니다. {key}={expected[key]} 확인 필요")
    check(home / "server.jar", PAPER_SHA)
    for name, sha in JARS.items():
        check(home / "plugins" / installed(name), sha)
    return info


def consent(home):
    path = home / "eula.txt"
    if "eula=true" in path.read_text(encoding="utf-8-sig").splitlines():
        return
    print(f"Minecraft EULA를 읽고 동의하는 경우에만 진행하세요. {EULA}")
    try:
        answer = input("동의하고 서버를 시작하려면 YES 입력 > ") if sys.stdin.isatty() else ""
    except EOFError:
        answer = ""
    if answer.strip() != "YES":
        raise ValueError(f"서버를 시작하지 않았습니다. 동의한다면 {path} 에서 eula=true로 변경해 주세요.")
    path.write_text(f"# {EULA}\neula=true\n", encoding="ascii")


def console(commands):
    try:
        for line in sys.stdin:
            if re.fullmatch(r"stop|guard test|list|save-all(?: flush)?|(?:de)?op [A-Za-z0-9_]{1,16}", line.strip()):
                commands.put(line.strip())
            else:
                print("사용 가능 · list, op 이름, deop 이름, guard test, save-all flush, stop", flush=True)
    except OSError:
        pass


def run(home, viewer_port):
    from viewer import Handler, Library, ThreadingHTTPServer
    info = validate(home)
    if info["offline"]:
        print("로컬 인증 꺼짐 · 이 PC의 다른 프로그램이 임의의 닉네임으로 접속할 수 있습니다.")
    if not shutil.which("java"):
        raise ValueError("Java 25가 필요합니다.")
    with ThreadingHTTPServer((HOST, viewer_port), Handler) as http:
        if info["port"] == viewer_port:
            raise ValueError("서버와 관측실 포트를 다르게 지정하세요.")
        with socket.socket() as probe:
            probe.bind((HOST, info["port"]))
        consent(home)
        http.library = Library(home / "plugins/GuardLab")
        threading.Thread(target=http.serve_forever, daemon=True).start()
        print(f"접속 주소 {HOST}:{info['port']} · 관측실 http://{HOST}:{viewer_port}/?pov=1", flush=True)
        print("첫 실행은 다운로드와 월드 준비가 끝날 때까지 기다려 주세요. 종료하려면 stop 입력", flush=True)
        commands = queue.Queue()
        if sys.stdin.isatty():
            threading.Thread(target=console, args=(commands,), daemon=True).start()
        opts = ({"creationflags": subprocess.CREATE_NEW_PROCESS_GROUP} if os.name == "nt"
                else {"start_new_session": True})
        cmd = ["java", "-Xms512M", "-Xmx3G", "-jar", "server.jar", "nogui"]
        flags = {"stop": home / "stop.flag", "guard test": home / "test.flag"}
        for flag in flags.values():
            flag.unlink(missing_ok=True)
        with subprocess.Popen(cmd, cwd=home, stdin=subprocess.PIPE, **opts) as proc:
            try:
                while proc.poll() is None:
                    try:
                        command = commands.get(timeout=0.3)
                    except queue.Empty:
                        command = ""
                    for key, flag in flags.items():
                        if flag.is_file():
                            flag.unlink()
                            command = key
                            break
                    if command == "stop":
                        break
                    if command:
                        proc.stdin.write((command + "\n").encode("ascii"))
                        proc.stdin.flush()
            except (KeyboardInterrupt, BrokenPipeError):
                pass
            finally:
                if proc.poll() is None:
                    print("월드 저장 후 종료 중…", flush=True)
                    try:
                        proc.stdin.write(b"stop\n")
                        proc.stdin.flush()
                    except BrokenPipeError:
                        pass
                code = proc.wait()
                http.shutdown()
    return code


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    for action in ("setup", "start", "stop", "test", "check"):
        item = sub.add_parser(action)
        item.add_argument("--home", type=Path, default=HOME)
        if action in ("setup", "start"):
            item.add_argument("--port", type=port)
            item.add_argument("--paper", type=Path, help=f"use a local copy of {PAPER}")
            item.add_argument("--offline", action="store_true", help="allow unauthenticated local players at setup")
        if action == "start":
            item.add_argument("--viewer-port", type=port, default=18765)
    args = parser.parse_args()
    home = args.home.absolute()
    if args.action in ("setup", "start"):
        if args.action == "setup" or not home.exists():
            setup(home, args.paper, args.port or 25565, args.offline)
        elif args.paper or args.port or args.offline:
            parser.error("--paper, --port, --offline are first-install options. Run start without them.")
        if args.action == "start":
            return run(home, args.viewer_port)
    elif args.action == "check":
        info = validate(home)
        print(f"설정과 파일 검증 완료 · {HOST}:{info['port']} · 인증 {'꺼짐' if info['offline'] else '켜짐'}")
    else:
        settings(home)
        (home / (args.action + ".flag")).touch()
        print("실행 중인 대련 서버에 요청을 남겼습니다. 서버 창에서 결과를 확인하세요.")


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, OSError) as e:
        sys.exit(f"GuardLab · {e}")
