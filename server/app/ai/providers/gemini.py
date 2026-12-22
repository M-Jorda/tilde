"""Gemini REST API, with the caller's own key, or GEMINI_API_KEY when they may use it."""
import base64
import os

import httpx

from . import Caller, ProviderError

URL = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"


class Gemini:
    name = "gemini"
    priority = 1

    def __init__(self, key: str = "") -> None:
        self.key = key

    def for_caller(self, caller: Caller):
        key = caller.gemini_key or (os.environ.get("GEMINI_API_KEY", "") if caller.env_gemini else "")
        return Gemini(key) if key else None

    def available(self) -> bool:
        return bool(self.key)

    def client(self) -> httpx.Client:
        """Factory, overridden in tests."""
        return httpx.Client(timeout=60)

    def complete(self, system: str, user: str, schema: dict, audio: bytes | None = None) -> str:
        parts: list[dict] = [{"text": user}]
        if audio is not None:
            parts.append({"inline_data": {"mime_type": "audio/wav", "data": base64.b64encode(audio).decode()}})
        body = {
            "system_instruction": {"parts": [{"text": system + "\nJSON schema: " + str(schema)}]},
            "contents": [{"role": "user", "parts": parts}],
            "generationConfig": {"responseMimeType": "application/json"},
        }
        model = os.environ.get("GEMINI_MODEL", "gemini-flash-latest")
        try:
            with self.client() as client:
                r = client.post(
                    URL.format(model=model), json=body,
                    headers={"x-goog-api-key": self.key},
                )
                r.raise_for_status()
                return r.json()["candidates"][0]["content"]["parts"][0]["text"]
        except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as e:
            raise ProviderError(type(e).__name__) from e


provider = Gemini()
