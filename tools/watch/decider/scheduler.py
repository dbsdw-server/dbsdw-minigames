"""One model, many callers: a priority queue in front of the engine.

The engine runs one decision at a time on one worker thread. Anticheat checkpoints always go first, then
requests other plugins make while a player waits ("normal"), then batch work ("low") that only runs when
nothing else is waiting. Each priority has its own queue cap and wait limit, so a big batch can never
delay a checkpoint or fill memory.
"""
from __future__ import annotations

import heapq
import os
import itertools
import threading
import time

PRIORITIES = {"checkpoint": 0, "normal": 1, "low": 2}
QUEUE_CAP = {0: 200, 1: 100, 2: 2000}
# Waiting includes waiting for a busy CPU, so checkpoints may wait up to 15 minutes.
MAX_WAIT = {0: 900.0, 1: 300.0, 2: 6 * 3600.0}
BUSY_IDLE_PERCENT = float(os.environ.get("WATCH_CPU_MIN_IDLE", "20"))  # busy = less idle than this
BUSY_RECHECK = 10.0
BUSY_WARN_AFTER = 30.0


def cpu_idle_percent(sample: float = 3.0) -> float:
    """Idle share of node1's CPUs over `sample` seconds (the container sees the host's /proc/stat)."""
    def read():
        with open("/proc/stat") as f:
            v = [int(x) for x in f.readline().split()[1:]]
        return v[3] + v[4], sum(v)  # idle + iowait, total
    try:
        i0, t0 = read()
        time.sleep(sample)
        i1, t1 = read()
        return 100.0 * (i1 - i0) / max(1, t1 - t0)
    except (OSError, ValueError, IndexError):
        return 100.0


class Busy(Exception):
    """The queue for that priority is full, or the job waited too long."""


class Job:
    def __init__(self, priority: int, state, questions: dict):
        self.priority = priority
        self.state = state
        self.questions = questions
        self.queued = time.monotonic()
        self.done = threading.Event()
        self.result = None
        self.error: BaseException | None = None
        self.cancelled = False


class Scheduler:
    def __init__(self, engine, idle=cpu_idle_percent, notify=None, sleep=time.sleep):
        """``idle()`` measures free CPU; ``notify(kind, info)`` is told when checks start waiting for a busy
        CPU ("busy", after BUSY_WARN_AFTER seconds) and when they run again ("resumed")."""
        self.engine = engine
        self.idle = idle
        self.notify = notify or (lambda kind, info: None)
        self.sleep = sleep
        self._heap: list = []
        self._count = {p: 0 for p in QUEUE_CAP}
        self._seq = itertools.count()
        self._cv = threading.Condition()
        self._worker = threading.Thread(target=self._run, name="engine", daemon=True)
        self._worker.start()

    def waiting(self) -> dict:
        with self._cv:
            return {name: self._count[p] for name, p in PRIORITIES.items()}

    def decide(self, state, questions: dict, priority: str = "normal"):
        p = PRIORITIES[priority]
        job = Job(p, state, questions)
        with self._cv:
            if self._count[p] >= QUEUE_CAP[p]:
                raise Busy(f"{priority} queue full")
            self._count[p] += 1
            heapq.heappush(self._heap, (p, next(self._seq), job))
            self._cv.notify()
        if not job.done.wait(MAX_WAIT[p] + 60):
            job.cancelled = True
            raise Busy(f"{priority} job timed out")
        if job.error is not None:
            raise job.error
        return job.result

    def _run(self):
        while True:
            with self._cv:
                while not self._heap:
                    self._cv.wait()
                p, _, job = heapq.heappop(self._heap)
                self._count[p] -= 1
            if job.cancelled or time.monotonic() - job.queued > MAX_WAIT[p]:
                job.error = Busy("waited too long in the queue")
                job.done.set()
                continue
            self._wait_for_cpu()
            try:
                job.result = self.engine.decide(job.state, job.questions)
            except BaseException as e:  # handed to the caller's thread
                job.error = e
            job.done.set()

    def _wait_for_cpu(self):
        """Lowest priority on node1: while the game servers keep the CPU busy, checks wait."""
        started, warned, idle = time.monotonic(), False, self.idle()
        while idle < BUSY_IDLE_PERCENT:
            waited = time.monotonic() - started
            if not warned and waited >= BUSY_WARN_AFTER:
                warned = True
                self.notify("busy", {"cpu_used": round(100 - idle), "waiting": sum(self._count.values()) + 1})
            self.sleep(BUSY_RECHECK)
            idle = self.idle()
        if warned:
            self.notify("resumed", {"waited_s": round(time.monotonic() - started), "cpu_used": round(100 - idle)})
