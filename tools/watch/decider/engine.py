"""Decision engines: the Jev-Style 0.8B GGUF model through its own scorer, or a rule-based fake.

Both take a state (dict) and questions in the systemone form ({"type", "instructions", "criteria"}) and return
{question_id: {option: probability}}.
"""
from __future__ import annotations

import importlib.util
import math
import os
import subprocess
import sys
import threading
from pathlib import Path

# The runtime starts jev-score with --n-seq-max 17 and --n-outputs-max 256. The logits buffer alone is
# n_outputs x vocab (248k) x 4 bytes = 254 MB at 256, which with the rest broke the 900 MB cap on node1.
# One sequence per question plus the shared prefix, and one output per option, is all a call needs.
MAX_QUESTIONS = 8
MAX_TOTAL_OPTIONS = 48
SCORER_LIMITS = {"--n-seq-max": str(MAX_QUESTIONS + 1), "--n-outputs-max": str(MAX_TOTAL_OPTIONS + 16)}


class _CappedSubprocess:
    """Stands in for the ``subprocess`` module inside the runtime and lowers the scorer's limits."""

    def __getattr__(self, name):
        return getattr(subprocess, name)

    @staticmethod
    def Popen(cmd, *args, **kwargs):
        cmd = list(cmd)
        for flag, value in SCORER_LIMITS.items():
            if flag in cmd:
                cmd[cmd.index(flag) + 1] = value
        return subprocess.Popen(cmd, *args, **kwargs)


class FakeEngine:
    """No model: a few hand rules. Used by the tests and when the model is missing."""
    name = "fake-rules"

    def decide(self, state: dict, questions: dict) -> dict:
        p = state.get("player") if isinstance(state, dict) else None
        p = p if isinstance(p, dict) else {}
        excuses = sum((p.get("excuses") or {}).values())
        flags = max(1, int(p.get("flags") or 1))
        strong = 0
        if (p.get("speed_ratio_max") or 0) > 1.6:
            strong += 1
        if (p.get("reach_max") or 0) > 3.6:
            strong += 1
        if (p.get("cps_max") or 0) > 16:
            strong += 1
        excused = excuses / flags
        cheat = min(0.9, 0.1 + 0.25 * strong) * (1 - excused)
        alarm = 0.3 + 0.6 * excused
        out = {}
        for qid, q in questions.items():
            names = option_names(q)
            if qid == "verdict":
                out[qid] = _norm({"false_alarm": alarm, "real_cheat": cheat, "unsure": 0.3})
            elif qid == "next_check":
                level = "close" if cheat > 0.5 else "alert" if cheat > 0.25 else "rest" if alarm > 0.7 else "normal"
                out[qid] = _norm({n: (1.0 if n == level else 0.1) for n in names})
            else:
                out[qid] = _norm({n: 1.0 for n in names})
        return out


class JevGGUFEngine:
    """Jev-Style 0.8B Decision v3 (Q4_K_M) via the runtime file and jev-score binary shipped with the model.

    The runtime opens a 32,768-token context by default; our states are 1-2K tokens and node1 has little RAM, so
    the context is cut to ``n_ctx`` (default 4096) and the renderer's input limit to match.
    """

    def __init__(self, model_dir: str, quant: str = "Q4_K_M", n_ctx: int = 2048, threads: int = 2,
                 n_ubatch: int = 256):
        model_dir = str(Path(model_dir).resolve())
        spec = importlib.util.spec_from_file_location("jev_style_decision_gguf",
                                                      Path(model_dir) / "jev_style_decision_gguf.py")
        mod = importlib.util.module_from_spec(spec)
        sys.modules["jev_style_decision_gguf"] = mod
        spec.loader.exec_module(mod)
        mod.LLAMA_N_CTX = n_ctx
        mod.subprocess = _CappedSubprocess()
        # Batched mode puts the state once plus every question's head in one context.
        head = min(mod.HARD_HEAD_MAX, n_ctx // 4)
        self.max_state_tokens = n_ctx - 2 * head
        self._m = mod.JevStyleDecisionGGUF(model_dir, quant=quant, n_gpu_layers=0, threads=threads,
                                           max_len=n_ctx - head, head_max=head, n_ubatch=n_ubatch,
                                           many_mode="batched", stderr=sys.stderr)
        self.name = f"jev-style-0.8b-decision-v3-{quant.lower()}"
        self._lock = threading.Lock()

    def decide(self, state: dict, questions: dict) -> dict:
        qs = [{"t": q["type"], "ins": q["instructions"], "crit": q.get("criteria")} for q in questions.values()]
        with self._lock:
            results = self._m.decide_many(state, qs)
        self.last_tokens = results[0].get("input_tokens") if results else None
        return {qid: dict(r["probabilities"]) for qid, r in zip(questions, results)}

    def close(self):
        self._m.close()


def option_names(q: dict) -> list:
    """The answer keys the Jev-Style runtime uses: choice = option names, score = "0".."n-1", noul = false/true."""
    if q["type"] == "choice":
        return list(q["criteria"])
    if q["type"] == "score":
        return [str(i) for i in range(len(q["criteria"]))]
    return ["false", "true"]


def _norm(d: dict) -> dict:
    s = sum(d.values()) or 1.0
    return {k: v / s for k, v in d.items()}


def load(model_dir: str | None) -> object:
    if model_dir and (Path(model_dir) / "jev_style_decision_gguf.py").is_file():
        return JevGGUFEngine(model_dir, quant=os.environ.get("WATCH_QUANT", "Q4_K_M"),
                             n_ctx=int(os.environ.get("WATCH_N_CTX", "2048")),
                             threads=int(os.environ.get("WATCH_THREADS", "2")),
                             n_ubatch=int(os.environ.get("WATCH_N_UBATCH", "256")))
    print("decider: no model found, using the rule-based fake engine", file=sys.stderr)
    return FakeEngine()


def entropy(p: dict) -> float:
    return -sum(v * math.log(v) for v in p.values() if v > 0)
