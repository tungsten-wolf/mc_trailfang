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
import urllib.error
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
HOME = HERE / "runtime"
HOST = "127.0.0.1"
PAPER = "paper-26.4-64.jar"
PAPER_SIZE = 55684716
PAPER_SHA = "0836f9303b8a4e5b251c6029965f81447105d6123247a9e53ed9c212a47a6bea"
URL = f"https://fill-data.papermc.io/v1/objects/{PAPER_SHA}/{PAPER}"
AGENT = "TrailFang-Duel/3.100.0 (https://github.com/tungsten-wolf/mc_trailfang)"
EULA = "https://www.minecraft.net/en-us/eula"
MARK = ".trailfang-duel.json"
SOURCE = "https://raw.githubusercontent.com/tungsten-wolf/mc_trailfang/main/"
LIMIT = 32 * 1024 * 1024
TF = "TrailFang-3.100.0.jar"
JARS = {
    TF: "b774b4b6072548cd29a5962b780177a105c15b274b28a83c98ca04daf3cf2297",
    "GuardLab-1.18.0.jar": "096810e40bc0ac3b9694d27d0c4f961336e9e70ea1941840b41029a396f4a7c1",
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
    return "GuardLab.jar" if name.startswith("GuardLab") else name


def current(info):
    """The TrailFang file of this server. A server that was never updated has the one it was set up with."""
    pin = info.get("trailfang", {"name": TF, "sha256": JARS[TF]})
    if (not isinstance(pin, dict) or not re.fullmatch(r"TrailFang-[0-9][0-9A-Za-z.-]*\.jar", str(pin.get("name")))
            or not re.fullmatch(r"[0-9a-f]{64}", str(pin.get("sha256")))):
        raise ValueError("설치 정보 오류")
    return pin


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
        if name != TF:
            check(home / "plugins" / installed(name), sha)
    check_trailfang(home, current(info))
    return info


def trailfangs(home):
    return sorted(p for p in (home / "plugins").iterdir() if re.fullmatch(r"TrailFang.*\.jar", p.name, re.IGNORECASE))


def check_trailfang(home, pin):
    check(home / "plugins" / pin["name"], pin["sha256"])
    others = [p.name for p in trailfangs(home) if p.name != pin["name"]]
    if others:
        raise ValueError(f"TrailFang이 두 개 이상 들어 있습니다. 쓰지 않는 파일을 plugins 밖으로 옮겨 주세요. {', '.join(others)}")


def fetch(name, limit):
    request = urllib.request.Request(SOURCE + name, headers={"User-Agent": AGENT})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            data = response.read(limit + 1)
    except urllib.error.HTTPError as e:
        raise ValueError(f"저장소에서 받지 못했습니다. {name} ({e.code})") from e
    if len(data) > limit:
        raise ValueError(f"다운로드 크기 초과 · {name}")
    return data


def described(path):
    """The version that a TrailFang file says it is."""
    try:
        with zipfile.ZipFile(path) as jar:
            text = jar.read("paper-plugin.yml").decode("utf8")
    except (KeyError, zipfile.BadZipFile, UnicodeDecodeError) as e:
        raise ValueError(f"TrailFang JAR이 아닙니다. {path.name}") from e
    fields = dict(re.findall(r"^(name|version):\s*['\"]?([^'\"\s]+)", text, re.MULTILINE))
    if fields.get("name") != "TrailFang" or not re.fullmatch(r"[0-9][0-9A-Za-z.-]*", fields.get("version", "")):
        raise ValueError(f"TrailFang JAR이 아닙니다. {path.name}")
    return fields["version"]


def obtain(wanted, folder):
    """Put the wanted TrailFang into a folder of its own and say what it is."""
    if wanted and wanted.lower().endswith(".jar"):
        source, new = Path(wanted), folder / "new.jar"
        if not source.is_file():
            raise ValueError(f"파일이 없습니다. {source}")
        shutil.copyfile(source, new)
        listed = source.with_name(source.name + ".sha256")
        expected = listed.read_text(encoding="ascii") if listed.is_file() else None
        version = described(new)
    else:
        if not wanted:
            text = fetch("src/main/resources/paper-plugin.yml", 64 * 1024).decode("utf8")
            found = re.search(r"^version:\s*['\"]?([^'\"\s]+)", text, re.MULTILINE)
            wanted = found[1] if found else ""
        if not re.fullmatch(r"[0-9]+(\.[0-9]+)+", wanted):
            raise ValueError("버전은 3.57.0 처럼 적어 주세요. 내려받은 파일을 쓰려면 .jar 경로를 적으면 됩니다.")
        print(f"저장소에서 TrailFang {wanted} 다운로드 중…", flush=True)
        name, new = f"releases/TrailFang-{wanted}.jar", folder / "new.jar"
        expected = fetch(name + ".sha256", 1024).decode("ascii", "replace")
        new.write_bytes(fetch(name, LIMIT))
        version = described(new)
        if version != wanted:
            raise ValueError(f"파일 안의 버전이 다릅니다. {version}")
    sha = hashlib.sha256(new.read_bytes()).hexdigest()
    if expected is not None and expected.split()[:1] != [sha]:
        raise ValueError("SHA-256 불일치. 바꾸지 않았습니다.")
    return new, {"name": f"TrailFang-{version}.jar", "sha256": sha}


def stopped(info):
    with socket.socket() as probe:
        try:
            probe.bind((HOST, info["port"]))
        except OSError as e:
            raise ValueError("서버가 켜져 있습니다. 서버 창에 stop을 입력하고 저장이 끝난 뒤 다시 실행하세요.") from e


def mark(home, info):
    part = home / (MARK + ".tmp")
    part.write_text(json.dumps(info), encoding="ascii")
    part.replace(home / MARK)


def present(home, info):
    """The same as current. A server from an older kit does not say, but it has only one such file."""
    if "trailfang" not in info:
        jars = trailfangs(home)
        if len(jars) == 1 and not jars[0].is_symlink():
            name = f"TrailFang-{described(jars[0])}.jar"
            if jars[0].name == name:
                return {"name": name, "sha256": hashlib.sha256(jars[0].read_bytes()).hexdigest()}
    pin = current(info)
    check_trailfang(home, pin)
    return pin


def switch(home, info, old, new, pin):
    """Swap the TrailFang file. Everything of the old version stays in a backup, and a failure puts it back."""
    plugins = home / "plugins"
    version = old["name"].removeprefix("TrailFang-").removesuffix(".jar")
    backup, n = home / "backups" / version, 1
    while backup.exists() or backup.is_symlink():
        n += 1
        backup = home / "backups" / f"{version}-{n}"
    backup.mkdir(parents=True)
    data = plugins / "TrailFang"
    if data.is_dir() and not data.is_symlink():
        shutil.copytree(data, backup / "TrailFang", symlinks=True)
    moved = []
    try:
        for jar in trailfangs(home):
            jar.replace(backup / jar.name)
            moved.append(jar)
        shutil.copyfile(new, plugins / pin["name"])
        check(plugins / pin["name"], pin["sha256"])
        mark(home, {**info, "trailfang": pin, "previous": {**old, "folder": backup.name}})
    except BaseException:
        if moved:
            (plugins / pin["name"]).unlink(missing_ok=True)
        for jar in moved:
            (backup / jar.name).replace(jar)
        raise
    return version, backup


def refresh(home):
    """GuardLab comes with this kit, not from a download. Bring a server from an older kit up to it."""
    for name, sha in JARS.items():
        source, dest = HERE / "plugins" / name, home / "plugins" / installed(name)
        if name == TF or not source.is_file() or not dest.is_file():
            continue
        old = hashlib.sha256(dest.read_bytes()).hexdigest()
        if old == sha:
            continue
        check(source, sha)
        (home / "backups").mkdir(exist_ok=True)
        shutil.copyfile(dest, home / "backups" / f"GuardLab-{old[:12]}.jar")
        part = dest.with_name(dest.name + ".new")
        shutil.copyfile(source, part)
        part.replace(dest)
        print(f"대련 도구를 {name.removesuffix('.jar')} (으)로 바꿨습니다.")


def update(home, wanted):
    info = settings(home)
    stopped(info)
    refresh(home)
    old = present(home, info)
    with tempfile.TemporaryDirectory(prefix=".update-", dir=home) as temp:
        new, pin = obtain(wanted, Path(temp))
        if pin["sha256"] == old["sha256"]:
            print(f"이미 {old['name']} 입니다. 바꾼 것이 없습니다.")
            return
        before, backup = switch(home, info, old, new, pin)
    print(f"TrailFang {before} 을(를) {pin['name'].removeprefix('TrailFang-').removesuffix('.jar')} (으)로 바꿨습니다.\n"
          f"이전 파일과 설정 · {backup}\n되돌리려면 rollback 을 실행하세요. 서버는 start로 켭니다.")


def rollback(home):
    info = settings(home)
    stopped(info)
    last = info.get("previous")
    if not isinstance(last, dict) or not re.fullmatch(r"[0-9A-Za-z.-]+", str(last.get("folder"))) or ".." in last["folder"]:
        raise ValueError("되돌릴 이전 버전이 없습니다.")
    pin = {"name": last.get("name"), "sha256": last.get("sha256")}
    current({"trailfang": pin})
    source = home / "backups" / last["folder"] / pin["name"]
    check(source, pin["sha256"])
    before, backup = switch(home, info, present(home, info), source, pin)
    print(f"TrailFang {before} 에서 {pin['name']} (으)로 되돌렸습니다. 설정과 늑대 기록은 지금 것을 그대로 씁니다.\n"
          f"예전 설정은 {source.parent}, 방금까지 쓰던 파일은 {backup} 에 있습니다.")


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
    for action in ("setup", "start", "stop", "test", "check", "update", "rollback"):
        item = sub.add_parser(action)
        item.add_argument("--home", type=Path, default=HOME)
        if action == "update":
            item.add_argument("version", nargs="?", help="a version such as 3.57.0 or a TrailFang JAR; the newest one by default")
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
    elif args.action == "update":
        update(home, args.version)
    elif args.action == "rollback":
        rollback(home)
    elif args.action == "check":
        info = validate(home)
        print(f"{current(info)['name']} · 설정과 파일 검증 완료 · {HOST}:{info['port']} · 인증 {'꺼짐' if info['offline'] else '켜짐'}")
    else:
        settings(home)
        (home / (args.action + ".flag")).touch()
        print("실행 중인 대련 서버에 요청을 남겼습니다. 서버 창에서 결과를 확인하세요.")


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, OSError) as e:
        sys.exit(f"GuardLab · {e}")
