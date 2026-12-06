"""심판 프롬프트 스토어 — 층×모드별 분리·버전 = 콘텐츠 해시.

⚠️ **파일명은 슬라이스 스코프**(`prompts_harness.py`) — `llm/prompts.py` 같은 공용 이름 금지
(병렬 세션 충돌 방지).

기본 템플릿·퓨샷은 **실검수 판정 수확 유래의 실 루브릭 시드**다(원피스 1~3화 실검수 —
어드민 확정 판정을 심판 예시로 옮긴 것). 이후 보정은 골든셋 train 축으로 들어오고(주입 파라미터),
프롬프트·퓨샷을 편집하면 루브릭 해시가 바뀌어 옛 채점이 자동 무효화된다(홀드아웃 재채점 트리거).

심판 모델 = 상위 추론 티어(잡 설정 주입·코드 기본값 금지). 이 스토어는 모델을
고르지 않는다(호출자가 `ctx.config.models["scoring"]` 주입).
"""

from __future__ import annotations

import json
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from typing import Any

from gates.name_exposure import MASK_TOKEN
from harness.rubric import FEWSHOT_GUARDRAIL, rubric_hash, stack_fewshot
from harness.vocab import Layer, Mode, judge_criteria_for

# 심판 출력 JSON 스키마(이 슬라이스 소유 — "스키마까지만 여기"). 파서(harness.scoring)가 강제.
JUDGE_OUTPUT_SCHEMA: Mapping[str, str] = {
    "confidence": """[비공개] 심판 출력 필드 서술. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "findings": """[비공개] 심판 출력 필드 서술. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
}


def judge_response_schema(
    layer: Layer | str, sections: Sequence[str] = ()
) -> dict[str, Any]:
    """심판 응답 responseSchema — provider가 형식을 강제하는 채널 계약(층별 criterion 닫힘).

    **파서가 정본**이다: 필드 구성은 `harness.scoring._parse_judge`가 읽는 것과 1:1이다
    (`confidence` 필수 · `findings[].criterion` 필수 · `target`·`reason`·`evidence_line`·
    `repair_note` 선택 — 파서가 `.get` 기본값으로 흡수). 스키마에서 파서를 유도하지 않는다.

    ⚠️ 위 `JUDGE_OUTPUT_SCHEMA`(프롬프트 본문에 실리는 산문 서술)와 **별개 상수**다: 그쪽은 루브릭
    해시 성분(프롬프트는 중앙 버전드 자산)이라 손대면 옛 채점이 전량 무효화되고 홀드아웃 재채점이 걸린다.
    채널 강제는
    프롬프트 문면과 무관하게 성립하므로 여기서 따로 정의한다.

    criterion은 층별 심판 화이트리스트로 닫는다(`judge_criteria_for`) — 결정적 criterion 참칭
    finding은 어차피 기권 필터가 드롭하므로, 채널에서 미리 닫는 편이 낭비 토큰과 드롭을 줄인다.

    ⚠️ `additionalProperties`는 provider 방언 변환에서 떨어진다(`llm.gemini._to_response_schema`).
    여기 적는 것은 닫힌 필드 집합의 선언이고, 잉여 키를 실제로 무시·거부하는 것은 파서다 —
    provider가 표현할 수 없는 제약은 파이썬 층 몫이라는 경계가 여기서 갈린다.
    """
    return {
        "type": "object",
        "required": ["confidence", "findings"],
        "additionalProperties": False,
        "properties": {
            "confidence": {"type": "number", "minimum": 0, "maximum": 1},
            "findings": {
                "type": "array",
                "items": {
                    "type": "object",
                    # 섹션 어휘를 연 층에서는 **자리를 반드시 고르게 한다**. 선택으로 두면 빈 값이
                    # 올 수 있고, 그때 수리는 자리 대신 대상 문자열을 섹션 키로 조회한다 — 대상은
                    # 심판이 채점한 산출의 말이라 원문 구조의 키와 맞을 리가 없어 번역 축이든
                    # 결정적 도구든 전부 헛돈다. 정체 비교 키도 같은 값으로 떨어지는데 그 문자열은
                    # 라운드마다 바뀌어 정체가 영영 안 잡힌다. 빈 자리는 오라우팅이 확정이라,
                    # 목록에서 하나를 고르게 하는 쪽이 낫다.
                    "required": ["criterion", "section"] if sections else ["criterion"],
                    "additionalProperties": False,
                    "properties": {
                        "criterion": {"enum": sorted(judge_criteria_for(layer))},
                        **(
                            {
                                "section": {
                                    "enum": list(sections),
                                    "description": """[비공개] section 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                                }
                            }
                            if sections
                            else {}
                        ),
                        "target": {
                            "type": "string",
                            "description": """[비공개] target 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
                        },
                        "reason": {"type": "string"},
                        # 근거 라인은 1-기반 앵커다(렌더 입력이 1부터) — 0 이하는 가리킬 줄이 없다.
                        "evidence_line": {"type": "integer", "minimum": 1},
                        "repair_note": {"type": "string"},
                    },
                },
            },
        },
    }

# 층×모드별 심판 프롬프트(실검수 수확 유래 시드). 결정적 검사분(빈 값·플레이스홀더·한글 혼입 등)은
# 코드가 따로 잡으므로 여기서는 판단 필요분만 시킨다 — 심판이 결정적 지적을 흉내내면 참칭 드롭된다.
_DEFAULT_TEMPLATES: Mapping[tuple[str, str], str] = {
    (Layer.DELTA.value, Mode.PER_CARD.value): """[비공개] 층×모드별 품질 심판 system 템플릿(실검수 판정 유래 시드). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    (Layer.VIEW.value, Mode.WHOLE_VIEW.value): """[비공개] 층×모드별 품질 심판 system 템플릿(실검수 판정 유래 시드). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
}

# 층×모드별 퓨샷 시드(블록당 ≤3·순서 고정) — 실검수 확정 판정을 심판 예시로 옮긴 것.
# 결정적 검사분(편집 라벨 한글 혼입 등)은 예시로 넣지 않는다(참칭 드롭 방향 — 코드가 잡는다).
_DEFAULT_FEWSHOT: Mapping[tuple[str, str], tuple[str, ...]] = {
    (Layer.DELTA.value, Mode.PER_CARD.value): ("""[비공개] 층×모드별 심판 퓨샷 예시(실검수 확정 판정 유래). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    (Layer.VIEW.value, Mode.WHOLE_VIEW.value): ("""[비공개] 층×모드별 심판 퓨샷 예시(실검수 확정 판정 유래). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
}


@dataclass(frozen=True)
class HarnessPrompt:
    """렌더된 심판 프롬프트 — system+user 1쌍(무상태 단발) + 루브릭 버전 + 응답 스키마.

    `schema`가 프롬프트와 **함께** 실려 오는 이유는 순환 차단이다: `harness.scoring`은
    `llm.prompts_harness`를 런타임 import할 수 없고(`llm.prompts_harness` → `harness.rubric` →
    `harness/__init__` 순환), 그렇다고 채널 스키마를 채점기 쪽에 복제하면 층별 criterion 화이트리스트가
    두 곳에 갈린다. 렌더 산출에 실으면 소유(이 슬라이스)와 소비(채점기)가 한 값으로 이어진다.
    """

    system: str
    user: str
    version: str  # 루브릭 해시(프롬프트 전체 + 퓨샷) — quality_review·홀드아웃 재채점 축
    fewshot_count: int
    schema: Mapping[str, Any]  # provider responseSchema(층별 — `judge_response_schema`)


class HarnessPromptStore:
    """층×모드별 심판 프롬프트 스토어(버전 = 콘텐츠 해시).

    `templates`·`fewshot`을 주입하면 기본 시드(실검수 수확 유래)를 치환한다 — 골든셋 train 보정의
    주입 지점. 명시 빈 매핑({})은 퓨샷 0으로 존중한다(기본 시드 강제 아님).
    퓨샷은 블록당 ≤3·순서 고정으로 적층한다(harness.rubric.stack_fewshot).
    """

    def __init__(
        self,
        *,
        templates: Mapping[tuple[str, str], str] | None = None,
        fewshot: Mapping[tuple[str, str], Sequence[str]] | None = None,
    ) -> None:
        self._templates = dict(templates) if templates is not None else dict(_DEFAULT_TEMPLATES)
        source = _DEFAULT_FEWSHOT if fewshot is None else fewshot
        self._fewshot = {k: tuple(v) for k, v in source.items()}

    def _key(self, layer: Layer | str, mode: Mode | str) -> tuple[str, str]:
        return (Layer(layer).value, Mode(mode).value)

    def _template(self, layer: Layer | str, mode: Mode | str) -> str:
        key = self._key(layer, mode)
        if key not in self._templates:
            msg = f"심판 프롬프트 템플릿 부재: layer={key[0]} mode={key[1]}"
            raise KeyError(msg)
        return self._templates[key]

    def fewshot_for(self, layer: Layer | str, mode: Mode | str) -> tuple[str, ...]:
        """블록당 ≤3·순서 고정 퓨샷(적층 규약 강제)."""
        return stack_fewshot(self._fewshot.get(self._key(layer, mode), ()))

    def _assemble_system(self, layer: Layer | str, mode: Mode | str) -> str:
        """최종 조립 system 프롬프트 — 템플릿 + judge criterion + 가드 + 출력 스키마 + 퓨샷.

        version 해시가 이 **전문** 기준이므로 주입 성분(criterion 화이트리스트·JUDGE_OUTPUT_SCHEMA)이
        자동 포함된다 — 이들을 바꾸면 심판 행동이 바뀌고 해시도 반드시 바뀌어 옛 채점 무효화·홀드아웃
        재채점이 누락 없이 트리거된다(적대 검토 confirmed: template만 해시하면 성분 변경이 샜다).
        """
        template = self._template(layer, mode)
        fewshot = self.fewshot_for(layer, mode)
        # 심판에는 **judge criterion만** 노출(결정적 검사분은 코드 소관 — 심판에 결정적 criterion을
        # 주고 안 쓰길 바라는 건 프롬프트 약속이지 코드 강제가 아니다 · 적대 검토 confirmed).
        allowed = sorted(judge_criteria_for(layer))
        return "\n".join(
            [
                template,
                f"[criterion 닫힌 화이트리스트(심판 전용)] {allowed}",
                f"[퓨샷 가드] {FEWSHOT_GUARDRAIL}",
                f"[출력 스키마] {dict(JUDGE_OUTPUT_SCHEMA)}",
                *[f"[퓨샷 {i + 1}] {ex}" for i, ex in enumerate(fewshot)],
            ]
        )

    def version(self, layer: Layer | str, mode: Mode | str) -> str:
        """루브릭 버전 = 해시(조립 프롬프트 전문 + 퓨샷) — 프롬프트는 중앙 버전드 자산. 편집 시 옛 채점 자동
        무효화."""
        return rubric_hash(self._assemble_system(layer, mode), self.fewshot_for(layer, mode))

    def render(
        self,
        layer: Layer | str,
        mode: Mode | str,
        *,
        rendered_input: str,
        context: Mapping[str, object] | None = None,
        sections: Sequence[str] = (),
        lang: str = "",
    ) -> HarnessPrompt:
        """심판 프롬프트 렌더 — 닫힌 criterion + 가드 문구 + 출력 스키마 지시 + fresh-only 입력.

        `rendered_input`은 fresh-only 렌더분(자기 회차 카드만 — 지휘자/스코어러가 구성). 원문 유입
        금지(파생 요지·라인 앵커만).

        **언어는 user에 싣는다**(system 아님). system은 루브릭 해시의 원문이라 언어별로 갈리면
        같은 루브릭이 두 버전이 되고 옛 채점이 통째로 무효화된다 — 루브릭은 언어와 무관하다.
        """
        system = self._assemble_system(layer, mode)
        fewshot = self.fewshot_for(layer, mode)
        # 확정 표기는 **user에만** 싣는다 — system은 루브릭 해시의 원문이라 작품별 데이터가 들어가면
        # 작품 수만큼 루브릭 버전이 갈려 옛 채점이 통째로 무효화된다(언어 라벨과 같은 규율).
        glossary = (context or {}).get("glossary") or {}
        return HarnessPrompt(
            system=system,
            user=_with_glossary(
                _with_source(_with_language(rendered_input, lang), (context or {}).get("source")),
                glossary,
            ),
            version=rubric_hash(system, fewshot),
            fewshot_count=len(fewshot),
            schema=judge_response_schema(layer, sections),
        )


def _with_glossary(rendered_input: str, glossary: Mapping[str, object]) -> str:
    """심판 입력에 **확정 표기 목록**을 붙인다. 비었으면 종전대로 입력만 간다.

    없어서 난 사고가 이것이다: 심판은 「확정 표기와 다른 표기를 쓰면 지적하라」는 역할을 받는데
    확정 표기를 못 받아 그 판정을 퓨샷과 자기 사전지식으로 했다. 글로서리가 `Marine → 해병`인
    실행에서 심판이 「확정 표기는 해군」이라고 지적했고(퓨샷에 그 작품 표기가 박혀 있었다), 번역기는
    주입받은 대로 해병을 다시 써서 **수리가 구조적으로 수렴하지 못했다**(실측 정체 9건 중 8건).

    싣는 맵은 번역기에 주입된 것과 **같은 함수 산출**이다(`materialize.localize
    .glossary_injection_terms`) — 두 쪽이 다른 목록을 보면 같은 사고가 다시 난다.
    """
    if not glossary:
        return rendered_input
    terms = "; ".join(f"{en} => {ko}" for en, ko in sorted(glossary.items()))
    return (
        f"[확정 표기] {terms}\n"
        """[비공개] 확정 표기 목록을 읽는 법에 대한 심판 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
        "\n\n"
        f"{rendered_input}"
    )


def _with_source(rendered_input: str, source: object) -> str:
    """번역 뷰 심판 입력에 **번역 원천(원어 본문)**을 붙인다. 없으면 종전대로 입력만 간다.

    없어서 못 잡던 것이 이것이다: 심판은 한국어 뷰만 보므로 「원문의 낱말이 다른 뜻으로 바뀐」
    자리를 원리적으로 알 수 없다. 실측 — 원문 `his coach`가 「고치」로 옮겨졌는데(같은 문장을 여섯
    번 다시 돌려도 다섯 번 재발하는 계통 오류다) 심판은 그 뷰를 보고도 다른 지적만 냈다. 한국어만
    보면 「고치」는 실재하는 낱말이라 걸릴 데가 없다.

    **원어 뷰에는 붙이지 않는다**(호출자가 언어로 가른다) — 자기 자신과 대조시키는 일이라 뜻이 없고,
    입력만 두 배가 된다.
    """
    if not source:
        return rendered_input
    body = source if isinstance(source, str) else json.dumps(source, ensure_ascii=False, indent=1)
    return (
        f"{rendered_input}\n\n"
        """[비공개] 번역 원문 대조 범위에 대한 심판 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
        "\n"
        f"{body}"
    )


# 대상 언어 라벨 — 심판이 무엇을 보고 있는지 알려 주는 한 줄.
_LANG_LABEL: Mapping[str, str] = {"ko": "한국어", "en": "영어"}


def _with_language(rendered_input: str, lang: str) -> str:
    """심판 입력 머리에 **대상 언어**를 붙인다. 언어 미지정이면 종전대로 입력만 간다.

    없어서 난 사고가 이것이다: 영어 뷰를 받은 심판이 한국어를 기대해 「번역되지 않고 영문 원문이
    그대로 노출됨」을 지적했다(실측 — 그 지적이 **전부** 영어 뷰였고, 한국어 게시본은 정상
    번역돼 있었다). 없는 문제라 수리가 고칠 것이 없고, 재판정에서 같은 지적이 다시 나와 정체로
    끝난다. 심판이 무엇을 보고 있는지 모르면 판정 자체가 성립하지 않는다.
    """
    if not lang:
        return rendered_input
    label = _LANG_LABEL.get(lang, lang)
    source_note = (
        # 원어 뷰에는 번역기가 아예 돌지 않는다 — 그 뷰의 번역 축 지적은 고칠 주체가 없어 라운드만
        # 태우고 정체로 끝난다(실측: 영문 추론 보드 2판이 「Zoro is freed by Zoro」 비문을 번역 축으로
        # 받아 no_progress). 문장이 실제로 어색하더라도 그것은 옮기는 과정의 결함이 아니라 원문을
        # 만든 단계의 결함이라, 번역 축에 실으면 처방이 닿지 않는 곳으로 간다.
        """[비공개] 원어 뷰 심판에 번역 축을 적용하지 않게 하는 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
        if lang != "ko"
        # 번역 뷰의 반대 방향 대칭 — 사실 충실성 축은 원어 심판 소관이다. 번역본은 소스(summaryBase)
        # 까지 번역돼 있어 번역 문장의 중의성이 소스 축에 유입되고, 심판이 그 모호한 수식을 오독해
        # 원문에 충실한 요약을 위반으로 지적한다(실측: 「따돌림을 당했던 소꿉친구인 사오리」를
        # 「노바라가 따돌림당했다」로 읽은 오탐). 내용 확정은 원어에서 1회라는 규율 그대로,
        # 번역 심판은 옮기는 과정의 축만 본다.
        else (
            """[비공개] 번역 뷰 심판에 사실 충실성 축을 적용하지 않게 하는 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
        )
    )
    return (
        f"[대상 언어] {label} — "
        """[비공개] 대상 언어 안내. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
        f"{source_note}\n\n{rendered_input}"
    )
