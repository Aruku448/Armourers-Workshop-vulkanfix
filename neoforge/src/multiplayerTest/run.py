"""Launch an isolated loopback server and two clean NeoForge development clients."""
import argparse
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import tempfile
import time

PROJECT = Path(__file__).resolve().parents[2]
WEARER = "AWWearer"
OBSERVER = "AWObserver"


class Session:
    def __init__(self, args):
        self.commands = json.loads((PROJECT / "build/moddev/multiplayer.json").read_text())
        self.path = Path(tempfile.mkdtemp(prefix="session-", dir=PROJECT / "multiplayer-run"))
        print(self.path, flush=True)
        self.gamescope = args.gamescope
        self.clients = {}
        self.server = None
        self.number = 0
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            self.port = sock.getsockname()[1]
        server = self.path / "server"
        skins = server / "skins"
        skins.mkdir(parents=True)
        for skin in args.skin:
            if not skin.is_file() or skin.suffix != ".armour":
                raise ValueError(skin)
            if (skins / skin.name).exists():
                raise ValueError(f"Repeated skin filename {skin.name}")
            shutil.copyfile(skin, skins / skin.name)
        shutil.copyfile(PROJECT.parent / "versions/gametest/common/src/test/resources/run/eula.txt", server / "eula.txt")
        (server / "server.properties").write_text(f"""server-ip=127.0.0.1
server-port={self.port}
online-mode=false
enforce-secure-profile=false
max-players=2
level-name=AW-MP-26.2
level-seed=262
level-type=minecraft:flat
generator-settings={{"biome":"minecraft:plains","layers":[{{"block":"minecraft:bedrock","height":1}},{{"block":"minecraft:sandstone","height":127}}]}}
generate-structures=false
gamemode=creative
difficulty=peaceful
view-distance=4
simulation-distance=3
spawn-protection=0
""")

    def launch(self, name, username=None):
        side = "Client" if username else "Server"
        java, *params = self.commands[side]
        command = [java, "-Xmx1536m", "-XX:ActiveProcessorCount=4", "-Daw.multiplayerTest=true", *params]
        directory = self.path / name
        if username:
            (directory / "config").mkdir(parents=True)
            (directory / "config/fml.toml").write_text("earlyWindowControl = false\n")
            (directory / "options.txt").write_text(
                "onboardAccessibility:false\ntutorialStep:none\npauseOnLostFocus:false\n"
                "renderDistance:5\nsimulationDistance:5\nmaxFps:40\nbobView:false\n")
            command += ["--username", username, "--quickPlayMultiplayer", f"127.0.0.1:{self.port}"]
            if self.gamescope:
                command = ["gamescope", "--backend", "headless", "-W", "1280", "-H", "800", "-r", "45", "--",
                           "env", "-u", "WAYLAND_DISPLAY", "XDG_SESSION_TYPE=x11", "ALSOFT_DRIVERS=null", *command]
        else:
            command.append("nogui")
        with (directory / "console.log").open("wb") as log:
            return subprocess.Popen(command, cwd=directory, stdin=subprocess.PIPE,
                                    stdout=log, stderr=subprocess.STDOUT, start_new_session=True)

    def wait(self, predicate, label, timeout=75):
        limit = time.monotonic() + timeout
        while not predicate():
            for name in ("error", "AWWearer.error", "AWObserver.error"):
                error = self.path / name
                if error.is_file():
                    raise RuntimeError(error.read_text())
            for name, process in {"server": self.server, **self.clients}.items():
                if process.poll() is not None:
                    raise RuntimeError(f"{name} exited while waiting for {label}. Check console.log")
            if time.monotonic() > limit:
                raise TimeoutError(label)
            time.sleep(0.15)

    def issue(self, action):
        self.number += 1
        command = f"{self.number} {action}"
        print(command, flush=True)
        temp = self.path / "next"
        temp.write_text(command)
        temp.replace(self.path / "command")
        for name in (WEARER, OBSERVER):
            done = self.path / (name + ".done")
            self.wait(lambda: done.exists() and done.read_text().strip() == command, name + " " + command)

    def run(self):
        self.server = self.launch("server")
        self.wait(lambda: "Done (" in (self.path / "server/console.log").read_text(errors="replace"), "startup")
        for name in (WEARER, OBSERVER):
            self.clients[name] = self.launch(name, name)
        self.wait(lambda: (self.path / "ready").exists(), "two players")
        for action in ("bare", "wear", "hand", "both"):
            self.issue(action)
        # Discard the observer process, including its entire cache. The wearer stays online.
        (self.path / (OBSERVER + ".exit")).touch()
        observer = self.clients[OBSERVER]
        if observer.wait(timeout=30):
            raise RuntimeError("Observer failed to shut down. Check AWObserver/console.log")
        (self.path / (OBSERVER + ".exit")).unlink()
        self.clients[OBSERVER] = self.launch("returning", OBSERVER)
        self.wait(lambda: (self.path / "returning/joined").exists(), "observer reconnect")
        for action in ("rejoin", "mirror", "bare"):
            self.issue(action)

    def close(self):
        for name in self.clients:
            (self.path / (name + ".exit")).touch()
        failed = [name for name, proc in self.clients.items() if not self.finish(proc)]
        if self.server:
            if self.server.poll() is None:
                try:
                    self.server.stdin.write(b"stop\n")
                    self.server.stdin.flush()
                except BrokenPipeError:
                    pass
            if not self.finish(self.server):
                failed.append("server")
        return failed

    @staticmethod
    def finish(proc):
        try:
            return proc.wait(timeout=18) == 0
        except subprocess.TimeoutExpired:
            # Each launch owns a session, including its optional display wrapper.
            if os.name == "posix":
                try:
                    os.killpg(proc.pid, signal.SIGTERM)
                except ProcessLookupError:
                    pass
            else:
                proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
            return False


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gamescope", action="store_true", help="Use individual headless X11 displays on Linux")
    parser.add_argument("skin", nargs="+", type=Path)
    (PROJECT / "multiplayer-run").mkdir(exist_ok=True)
    session = Session(parser.parse_args())
    try:
        session.run()
    finally:
        failed = session.close()
    if failed:
        raise RuntimeError(f"Unclean shutdown. Check console logs for {failed}")
    print("PASS: dedicated server, two players, cold reconnect, swap and removal")
