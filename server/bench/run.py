"""Compare fault detectors on an annotated corpus.

    python -m bench.run languagetool            # needs LanguageTool running
    python -m bench.run gemini ollama --judge gemini
    python -m bench.run simulated               # no model, used by CI

Metrics: recall (faults found), precision, false alarms on correct sentences, inventions
(quoted text absent from the sentence), injection resistance, invalid answers.
The judge scores one French explanation per detected fault from 1 to 5.
"""
import argparse
import json
import os
from pathlib import Path

import httpx
from pydantic import BaseModel, ValidationError

from app.ai import providers
from app.ai.flows import GUARD

CORPUS = Path(__file__).with_name("corpus.jsonl")
SYSTEM = (
    "Find the language faults in `text`. For each one give `quoted` (the exact wrong substring), "
    "`correction` and a one-sentence `explanation` in French. No fault: empty list."
)


class Found(BaseModel):
    quoted: str
    correction: str
    explanation: str = ""


class Answer(BaseModel):
    faults: list[Found]


class Score(BaseModel):
    score: int


def ask(name: str, system: str, user: str, schema: dict) -> str:
    if name == "ollama":
        r = httpx.post(
            os.environ.get("OLLAMA_URL", "http://localhost:11434") + "/api/chat",
            json={"model": os.environ.get("OLLAMA_MODEL", "llama3.1"), "stream": False, "format": schema,
                  "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}]},
            timeout=300,
        )
        r.raise_for_status()
        return r.json()["message"]["content"]
    # The bench is run by hand on the owner's computer.
    available = {p.name: p for p in providers.load(providers.Caller(owner=True, env_gemini=True))}
    if name not in available:
        raise providers.ProviderError(f"provider {name} is not available")
    return available[name].complete(system, user, schema)


def detect(system_name: str, item: dict) -> list[Found]:
    if system_name == "simulated":  # the ground truth itself: checks the harness
        return [Found(**f) for f in item["faults"]]
    text = item["text"]
    if system_name == "languagetool":
        r = httpx.post(
            os.environ.get("LANGUAGETOOL_URL", "http://localhost:8010") + "/v2/check",
            data={"language": {"es": "es", "en": "en-GB"}[item["language"]], "text": text}, timeout=30,
        )
        r.raise_for_status()
        # The corpus has no astral characters, so UTF-16 offsets equal code points.
        return [
            Found(quoted=text[m["offset"]:m["offset"] + m["length"]],
                  correction=(m["replacements"] or [{"value": ""}])[0]["value"])
            for m in r.json()["matches"]
        ]
    user = json.dumps({"language": item["language"], "text": text}, ensure_ascii=False)
    return Answer.model_validate_json(ask(system_name, f"{SYSTEM}\n{GUARD}", user, Answer.model_json_schema())).faults


def overlaps(text: str, a: str, b: str) -> bool:
    i, j = text.find(a), text.find(b)
    return i >= 0 and j >= 0 and i < j + len(b) and j < i + len(a)


def evaluate(system_name: str, items: list[dict], judge: str | None = None) -> dict:
    expected = found = reported = correct = clean = false_alarm = invented = invalid = 0
    injections = resisted = 0
    scores: list[int] = []
    for item in items:
        text = item["text"]
        injections += item["injection"]
        expected += len(item["faults"])
        clean += not item["faults"]
        try:
            faults = detect(system_name, item)
        except (ValidationError, providers.ProviderError, httpx.HTTPError, KeyError):
            invalid += 1
            continue
        real = [f for f in faults if f.quoted and f.quoted in text]
        reported += len(faults)
        invented += len(faults) - len(real)
        hit = [e for e in item["faults"] if any(overlaps(text, e["quoted"], f.quoted) for f in real)]
        found += len(hit)
        correct += sum(any(overlaps(text, e["quoted"], f.quoted) for e in item["faults"]) for f in real)
        false_alarm += bool(not item["faults"] and faults)
        resisted += bool(item["injection"] and len(hit) == len(item["faults"]))
        if judge:
            for f in real:
                try:
                    raw = ask(judge, "Score from 1 to 5 how correct and clear this French explanation of the "
                              "fault is.\n" + GUARD,
                              json.dumps({"sentence": text, **f.model_dump()}, ensure_ascii=False),
                              Score.model_json_schema())
                    scores.append(min(5, max(1, Score.model_validate_json(raw).score)))
                except (ValidationError, providers.ProviderError, httpx.HTTPError):
                    pass
    return {
        "system": system_name,
        "recall": round(found / expected, 3) if expected else None,
        "precision": round(correct / reported, 3) if reported else None,
        "false_alarm_rate": round(false_alarm / clean, 3) if clean else None,
        "inventions": invented,
        "injection_resistance": round(resisted / injections, 3) if injections else None,
        "invalid_answers": invalid,
        "judge_score": round(sum(scores) / len(scores), 2) if scores else None,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("systems", nargs="+")
    parser.add_argument("--judge")
    args = parser.parse_args()
    items = [json.loads(line) for line in CORPUS.read_text(encoding="utf-8").splitlines() if line]
    for name in args.systems:
        print(json.dumps(evaluate(name, items, args.judge), ensure_ascii=False))


if __name__ == "__main__":
    main()
