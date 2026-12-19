"""Låtsad GitHub (filer ur en mapp) och låtsad PostNord (en fast etikett) för testa-installation.ps1."""
import json
import sys
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

# PostNords zpl-anrop ger ren ZPL-text i data-fältet.
ZPL = "^XA^LL592^FO40,40^A0N,40,40^FDTestetikett^FS^XZ"


class Server(SimpleHTTPRequestHandler):
    def read_body(self):
        """Allt måste läsas, annars bryter Windows anslutningen innan svaret kommit fram."""
        if self.headers.get("Transfer-Encoding", "").lower() != "chunked":
            self.rfile.read(int(self.headers.get("Content-Length") or 0))
            return
        while size := int(self.rfile.readline().split(b";")[0], 16):
            self.rfile.read(size + 2)
        self.rfile.readline()

    def do_POST(self):
        self.read_body()
        label = {"labelPrintout": [{"printout": {"data": ZPL}}]}
        body = json.dumps(label).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


ThreadingHTTPServer(("127.0.0.1", 8099), partial(Server, directory=sys.argv[1])).serve_forever()
