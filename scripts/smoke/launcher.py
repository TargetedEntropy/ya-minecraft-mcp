"""Runs a command with a display, and stops everything it started."""
import contextlib
import os
import signal
import subprocess
import sys


@contextlib.contextmanager
def cleaning_up(clean_up, keep=False):
    """
    Cleans up at the end, also when this process is told to stop (by timeout, for example). What a Launcher starts is in
    its own session, so it does not get that signal itself. With keep, only cleans up if it was told to stop.
    """
    signals = [signal.SIGTERM]
    if signal.getsignal(signal.SIGHUP) != signal.SIG_IGN:  # nohup
        signals.append(signal.SIGHUP)
    old = {s: signal.getsignal(s) for s in (*signals, signal.SIGINT)}
    for s in signals:
        signal.signal(s, lambda number, _: sys.exit(128 + number))
    try:
        yield
    except (KeyboardInterrupt, SystemExit):
        keep = False
        raise
    finally:
        for s in old:
            signal.signal(s, signal.SIG_IGN)  # a second one must not stop the cleanup
        try:
            if not keep:
                clean_up()
        finally:
            for s, handler in old.items():
                signal.signal(s, handler)


class Launcher:
    def __init__(self, command, log):
        """Without a display, the command gets its own (xvfb-run)."""
        if not os.environ.get("DISPLAY"):
            command = ["xvfb-run", "-a", *command]
        # Its own process group, because xvfb-run leaves Xvfb running when only xvfb-run itself is stopped.
        self._process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)

    def ended(self):
        """If the command has ended. When it ends by itself, xvfb-run also stops Xvfb."""
        return self._process.poll() is not None

    def running(self):
        """If anything that it started is running, also when the command itself has ended."""
        self._process.poll()  # so that an ended process is not counted
        try:
            os.killpg(self._process.pid, 0)
        except ProcessLookupError:
            return False
        return True

    def stop(self, sig=signal.SIGTERM):
        """Sends a signal to everything that it started. Does not include Gradle's daemon, or the game, which the daemon starts."""
        try:
            os.killpg(self._process.pid, sig)
        except ProcessLookupError:
            pass
