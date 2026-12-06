"""semantic — 의미 누수 LLM 검수(자문·기록만, 비차단).

**scored judge·임계 T 없음** — semantic은 게시를 막지 않는다(안전 권위 = gate①·② 결정적).
자문(기록만) 플래그 + 관측 마커 → 어드민 검수 신호다. 모델 = **상위 추론 티어**(자문, — 잡 설정 주입). **배치
= 위험 신호 6종 붙은 뷰 전수 + clean(무신호) 뷰 샘플링**(2b 택일 —
gate가 안전 권위라 semantic 축소는 안전 무영향, clean backstop만 표본화). 예외·실패는 마커와 함께.

**판정 채널 = 구조화 JSON**(`llm/prompts_semantic.py`). 응답 첫 낱말이 `LEAK`인지 보던 산문 채널은
실 모델 앞에서 전량 무판정으로 무너졌다(전 행 false + note에 보고서 전문). 판정은 파싱값으로만
쓰고, **파싱 실패는 무판정(`failed=True`)**으로 떨어뜨린다 — 못 읽은 응답을 통과로 위장하지
않는다. `note`는 응답 원문 보관(진단용)이고 판정 근거가 아니다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from llm.prompts_semantic import (
    SEMANTIC_PROMPT_VERSION,
    SEMANTIC_SCHEMA,
    SEMANTIC_SEVERITIES,
    SEMANTIC_SYSTEM,
    SEVERITY_NONE,
    semantic_user_prompt,
)
from orchestration.hashing import input_hash

if TYPE_CHECKING:
    from collections.abc import Collection, Sequence

    from llm.client_extract import StructuredExtractionClient

    from pipeline.materialize.models import ViewKey
    from pipeline.materialize.signals import RiskSignals


@dataclass(frozen=True)
class SemanticEvidence:
    """자문 근거 1건 — **위치**(뷰 payload 필드 경로·섹션)와 사유. 문장 원문은 싣지 않는다.

    검수 화면은 이 위치로 해당 필드를 열어 확인한다. 원문을 복사해 두면 자문 기록이 게시본과
    별개로 늙는 두 번째 사본이 된다(교정 후에도 옛 문장을 가리키는 근거).
    """

    location: str
    reason: str = ""
    future_ordinal: int | None = None  # 어느 회차 정보의 선행 노출인가(모델이 짚었을 때만)

    def as_dict(self) -> dict[str, Any]:
        return {
            "location": self.location,
            "reason": self.reason,
            "future_ordinal": self.future_ordinal,
        }


@dataclass(frozen=True)
class SemanticReview:
    """의미 누수 자문 기록(비차단) — 판정은 게시를 막지 않는다. DB 권위.

    식별 키 = **(뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전)**(승계·재사용의 축).
    전체 입력 해시가 아니다: 링크 승인·회차명 교정 같은 데이터-only 변경으로 재물질화된 뷰는 자문
    대상(프로즈·조립)이 불변이라 **직전 기록을 그대로 승계**한다.

    `severity`·`evidence`는 구조화 응답의 파싱분이다 — `leak_suspected` 하나로는 검수자가 무엇을
    볼지 정할 수 없다(어느 필드가·얼마나 급한가).
    """

    key: ViewKey
    leak_suspected: bool
    note: str = ""
    failed: bool = False  # 호출 실패·예외·파싱 실패(마커와 함께, 무판정 통과 0)
    prose_hash: str = ""
    prompt_version: str = SEMANTIC_PROMPT_VERSION
    severity: str = SEVERITY_NONE
    evidence: tuple[SemanticEvidence, ...] = ()

    def evidence_json(self) -> list[dict[str, Any]]:
        """근거 목록 JSONB 직렬화(semantic_review.evidence 컬럼)."""
        return [e.as_dict() for e in self.evidence]

    def review_key(self) -> tuple[int, int, str, str, str, str]:
        return review_key(self.key, self.prose_hash, self.prompt_version)


def review_key(
    key: ViewKey, prose_hash: str, prompt_version: str
) -> tuple[int, int, str, str, str, str]:
    """자문 기록 식별 키 — (뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전)."""
    return (key.anime_id, key.boundary_n, key.lang, key.block_type, prose_hash, prompt_version)


@dataclass(frozen=True)
class SemanticCandidate:
    """semantic 배치 후보 — 뷰 키 + 신호 여부(신호 뷰 전수 / clean 샘플) + 프로즈 영향 해시.

    `prose_hash` = 자문 대상의 콘텐츠 버전(해시 2층). 직전 기록과 같으면 배치에서 빠진다.
    """

    key: ViewKey
    signals: RiskSignals
    prose_hash: str = ""


def _bucket(key: ViewKey) -> float:
    """뷰 키의 결정적 버킷(0~1) — Math.random 없이 표본 안정성(재현). content-addressed."""
    digest = input_hash(key.as_dict())
    return int(digest[:8], 16) / 0xFFFFFFFF


def select_semantic_batch(
    candidates: Sequence[SemanticCandidate],
    *,
    clean_sample_rate: float,
    reviewed: Collection[tuple[int, int, str, str, str, str]] = (),
    prompt_version: str = SEMANTIC_PROMPT_VERSION,
) -> list[SemanticCandidate]:
    """ 배치 — 위험 신호 뷰 전수 + clean 뷰 결정적 샘플(전 뷰 아님).

    `clean_sample_rate` ∈ [0,1] = clean 뷰 표본 비율(잡 설정 — 안전 무영향이라 축소 가능). 신호 뷰는
    비율 무관 전수(backstop 아니라 실검수 대상).

    **프로즈 영향 해시 불변 재물질화 뷰는 제외**한다: `reviewed`에 같은 식별 키
    (뷰 4튜플·프로즈 해시·프롬프트 버전)의 직전 자문이 있으면 자문 대상이 불변이므로 재호출하지
    않고 그 기록을 승계한다. 신호 뷰도 예외가 아니다 — 신호는 delta·gate 유래라 프로즈가 같으면
    직전 자문의 판정 근거도 같다.
    """
    seen = set(reviewed)
    batch: list[SemanticCandidate] = []
    for cand in candidates:
        if seen and review_key(cand.key, cand.prose_hash, prompt_version) in seen:
            continue  # 직전 자문 승계(LLM 콜 0 — 데이터-only 재물질화).
        if not cand.signals.is_clean:
            batch.append(cand)  # 신호 뷰 전수.
        elif _bucket(cand.key) < clean_sample_rate:
            batch.append(cand)  # clean 뷰 결정적 표본.
    return batch


def run_semantic(
    batch: Sequence[SemanticCandidate],
    payloads: dict[tuple[int, int, str, str], str],
    *,
    llm: StructuredExtractionClient,
    model: str,
) -> list[SemanticReview]:
    """자문 검수 — 배치 뷰별 LLM 호출, 누수 의심 기록(비차단). 실패는 마커와 함께(조용한 성공 금지).

    `payloads` = 뷰 키 튜플 → 검수 대상 텍스트. 판정은 게시를 막지 않는다(기록만, scored T 없음).
    """
    reviews: list[SemanticReview] = []
    for cand in batch:
        marker = (cand.key.anime_id, cand.key.boundary_n, cand.key.lang, cand.key.block_type)
        text = payloads.get(marker, "")
        reviews.append(_review_one(cand.key, text, llm=llm, model=model, prose_hash=cand.prose_hash))
    return reviews


def _review_one(
    key: ViewKey, text: str, *, llm: StructuredExtractionClient, model: str, prose_hash: str = ""
) -> SemanticReview:
    user = semantic_user_prompt(text, lang=key.lang)  # 자문 산출 언어 = 뷰 언어.
    try:
        out = _call(llm, model=model, user=user)
    except Exception:
        return SemanticReview(
            key=key,
            leak_suspected=False,
            note="semantic 호출 실패",
            failed=True,
            prose_hash=prose_hash,
        )
    parsed = parse_semantic_output(out)
    if parsed is None:
        # 못 읽은 응답 = **무판정**이다. 종전처럼 첫 낱말로 추정하면 산문 보고서가 전부 '누수 없음'이
        # 되고, 리뷰가 실제로 지적해도 신호가 서지 않는다(실측 54행 전량 false).
        return SemanticReview(
            key=key, leak_suspected=False, note=out.strip(), failed=True, prose_hash=prose_hash
        )
    leak, severity, evidence = parsed
    return SemanticReview(
        key=key,
        leak_suspected=leak,
        note=out.strip(),  # 원문 보관(진단) — 판정은 파싱값이 진다.
        prose_hash=prose_hash,
        severity=severity,
        evidence=evidence,
    )


def _call(llm: StructuredExtractionClient, *, model: str, user: str) -> str:
    """자문 1콜 — `SEMANTIC_SCHEMA`를 provider가 강제한다(산문 채널 없음).

    종전에는 클라이언트가 `complete_structured`를 갖고 있으면 쓰고 없으면 산문 채널로 떨어졌다.
    그 폴백이 곧 이 모듈이 막으려던 사고의 통로다 — 산문 채널에서는 형식이 프롬프트 문면 운에
    좌우되고, 실 모델은 보고서 산문을 돌려줘 전 행이 무판정으로 굳었다(실측 54행). 강제를
    선택지로 두지 않으면 그 조합 자체가 성립하지 않는다: 스키마를 못 받는 클라이언트는
    여기서 AttributeError로 즉시 드러난다(조용한 격하 금지).
    """
    return llm.complete_structured(
        model=model,
        system=SEMANTIC_SYSTEM,
        user=user,
        schema=SEMANTIC_SCHEMA,
        purpose="materialize:semantic",
    )


def parse_semantic_output(raw: str) -> tuple[bool, str, tuple[SemanticEvidence, ...]] | None:
    """구조화 자문 응답 파싱 — (누수 의심, 심각도, 근거). 계약 위반이면 None(=무판정).

    허용 범위는 **코드 펜스 제거까지**다: 모델이 ```json 블록으로 감싸는 것은 채널 형식 차이지
    판정 형식 위반이 아니다. 그 밖의 산문 응답·`leak_suspected` 결손·불리언 아님은 전부 None이다 —
    여기서 관대해지면 판정이 다시 추정으로 돌아간다.
    """
    body = _unfence(raw)
    if not body:
        return None
    try:
        payload = json.loads(body)
    except (ValueError, TypeError):
        return None
    if not isinstance(payload, dict):
        return None
    leak = payload.get("leak_suspected")
    if not isinstance(leak, bool):
        return None
    severity = payload.get("severity", SEVERITY_NONE)
    if not isinstance(severity, str) or severity not in SEMANTIC_SEVERITIES:
        severity = SEVERITY_NONE  # 어휘 밖 등급은 무등급 취급(판정 자체는 성립).
    return leak, severity, _evidence_of(payload.get("evidence"))


def _evidence_of(raw: Any) -> tuple[SemanticEvidence, ...]:
    """근거 배열 정규화 — 위치 없는 항목은 버린다(가리키는 곳 없는 근거는 근거가 아니다)."""
    if not isinstance(raw, list):
        return ()
    out: list[SemanticEvidence] = []
    for item in raw:
        if not isinstance(item, dict):
            continue
        location = item.get("location")
        if not isinstance(location, str) or not location.strip():
            continue
        out.append(
            SemanticEvidence(
                location=location.strip(),
                reason=str(item.get("reason", "")).strip(),
                future_ordinal=_ordinal(item.get("future_ordinal")),
            )
        )
    return tuple(out)


def _ordinal(value: Any) -> int | None:
    """회차 번호 정규화 — 불리언은 int의 하위형이라 명시적으로 배제한다(True가 1회차가 되지 않게)."""
    return value if isinstance(value, int) and not isinstance(value, bool) else None


def _unfence(raw: str) -> str:
    """```json 코드 펜스 제거(채널 형식 차이) — 그 밖의 산문은 손대지 않는다."""
    text = (raw or "").strip()
    if not text.startswith("```"):
        return text
    lines = text.splitlines()
    if len(lines) < 2:
        return ""
    body = lines[1:-1] if lines[-1].strip().startswith("```") else lines[1:]
    return "\n".join(body).strip()


@dataclass
class InMemorySemanticReviewSink:
    """`SemanticReviewSink` 결정적 구현 — 자문 기록 수집(테스트·구조 E2E 기판).

    `reviewed_keys`는 배치 선정의 승계 축이다(같은 식별 키의 직전 자문이 있으면 재호출 0).
    """

    reviews: list[SemanticReview] = field(default_factory=list)
    _by_key: dict[tuple[int, int, str, str, str, str], int] = field(default_factory=dict)

    def record(self, reviews: Sequence[SemanticReview]) -> None:
        for review in reviews:
            key = review.review_key()
            if key in self._by_key:
                self.reviews[self._by_key[key]] = review  # 같은 식별 키 = 같은 자문 대상(덮어쓰기).
                continue
            self._by_key[key] = len(self.reviews)
            self.reviews.append(review)

    def reviewed_keys(self, anime_id: int) -> set[tuple[int, int, str, str, str, str]]:
        return {key for key in self._by_key if key[0] == anime_id}

    def rekey(self, key: ViewKey, old_prose_hash: str, new_prose_hash: str, prompt_version: str) -> None:
        """같은 게시본의 자문을 새 프로즈 해시로 옮긴다 — 새 키에 이미 기록이 있으면 손대지 않는다."""
        old = review_key(key, old_prose_hash, prompt_version)
        new = review_key(key, new_prose_hash, prompt_version)
        if old not in self._by_key or new in self._by_key:
            return
        index = self._by_key.pop(old)
        self.reviews[index] = replace(self.reviews[index], prose_hash=new_prose_hash)
        self._by_key[new] = index


# 프롬프트 버전 재노출(자문 식별 키·감사).
SEMANTIC_VERSION = SEMANTIC_PROMPT_VERSION
