"""Single entry point for AI calls: one at a time, interactive before background."""
import itertools
import queue
import threading
from concurrent.futures import Future
from typing import Callable

PRIORITIES = {"interactive": 0, "background": 1}


class PriorityRunner:
    def __init__(self) -> None:
        self._jobs: queue.PriorityQueue = queue.PriorityQueue()
        self._order = itertools.count()  # FIFO within a priority
        self._lock = threading.Lock()
        self._worker: threading.Thread | None = None

    def submit(self, priority: str, job: Callable):
        future: Future = Future()
        self._jobs.put((PRIORITIES[priority], next(self._order), job, future))
        with self._lock:
            if self._worker is None:
                self._worker = threading.Thread(target=self._run, daemon=True)
                self._worker.start()
        return future

    def _run(self) -> None:
        while True:
            *_, job, future = self._jobs.get()
            try:
                future.set_result(job())
            except BaseException as e:  # handed to the caller
                future.set_exception(e)


runner = PriorityRunner()
