"""A small MCP client for the game's HTTP endpoint."""
import itertools
import json
import urllib.error
import urllib.request


class ToolError(Exception):
    """A tool call that returned an error, with its text."""


class Client:
    def __init__(self, port, token):
        self.url = f"http://127.0.0.1:{port}/mcp"
        self.token = token
        self._ids = itertools.count(1)

    def request(self, message, session=None, headers=None, timeout=90):
        """Sends a JSON-RPC message. Returns the HTTP status and the reply, or None if there is none."""
        all_headers = {"Authorization": f"Bearer {self.token}", "Content-Type": "application/json",
                       "Accept": "application/json, text/event-stream", **(headers or {})}
        if session:
            all_headers["Mcp-Session-Id"] = session
        request = urllib.request.Request(self.url, json.dumps(message).encode(), all_headers)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                body = response.read()
                return response.status, json.loads(body) if body else None
        except urllib.error.HTTPError as e:
            return e.code, None

    def rpc(self, method, params=None, timeout=90):
        _, reply = self.request({"jsonrpc": "2.0", "id": next(self._ids), "method": method, "params": params or {}}, timeout=timeout)
        return reply["result"]

    def call(self, tool, **arguments):
        """Calls a tool. Returns its JSON (or text, or a note that it is an image); raises ToolError if it returned an error."""
        # A task may take as long as it was given, and then some to clean up.
        result = self.rpc("tools/call", {"name": tool, "arguments": arguments}, timeout=max(90, arguments.get("timeout_seconds", 0) + 30))
        texts = [c["text"] for c in result["content"] if c["type"] == "text"]
        if result["isError"]:
            raise ToolError(" ".join(texts))
        parsed = []
        for text in texts:
            try:
                parsed.append(json.loads(text))
            except ValueError:
                parsed.append(text)
        if len(parsed) == 1:
            return parsed[0]
        return parsed or {"image": True}
