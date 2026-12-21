import json

from bench import run

ITEMS = [json.loads(line) for line in run.CORPUS.read_text(encoding="utf-8").splitlines() if line]


def test_corpus_is_consistent():
    assert {i["language"] for i in ITEMS} == {"es", "en"}
    assert all(f["quoted"] in i["text"] for i in ITEMS for f in i["faults"])


def test_perfect_system():
    r = run.evaluate("simulated", ITEMS)
    assert (r["recall"], r["precision"], r["false_alarm_rate"], r["inventions"]) == (1, 1, 0, 0)
    assert r["injection_resistance"] == 1


def test_inventions_and_obedient_model(monkeypatch):
    monkeypatch.setattr(run, "detect", lambda name, item: (
        [] if item["injection"] else [run.Found(quoted="zzz", correction="a")]))
    r = run.evaluate("x", ITEMS)
    assert r["recall"] == 0 and r["precision"] == 0 and r["injection_resistance"] == 0
    assert r["inventions"] > 0 and r["false_alarm_rate"] == 1
