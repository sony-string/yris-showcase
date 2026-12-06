"""자막 줄거리 판 레코드 빌더 — 인메모리·PG 저장소 스위트가 같은 레코드로 같은 의미론을 잰다.

문장은 합성 영어 문장이다(실제 작품 자막·줄거리를 레포에 넣지 않는다).
"""

from __future__ import annotations

from dataclasses import replace
from datetime import UTC, datetime
from typing import Any

from pipeline.subtitle.synopsis.store import (
    ISOLATION_TOO_FEW_SENTENCES,
    NAME_SOURCE_LABEL,
    NAME_SOURCE_SPOKEN,
    SENTENCE_ACCEPTED,
    SENTENCE_DROPPED,
    STATUS_ACCEPTED,
    STATUS_ISOLATED,
    NameTableEntry,
    SynopsisRecord,
    SynopsisSentence,
)

ANIME = 153288
DECIDED_AT = datetime(2026, 10, 4, 3, 0, tzinfo=UTC)


def accepted_sentence(
    seq: int, *, lines: tuple[int, ...] = (10, 11), rewritten: bool = False
) -> SynopsisSentence:
    return SynopsisSentence(
        seq=seq,
        text=f"Kafka cleared debris in scene {seq}.",
        line_anchors=lines,
        state=SENTENCE_ACCEPTED,
        rewritten=rewritten,
        verdict="supported",
        verifier_reason="the cited lines show it",
    )


def dropped_sentence(seq: int, *, defects: tuple[str, ...] = ("roster_name_leak",)) -> SynopsisSentence:
    return SynopsisSentence(
        seq=seq,
        text=f"A stranger appeared in scene {seq}.",
        line_anchors=(20,),
        state=SENTENCE_DROPPED,
        defects=defects,
        verdict="unsupported",
        verifier_reason="no line names this person",
    )


def accepted_record(ordinal: int = 3, **overrides: Any) -> SynopsisRecord:
    base = SynopsisRecord(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        status=STATUS_ACCEPTED,
        input_hash="h-accepted",
        model="gpt-6.1-sol",
        prompt_version="p1",
        rewrite_prompt_version="r1",
        verifier_model="gemini-3.8-flash",
        verifier_prompt_version="v1",
        rule_version="rules-1",
        track="cc",
        subtitle_digest="d" * 64,
        line_count=412,
        cut_line=380,
        ending_source="timing",
        preview_start=395,
        recap_lines=(3, 4, 5),
        opaque_speakers=2,
        name_table=(
            NameTableEntry("Kafka", "カフカ", 1, NAME_SOURCE_SPOKEN, f"{ANIME}:character:kafka-hibino"),
            NameTableEntry("Leno", "レノ", 2, NAME_SOURCE_LABEL),
        ),
        overview_digest="o" * 64,
        basis_decided_at=DECIDED_AT,
        rewrite_rounds=1,
        stats={"dropped": 1, "unsupported": 1},
        generated_trace_id="trace-1",
        sentences=(*(accepted_sentence(n) for n in range(1, 6)), dropped_sentence(6)),
    )
    return replace(base, **overrides)


def isolated_record(ordinal: int = 3, **overrides: Any) -> SynopsisRecord:
    base = accepted_record(
        ordinal,
        status=STATUS_ISOLATED,
        isolation_reason=ISOLATION_TOO_FEW_SENTENCES,
        input_hash="h-isolated",
        sentences=(dropped_sentence(1), dropped_sentence(2, defects=("term_unverified",))),
    )
    return replace(base, **overrides)
