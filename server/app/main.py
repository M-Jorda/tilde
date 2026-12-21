"""Tilde PC service: thin FastAPI wrapper around a local LanguageTool."""
import hmac
import os
from typing import Literal

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from .ai.api import router as ai_router

MAX_CHARS = 5000
LANG_MAP = {"es": "es", "en": "en-GB"}


def lt_url() -> str:
    return os.environ.get("LANGUAGETOOL_URL", "http://localhost:8010").rstrip("/")


class CheckRequest(BaseModel):
    language: Literal["es", "en"]
    text: str


class Match(BaseModel):
    offset: int
    length: int
    message: str
    rule_id: str
    category: str
    replacements: list[str]


class CheckResponse(BaseModel):
    matches: list[Match]


app = FastAPI(title="Tilde service")
app.include_router(ai_router)


@app.middleware("http")
async def require_access_key(request: Request, call_next):
    """When TILDE_ACCESS_KEY is set, every request must carry it."""
    key = os.environ.get("TILDE_ACCESS_KEY", "")
    given = request.headers.get("x-tilde-key", "")
    if key and not hmac.compare_digest(given.encode(), key.encode()):
        return JSONResponse({"detail": "access key required"}, status_code=401)
    return await call_next(request)


def make_client() -> httpx.AsyncClient:
    """Factory, overridden in tests to inject a mock transport."""
    return httpx.AsyncClient(timeout=15)


def utf16_to_cp(text: str, units: int) -> int:
    """Convert an offset in UTF-16 code units into a code point index."""
    count = 0
    for i, ch in enumerate(text):
        if count >= units:
            return i
        count += 2 if ord(ch) > 0xFFFF else 1
    return len(text)


@app.post("/check", response_model=CheckResponse)
async def check(req: CheckRequest) -> CheckResponse:
    if len(req.text) > MAX_CHARS:
        raise HTTPException(413, f"text too long (max {MAX_CHARS} characters)")
    try:
        async with make_client() as client:
            r = await client.post(
                f"{lt_url()}/v2/check",
                data={"language": LANG_MAP[req.language], "text": req.text},
            )
            r.raise_for_status()
            data = r.json()
    except (httpx.HTTPError, ValueError):
        raise HTTPException(502, "LanguageTool unavailable")
    out = []
    for m in data.get("matches", []):
        start16, len16 = m["offset"], m["length"]
        start = utf16_to_cp(req.text, start16)
        end = utf16_to_cp(req.text, start16 + len16)
        rule = m.get("rule", {})
        out.append(
            Match(
                offset=start,
                length=end - start,
                message=m.get("message", ""),
                rule_id=rule.get("id", ""),
                category=rule.get("category", {}).get("id", ""),
                replacements=[x["value"] for x in m.get("replacements", [])][:5],
            )
        )
    return CheckResponse(matches=out)


@app.get("/health")
async def health() -> dict:
    try:
        async with make_client() as client:
            r = await client.get(f"{lt_url()}/v2/languages")
            ok = r.status_code == 200
    except httpx.HTTPError:
        ok = False
    return {"ok": True, "languagetool": ok}
