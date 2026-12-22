"""AI endpoints. A null result means "no verified AI answer": never an error for the app."""
import asyncio
import base64
import binascii
from typing import Literal

from fastapi import APIRouter, HTTPException, Request
from pydantic import BaseModel, Field

from . import checks, flows, providers
from .queue import runner

router = APIRouter()

Language = Literal["es", "en"]
Priority = Literal["interactive", "background"]
NAMES = {"es": "Spanish (Spain)", "en": "international English"}


class ExplainRequest(BaseModel):
    language: Language
    sentence: str = Field(max_length=1000)
    start: int = Field(ge=0)
    length: int = Field(gt=0)
    quoted: str
    message: str = Field(default="", max_length=500)
    priority: Priority = "interactive"


class Explanation(BaseModel):
    explanation: str = Field(max_length=800)
    correction: str = Field(max_length=200)
    corrected_sentence: str = Field(max_length=1200)
    example: str = Field(max_length=300)


class ExerciseRequest(BaseModel):
    language: Language
    faults: list[str] = Field(max_length=20)
    count: int = Field(default=3, ge=1, le=5)
    priority: Priority = "background"


class Exercise(BaseModel):
    prompt: str = Field(max_length=300)
    answer: str = Field(max_length=60)
    hint: str = Field(max_length=150)


class ExerciseBatch(BaseModel):
    exercises: list[Exercise] = Field(max_length=5)


async def queued(priority: str, job):
    return await asyncio.wrap_future(runner.submit(priority, job))


class PronunciationRequest(BaseModel):
    language: Language
    sentence: str = Field(max_length=300)
    audio_base64: str = Field(max_length=2_000_000)  # WAV, about 45 s at 16 kHz mono
    priority: Priority = "interactive"


class WordComment(BaseModel):
    word: str = Field(max_length=40)
    comment: str = Field(max_length=300)


class Pronunciation(BaseModel):
    summary: str = Field(max_length=600)
    words: list[WordComment] = Field(max_length=8)


@router.post("/pronunciation")
async def pronunciation(req: PronunciationRequest, request: Request) -> dict:
    try:
        audio = base64.b64decode(req.audio_base64, validate=True)
    except binascii.Error:
        raise HTTPException(422, "invalid audio")
    system = (
        f"The audio is a learner reading `sentence` in {NAMES[req.language]}. Comment IN FRENCH on sounds "
        "and word stress. Hesitations and speed are not faults. `words` lists only words of `sentence`."
    )

    def check(out: Pronunciation) -> list[str]:
        said = {w.lower() for w in checks.WORD.findall(req.sentence)}
        return [f"`{w.word}` is not in the sentence" for w in out.words if w.word.lower() not in said]

    candidates = providers.load(request.state.caller)
    result, provider = await queued(req.priority, lambda: flows.run(
        candidates, system, {"sentence": req.sentence}, Pronunciation, check, audio))
    return {"result": result and result.model_dump(), "provider": provider}


@router.get("/ai/status")
def status(request: Request) -> dict:
    return {"providers": [p.name for p in providers.load(request.state.caller)]}


@router.post("/explain")
async def explain(req: ExplainRequest, request: Request) -> dict:
    if req.sentence[req.start:req.start + req.length] != req.quoted:
        raise HTTPException(422, "the quoted fault is not at this position in the sentence")
    system = (
        f"You are a {NAMES[req.language]} teacher. Explain IN FRENCH the fault `quoted`, at code point "
        "`start` of `sentence`. `correction` replaces exactly `quoted`; `corrected_sentence` is `sentence` "
        f"with only that replacement. `example` is one new short sentence in {NAMES[req.language]}."
    )
    payload = req.model_dump(exclude={"priority"})
    candidates = providers.load(request.state.caller)
    result, provider = await queued(req.priority, lambda: flows.run(
        candidates, system, payload, Explanation, lambda out: checks.explanation_problems(req, out)))
    return {"result": result and result.model_dump(), "provider": provider}


@router.post("/exercises")
async def exercises(req: ExerciseRequest, request: Request) -> dict:
    system = (
        f"Write up to {req.count} fill-in-the-blank exercises in {NAMES[req.language]} training the fault "
        "types in `faults`. Each prompt has exactly one blank written ___ with a single possible answer; "
        "`hint` is in French."
    )

    def check(batch: ExerciseBatch) -> list[str]:
        return [p for ex in batch.exercises for p in checks.exercise_problems(req.language, ex)]

    candidates = providers.load(request.state.caller)
    result, provider = await queued(req.priority, lambda: flows.run(
        candidates, system, {"faults": req.faults}, ExerciseBatch, check))
    return {"result": result and result.model_dump(), "provider": provider}
