#!/usr/bin/env python3
"""
Stdio-to-TCP bridge for Eclipse MCP server.
Forwards stdin/stdout to a TCP connection on localhost:8099.
Used by Claude Code to communicate with the Eclipse MCP plugin.

When Eclipse restarts, the bridge reconnects by itself. Requests that were waiting for an
answer, and requests sent while Eclipse is away, are answered with an error, so the session
neither hangs nor needs "/mcp reconnect".
"""

import json
import socket
import sys
import threading
import time

HOST = "localhost"
PORT = 8099
RETRY_SECONDS = 2

lock = threading.Lock()  # guards sock, pending and writes to stdout
sock = None
pending = set()  # ids of the requests that wait for a response


def request_id(line):
    """Return the id of a JSON-RPC request line, or None for a notification."""
    try:
        message = json.loads(line)
    except ValueError:
        return None
    if isinstance(message, dict) and "method" in message:
        return message.get("id")
    return None


def answer_error(ident, text):
    """Answer a request on Eclipse's behalf. The caller holds the lock."""
    error = {"jsonrpc": "2.0", "id": ident, "error": {"code": -32000, "message": text}}
    sys.stdout.write(json.dumps(error) + "\n")
    sys.stdout.flush()


def pump_responses(address):
    """Copy responses to stdout; when the connection is lost, fail the waiting requests and reconnect."""
    global sock
    while True:
        try:
            for line in sock.makefile("r", encoding="utf-8"):
                with lock:
                    try:
                        pending.discard(json.loads(line).get("id"))
                    except (ValueError, AttributeError):
                        pass
                    sys.stdout.write(line)
                    sys.stdout.flush()
        except (OSError, ConnectionError):
            pass

        with lock:
            sock.close()
            sock = None
            for ident in pending:
                answer_error(ident, "Eclipse closed the connection (restart?). The call may or may not have run.")
            pending.clear()

        while True:
            try:
                connection = socket.create_connection(address)
                break
            except OSError:
                time.sleep(RETRY_SECONDS)
        with lock:
            sock = connection


def main():
    global sock
    host = sys.argv[1] if len(sys.argv) > 1 else HOST
    port = int(sys.argv[2]) if len(sys.argv) > 2 else PORT

    try:
        sock = socket.create_connection((host, port))
    except ConnectionRefusedError:
        print(f"Cannot connect to Eclipse MCP server at {host}:{port}", file=sys.stderr)
        print("Make sure Eclipse is running with the MCP plugin.", file=sys.stderr)
        sys.exit(1)

    threading.Thread(target=pump_responses, args=((host, port),), daemon=True).start()

    for line in sys.stdin:
        ident = request_id(line)
        with lock:
            try:
                if sock is None:
                    raise OSError("not connected")
                sock.sendall(line.encode("utf-8"))
                if ident is not None:
                    pending.add(ident)
            except OSError:
                if ident is not None:
                    answer_error(ident, "Eclipse is not reachable (restarting?). Retry in a moment.")


if __name__ == "__main__":
    main()
