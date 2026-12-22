"""Who may use which credentials."""
import pytest

from app.ai.providers import Caller, gemini
from app.auth import identify


@pytest.fixture(autouse=True)
def keys(monkeypatch):
    monkeypatch.setenv("TILDE_ACCESS_KEY", "mine")
    monkeypatch.setenv("TILDE_GUEST_KEY", "theirs")
    monkeypatch.setenv("GEMINI_API_KEY", "server-key")


def used_key(headers):
    provider = gemini.provider.for_caller(identify(headers))
    return provider and provider.key


def test_owner():
    assert identify({"x-tilde-key": "mine"}).owner
    assert used_key({"x-tilde-key": "mine"}) == "server-key"


def test_guest_only_uses_their_own_key():
    assert not identify({"x-tilde-key": "theirs"}).owner
    assert used_key({"x-tilde-key": "theirs"}) is None
    assert used_key({"x-tilde-key": "theirs", "x-gemini-key": "own"}) == "own"


def test_unknown_caller_is_refused():
    assert identify({}) is None
    assert identify({"x-tilde-key": "wrong"}) is None


def test_without_access_key_nobody_is_owner(monkeypatch):
    monkeypatch.delenv("TILDE_ACCESS_KEY")
    monkeypatch.delenv("TILDE_GUEST_KEY")
    assert identify({"x-tilde-key": ""}) == Caller(env_gemini=True)
