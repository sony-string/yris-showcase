"""내부 delta 출력 스키마 — JSON schema strict·추론-우선·닫힌 어휘.

**강제 방식**: 프로바이더 structured output(Gemini `responseSchema` — controlled generation)으로
스키마·enum·닫힌 어휘를 강제한다. 이 모듈은 그 스키마를 산출하고(닫힌 어휘 = vocab 정본), LLM
원응답을 파싱하며 structured output이 못 잡는 **구조 검증**(reasoning-후-답변 순서·필수 필드·타입)을
결정적으로 재확인한다. 라인 인용 실재·네임스페이스 형식·근거 없는 delta 같은 **의미 검증**은
grounding.py 소관이다.

⚠️ **reasoning 필드는 최상단**(delta보다 먼저 — 추론-후-답변, 품질 향상).
JSON 프로퍼티 순서는 의미가 없지만, 스키마는 reasoning을 먼저 나열하고 파서는 원응답의 첫 키가
reasoning인지 결정적으로 재확인한다(순서 강제). **fold_key는 LLM이 만들지 않는다**(모든 fold 키는 레지스트리
경유) —
LLM은 raw `name`·`entity_kind`·`confident`만 내고, 레지스트리가 결정적으로 민팅한다(생성/키 발급 분리).

**키 계열별 의미 검증**(fold 키 규약): 인물 필수 3블록은 `entity_kind`가 **블록→종류 결정적
매핑**과 일치해야 하고, 비인물 7블록은 payload의 지정 **주제어 필드**가 실재해야 한다. 어느 쪽이든
위반은 기존 실패 정책 경로(결정적 재호출 K회 → 격리)로 간다 — 키를 만들 수 없는 delta를 통과시키면
그 키가 다른 블록 체인을 오염시키거나(실측) 빈 delta가 '성공'한다.

LLM 출력에 회차 숫자 필드를 두지 않는다(스탬프는 코드). block도 콜 파라미터라 출력에 없다.

**payload 자리는 블록별로 닫힌다**: 자유 형식 object를 두면 provider가 강제할 형태가 없어 모델
어휘가 그대로 나오고(계약 필드 출현 0), 물질화가 전량 격리된다. 스키마·검증 모두 계약 유도
어휘(`block_payload`)를 쓴다 — 어휘 정본은 FE 뷰 계약 하나다.
"""

from __future__ import annotations

from dataclasses import dataclass
from functools import cache
from typing import TYPE_CHECKING, Any

from jsonschema import Draft202012Validator

from pipeline.extract.block_payload import (
    max_deltas,
    payload_required,
    payload_schema,
    summary_body_missing,
    topic_word,
)
from pipeline.extract.delta import RawCitation
from pipeline.extract.errors import ContinuationViolation, SchemaViolation
from pipeline.extract.line_markers import strip_line_markers
from pipeline.extract.vocab import (
    ABSENCE_FORBIDDEN_BLOCKS,
    DeltaKind,
    EntityKind,
    allowed_entity_kinds,
    entity_kind_for_block,
    is_valid_entity_kind,
    is_valid_kind,
    uses_topic_key,
)

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.extract.vocab import Block

# 원응답 최상단 필드 순서 계약 — reasoning이 반드시 먼저(추론-후-답변).
_REASONING_KEY = "reasoning"
_DELTAS_KEY = "deltas"
# 「이번 회차에 이 블록이 담을 사실이 없다」는 **명시 선언**. 이 채널이 없으면 '사건 없음'과
# '추출 실패'가 같은 barren으로 뭉개져 둘 다 격리로 끝난다 — 격리율만 보고는 진짜 누락을 찾을 수
# 없다(실측: 전투가 없던 회차와 전투 종결을 놓친 회차가 같은 격리 표시로 남았다).
_ABSENCE_KEY = "no_events"

# 「이 delta가 무엇을 이어받는가」 — 강화·소멸이 가리키는 **기존 항목 지목**(주제 키 블록 전용).
# 지목이 없던 동안 강화·소멸은 제 제목에서 새 주제 키를 받았고, fold는 키 단위라 그 순간 별개
# 카드로 영구 분열했다(실측: 강화 14건 중 6건이 기존 키에 붙지 못했고 주제 키 블록만 보면 6건 중
# 5건이다). 재사용 수단이 「같은 제목을 글자 그대로 다시 쓰기」뿐이라 표현이 흔들리면 그대로 갈렸다.
# 값은 후보 목록의 라벨 중 하나이며 빈 문자열이 「지목 없음」이다.
_CONTINUES_KEY = "continues"
# 「이어받지 않음」 표식. **빈 문자열을 쓸 수 없다** — provider가 응답 스키마의 빈 열거값을 거부한다
# (실측: `response_schema...enum[0]: cannot be empty` → INVALID_ARGUMENT로 주제 키 블록 전량 400,
# 격리율 0.625로 차단 전환). 그래서 지목 없음도 **실재하는 라벨 하나**로 표현하고, 파서가 그것을
# 빈 지목으로 되돌린다. 후보 제목과 겹칠 수 없는 형태를 쓴다(추출 언어는 영어이고 제목은 사물·사건
# 이름이라 괄호로 감싼 이 문구가 제목으로 나올 여지가 없다).
_NO_CONTINUATION_LABEL = "(no continuation)"
_NO_CONTINUATION = ""

# 지목을 요구하는 delta 종류 — 강화·소멸은 정의상 **앞선 무언가**를 전제한다.
_CONTINUING_KINDS = frozenset({DeltaKind.STRENGTHEN, DeltaKind.DISSIPATE})

# 「이미 적은 항목」 중 **이번 회차에 쓰였지만 새로 적을 사실이 없는 것**의 이름 목록(능력표 —
# 이미 적은 항목 목록이 있는 블록 전용). 추출은 새 사실이 있을 때만 delta를 내므로, 이 채널이
# 없으면 「이번 회차에 나온 능력」이라는 사실이 어디에도 남지 않아 뷰가 그 능력을 못 싣는다(실측:
# 회차에 능력 조각 0건 = 그 회차 능력표에 그 회차 능력 없음). 값은 목록의 이름 열거로 닫는다.
_USED_KNOWN_KEY = "used_known"


@dataclass(frozen=True)
class RawDelta:
    """파싱된 LLM delta 출력(전이) — 레지스트리 민팅 전. fold_key 없음(코드가 민팅)."""

    kind: DeltaKind
    entity_kind: EntityKind
    name: str  # raw 엔티티 이름(레지스트리가 정규화·민팅)
    confident: bool  # 확신 없으면 격리 ID(재사용 압력 문구 금지)
    payload: Mapping[str, Any]
    citations: Sequence[RawCitation]
    # 이어받는 기존 항목의 후보 라벨(주제 키 블록 전용). 빈 문자열 = 지목 없음 = 신규.
    # 민팅은 이 값이 있으면 **그 라벨의 기존 키**를 쓴다 — 제목 표현이 흔들려도 키가 흔들리지 않는다.
    continues: str = _NO_CONTINUATION


@dataclass(frozen=True)
class RawReasoning:
    """추론-우선 출력의 reasoning(전이·관측 로그용 — 게시 스키마 밖)."""

    citations: Sequence[RawCitation]
    note: str


@dataclass(frozen=True)
class RawExtraction:
    """한 (회차×블록) 콜의 파싱 결과 — reasoning 먼저, deltas 나중.

    `no_events` = 「이번 회차에 이 블록이 담을 사실이 없다」는 명시 선언(정상 0건 종료). 선언이
    없으면 False이고, 그때의 0건은 종전대로 barren(재호출·격리)이다 — 선언하지 않은 침묵을
    '없음'으로 읽으면 빈 delta가 성공하는 경로가 다시 열린다.
    """

    reasoning: RawReasoning
    deltas: Sequence[RawDelta]
    no_events: bool = False
    # 이번 회차에 쓰인 기존 항목 이름(목록의 이름 그대로 — 파서가 목록 밖 값을 걸러 낸다).
    used_known: tuple[str, ...] = ()


def _continuation_labels(block: Block, topic_candidates: Sequence[str]) -> tuple[str, ...]:
    """이 블록의 지목 후보 라벨(중복·공백 제거, 입력 순서 보존). 주제 키 블록이 아니면 빈 튜플.

    엔티티 키 블록은 이 채널을 갖지 않는다. 그쪽 키는 대장(레지스트리)을 경유해 **정규화된 이름
    완전 일치**로 이미 재사용되고, 이름이 고유명사라 모델이 그대로 반복한다(실측 고아 강화 8건 중
    1건, 그마저도 표현 흔들림이 아니라 오등재 건이었다). 두 채널을 겹쳐 두면 같은 재사용을 이름과
    지목 둘이 서로 다르게 말할 수 있어, 실패가 있는 자리에만 채널을 연다.
    """
    if not uses_topic_key(block):
        return ()
    if block.value == "timeline":
        # 타임라인은 회차당 사실이다 — 지목 채널을 열면 다른 회차의 유사 사건이 한 항목으로
        # 이어붙어 회차 앵커가 무너진다(실측: 1화·2화의 각각의 손가락 섭취가 2화 항목 하나로
        # 병합, 1화 축 소실). 후보를 주지 않으면 강화·소멸 어휘가 스키마에서 빠져(아래 후보 0
        # 규칙) 매 회차 신규로만 선다 — 사건 정정은 어드민 delta 교정 몫.
        return ()
    seen: dict[str, None] = {}
    for label in topic_candidates:
        cleaned = label.strip()
        # 빈 라벨은 provider가 열거값으로 받지 않고(빈 열거값 거부), 표식과 같은 라벨은 지목이
        # 「없음」으로 오독돼 대응 키를 잃는다 — 둘 다 후보에서 뺀다.
        if cleaned and cleaned != _NO_CONTINUATION_LABEL:
            seen.setdefault(cleaned, None)
    return tuple(seen)


def delta_output_schema(
    block: Block, topic_candidates: Sequence[str] = (), known_names: Sequence[str] = ()
) -> dict[str, Any]:
    """provider structured output용 JSON schema(strict·enum·reasoning 최상단·블록별 payload).

    `additionalProperties: false`로 닫고 enum으로 닫힌 어휘를 강제한다. reasoning을 properties의
    맨 앞에 두고 `propertyOrdering`으로 그 순서를 provider에 명시한다 — 추론-후-답변은 파서가
    거부 사유로 삼는 계약이라(첫 키 검사), 순서를 프롬프트 문면에만 맡기면 형식 하나 어긋난
    응답이 재호출 예산을 태우고 격리로 끝난다. 파서의 첫 키 검사는 그대로 둔다(강제의 안전망).
    payload 자리는 그 블록의 계약 유도 스키마다 — properties를 가지므로 provider 방언 변환에서
    '형태 없는 자유 object'로 빠지지 않고 실제로 강제된다.

    `entity_kind` 어휘는 **그 블록이 허용하는 값만**으로 닫는다(어휘 정본 = 블록→종류 매핑).
    다섯 종류를 다 열어 두면 전투 기록 콜이 setting delta를 내는 조합이 응답 형식상 합법이고,
    그것을 잡는 자리가 파이썬 게이트뿐이라 한 콜이 통째로 재호출·격리로 떨어진다(실측).
    """
    citation_schema = {
        "type": "object",
        "additionalProperties": False,
        "required": ["line", "quote"],
        "properties": {
            "line": {"type": "integer", "minimum": 1},
            "quote": {"type": "string"},
        },
    }
    absence_allowed = block not in ABSENCE_FORBIDDEN_BLOCKS
    used_labels = tuple(dict.fromkeys(n.strip() for n in known_names if n and n.strip()))
    top_level = (
        [_REASONING_KEY, _DELTAS_KEY]
        + ([_ABSENCE_KEY] if absence_allowed else [])
        + ([_USED_KNOWN_KEY] if used_labels else [])
    )
    labels = _continuation_labels(block, topic_candidates)
    # 지목 채널이 열린 블록에서 후보가 하나도 없으면(1화·그 블록 첫 산출) 강화·소멸은 성립할 수
    # 없다 — 가리킬 대상이 존재하지 않는다. 어휘에서 빼 provider가 먼저 막는다: 열어 두면 모델이
    # 「앞에 있었을 것 같다」는 사전지식으로 강화를 내고, 그 delta는 지목 없는 강화가 되어
    # 고아 키로 앉는다(이 변경이 없애려는 바로 그 상태다).
    kinds = (
        [DeltaKind.NEW.value]
        if uses_topic_key(block) and not labels
        else [k.value for k in DeltaKind]
    )
    if block.value == "battle-record":
        # 전투는 종결 delta를 쓰지 않는다 — 끝남은 항목의 `concluded`(회차 끝 시점 상태)가 말하고
        # 카드 경계는 new만 만든다. 종결 종류를 열어 두면 모델이 「끝났다」를 내용 없는 별도 delta로
        # 내고, 옛 규약에서 그것이 얇은 유령 카드가 되던 경로다(실측 진격거 10화·26화).
        kinds = [DeltaKind.NEW.value, DeltaKind.STRENGTHEN.value]
    delta_required = ["kind", "entity_kind", "name", "confident", "payload", "citations"]
    if uses_topic_key(block):
        delta_required.append(_CONTINUES_KEY)
    return {
        "type": "object",
        "additionalProperties": False,
        # reasoning을 먼저 요구(추론-후-답변). deltas가 그 다음. 부재 선언은 **필수 필드**다 —
        # 선택이면 모델이 대개 생략하고, 그러면 '없음'과 '못 뽑음'이 다시 같은 침묵이 된다.
        "required": top_level,
        "propertyOrdering": top_level,
        "properties": {
            _REASONING_KEY: {
                "type": "object",
                "additionalProperties": False,
                "required": ["citations", "note"],
                "properties": {
                    "citations": {"type": "array", "items": citation_schema},
                    "note": {"type": "string"},
                },
            },
            _DELTAS_KEY: {
                "type": "array",
                # 콜당 delta 상한이 있는 블록은 provider 단계에서 먼저 막는다(파서가 다시 확인).
                **({"maxItems": bound} if (bound := max_deltas(block)) is not None else {}),
                "items": {
                    "type": "object",
                    "additionalProperties": False,
                    "required": delta_required,
                    "properties": {
                        "kind": {"enum": kinds},
                        # 블록이 종류를 지정했으면 그 한 값만 — 어휘 원천은 게이트와 같다.
                        "entity_kind": {"enum": list(allowed_entity_kinds(block))},
                        "name": {"type": "string"},
                        "confident": {"type": "boolean"},
                        "payload": payload_schema(block),
                        "citations": {"type": "array", "items": citation_schema},
                        # 지목 자리도 **닫힌 열거**다. 자유 문자열로 두면 모델이 후보에 없는 제목을
                        # 지어내고 그 지목은 어느 키로도 해소되지 않아, 지목 채널이 있는 채로 다시
                        # 고아 키가 된다. 열거로 받으면 provider가 「목록 중 하나 또는 없음」을
                        # 강제하므로 해소 실패가 구조적으로 발생하지 않는다.
                        **(
                            {
                                _CONTINUES_KEY: {
                                    "enum": [*labels, _NO_CONTINUATION_LABEL],
                                    "description": """[비공개] continues 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                                }
                            }
                            if uses_topic_key(block)
                            else {}
                        ),
                    },
                },
            },
            **(
                {
                    _ABSENCE_KEY: {
                        "type": "boolean",
                        "description": """[비공개] 사건 없음 선언 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                    }
                }
                if absence_allowed
                else {}
            ),
            **(
                {
                    _USED_KNOWN_KEY: {
                        "type": "array",
                        # 닫힌 열거 — 자유 문자열이면 목록에 없는 이름이 섞여 어느 키로도 해소되지
                        # 않는다(지목 채널과 같은 이유).
                        "items": {"enum": list(used_labels)},
                        "description": """[비공개] used_known 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                    }
                }
                if used_labels
                else {}
            ),
        },
    }


def parse_extraction(
    raw: Mapping[str, Any],
    block: Block,
    topic_candidates: Sequence[str] = (),
    known_names: Sequence[str] = (),
) -> RawExtraction:
    """원응답을 파싱하고 구조 검증한다. 위반 = SchemaViolation(파싱 실패 = 실패 처리).

    검증: ① 최상단 키가 reasoning·deltas(+ 부재 선언) ② **reasoning이 첫 키**(추론-후-답변 순서) ③
    각 delta의 닫힌 어휘(kind·entity_kind)·필수 필드·타입 ④ **payload가 그 블록의 계약 유도
    어휘**(닫힌 필드 집합·필수 필드·빈 payload 거부) ⑤ 부재 선언의 정합(선언과 산출 동시 금지·
    선언 금지 블록·사유 필수). structured output이 이미 강제하지만, 빈 delta '성공' 방지·이중
    방어로 코드가 결정적으로 재확인한다(생성/검증 분리).

    부재 선언 필드가 **없는** 응답은 '선언 없음'(False)으로 읽는다 — 결손이 더 엄격한 경로
    (barren → 재호출 → 격리)로 떨어지므로 관대해도 안전이 약해지지 않는다.
    """
    if not isinstance(raw, dict):
        raise SchemaViolation("원응답이 object가 아님")
    keys = list(raw.keys())
    if keys[:1] != [_REASONING_KEY]:
        # 추론-후-답변 순서 위반(reasoning이 최상단·첫 키가 아님) —.
        raise SchemaViolation(f"reasoning이 최상단 첫 키가 아님: 첫 키={keys[:1]}")
    allowed = {_REASONING_KEY, _DELTAS_KEY, _ABSENCE_KEY, _USED_KNOWN_KEY}
    if not {_REASONING_KEY, _DELTAS_KEY} <= set(keys) <= allowed:
        raise SchemaViolation(f"최상단 키 집합 위반: {sorted(keys)}")

    reasoning = _parse_reasoning(raw[_REASONING_KEY])
    raw_deltas = raw[_DELTAS_KEY]
    if not isinstance(raw_deltas, list):
        raise SchemaViolation("deltas가 array가 아님")
    _validate_delta_count(block, raw_deltas)
    no_events = _parse_absence(raw.get(_ABSENCE_KEY), block, raw_deltas, reasoning)
    labels = frozenset(_continuation_labels(block, topic_candidates))
    deltas = _parse_deltas(raw_deltas, block, labels)
    used_known = _parse_used_known(raw.get(_USED_KNOWN_KEY), known_names)
    return RawExtraction(
        reasoning=reasoning, deltas=deltas, no_events=no_events, used_known=used_known
    )


def _parse_used_known(raw: Any, known_names: Sequence[str]) -> tuple[str, ...]:
    """이번 회차에 쓰인 기존 항목 이름 — 목록의 이름만 남긴다(순서 보존·중복 제거).

    목록 밖 이름은 조용히 버린다: provider 열거가 이미 막는 값이고, 픽스처 경로에서 들어오면 그건
    「무엇을 가리키는지 모르는 이름」이라 어느 키로도 해소되지 않는다. 형태 위반(배열·문자열 아님)은
    응답 형식 위반이다.
    """
    if raw is None:
        return ()
    if not isinstance(raw, list) or any(not isinstance(v, str) for v in raw):
        raise SchemaViolation("used_known이 문자열 배열이 아님")
    allowed = {n.strip() for n in known_names if n and n.strip()}
    return tuple(dict.fromkeys(v.strip() for v in raw if v.strip() in allowed))


def _parse_absence(
    raw: Any, block: Block, raw_deltas: Sequence[Any], reasoning: RawReasoning
) -> bool:
    """부재 선언 검증 — 선언과 산출의 동시 성립 금지, 선언 금지 블록 차단, 사유 필수.

    선언은 그 (회차×블록)을 **격리 없이 0건으로 종료**시키는 힘이 있어, 값싼 탈출구가 되면
    커버리지가 조용히 빈다. 그래서 셋을 요구한다: 산출이 하나도 없을 것(선언과 delta의 동시
    제출은 모순이다), 그 블록이 부재를 가질 수 있을 것(회차 요약에는 '없는 회차'가 없다),
    그리고 **왜 없는지가 reasoning에 적혀 있을 것**(빈 사유는 판단하지 않은 것과 구분되지 않는다).
    """
    if raw is None:
        return False
    if not isinstance(raw, bool):
        raise SchemaViolation(f"{_ABSENCE_KEY}가 bool이 아님: {raw!r}")
    if not raw:
        return False
    if block in ABSENCE_FORBIDDEN_BLOCKS:
        raise SchemaViolation(f"{block.value}는 사건 없음 선언 대상이 아님(회차·시즌 요약은 상시 존재)")
    if raw_deltas:
        raise SchemaViolation(
            f"사건 없음 선언과 delta {len(raw_deltas)}건 동시 제출 — 선언은 산출 0건일 때만"
        )
    if not reasoning.note.strip():
        raise SchemaViolation("사건 없음 선언에 사유(reasoning.note) 부재 — 빈 사유는 판단 부재와 같다")
    return True


def _validate_delta_count(block: Block, raw_deltas: Sequence[Any]) -> None:
    """콜당 delta 상한 검증 — 초과는 기존 실패 정책 경로(결정적 재호출 K회 → 격리)로 간다.

    상한은 유도 스키마에도 실려 provider가 먼저 막지만, 방언 변환에서 `maxItems`가 떨어지는
    프로바이더가 있으므로 코드가 결정적으로 재확인한다(생성/검증 분리). 잘라서 통과시키지 않는다 —
    어느 건을 버릴지에 대한 근거가 없고, 실측 파손이 정확히 "말없이 한 건만 남기기"였다.
    """
    bound = max_deltas(block)
    if bound is not None and len(raw_deltas) > bound:
        raise SchemaViolation(
            f"{block.value} 콜당 delta 상한 초과: {len(raw_deltas)}건 > {bound}건"
        )


@cache
def _payload_validator(block: Block) -> Draft202012Validator:
    return Draft202012Validator(payload_schema(block))


def _validate_payload(idx: int, block: Block, payload: Any) -> None:
    """블록 payload 구조 검증 — 계약 유도 스키마 적합 + **공집합 거부**(조용한 성공 금지).

    필수 필드가 있는 유도 스키마라 빈 payload는 스키마만으로도 걸리지만, 규칙 개정으로 필수가
    비는 경우까지 공집합이 통과하지 않게 계약 필드 최소 1개를 별도로 요구한다.
    """
    if not payload:
        raise SchemaViolation(f"delta[{idx}] payload가 비었음(계약 필드 0 — 빈 payload 금지)")
    errors = sorted(_payload_validator(block).iter_errors(payload), key=lambda e: list(e.path))
    if errors:
        location = "/".join(str(p) for p in errors[0].path) or "<payload>"
        raise SchemaViolation(f"delta[{idx}] payload 어휘 위반({location}): {errors[0].message}")
    if not any(key in payload for key in payload_required(block)):
        raise SchemaViolation(f"delta[{idx}] payload에 계약 필드가 없음(공집합 산출 금지)")


def _validate_block_entity_kind(idx: int, block: Block, entity_kind: Any) -> None:
    """**블록→종류 결정적 매핑** 검증(인물 필수 3블록). 위반 = 의미 검증 실패 → 재호출·격리.

    종류 선택이 LLM 몫이면 같은 블록의 delta가 회차마다 다른 종류 세그먼트를 달아 키가 갈린다
    (실측: 음악 블록에 clue·battle·ability 키). 주제 키 블록은 종류 성분이 없어 검사 대상이 아니다 —
    그 블록의 `entity_kind`는 키에 **관여하지 않는다**(하네스 카드 라벨로만 남는다).
    """
    expected = entity_kind_for_block(block)
    if expected is not None and entity_kind != expected.value:
        raise SchemaViolation(
            f"delta[{idx}] 블록→종류 매핑 위반: {block.value}는 {expected.value}만 허용"
            f"(받은 값 {entity_kind!r})"
        )


def _validate_topic_word(idx: int, block: Block, payload: Mapping[str, Any]) -> None:
    """주제 키 블록의 **주제어 실재** 검증 — 주제어가 없으면 fold 키를 만들 수 없다(규약).

    주제어 필드는 유도 스키마에서 이미 필수라 provider가 강제하지만, 빈 문자열·빈 항목 배열은
    스키마를 통과한다(실측 — `{"music": []}`가 '성공'). 여기서 결정적으로 재확인한다(조용한 성공 금지).
    """
    if not uses_topic_key(block):
        return
    if topic_word(block, payload) is None:
        raise SchemaViolation(f"delta[{idx}] 주제어 부재 — {block.value} 주제 키 민팅 불가")


def _parse_reasoning(raw: Any) -> RawReasoning:
    if not isinstance(raw, dict) or set(raw.keys()) != {"citations", "note"}:
        raise SchemaViolation("reasoning 필드 위반(citations·note 필요)")
    note = raw["note"]
    if not isinstance(note, str):
        raise SchemaViolation("reasoning.note는 문자열이어야 함")
    return RawReasoning(citations=_parse_citations(raw["citations"]), note=note)


def _parse_deltas(
    raw_deltas: Sequence[Any], block: Block, labels: frozenset[str]
) -> tuple[RawDelta, ...]:
    """delta 전량 파싱 — 지목↔종류 위반은 **끝까지 모아** 한 번에 거부한다.

    첫 위반에서 멈추면 한 응답의 위반이 둘이어도 하나만 드러나, 재시도가 그 하나만 고치고 다른 하나로
    다시 거부된다(실측 84화 첫 응답 — 지목 없는 강화와 지목 있는 신규가 한 응답에). 구조 위반(필드
    집합·payload·어휘)은 종전처럼 즉시 거부하되, 그때까지 모은 지목 위반 사유도 함께 싣는다.
    """
    deltas: list[RawDelta] = []
    messages: list[str] = []
    problems: list[str] = []
    for idx, raw in enumerate(raw_deltas):
        try:
            deltas.append(_parse_delta(idx, raw, block, labels))
        except ContinuationViolation as exc:
            messages.append(str(exc))
            problems.extend(exc.problems)
        except SchemaViolation as exc:
            if not problems:
                raise
            raise SchemaViolation(
                str(exc), problems=(*problems, *(exc.problems or (f"응답 형식 위반: {exc}",)))
            ) from exc
    if problems:
        raise ContinuationViolation(" · ".join(messages), problems=tuple(problems))
    return tuple(deltas)


def _delta_subject(raw: Mapping[str, Any], block: Block) -> str:
    """거부 사유에서 항목을 가리키는 말 — 이름과 주제어(위치 번호는 모델이 대조하기 어렵다)."""
    name = raw.get("name") if isinstance(raw.get("name"), str) else ""
    payload = raw.get("payload") if isinstance(raw.get("payload"), dict) else {}
    topic = topic_word(block, payload) if payload else None
    if topic and topic != name:
        return f"「{name}」(주제어 「{topic}」)"
    return f"「{name}」"


def _validate_continues(
    idx: int, kind: DeltaKind, raw_value: Any, labels: frozenset[str], subject: str = ""
) -> str:
    """지목↔종류 정합 검증(주제 키 블록) — 강화·소멸은 지목 필수, 신규는 지목 금지.

    강화·소멸을 지목 없이 허용하면 그 delta는 제 제목에서 새 키를 받아 앞선 항목과 영영 갈린다
    (fold는 키 단위라 갈라진 뒤에는 어느 단계도 붙이지 못한다). 반대로 신규에 지목을 허용하면
    이번 회차에 처음 나온 대상이 남의 키에 얹혀 그 항목 서술을 덮는다. 둘 다 조용한 오염이라
    한쪽만 막을 수 없다.

    후보에 없는 라벨은 provider 열거가 이미 막지만, 방언 변환에서 enum이 떨어지는 경우까지
    결정적으로 재확인한다(생성/검증 분리 — 다른 닫힌 어휘와 같은 규율).
    """
    if raw_value is None:
        raw_value = _NO_CONTINUATION
    if not isinstance(raw_value, str):
        raise SchemaViolation(f"delta[{idx}] {_CONTINUES_KEY}가 문자열이 아님: {raw_value!r}")
    pointer = raw_value.strip()
    if pointer == _NO_CONTINUATION_LABEL:
        pointer = _NO_CONTINUATION  # 표식은 「지목 없음」이다(빈 문자열과 같은 뜻).
    who = subject or f"delta[{idx}]"
    as_new = """[비공개] 지목 오류 재시도 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
    if kind in _CONTINUING_KINDS:
        if not pointer:
            raise ContinuationViolation(
                f"delta[{idx}] {kind.value}인데 이어받을 항목 지목이 없음 —"
                " 강화·소멸은 앞선 항목을 가리켜야 한다(지목 없으면 new)",
                problems=(f"{who}: kind={kind.value}인데 이어받을 항목을 지목하지 않았다. {as_new}.",),
            )
        if pointer not in labels:
            raise ContinuationViolation(
                f"delta[{idx}] 지목이 후보 목록 밖: {pointer!r} — 후보에 없는 항목은 이어받을 수 없다",
                problems=(f"{who}: 지목한 「{pointer}」는 목록에 없는 제목이다. {as_new}.",),
            )
    elif pointer:
        raise ContinuationViolation(
            f"delta[{idx}] {kind.value}인데 이어받을 항목을 지목함: {pointer!r} —"
            " 신규는 지목하지 않는다",
            problems=(
                f"{who}: kind=new인데 「{pointer}」를 지목했다. "
                """[비공개] 신규 delta 지목 오류 재시도 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            ),
        )
    return pointer


def _parse_delta(idx: int, raw: Any, block: Block, labels: frozenset[str] = frozenset()) -> RawDelta:
    if not isinstance(raw, dict):
        raise SchemaViolation(f"delta[{idx}]가 object가 아님")
    required = {"kind", "entity_kind", "name", "confident", "payload", "citations"}
    # 지목 필드는 **응답 스키마에서는 필수**(provider가 강제)이지만 파서는 부재를 허용한다 —
    # 부재 = 지목 없음이고, 그 상태에서 강화·소멸은 바로 아래 검증이 거부해 재호출·격리로 보낸다.
    # 관대해도 안전이 약해지지 않는 자리라는 점이 부재 선언 필드와 같다: 결손이 더 엄격한 경로로
    # 떨어지므로, 필드 유무로 신규 산출을 죽일 이유가 없다.
    allowed = required | ({_CONTINUES_KEY} if uses_topic_key(block) else set())
    if not required <= set(raw.keys()) <= allowed:
        raise SchemaViolation(f"delta[{idx}] 필드 집합 위반: {sorted(raw.keys())}")
    if not is_valid_kind(raw["kind"]):
        raise SchemaViolation(f"delta[{idx}] kind 닫힌 어휘 위반: {raw['kind']!r}")
    if not is_valid_entity_kind(raw["entity_kind"]):
        raise SchemaViolation(f"delta[{idx}] entity_kind 닫힌 어휘 위반: {raw['entity_kind']!r}")
    # 본문에 새어 나온 줄 번호 표기(「(line 7)」)는 검증·민팅 **앞에서** 걷어낸다 — 저장 payload·주제 키·
    # 표시명·심판이 모두 지운 본문을 본다. 인용 칸(`citations`)은 그대로다(그라운딩 근거).
    name = strip_line_markers(raw["name"])
    if not isinstance(name, str) or not name.strip():
        raise SchemaViolation(f"delta[{idx}] name이 비었거나 문자열이 아님")
    _validate_block_entity_kind(idx, block, raw["entity_kind"])
    if not isinstance(raw["confident"], bool):
        raise SchemaViolation(f"delta[{idx}] confident가 bool이 아님")
    if not isinstance(raw["payload"], dict):
        raise SchemaViolation(f"delta[{idx}] payload가 object가 아님")
    payload = strip_line_markers(raw["payload"])
    _validate_payload(idx, block, payload)
    _validate_topic_word(idx, block, payload)
    if summary_body_missing(block, payload):
        # 고정 주제어 블록이라 주제어 검증으로는 못 잡는 실질 공백이다(조용한 성공 금지 — 재호출 K회 → 격리).
        raise SchemaViolation(
            f"delta[{idx}] 회차 요약 본문이 비었음 — 리드 문단(synopsisText)과 소주제 조각(summaryBase)을"
            " 둘 다 채운다"
        )
    kind = DeltaKind(raw["kind"])
    continues = (
        _validate_continues(
            idx, kind, raw.get(_CONTINUES_KEY), labels, _delta_subject(raw, block)
        )
        if uses_topic_key(block)
        else _NO_CONTINUATION
    )
    return RawDelta(
        kind=kind,
        entity_kind=EntityKind(raw["entity_kind"]),
        name=name,
        confident=raw["confident"],
        payload=payload,
        citations=_parse_citations(raw["citations"]),
        continues=continues,
    )


def _parse_citations(raw: Any) -> tuple[RawCitation, ...]:
    if not isinstance(raw, list):
        raise SchemaViolation("citations가 array가 아님")
    result: list[RawCitation] = []
    for idx, c in enumerate(raw):
        if not isinstance(c, dict) or set(c.keys()) != {"line", "quote"}:
            raise SchemaViolation(f"citation[{idx}] 필드 위반(line·quote 필요)")
        line = c["line"]
        # bool은 int 서브타입이라 명시 배제(True를 라인 1로 오해석 방지).
        if not isinstance(line, int) or isinstance(line, bool) or line < 1:
            raise SchemaViolation(f"citation[{idx}] line이 양의 정수가 아님: {line!r}")
        if not isinstance(c["quote"], str):
            raise SchemaViolation(f"citation[{idx}] quote가 문자열이 아님")
        result.append(RawCitation(line=line, quote=c["quote"]))
    return tuple(result)
