"""Read-only, loopback-only live GuardLab viewer. No world or console access."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Lock
from urllib.parse import parse_qs, urlsplit
import argparse
import gzip
import json
import re
import time
from replay import Round, TEMPLATE, archived, recording_label

ROOT = Path(__file__).resolve().parent / "runtime/plugins/GuardLab"
FUSE = Path(__file__).resolve().with_name("FUSE-3.35.8.html")
IMPACT = Path(__file__).resolve().with_name("IMPACT-3.35.9.html")
ESCAPE = Path(__file__).resolve().with_name("ESCAPE-3.35.10.html")
ROUTES = Path(__file__).resolve().with_name("ROUTES-3.35.13.html")
EDGES = Path(__file__).resolve().with_name("EDGES-3.35.12.html")
STEPS = Path(__file__).resolve().with_name("STEPS-3.35.11.html")
WILD = Path(__file__).resolve().with_name("HOUSE-3.35.7.html")
OWNER = Path(__file__).resolve().with_name("OWNER-1.9.html")
COMPARISON = Path(__file__).resolve().with_name("COMPARE-3.35.6.html")
FILE = re.compile(r"round-(\d{13})\.csv")


class Library:
    def __init__(self, base):
        self.base = base.resolve()
        self.current = None
        self.lock = Lock()
        self.playable = {}

    def has_track(self, key, path):
        # The public archive is immutable. A cancelled observation can have
        # an end event and a terrain map but no player to replay.
        if not archived(key):
            return True
        if key not in self.playable:
            with path.open("rb") as fp:
                self.playable[key] = any(b",sample,P," in line for line in fp)
        return self.playable[key]

    def load(self, stamp, start, known, previous=""):
        with self.lock:
            paths = {m[1]:p for p in self.base.glob("round-*.csv") if (m:=FILE.fullmatch(p.name))
                     and p.is_file() and not p.is_symlink() and p.resolve().parent==self.base
                     and self.has_track(m[1], p)}
            listed = [[k,recording_label(k)]
                      for k in sorted(paths,reverse=True)]
            result = {"rounds":listed}
            if not paths:
                return result
            if all(archived(k) for k in paths):
                result["archive"] = True
                if stamp!="live" and stamp not in paths:
                    return result
            key = max(paths) if stamp=="live" else stamp
            path = paths[key]
            if key!=previous:
                start,known = 0,""
            stat = path.stat()
            result.update(key=key, fresh=not archived(key) and time.time()-stat.st_mtime<3)
            terrain=path.with_suffix(".terrain")
            if terrain.is_symlink():
                raise ValueError("Unexpected terrain link")
            extra=terrain.stat().st_size if terrain.is_file() else 0
            revision=f"{stat.st_size}-{extra}"
            if (self.current is None or self.current.path!=path or self.current.offset>stat.st_size
                    or self.current.map_offset>extra):
                self.current = Round(path)
            rec = self.current
            if known==revision and rec.offset==stat.st_size and rec.map_offset==extra:
                return result
            rec.read()
            result["size"] = revision
            result["view"] = rec.payload(start if known and start<len(rec.tracks.get(0,[])) else 0)
            return result


def page(path):
    # Fixed, optional offline examples. The query is only
    # interpreted by its replay controls, never used as a file path.
    galleries = {
        "/routes": (ROUTES, "길찾기 비교", "문이 닫힐 때의 퇴로·점적석 우회·무리 분산"),
        "/edges": (EDGES, "대나무 통과 비교", "가는 줄기 옆의 겹침·이동 거리·점적석 탈출"),
        "/steps": (STEPS, "좁은 길과 발밑 비교", "점적석·대나무·밀림 복귀·발밑 채굴·발사기 연쇄 피해"),
        "/compare": (COMPARISON, "두 버전 비교", "격리 서버에서 측정한 13개 장면"),
        "/owner": (OWNER, "주인 관찰 예시", "두 늑대의 앉기 지시와 실제 자세"),
        "/house": (WILD, "야생집 관찰", "주인 동행과 평판에 따른 경비 반응"),
        "/tnt": (FUSE, "TNT 반입 비교", "발사기 TNT와 가려진 공격의 평판 변화"),
        "/impact": (IMPACT, "폭발 피해 비교", "엔드 수정과 TNT 폭발 전후의 평판 변화"),
        "/escape": (ESCAPE, "경비 늑대 회피 비교", "같은 폭발 전후의 이동과 남은 체력"),
    }
    if path=="/":
        body=TEMPLATE.read_text(encoding="utf8").replace("__DATA__","null")
        link="".join(f'<a href="{url}" target="_blank" rel="noopener" title="{tip}">{label} ↗</a>'
                     for url,(file,label,tip) in galleries.items() if file.is_file() and not file.is_symlink())
    elif path in galleries:
        file=galleries[path][0]
        if not file.is_file() or file.is_symlink():
            return None
        body=file.read_text(encoding="utf8")
        link='<a href="/" target="_blank" rel="noopener">실시간 관측실 ↗</a>'
    else:
        return None
    link=link.replace("<a ", '<a style="color:var(--mint);font-size:13px" ')
    return body.replace('<a id="scene"',link+'<a id="scene"',1)


class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def do_GET(self):
        host = "127.0.0.1:"+str(self.server.server_port)
        if self.headers.get("Host")!=host or self.headers.get("Origin","http://"+host)!="http://"+host:
            return self.send_error(403)
        req = urlsplit(self.path)
        if req.path!="/view":
            body=page(req.path)
            if body is None:
                return self.send_error(404)
            data=body.encode()
            content_type = "text/html; charset=utf-8"
        else:
            try:
                args = parse_qs(req.query,max_num_fields=5)
                key = args.get("round",["live"])[0]
                start = int(args.get("start",["0"])[0])
                known = args.get("size",[""])[0]
                if start<0 or not re.fullmatch(r"(?:live|\d{13})",key):
                    return self.send_error(400)
                reply = self.server.library.load(key,start,known,args.get("known",[""])[0])
                data = json.dumps(reply,separators=(",",":"),allow_nan=False).encode()
            except (KeyError,ValueError,OSError):
                return self.send_error(404)
            content_type = "application/json"
        self.send_response(200)
        self.send_header("Content-Type",content_type)
        self.send_header("Cache-Control","no-store")
        self.send_header("X-Content-Type-Options","nosniff")
        self.send_header("Referrer-Policy","no-referrer")
        self.send_header("Content-Security-Policy","default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src data:; frame-ancestors 'none'; base-uri 'none'")
        if len(data)>1800 and "gzip" in self.headers.get("Accept-Encoding",""):
            data = gzip.compress(data,compresslevel=3)
            self.send_header("Content-Encoding","gzip")
        self.send_header("Content-Length",str(len(data)))
        self.end_headers()
        try:
            self.wfile.write(data)
        except ConnectionError:
            pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port",type=int,default=18765)
    parser.add_argument("--folder",type=Path,default=ROOT)
    args = parser.parse_args()
    with ThreadingHTTPServer(("127.0.0.1",args.port),Handler) as server:
        server.library = Library(args.folder)
        print(f"GuardLab viewer http://127.0.0.1:{server.server_port}",flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
