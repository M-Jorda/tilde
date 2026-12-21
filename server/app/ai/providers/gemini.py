"""Gemini REST API, with the key of whoever runs this service (GEMINI_API_KEY)."""
import base64
import os

import httpx

from . import ProviderError

URL = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"


class Gemini:
    name = "gemini"
    priority = 1

    def available(self) -> bool:
        return bool(os.environ.get("GEMINI_API_KEY"))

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
                    headers={"x-goog-api-key": os.environ.get("GEMINI_API_KEY", "")},
                )
                r.raise_for_status()
                return r.json()["candidates"][0]["content"]["parts"][0]["text"]
        except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as e:
            raise ProviderError(type(e).__name__) from e


provider = Gemini()
