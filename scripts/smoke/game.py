"""Starts and stops one build's test client."""
import os
import re
import signal
import socket
import time
from pathlib import Path

from launcher import Launcher
from worlds import Worlds

DEFAULT_PORT = 25599
# Another port lets a second test run beside one that is running, from another copy of the project.
PORT = int(os.environ.get("YAMC_SMOKE_PORT", DEFAULT_PORT))
FAILED = re.compile(r"Incompatible mods found|Crash report|---- Minecraft Crash|Mixin apply.* failed|BUILD FAILED")
DETAILS = re.compile(r"ERROR|Exception|error:|requires|Caused by")


class StartError(Exception):
    pass


def port_busy():
    with socket.socket() as s:
        return s.connect_ex(("127.0.0.1", PORT)) == 0


def is_our_game(arguments, cwd, game_dir):
    """Whether a process is the game that runs in game_dir. Every Stonecutter project's dev client has versions/<node>/ in
    its command line, so only the folder it runs in tells this project's apart, and the test must never stop another's."""
    return bool(arguments) and arguments[0].endswith(b"java") and Path(cwd) == Path(game_dir).resolve()


class Game:
    def __init__(self, node, gradle_args=()):
        """gradle_args: more arguments for Gradle, such as -PwithFtbQuests."""
        self.node = node
        self.gradle_args = list(gradle_args)
        self.dir = Path("run-test") / node
        self.log = Path("build/smoke") / f"{node}.log"
        self.worlds = Worlds(self.dir)
        self.launcher = None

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
        # Sneaking is set to toggle and sprinting to hold, so that both ways of holding keys are checked.
        lines = [line for line in options.read_text().splitlines() if not line.startswith(("toggleCrouch:", "toggleSprint:"))]
        options.write_text("\n".join([*lines, "toggleCrouch:true", "toggleSprint:false"]) + "\n")
        # Xvfb has no GLX visual for NeoForge's early loading window on newer versions.
        if self.neoforge and not os.environ.get("DISPLAY"):
            fml = self.dir / "config/fml.toml"
            fml.parent.mkdir(exist_ok=True)
            text = fml.read_text() if fml.exists() else "earlyWindowControl = false\n"
            fml.write_text(text.replace("earlyWindowControl = true", "earlyWindowControl = false"))

    def _set_port(self):
        """Makes the mod listen on PORT: in its config if it has one, or else in a new one, which the mod completes."""
        file = self.dir / "config" / ("yamcmcp-client.toml" if self.neoforge else "yamcmcp.properties")
        if file.exists():
            file.write_text(re.sub(r"(?m)^(\s*port\s*=\s*)\d+", lambda m: m[1] + str(PORT), file.read_text()))
        elif PORT != DEFAULT_PORT:
            file.parent.mkdir(exist_ok=True)
            file.write_text(f"[server]\n\tport = {PORT}\n" if self.neoforge else f"port={PORT}\n")

    def start(self, timeout=600, server=None):
        """Starts the game in a new flat world, or on a server (host:port), and waits until the mod's server is up."""
        deadline = time.monotonic() + 30  # for a game that is still closing
        while port_busy() and time.monotonic() < deadline:
            time.sleep(0.5)
        if port_busy():
            raise StartError(f"port {PORT} already in use (another client running?)")
        self._prepare()
        self._set_port()
        self.worlds.delete_all()  # of runs that did not end normally
        if server:
            where = f"-PjoinServer={server}"
        else:
            self.world = self.worlds.new()
            where = f"-PsmokeWorld={self.world}"
        command = ["./gradlew", f":{self.node}:runTestClient", "--no-configuration-cache", where, *self.gradle_args]
        with self.log.open("w") as log:
            self.launcher = Launcher(command, log)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            text = self.log.read_text(errors="replace")
            if "YAMC MCP server listening" in text:
                return
            if self.launcher.ended() or FAILED.search(text):
                details = [line for line in text.splitlines() if DETAILS.search(line)][:15]
                raise StartError("\n".join([f"client failed before the server started; see {self.log}", *details]))
            time.sleep(1)
        raise StartError(f"server did not start; see {self.log}")

    def _pids(self):
        """The processes running this build's game, and no other project's (see is_our_game)."""
        pids = []
        for entry in Path("/proc").iterdir():
            if not entry.name.isdigit():
                continue
            try:
                arguments = (entry / "cmdline").read_bytes().split(b"\0")
                cwd = os.readlink(entry / "cwd")
            except OSError:
                continue
            if is_our_game(arguments, cwd, self.dir):
                pids.append(int(entry.name))
        return pids

    def _running(self):
        """Also looks at the port, in case the game's process was not recognized: its world must not be deleted under it."""
        return bool(self._pids()) or self.launcher.running() or port_busy()

    def stop(self):
        """Stops the game, and then deletes its world."""
        if self.launcher is None:
            return
        # Once the game has stopped, Gradle ends by itself and xvfb-run stops its display, so the launcher is only stopped if
        # that does not happen, or if there is no game yet.
        for sig, launcher_sig, wait in ((signal.SIGTERM, None, 20), (signal.SIGKILL, signal.SIGTERM, 10),
                                        (signal.SIGKILL, signal.SIGKILL, 10)):
            pids = self._pids()
            for pid in pids:
                try:
                    os.kill(pid, sig)
                except ProcessLookupError:
                    pass
            if launcher_sig is not None:
                self.launcher.stop(launcher_sig)
            elif not pids and not self.launcher.ended():
                continue
            deadline = time.monotonic() + wait
            while self._running() and time.monotonic() < deadline:
                time.sleep(0.5)
            if not self._running():
                break
        if self._running():
            print("the game did not stop, so its world (if it made one) was kept; the next run deletes it")
        else:
            self.worlds.delete_all()
