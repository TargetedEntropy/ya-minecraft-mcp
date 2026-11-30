"""Starts and stops one build's test client."""
import os
import re
import signal
import socket
import subprocess
import time
from pathlib import Path

from worlds import Worlds

PORT = 25599
FAILED = re.compile(r"Incompatible mods found|Crash report|---- Minecraft Crash|Mixin apply.* failed|BUILD FAILED")
DETAILS = re.compile(r"ERROR|Exception|error:|requires|Caused by")


class StartError(Exception):
    pass


def port_busy():
    with socket.socket() as s:
        return s.connect_ex(("127.0.0.1", PORT)) == 0


class Game:
    def __init__(self, node):
        self.node = node
        self.dir = Path("run-test") / node
        self.log = Path("build/smoke") / f"{node}.log"
        self.worlds = Worlds(self.dir)
        self.process = None

    @property
    def neoforge(self):
        return self.node.endswith("-neoforge")

    @property
    def token(self):
        return (self.dir / "config/yamcmcp-token.txt").read_text().strip()

    def _prepare(self):
        self.log.parent.mkdir(parents=True, exist_ok=True)
        self.dir.mkdir(parents=True, exist_ok=True)
        # Fresh game folders show the accessibility screen instead of the title screen.
        options = self.dir / "options.txt"
        if not options.exists():
            options.write_text("onboardAccessibility:false\npauseOnLostFocus:false\ntutorialStep:none\nsoundCategory_master:0.0\n")
        # Xvfb has no GLX visual for NeoForge's early loading window on newer versions.
        if self.neoforge and not os.environ.get("DISPLAY"):
            fml = self.dir / "config/fml.toml"
            fml.parent.mkdir(exist_ok=True)
            text = fml.read_text() if fml.exists() else "earlyWindowControl = false\n"
            fml.write_text(text.replace("earlyWindowControl = true", "earlyWindowControl = false"))

    def start(self, timeout=600):
        """Starts the game in a new flat world, and waits until the mod's server is up."""
        deadline = time.monotonic() + 30  # for a game that is still closing
        while port_busy() and time.monotonic() < deadline:
            time.sleep(0.5)
        if port_busy():
            raise StartError(f"port {PORT} already in use (another client running?)")
        self._prepare()
        self.worlds.delete_all()  # of runs that did not end normally
        self.world = self.worlds.new()
        command = ["./gradlew", f":{self.node}:runTestClient", "--no-configuration-cache", f"-PsmokeWorld={self.world}"]
        if not os.environ.get("DISPLAY"):
            command = ["xvfb-run", "-a", *command]
        with self.log.open("w") as log:
            self.process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            text = self.log.read_text(errors="replace")
            if "YAMC MCP server listening" in text:
                return
            if self.process.poll() is not None or FAILED.search(text):
                details = [line for line in text.splitlines() if DETAILS.search(line)][:15]
                raise StartError("\n".join([f"client failed before the server started; see {self.log}", *details]))
            time.sleep(1)
        raise StartError(f"server did not start; see {self.log}")

    def _pids(self):
        """The processes running this build's game: their command line names its build folder."""
        pids = []
        for entry in Path("/proc").iterdir():
            if not entry.name.isdigit():
                continue
            try:
                arguments = (entry / "cmdline").read_bytes().split(b"\0")
            except OSError:
                continue
            if arguments[0].endswith(b"java") and any(f"versions/{self.node}/".encode() in a for a in arguments):
                pids.append(int(entry.name))
        return pids

    def _running(self):
        """Also looks at the port, in case the game's process was not recognized: its world must not be deleted under it."""
        return bool(self._pids()) or self.process.poll() is None or port_busy()

    def stop(self):
        """Stops the game, and then deletes its world."""
        if self.process is None:
            return
        for sig, wait in ((signal.SIGTERM, 20), (signal.SIGKILL, 10)):
            for pid in self._pids():
                try:
                    os.kill(pid, sig)
                except ProcessLookupError:
                    pass
            if self.process.poll() is None:
                self.process.send_signal(sig)
            deadline = time.monotonic() + wait
            while self._running() and time.monotonic() < deadline:
                time.sleep(0.5)
        if self._running():
            print(f"the game did not stop, so its world {self.world} was kept; the next run deletes it")
        else:
            self.worlds.delete_all()
