"""Who is calling, and therefore which AI credentials may be used.

- owner: presents TILDE_ACCESS_KEY. May use every provider, including the ones of this computer.
- guest: presents TILDE_GUEST_KEY. Only with their own Gemini key (X-Gemini-Key header).
- local: no access key is configured. A single self-hosting user: the GEMINI_API_KEY of
  this service is usable, the owner-only providers are not (fail closed).
"""
import hmac
import os

from .ai.providers import Caller


def _matches(given: str, variable: str) -> bool:
    expected = os.environ.get(variable, "")
    return bool(expected) and hmac.compare_digest(given.encode(), expected.encode())


def identify(headers) -> Caller | None:
    """None means the request must be refused."""
    given = headers.get("x-tilde-key", "")
    own = headers.get("x-gemini-key", "").strip()
    if _matches(given, "TILDE_ACCESS_KEY"):
        return Caller(owner=True, env_gemini=True, gemini_key=own)
    if _matches(given, "TILDE_GUEST_KEY"):
        return Caller(gemini_key=own)
    if os.environ.get("TILDE_ACCESS_KEY") or os.environ.get("TILDE_GUEST_KEY"):
        return None
    return Caller(env_gemini=True, gemini_key=own)
