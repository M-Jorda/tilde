"""AI providers. Each module of this package exposes `provider`, discovered at runtime,
so that a distribution can simply leave a provider file out."""
import importlib
import os
import pkgutil
from dataclasses import dataclass
from typing import Protocol


class ProviderError(Exception):
    """The provider could not answer (missing, timeout, bad response)."""


@dataclass(frozen=True)
class Caller:
    """What a request is allowed to use (see app/auth.py)."""
    owner: bool = False  # may use the providers tied to this computer's own account
    env_gemini: bool = False  # may use the GEMINI_API_KEY of this service
    gemini_key: str = ""  # the caller's own key, never stored


class Provider(Protocol):
    name: str
    priority: int  # lower is tried first

    def for_caller(self, caller: Caller) -> "Provider | None":
        """The provider as this caller may use it."""

    def available(self) -> bool: ...

    def complete(self, system: str, user: str, schema: dict, audio: bytes | None = None) -> str:
        """Return the raw JSON text of the answer, or raise ProviderError."""


def load(caller: Caller) -> list[Provider]:
    """Providers usable now by this caller, best first. TILDE_PROVIDERS ("a,b") restricts and orders them."""
    found = [
        importlib.import_module(f"{__name__}.{m.name}").provider
        for m in pkgutil.iter_modules(__path__)
    ]
    wanted = [n.strip() for n in os.environ.get("TILDE_PROVIDERS", "").split(",") if n.strip()]
    if wanted:
        by_name = {p.name: p for p in found}
        found = [by_name[n] for n in wanted if n in by_name]
    else:
        found.sort(key=lambda p: p.priority)
    allowed = [p.for_caller(caller) for p in found]
    return [p for p in allowed if p is not None and p.available()]
