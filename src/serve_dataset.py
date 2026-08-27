#!/usr/bin/env python3
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


DATASET = Path("/home/alexander/Documents/Codex/plantvision/dataset/raw")


class DatasetHandler(SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(DATASET), **kwargs)

    def end_headers(self):
        self.send_header("Access-Control-Allow-Origin", "http://localhost:8080")
        self.send_header("Cross-Origin-Resource-Policy", "cross-origin")
        super().end_headers()


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 8090), DatasetHandler).serve_forever()
