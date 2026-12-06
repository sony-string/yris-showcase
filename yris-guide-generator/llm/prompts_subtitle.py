"""자막 트랙 프롬프트 스토어 — derive/score/enrich 3종 분리 + structured output 스키마.

⚠️ **프롬프트 원문 텍스트의 정본은 ai/ 레포**(`[범위 밖 — ai/ 레포]`) — 여기 텍스트는
구조·계약을 표현하는 placeholder다(위치·버전·스키마·합격선까지만 이 슬라이스). 결정적 테스트는 LLM을
고정 응답 픽스처로 대체하므로 원문 내용은 판정에 무관하다.

버전 = 콘텐츠 해시(수동 상수 금지). 프롬프트 편집 시 버전이 바뀌어 물질화 입력
해시·회귀 트리거에 연동된다. 호출 지점 3종 분리(생성/채점/구조화) — 재사용-압력 문구 금지(생성과 검증 분리).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from contracts.enums import BLOCK_TYPES
from orchestration.hashing import input_hash

if TYPE_CHECKING:
    from collections.abc import Sequence

# ── structured output 스키마(JSON schema strict — 프로바이더 responseSchema로 강제) ──
# reasoning 최상단(추론-후-답변). 자막 파생에도 CoT 계약 적용. 순서는 `propertyOrdering`으로
# provider에 명시한다 — 「먼저 추론하고 그 다음 답한다」가 품질 계약인데 프롬프트 문면으로만
# 요구하면 모델이 답을 먼저 써 놓고 reasoning을 사후 서술로 채운다(추론-후-답변이 무력화된다).
#
# ⚠️ `additionalProperties`는 provider 방언 변환에서 **떨어진다**(`llm.gemini._to_response_schema`).
# 여기 적는 것은 닫힌 필드 집합을 사람과 파서 쪽에 남기는 선언이고, 응답에 남는 잉여 키를 실제로
# 거부하는 것은 각 파서다(구조 검증은 파이썬 몫 — 이 경계는 provider가 표현할 수 없다).

# 자막 사실 서술(content)이 따라야 하는 글자 — 한글 음절이 하나 이상 있고 히라가나가 없다.
# 사실마다 일본어 원문 인용(quote)을 먼저 쓰게 하므로, 모델이 그 흐름을 이어 서술까지 일본어로 쓰는
# 일이 있다(실측: gpt-6.1-terra 16콜 중 1콜이 서술 31건 전부 일본어). 문면 지시만으로는 막히지 않아
# 스키마 패턴으로 생성을 묶고, 같은 식을 파생 적재 판정도 쓴다(`pipeline.subtitle.derive.admission` —
# 패턴을 강제하지 못하는 경로의 안전망). 일본어 문장은 조사·어미가 히라가나라 히라가나만 막아도 문장째
# 일본어와 대사 토막이 함께 막힌다. 가타카나·한자로 적은 원문 이름은 서술에 남아도 된다(대사 옮김
# 판정과 같은 기준 — `pipeline.subtitle.source_copy`). JSON Schema 정규식과 파이썬 `re`가 함께 읽는
# 꼴만 쓴다(문자 클래스·앵커).
KOREAN_PROSE_PATTERN = "^[^ぁ-ゟ]*[가-힣][^ぁ-ゟ]*$"

DERIVE_SCHEMA: dict = {
    "type": "object",
    "required": ["reasoning", "facts"],
    "propertyOrdering": ["reasoning", "facts"],
    "additionalProperties": False,
    "properties": {
        "reasoning": {"type": "string"},  # 라인 인용 서술(그라운딩 감사 — 게시 스키마 제외)
        "facts": {
            "type": "array",
            "items": {
                "type": "object",
                "required": ["fact_type", "content", "citations"],
                # 사실 안에서도 근거가 결론보다 먼저다 — 인용(줄·원문)을 먼저 쓰게 해야 content가
                # 인용에서 증류되지, 결론을 써 놓고 인용을 사후 정당화로 채우지 않는다(최상단
                # reasoning 선행과 같은 계약의 사실 단위 적용).
                "propertyOrdering": ["citations", "fact_type", "content", "name_surface"],
                "additionalProperties": False,
                "properties": {
                    "citations": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "required": ["line", "quote"],
                            "propertyOrdering": ["line", "quote"],
                            "additionalProperties": False,
                            "properties": {
                                # 라인 앵커는 1-기반이다(`numbered_prompt`가 1부터 매긴다) — 0·음수는
                                # 가리키는 줄이 없어 그라운딩 대조가 성립하지 않는다.
                                "line": {"type": "integer", "minimum": 1},
                                # 그 줄의 자막 원문을 **번역 없이 글자 그대로** 옮긴 것 — 인용 검증이
                                # 이 값을 인용 줄과 글자로 대조한다. 종전 자리(claim)는 무엇을 쓰라는
                                # 지시가 없어 모델이 서술 언어(한국어)로 번역해 냈고, 일본어 줄과 글자
                                # 대조가 성립하지 않아 모델 사실이 전량 탈락했다(실측 8콜 315/315).
                                # 서술은 content가 맡고, 이 자리는 원문 대조 전용이라 필수다.
                                "quote": {
                                    "type": "string",
                                    "minLength": 1,
                                    "description": """[비공개] quote 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                                },
                            },
                        },
                    },
                    "fact_type": {"enum": ["event", "name_reveal", "death"]},
                    "content": {
                        "type": "string",
                        "pattern": KOREAN_PROSE_PATTERN,
                        "description": """[비공개] content 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                    },
                    # 이름 노출 사실의 표면 필드 — 그 회차에 불린 **이름만**(서술 문장 금지·표기 그대로).
                    # content(서술)와 자리를 나눠야 이름 정책 키·reveal 하향 근거가 문장으로 오염되지
                    # 않는다. 서술이 들어오면 파서가 거부한다(언어 태그는 코드가 스크립트로 찍는다).
                    "name_surface": {"type": "string"},
                },
            },
        },
    },
}

SCORE_SCHEMA: dict = {
    "type": "object",
    "required": ["reasoning", "confidence_score", "forward_bleed", "hallucination", "coverage_gap"],
    "propertyOrdering": [
        "reasoning",
        "confidence_score",
        "forward_bleed",
        "hallucination",
        "coverage_gap",
        "forward_bleed_evidence",
        "hallucination_claims",
    ],
    "additionalProperties": False,
    "properties": {
        "reasoning": {"type": "string"},
        "confidence_score": {"type": "number", "minimum": 0, "maximum": 1},
        "forward_bleed": {"type": "boolean"},
        "hallucination": {"type": "boolean"},
        "coverage_gap": {"type": "boolean"},
        # forward-bleed 플래그 시 미래 증거 인용 필수(판정 규칙) — [{evidence_no}].
        # 심판은 프롬프트에 실린 증거 목록의 **일련번호만** 인용한다: 좌표(회차·라인)를 직접 쓰게
        # 하면 목록에 없는 좌표를 지어낼 자리가 생긴다(실측 — 상한 절단 뒤 본 적 없는 좌표 인용).
        # 번호→사실 해석과 좌표 파생은 코드 몫이다(`score._resolve_and_validate`).
        "forward_bleed_evidence": {
            "type": "array",
            "items": {
                "type": "object",
                "required": ["evidence_no", "delta_claim"],
                "additionalProperties": False,
                "properties": {
                    # 1-기반 목록 번호(렌더가 [증거 1]부터 매긴다) — 0 이하는 가리킬 대상이 없다.
                    "evidence_no": {"type": "integer", "minimum": 1},
                    # **이번 회차 근거가 지탱하지 못하는 delta 서술**을 그대로 옮긴 것. 번호만 받던
                    # 동안은 「이 delta에 관련된 미래 증거가 있다」는 답이 곧 게시 차단이었다 —
                    # 무엇이 무근거인지 말하게 하면 코드가 그 인용이 delta에 실재하는지 검산할 수
                    # 있고, 검수자도 무엇을 보라는 것인지 알 수 있다.
                    "delta_claim": {"type": "string", "minLength": 1},
                },
            },
        },
        # hallucination 플래그 시 무근거 서술 인용(전방 누출의 delta_claim과 같은 규율). required에
        # 올리지 않는 이유 둘: 이 스키마는 보강 후보 채점이 공유해 필수로 하면 플래그 없는 응답까지
        # 강제되고, 자문 축이라 인용 없는 플래그는 검증이 아니라 **강하**로 처리한다(차단 축과 반대
        # 방향 — 과차단 논거가 없다).
        "hallucination_claims": {
            "type": "array",
            "items": {
                "type": "object",
                "required": ["claim"],
                "additionalProperties": False,
                "properties": {
                    "claim": {"type": "string", "minLength": 1},
                },
            },
        },
    },
}

# 자막 원천 회차의 환각 지목 재확인 — 지목 서술마다 그 회차 자막 줄거리 문장이 뒷받침하는지와 그 문장 번호.
# 번호가 결론보다 먼저다(근거를 먼저 고르게 해야 판정이 그 근거의 증류가 된다). 번호 없는 「뒷받침」은
# 코드가 받지 않는다(`score._recheck_supported`) — 목록 밖 번호도 같다.
SCORE_RECHECK_SCHEMA: dict = {
    "type": "object",
    "required": ["reasoning", "claims"],
    "propertyOrdering": ["reasoning", "claims"],
    "additionalProperties": False,
    "properties": {
        "reasoning": {"type": "string"},
        "claims": {
            "type": "array",
            "items": {
                "type": "object",
                "required": ["claim_no", "sentence_nos", "supported"],
                "propertyOrdering": ["claim_no", "sentence_nos", "supported"],
                "additionalProperties": False,
                "properties": {
                    "claim_no": {"type": "integer", "minimum": 1},
                    "sentence_nos": {"type": "array", "items": {"type": "integer", "minimum": 1}},
                    "supported": {"type": "boolean"},
                },
            },
        },
    },
}

# 참조 엔티티 id 형식 — `{작품ID}:{종류}:{슬러그}`(격리 키는 `:iso:` 한 마디가 더 붙는다).
# 형식을 열어 두면 모델이 영문명·일본어명·소문자 표면을 섞어 내고(실측: 한 표에 네 형식 공존)
# 레지스트리 조회가 전건 빗나가 「신규 엔티티 없음」 조건이 내용과 무관하게 상시 실패한다.
# 종류 어휘는 레지스트리 엔티티 종류와 같아야 한다(드리프트는 테스트가 잡는다).
ENTITY_REF_PATTERN = r"^[0-9]+:(character|ability|battle|clue|setting):(iso:)?[a-z0-9]+(-[a-z0-9]+)*$"

ENRICH_SCHEMA: dict = {
    "type": "object",
    "required": ["reasoning", "fact_refs", "block_type", "content", "entity_refs"],
    # 참조가 결론(content)보다 먼저다 — 근거를 먼저 쓰게 해야 본문이 참조의 증류가 되지, 결론을
    # 써 놓고 참조를 사후 정당화로 채우지 않는다(derive 사실 단위 인용 선행과 같은 계약).
    "propertyOrdering": ["reasoning", "fact_refs", "block_type", "content", "entity_refs"],
    "additionalProperties": False,
    "properties": {
        "reasoning": {"type": "string"},
        # 사실 참조는 **필수 출력**이다(minItems 1) — 참조 없는 응답은 수용 조건 ①이 원리적으로
        # 통과 불가라, 형식으로 막지 않으면 「전건 자동 반려」가 기본 동작이 된다(실측 89/90).
        # 각 참조는 프롬프트에 실린 파생 사실 목록의 번호(ref) + 그 사실이 무엇을 뒷받침하는지의
        # 서술(claim)이다. 자막 원문 발췌는 받지 않는다 — 입력이 자막 전문이 아니라 파생 사실
        # 목록이므로 검증은 닫힌 목록 번호 대조(결정적)로 성립한다.
        "fact_refs": {
            "type": "array",
            "minItems": 1,
            "items": {
                "type": "object",
                "required": ["ref", "claim"],
                "additionalProperties": False,
                "properties": {
                    "ref": {"type": "integer", "minimum": 1},
                    "claim": {"type": "string"},
                },
            },
        },
        # 계약 10종으로 잠근다(0019 CHECK 병행) — 자유 문자열이면 모델이 임의 어휘를 발명해
        # 저장 경로의 CHECK가 최후 방어선이 된다(실측). 소비처는 대상 delta의 블록을 정본으로 쓴다.
        "block_type": {"type": "string", "enum": list(BLOCK_TYPES)},
        "content": {"type": "string"},
        # 참조 엔티티 id(수용 조건 ⑤ 신규 민팅 검사 — 레지스트리 대조). 형식 강제.
        "entity_refs": {"type": "array", "items": {"type": "string", "pattern": ENTITY_REF_PATTERN}},
    },
}


@dataclass(frozen=True)
class Prompt:
    """프롬프트 텍스트 + 콘텐츠 해시 버전(프롬프트는 중앙 버전드 자산)."""

    text: str

    @property
    def version(self) -> str:
        """콘텐츠 해시 버전(수동 상수 금지 — 편집 시 자동 무효화)."""
        return input_hash(self.text)


# placeholder 원문(정본 = ai/ 레포). 구조·계약만 표현.
_DERIVE_SYSTEM = """[비공개] 자막 대사에서 그 회차 사건·이름 노출·사망을 근거 줄 인용과 함께 파생하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
_DERIVE_RECALL_EMPHASIS = """[비공개] 파생 재호출 때 덧붙이는 재현율 강화 문구. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
_SCORE_SYSTEM = """[비공개] delta를 자막∪Fandom 근거로 채점(전방 누출·환각·누락)하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 자막 원천 회차 채점에만 덧붙는 문면 — 그 회차 근거에 검증 통과 줄거리(추출 입력)가 실릴 때. 줄거리만 넣고
# 문면을 그대로 두면 「union 내용의 압축·의역은 환각이 아니다」가 넓게 읽혀 진짜 문제까지 놓친다: 실호출에서
# 줄거리를 넣은 채점이 진짜 문제 5건 중 2건(선물을 「특별한 열쇠」로 바꾼 구체화, 코드네임 부여 기준 창작)을
# 「압축·일반화」라며 통과시켰다. 이 문면을 붙이자 5건이 모두 다시 짚혔다. 다섯 갈래는 재확인 문면이 진짜로
# 남겨야 했던 지목의 모양과 같다. 위키 원천 회차의 문면은 바뀌지 않는다(덧붙임은 줄거리가 실린 채점에만).
# 마지막 문장은 두 축이 겹칠 때의 우선순위다. 「미래 사실을 전제한 표현은 환각」만 있으면 미래 누출에
# 근거 없는 과장이 섞인 서술을 모델이 환각 한 축으로만 분류하고 forward-bleed를 끈다 — 실호출에서 뒤 회차
# 사건 한 문장에 「성장을 지켜봤다」는 과장을 섞어 심자 3회 중 1회가 환각 단독(자문)으로 내려가 게시 차단이
# 빠졌다. 환각은 자문이고 forward-bleed는 차단이라, 같은 사건·이름이 미래 증거에 있으면 차단 쪽을 켠다.
# 단서는 위 두 조건 중 첫째(이번 회차 근거에 없음)를 그대로 단다 — 이번 회차 근거에도 있는 사건·이름이면
# 켜지 않는다. 「미래 증거와 같은 사건·이름」만 적으면, 이어지는 작품에서 주요 인물 이름은 거의 모든 미래
# 증거에 나와 이번 회차 사건에 과장 하나 섞인 환각(자문)까지 차단으로 올라간다 — 위 정의가 막으려던 같은
# 인물 이유의 오차단이 돌아온다.
_SCORE_SYNOPSIS_CLAUSE = """[비공개] 자막 줄거리가 근거에 실린 채점에만 덧붙는 판정 기준 문구. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 자막 원천 회차의 환각 지목 재확인 문면. 채점이 줄거리를 근거로 받기 전에는 「파생 사실에 없다」만으로 환각이
# 켜졌고(파일럿 자막 원천 회차 delta의 29~58%, 위키 원천 2~10% — 지목 71건 중 66건이 검증 통과 줄거리 문장의
# 재서술·역할 요약·구조 필드), 이 콜이 그 지목을 추출 입력(검증 통과 줄거리)으로 다시 봤다. 채점이 줄거리를
# 받은 뒤에도 남겨 두는 이유는 판정의 모양이 달라서다: 채점은 delta 하나를 통째로 보고 무근거 구절을 고르지만,
# 이 콜은 지목마다 근거 문장 번호를 대게 하고 코드가 그 번호와 고유명을 검산한다(`score._recheck_supported`).
# 실호출에서 줄거리를 받은 채점 뒤에 남은 오경보 지목 중 일부를 이 콜이 내렸다. 전방 누출 판정은 건드리지
# 않는다(이 콜은 환각 지목을 내리기만 한다). 뒷받침이 아니라고 적은 다섯 갈래 중 구체화·일반 규칙·과거 전제는
# 같은 실측에서 진짜로 남겨야 했던 지목의 모양이다(가게 종류 덧붙임·선물을 열쇠로 바꿈, 코드네임 부여 기준
# 창작, 다음 회차에 밝혀지는 과거를 전제한 표현).
_SCORE_RECHECK_SYSTEM = """[비공개] 환각 지목을 자막 줄거리 문장으로 재확인하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 후보 채점 문면 — 검역 채점과 분리한 이유: 후보 union에는 번호 붙은 미래 증거 목록이 실리지
# 않으므로, 검역 문면을 공유하면 「없는 목록의 번호를 대라」는 지시가 된다. 소비처는 신뢰도·
# forward-bleed 플래그만 읽는다(`enrich._parse_score_min`).
_CANDIDATE_SCORE_SYSTEM = """[비공개] 보강 후보 delta 채점 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
_ENRICH_SYSTEM = """[비공개] coverage-gap 보강 후보 delta를 파생 사실 참조와 함께 구조화하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


class SubtitlePromptStore:
    """자막 슬라이스 프롬프트 스토어(3종 분리). 통합 시 ai/ 레포 원문으로 텍스트 치환."""

    def derive_system(self, *, emphasis: bool = False) -> Prompt:
        text = _DERIVE_SYSTEM + (_DERIVE_RECALL_EMPHASIS if emphasis else "")
        return Prompt(text=text)

    def derive_user(self, numbered_subtitle: str) -> str:
        return f"[자막 — 줄 번호 부여]\n{numbered_subtitle}"

    def score_system(self, *, synopsis: bool = False) -> Prompt:
        """검역 채점 문면 — `synopsis`(그 회차 근거에 자막 줄거리가 실림)일 때만 줄거리 읽는 법을 덧붙인다."""
        return Prompt(text=_SCORE_SYSTEM + (_SCORE_SYNOPSIS_CLAUSE if synopsis else ""))

    def score_user(self, delta_content: str, union_evidence: str, *, feedback: str = "") -> str:
        """채점 입력 — **공유 근거가 앞, 개별 대상이 뒤**다.

        순서가 계약인 이유는 비용이다. 근거 뭉치는 그 회차의 모든 delta가 똑같이 받는 값인데(회차
        자막 + 미래 회차 자막 + Fandom), 종전처럼 대상을 앞에 두면 콜마다 접두가 달라 provider가
        같은 근거를 매번 새로 읽는다. 실측에서 이 콜이 28건에 콜당 2,700 토큰이었고 그 대부분이
        같은 근거의 반복이었다. 앞에 두면 같은 접두가 되고, 뒤에 붙는 대상만 콜마다 바뀐다.

        `feedback`(인용 지적 재호출의 지적 문면)도 같은 이유로 **꼬리**에 붙는다 — 접두에 끼우면
        그 콜만 접두가 갈라져 공유 근거를 다시 읽는다.
        """
        base = f"[자막∪Fandom union 근거]\n{union_evidence}\n\n[delta]\n{delta_content}"
        if feedback:
            base += f"\n\n[인용 지적]\n{feedback}"
        return base

    def score_recheck_system(self) -> Prompt:
        """자막 원천 회차의 환각 지목 재확인 문면(검역 채점과 분리 — 지목마다 줄거리 문장 번호로 답한다)."""
        return Prompt(text=_SCORE_RECHECK_SYSTEM)

    def score_recheck_user(
        self, synopsis: Sequence[str], facts: Sequence[str], delta_content: str, claims: Sequence[str]
    ) -> str:
        """재확인 입력 — 채점과 같은 이유로 **회차 공유 근거(줄거리·파생 사실)가 앞, delta·지목이 뒤**다."""
        numbered = "\n".join(f"[{no}] {text}" for no, text in enumerate(synopsis, start=1))
        listed = "\n".join(facts)
        pointed = "\n".join(f"[{no}] {claim}" for no, claim in enumerate(claims, start=1))
        return (
            f"[자막 줄거리 — 번호]\n{numbered}\n\n[자막 파생 사실]\n{listed}\n\n"
            f"[delta]\n{delta_content}\n\n[환각 지목 — 번호]\n{pointed}"
        )

    def candidate_score_system(self) -> Prompt:
        """보강 후보 채점 문면 — 검역 채점과 분리(후보 콜에는 번호 목록이 없다)."""
        return Prompt(text=_CANDIDATE_SCORE_SYSTEM)

    def candidate_score_user(self, candidate_content: str, union_evidence: str) -> str:
        """보강 후보 채점 입력 — 검역과 같은 「공유 근거 앞, 대상 뒤」 순서."""
        return f"[자막∪Fandom union 근거]\n{union_evidence}\n\n[delta]\n{candidate_content}"

    def enrich_system(self) -> Prompt:
        return Prompt(text=_ENRICH_SYSTEM)

    def enrich_user(
        self,
        gap_context: str,
        numbered_facts: str,
        *,
        entities: Sequence[tuple[str, str]] = (),
    ) -> str:
        """보강 입력 — 같은 이유로 **공유 사실 목록·레지스트리 목록이 앞, 개별 결손이 뒤**다(같은
        회차 후보들이 접두를 공유한다).

        입력은 자막 전문이 아니라 그 회차의 **파생 사실 목록**(1-기반 번호)이다 — 원문이 보강 콜에
        아예 실리지 않으므로 관측 마스킹이 필요 없고, 참조 검증이 닫힌 목록 대조로 결정적이다.

        `entities` = (엔티티 id, 표시명) — 이 목록이 없으면 모델은 id 형식 요구를 지킬 재료가 없어
        entity_refs를 비우는 것이 유일한 순응 답이고, 그 후보는 fold 키를 못 세워 승격이 막힌다.
        """
        listing = "\n".join(f"{entity_id} — {surface}" for entity_id, surface in entities)
        section = f"\n\n[레지스트리 엔티티]\n{listing}" if listing else ""
        return f"[회차 파생 사실 — 번호]\n{numbered_facts}{section}\n\n[coverage-gap]\n{gap_context}"
