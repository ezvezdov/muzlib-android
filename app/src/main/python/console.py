"""Runs the unmodified muzlib CLI inside the app, streaming its output to Java.

Spike only: there is no terminal on Android, so interactive prompts
(questionary) can't work and the CLI must be called with --non_interactive.
"""

import shlex
import sys
import traceback


class _LineWriter:
    """File-like object that forwards complete lines to a Java callback."""

    def __init__(self, sink):
        self._sink = sink
        self._buffer = ""

    def write(self, text):
        # rich and yt-dlp use \r for progress updates; treat them as new lines
        self._buffer += text.replace("\r", "\n")
        *lines, self._buffer = self._buffer.split("\n")
        for line in lines:
            if line.strip():
                self._sink.onLine(line)
        return len(text)

    def flush(self):
        if self._buffer.strip():
            self._sink.onLine(self._buffer)
        self._buffer = ""

    def isatty(self):
        return False


def run_cli(args: str, sink) -> int:
    """Runs `muzlib-cli <args>` and returns its exit code."""
    writer = _LineWriter(sink)
    old_argv, old_out, old_err = sys.argv, sys.stdout, sys.stderr
    sys.argv = ["muzlib-cli", *shlex.split(args)]
    sys.stdout = sys.stderr = writer
    code = 0
    try:
        from muzlib import cli
        cli.main()
    except SystemExit as e:
        code = e.code if isinstance(e.code, int) else (0 if e.code is None else 1)
    except BaseException:
        traceback.print_exc()
        code = 1
    finally:
        writer.flush()
        sys.argv, sys.stdout, sys.stderr = old_argv, old_out, old_err
    return code
