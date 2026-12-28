"""A pretend OpenAI-compatible service on this machine. Fixed answers, no key, nothing leaves the computer."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
import time

ANSWERS = {"机场": "国内航班建议提前两小时。", "高铁": "大约四个半小时。", "爬山": "好呀，周六上午可以。", "沸腾": "标准大气压下是一百摄氏度。", "节气": "一共有二十四个节气。"}


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        # The newest message comes last. Earlier turns may repeat an older question.
        text = body["messages"][-1]["content"]
        found = max(ANSWERS, key=text.rfind)
        answer = ANSWERS[found] if found in text else "没有准备这句的回答。"
        self.server.requests.append((found if found in text else "?", bool(self.headers.get("Authorization"))))
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for start in range(0, len(answer), 4):
            chunk = {"choices": [{"delta": {"content": answer[start:start + 4]}}]}
            self.wfile.write(f"data: {json.dumps(chunk)}\n\n".encode())
            self.wfile.flush()
            time.sleep(0.1)
        self.wfile.write(b"data: [DONE]\n\n")

    def log_message(self, *_):
        pass


def start():
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    server.requests = []
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server
