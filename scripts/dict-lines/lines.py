"""Two stand-ins for enclavekb.cn/dicts/ and the GitHub copy, plus a control port the tests use to break them.

cn on 8765, github on 8766, control on 8770:
  /reset                       reinstall the App and put both lines back to normal
  /set?line=cn&catalog=hang&file=half&version=2026-12-28&updated=2026-12-28T10:00:00%2B08:00
  /log                         what was asked for, in order: "cn catalog", "github file"
  /installed                   the version in the dictionary file the App has saved, or "none"
"""
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import threading
from urllib.parse import parse_qsl, urlsplit

DEFAULT = {"catalog": "ok", "file": "ok", "version": "2026-10-31", "updated": "2026-10-31T10:00:00+08:00"}
# The sentence model never arrives: only where it is asked for matters.
GRAMMAR = {"version": "2026-11-18", "size": 1000000, "sha256": "0" * 64,
           "urls": {"cn": "http://localhost:8765/gram", "global": "http://localhost:8766/gram"}}
state, log = {}, []
lock = threading.Lock()


def dictionary(version):
    body = "".join(f"测试词{a}{b}\tce shi ci\t1\n" for a in "甲乙丙丁" for b in f"子丑寅{version[-1]}")
    return f'# made up\n---\nname: ext_alpha\nversion: "{version}"\nsort: by_weight\n...\n{body}'.encode()


def catalog(line):
    version, data = state[line]["version"], dictionary(state[line]["version"])
    sha = hashlib.sha256(data).hexdigest()
    return json.dumps({"schema": 2, "grammar": GRAMMAR, "updated": state[line]["updated"], "builtinUpdates": [], "dicts": [{
        "id": "alpha", "name": {"zh": "测试词库"}, "license": "own", "entries": 16, "size": len(data), "version": version,
        "sha256": sha, "url": f"ext_alpha.dict.yaml?v={sha[:8]}", "group": "common"}]}).encode()


class Quiet(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def answer(self, data, code=200, length=None, etag=None):
        self.send_response(code)
        self.send_header("Content-Length", str(length or len(data)))
        if etag:
            self.send_header("ETag", etag)
        self.end_headers()
        self.wfile.write(data)
        self.wfile.flush()

    def hang(self):
        """Say nothing more until the App gives up."""
        self.connection.settimeout(60)
        try:
            self.connection.recv(1)
        except OSError:
            pass
        self.close_connection = True


def line_handler(line):
    class Line(Quiet):
        def do_GET(self):
            if self.path == "/gram":
                with lock:
                    log.append(f"{line} model")
                return self.hang()
            kind = "catalog" if "catalog.json" in self.path else "file"
            with lock:
                log.append(f"{line} {kind}")
                mode = state[line][kind]
                data = catalog(line) if kind == "catalog" else dictionary(state[line]["version"])
            etag = '"' + hashlib.md5(data).hexdigest() + '"'
            if mode == "hang":
                self.hang()
            elif mode == "half":
                self.answer(data[: len(data) // 2], length=len(data))
                self.hang()
            elif mode == "damaged":
                self.answer(data.replace("甲".encode(), "乙".encode()))
            elif mode.isdigit():
                self.answer(b"no", int(mode))
            elif kind == "catalog" and self.headers.get("If-None-Match") == etag:
                self.send_response(304)
                self.end_headers()
            else:
                self.answer(data, etag=etag)
    return Line


def control_handler(reinstall, container):
    class Control(Quiet):
        def do_GET(self):
            parts = urlsplit(self.path)
            text = "ok"
            if parts.path == "/reset":
                reinstall()
                with lock:
                    log.clear()
                    state.update({"cn": dict(DEFAULT), "github": dict(DEFAULT)})
            elif parts.path == "/set":
                values = dict(parse_qsl(parts.query))
                with lock:
                    state[values.pop("line")].update(values)
            elif parts.path == "/clear":
                with lock:
                    log.clear()
            elif parts.path == "/log":
                with lock:
                    text = "\n".join(log)
            elif parts.path == "/installed":
                found = next(iter(Path(container()).rglob("ext_alpha.dict.yaml")), None)
                match = found and re.search(r'^version: "(.*)"$', found.read_text(), re.M)
                text = match.group(1) if match else "none"
            self.answer(text.encode())
    return Control


def serve(reinstall, container):
    state.update({"cn": dict(DEFAULT), "github": dict(DEFAULT)})
    for port, handler in ((8765, line_handler("cn")), (8766, line_handler("github")), (8770, control_handler(reinstall, container))):
        threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", port), handler).serve_forever, daemon=True).start()
