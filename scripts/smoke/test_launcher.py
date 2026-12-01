"""python3 -m unittest discover scripts/smoke"""
import os
import signal
import subprocess
import sys
import textwrap
import time
import unittest
from unittest import mock

from launcher import Launcher, cleaning_up


def wait_until(condition, timeout=10):
    deadline = time.monotonic() + timeout
    while not condition() and time.monotonic() < deadline:
        time.sleep(0.05)
    return condition()


class LauncherTest(unittest.TestCase):
    def launch(self, *command):
        launcher = Launcher(list(command), subprocess.DEVNULL)
        self.addCleanup(lambda: launcher.stop(signal.SIGKILL))
        return launcher

    @mock.patch.dict(os.environ, {"DISPLAY": ":0"})
    def test_stops_what_the_command_started(self):
        launcher = self.launch("sh", "-c", "sleep 60 & sleep 60")
        self.assertTrue(launcher.running())
        launcher.stop()
        self.assertTrue(wait_until(lambda: not launcher.running()))
        launcher.stop()  # does nothing when all have ended

    @mock.patch.dict(os.environ, {"DISPLAY": ":0"})
    def test_sees_what_is_left_after_the_command_ended(self):
        launcher = self.launch("sh", "-c", "sleep 60 &")
        self.assertTrue(wait_until(launcher.ended))
        self.assertTrue(launcher.running())
        launcher.stop()
        self.assertTrue(wait_until(lambda: not launcher.running()))

    @mock.patch.dict(os.environ)
    def test_leaves_no_display(self):
        os.environ.pop("DISPLAY", None)
        for stopped in (False, True):
            with self.subTest(stopped=stopped):
                try:
                    launcher = self.launch("sleep", "60" if stopped else "1")
                except FileNotFoundError:
                    self.skipTest("no xvfb-run")
                if stopped:
                    time.sleep(4)  # until Xvfb has started
                    launcher.stop()
                self.assertTrue(wait_until(lambda: not launcher.running(), timeout=15))


class CleaningUpTest(unittest.TestCase):
    def run_script(self, keep, sig):
        """Runs a script that launches something, sends it signals, and returns whether what it launched is still running."""
        script = textwrap.dedent(f"""
            import subprocess, time
            from launcher import Launcher, cleaning_up
            launched = Launcher(["sleep", "60"], subprocess.DEVNULL)
            def clean_up():
                time.sleep(1)  # so that the second signal arrives during it
                launched.stop()
            with cleaning_up(clean_up, keep={keep}):
                print(launched._process.pid, flush=True)
                time.sleep({30 if sig else 0})
            """)
        environment = {**os.environ, "DISPLAY": ":0"}
        process = subprocess.Popen([sys.executable, "-B", "-c", script], cwd=os.path.dirname(os.path.abspath(__file__)),
                                   env=environment, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
        launched = int(process.stdout.readline())

        def running():
            try:
                os.killpg(launched, 0)
                return True
            except ProcessLookupError:
                return False

        try:
            if sig:
                process.send_signal(sig)
                time.sleep(0.3)
                process.send_signal(sig)
            process.wait(10)
            return not wait_until(lambda: not running(), timeout=2)
        finally:
            process.stdout.close()
            if running():
                os.killpg(launched, signal.SIGKILL)

    def test_cleans_up_when_told_to_stop_even_twice(self):
        for sig in (signal.SIGTERM, signal.SIGHUP, signal.SIGINT):
            for keep in (False, True):
                with self.subTest(sig=sig, keep=keep):
                    self.assertFalse(self.run_script(keep, sig))

    def test_keeps_only_if_it_ended_normally(self):
        self.assertFalse(self.run_script(False, None))
        self.assertTrue(self.run_script(True, None))

    def test_puts_the_signal_handlers_back(self):
        before = signal.getsignal(signal.SIGTERM)
        with cleaning_up(lambda: None):
            self.assertNotEqual(before, signal.getsignal(signal.SIGTERM))
        self.assertEqual(before, signal.getsignal(signal.SIGTERM))


if __name__ == "__main__":
    unittest.main()
