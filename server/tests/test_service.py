import httpx
import pytest
from fastapi.testclient import TestClient

from app import main

client = TestClient(main.app)


def fake_lt(monkeypatch, handler):
    monkeypatch.setattr(
        main, "make_client",
        lambda: httpx.AsyncClient(transport=httpx.MockTransport(handler)),
    )


def lt_match(offset, length, rid="TYPO", cat="TYPOS", reps=("a",)):
    return {"offset": offset, "length": length, "message": "msg",
            "rule": {"id": rid, "category": {"id": cat}},
            "replacements": [{"value": v} for v in reps]}


def test_basic_and_language_mapping(monkeypatch):
    seen = {}

    def handler(req):
        seen["body"] = req.content.decode()
        return httpx.Response(200, json={"matches": [lt_match(0, 3, reps="abcdefg")]})

    fake_lt(monkeypatch, handler)
    r = client.post("/check", json={"language": "en", "text": "teh cat"})
    assert r.status_code == 200
    assert "language=en-GB" in seen["body"]
    m = r.json()["matches"][0]
    assert (m["offset"], m["length"], m["rule_id"], m["category"]) == (0, 3, "TYPO", "TYPOS")
    assert len(m["replacements"]) == 5


def test_es_language(monkeypatch):
    seen = {}

    def handler(req):
        seen["body"] = req.content.decode()
        return httpx.Response(200, json={"matches": []})

    fake_lt(monkeypatch, handler)
    client.post("/check", json={"language": "es", "text": "hola"})
    assert "language=es" in seen["body"] and "es-" not in seen["body"]


def test_emoji_offsets_converted(monkeypatch):
    # "😀 hola mundo": emoji = 2 UTF-16 units, so "mundo" is at UTF-16 offset 8, code point 7
    text = "😀 hola mundo"
    fake_lt(monkeypatch, lambda req: httpx.Response(200, json={"matches": [lt_match(8, 5)]}))
    m = client.post("/check", json={"language": "es", "text": text}).json()["matches"][0]
    assert (m["offset"], m["length"]) == (7, 5)
    assert text[m["offset"]:m["offset"] + m["length"]] == "mundo"


def test_emoji_inside_match(monkeypatch):
    text = "a😀b c"  # match covers "😀b": UTF-16 offset 1, length 3
    fake_lt(monkeypatch, lambda req: httpx.Response(200, json={"matches": [lt_match(1, 3)]}))
    m = client.post("/check", json={"language": "en", "text": text}).json()["matches"][0]
    assert (m["offset"], m["length"]) == (1, 2)


def test_too_long():
    r = client.post("/check", json={"language": "en", "text": "a" * 5001})
    assert r.status_code == 413


def test_bad_language():
    assert client.post("/check", json={"language": "fr", "text": "x"}).status_code == 422


def test_lt_down(monkeypatch):
    def handler(req):
        raise httpx.ConnectError("down")

    fake_lt(monkeypatch, handler)
    assert client.post("/check", json={"language": "en", "text": "x"}).status_code == 502
    assert client.get("/health").json() == {"ok": True, "languagetool": False}


def test_health_up(monkeypatch):
    fake_lt(monkeypatch, lambda req: httpx.Response(200, json=[]))
    assert client.get("/health").json() == {"ok": True, "languagetool": True}
