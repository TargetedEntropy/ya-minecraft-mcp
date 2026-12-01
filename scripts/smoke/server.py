"""Mojang's own server without mods, in a temporary folder. Only reachable from this computer."""
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import time
import uuid
import zipfile
from pathlib import Path

PORT = 25598
PLAYER = "Dev"  # the dev client's name


def offline_id(name):
    """The id that a server in offline mode gives a player."""
    digest = bytearray(hashlib.md5(f"OfflinePlayer:{name}".encode()).digest())
    digest[6] = digest[6] & 0x0F | 0x30
    digest[8] = digest[8] & 0x3F | 0x80
    return str(uuid.UUID(bytes=bytes(digest)))


def find_jar(version):
    """The server's jar, which the builds download."""
    jar = Path.home() / f".gradle/caches/neoformruntime/artifacts/minecraft_{version}_server.jar"
    if not jar.is_file():
        raise RuntimeError(f"{jar} does not exist: build the NeoForge build of {version} first")
    return jar


def find_java(jar):
    """A Java of the version that the server is made for."""
    with zipfile.ZipFile(jar) as z:
        wanted = str(json.loads(z.read("version.json"))["java_version"])
    homes = [Path(os.environ["JAVA_HOME"])] if os.environ.get("JAVA_HOME") else []
    for parent in (Path("/usr/lib/jvm"), Path.home() / ".gradle/jdks"):
        homes += sorted(parent.glob("*"))
    for home in homes:
        release = home / "release"
        if not (home / "bin/java").is_file() or not release.is_file():
            continue
        found = re.search(r'JAVA_VERSION="(\d+)', release.read_text())
        if found and found[1] == wanted:
            return home / "bin/java"
    raise RuntimeError(f"Java {wanted} was not found: set JAVA_HOME to it")


class Server:
    def __init__(self, version, log):
        """Only make one if the user accepted the EULA (https://aka.ms/MinecraftEULA)."""
        self.jar = find_jar(version)
        self.java = find_java(self.jar)
        self.log = log
        self.dir = None
        self.process = None

    @property
    def world(self):
        return self.dir / "world"

    def start(self, prepare_world=lambda world: None):
        """Starts in a new world. prepare_world can put files, such as datapacks, in its folder first."""
        self.log.parent.mkdir(parents=True, exist_ok=True)
        self.log.write_text("")
        self.dir = Path(tempfile.mkdtemp(prefix="server-", dir=self.log.parent))
        (self.dir / "eula.txt").write_text("eula=true\n")
        (self.dir / "server.properties").write_text("\n".join([
            "server-ip=127.0.0.1", f"server-port={PORT}", "online-mode=false", "enforce-secure-profile=false", "white-list=true",
            "enable-rcon=false", "enable-query=false", "management-server-enabled=false", "max-players=1",
            "level-type=minecraft\\:flat", "difficulty=peaceful", "spawn-protection=0", "view-distance=5", ""]))
        (self.dir / "whitelist.json").write_text(json.dumps([{"uuid": offline_id(PLAYER), "name": PLAYER}]))
        self.world.mkdir()
        prepare_world(self.world)
        with self.log.open("a") as out:
            self.process = subprocess.Popen([self.java, "-Xmx2G", "-jar", self.jar, "nogui"], cwd=self.dir,
                                            stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT, text=True,
                                            start_new_session=True)
        self._wait("Done (", 0, 180)

    def _wait(self, text, start, timeout):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            new = self.log.read_bytes()[start:].decode(errors="replace")
            if text in new:
                return new
            if self.process.poll() is not None:
                raise RuntimeError(f"the server stopped; see {self.log}")
            time.sleep(0.2)
        raise TimeoutError(f"waited {timeout} s for the server to say '{text}'; see {self.log}")

    def send(self, command):
        """Runs a command without waiting: some say nothing when they change nothing."""
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def do(self, command, answer, timeout=30):
        """Runs a command, and returns what the server says once that includes the answer."""
        start = self.log.stat().st_size
        self.send(command)
        return self._wait(answer, start, timeout)

    def stop(self):
        """Stops the server, and deletes its folder."""
        if self.process is not None and self.process.poll() is None:
            try:
                self.send("stop")
                self.process.wait(30)
            except (OSError, subprocess.TimeoutExpired):
                self.process.kill()
                self.process.wait(10)
        if self.dir is not None:
            shutil.rmtree(self.dir)
            self.dir = None
