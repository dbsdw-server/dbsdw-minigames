"""One model, many callers: a priority queue in front of the engine.

The engine runs one decision at a time on one worker thread. Anticheat checkpoints always go first, then
requests other plugins make while a player waits ("normal"), then batch work ("low") that only runs when
nothing else is waiting. Each priority has its own queue cap and wait limit, so a big batch can never
delay a checkpoint or fill memory.
"""
from __future__ import annotations

import heapq
import itertools
import threading
import time

PRIORITIES = {"checkpoint": 0, "normal": 1, "low": 2}
QUEUE_CAP = {0: 200, 1: 100, 2: 2000}
MAX_WAIT = {0: 120.0, 1: 60.0, 2: 6 * 3600.0}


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
    def __init__(self, engine):
        self.engine = engine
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
            try:
                job.result = self.engine.decide(job.state, job.questions)
            except BaseException as e:  # handed to the caller's thread
                job.error = e
            job.done.set()
