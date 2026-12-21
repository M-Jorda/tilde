"""Regenerates app/src/main/assets/vocab/*.txt from wordfreq (pip install wordfreq)."""
from pathlib import Path

from wordfreq import top_n_list

OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/vocab"
# Band C2 ends at rank 12000 (core/src/vocabulary.rs).
SIZE = 12000

for lang in ("es", "en"):
    words = [w for w in top_n_list(lang, 30000) if w.isalpha() and len(w) > 2]
    (OUT / f"{lang}.txt").write_text("\n".join(words[:SIZE]) + "\n", encoding="utf-8")
