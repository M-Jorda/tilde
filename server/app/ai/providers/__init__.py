"""AI providers. Each module of this package exposes `provider`, discovered at runtime,
so that a distribution can simply leave a provider file out."""
import importlib
import os
import pkgutil
from typing import Protocol


class ProviderError(Exception):
    """The provider could not answer (missing, timeout, bad response)."""


class Provider(Protocol):
    name: str
    priority: int  # lower is tried first

    def available(self) -> bool: ...

    def complete(self, system: str, user: str, schema: dict, audio: bytes | None = None) -> str:
        """Return the raw JSON text of the answer, or raise ProviderError."""


def load() -> list[Provider]:
    """Providers usable now, best first. TILDE_PROVIDERS ("a,b") restricts and orders them."""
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
    return [p for p in found if p.available()]
