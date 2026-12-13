"""Runs scripts/mock_world.py (kept unchanged from the course pack) on 127.0.0.1 only.

In the demo image the mock world shares a container with the app. Hosts such as Render route
to the first port they see open, so a mock world on 0.0.0.0 would take the app's traffic.
"""
import http.server
import runpy
import sys


class LoopbackServer(http.server.ThreadingHTTPServer):
    def __init__(self, address, handler):
        super().__init__(("127.0.0.1", address[1]), handler)


http.server.ThreadingHTTPServer = LoopbackServer
sys.argv = ["mock_world.py", "--port", "9210"]
runpy.run_path("/app/mock_world.py", run_name="__main__")
