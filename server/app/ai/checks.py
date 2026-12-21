"""Code checks on AI output: anything the model invented is a bug."""
import re

from wordfreq import zipf_frequency

WORD = re.compile(r"[^\W\d_]+(?:['’][^\W\d_]+)?")


def unknown_words(sentence: str, language: str) -> list[str]:
    """Words absent from the language. Capitalised words are tolerated (names)."""
    return [
        w for w in WORD.findall(sentence)
        if not w[0].isupper() and zipf_frequency(w.replace("’", "'"), language) == 0
    ]


def apply_fix(sentence: str, start: int, length: int, replacement: str) -> str:
    """Offsets in code points, which is how Python indexes strings."""
    return sentence[:start] + replacement + sentence[start + length:]


def explanation_problems(req, out) -> list[str]:
    problems = []
    fixed = apply_fix(req.sentence, req.start, req.length, out.correction)
    if out.corrected_sentence != fixed:
        problems.append("corrected_sentence changes more than the fault")
    if not out.correction.strip() or out.correction == req.quoted:
        problems.append("correction is empty or identical to the fault")
    if bad := unknown_words(out.example, req.language):
        problems.append(f"example has unknown words: {', '.join(bad)}")
    if not out.example.strip() or not out.explanation.strip():
        problems.append("empty explanation or example")
    return problems


def exercise_problems(language: str, ex) -> list[str]:
    problems = []
    if ex.prompt.count("___") != 1:
        problems.append("prompt needs exactly one blank")
    if not ex.answer.strip() or "___" in ex.answer:
        problems.append("invalid answer")
    elif ex.answer.lower() in ex.prompt.lower().split():
        problems.append("the prompt gives the answer away")
    if bad := unknown_words(ex.prompt.replace("___", ex.answer), language):
        problems.append(f"unknown words: {', '.join(bad)}")
    return problems
