"""process 슬라이스 LLM 경계의 프로덕션 바인딩 — 프롬프트 스토어 + `LlmClient` 조립.

`GlossaryLlm`·`SummaryLlm`은 산문 단발(`LlmClient.complete`)보다 좁은 **의미 있는 메서드 묶음**이라
(심판·음차·용어 번역 / 롤링·재통합·압축) 클라이언트 하나로 바로 만족되지 않는다. 이 모듈이 그 사이를
잇는다 — 프롬프트는 중앙 버전드 자산(`llm.prompts_process`)을 그대로 렌더하고, 모델은 잡 설정 배정
(코드 기본값 금지)을 주입받는다.

규율:
  - **프롬프트 원문은 여기서 만들지 않는다** — 스토어 렌더만(프롬프트 버전=콘텐츠 해시가 성립해야 Eval
    회귀 트리거가 산다).
  - **실패는 None·예외로 정직하게** — 심판·음차 실패는 None(음차 유지·미확보 fail-safe)이고, 전송
    실패는 예외 그대로 올린다(빈 문자열을 결과로 위장하지 않는다).
  - **산문 채널이 없다** — 두 바인딩은 structured 경계 하나만 들고 있다. 요약·음차까지 구조화
    (`llm.prose_channel` — `{reasoning, text}`)로 옮기면서 `LlmClient`를 붙들 이유가 사라졌고,
    붙들고 있으면 그것이 다음 콜의 폴백 자리가 된다. 게시 본문은 `text` 필드에서만 온다 —
    편집 라벨·숙고가 요약 본문에 실린 실측 2건이 닫힌 자리가 여기다.
  - **JSON을 읽는 콜은 structured output만** 쓴다: `TermTranslation`은 (표기, 의미역 여부) 2필드라
    자유 서식 파싱이 곧 오분류(의미역↔음차)인데, 그 분류가 역로마자화 사후검사 적용 여부를 가른다.
    압축 카드도 같다 — 카드 수·그룹 귀속이 좌표 스탬프의 전제다. 프롬프트 문면은 그대로 두고
    스키마 강제만 얹는다(버전 해시 불변).

    두 콜 모두 structured 경계를 **필수 인자**로 받는다. 종전에는 경계 미주입 시 산문 채널로
    떨어졌는데, 그 폴백이 곧 사고의 통로다: 용어 번역은 응답 전문을 표기 자리에 앉히고 의미역
    판정을 잃었고, 압축 카드는 산문을 JSON으로 파싱하려다 전량 빈 목록(= 압축 실패)이 됐다.
    선택지로 두면 조립 한 줄이 빠진 것과 채널이 죽은 것이 구별되지 않는다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from llm import prompts_process
from llm.block_catalog import render_definition
from llm.prose_channel import PROSE_TEXT_SCHEMA, ProseChannelViolation, prose_text

from pipeline.process.glossary import GlossaryLlmUnavailable, TermContext, TermTranslation

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from llm.client_extract import StructuredExtractionClient

# 용어 번역 응답 스키마 — display_ko는 표기, is_semantic은 의미역(능력명 등) 여부.
# `additionalProperties`는 provider 방언 변환에서 떨어진다(`llm.gemini._to_response_schema`) —
# 닫힌 필드 집합의 선언이고, 잉여 키는 파서가 읽지 않아 자연히 버려진다.
#
# `reasoning`이 **맨 앞**에 온다(`propertyOrdering`): 표기는 낱말 하나라 숙고를 담을 자리가 없으면
# 그 낱말 자리에 담긴다("A(또는 B). A로 한다" 형태 — 실측 유출과 같은 꼴). 게다가 이 값은 글로서리
# 표기가 되어 뷰 프로즈 전량에 정본 치환으로 되박히므로 오염 반경이 문자열 하나가 아니다.
TERM_TRANSLATION_SCHEMA: Mapping[str, Any] = {
    "type": "object",
    "additionalProperties": False,
    "properties": {
        "reasoning": {"type": "string"},
        "display_ko": {"type": "string"},
        "is_semantic": {"type": "boolean"},
    },
    "required": ["reasoning", "display_ko", "is_semantic"],
    "propertyOrdering": ["reasoning", "display_ko", "is_semantic"],
}

# 블록요약 압축 카드 응답 스키마 — **콜마다 그룹 수 N으로 짓는다**. 그룹 수와 카드 수가 1:1이어야 좌표를
# 코드가 찍을 수 있는데, 카드 배열 + 그룹 번호 칸으로는 개수·번호 중복을 스키마가 막지 못했다(배열 길이·
# 최솟값 키워드를 Anthropic 방언이 걷어 낸다 — 사카모토 13화 연표 카드가 두 번 형태 폐기). 그래서 카드
# 묶음을 배열이 아니라 `group_1`…`group_N` 필수 칸의 객체로 둔다: 칸 수가 곧 카드 수이고 칸 이름이 곧
# 그룹 귀속이라, 개수·귀속이 구조로 보장된다. 회차 좌표 필드는 **스키마에 없다**(LLM이 낸 회차 숫자는
# payload에 유입되지 않는다) — 칸 번호는 회차가 아니라 입력 그룹의 일련번호(1부터)다.
#
# 카드의 제목·설명은 그대로 게시되는 뷰 본문이다 — 구조화 채널이었는데도 숙고를 담을 자리가 없어
# 그것이 본문 필드로 흐를 수 있었다. 최상단 `reasoning`이 그 자리다(추론-후-답변 순서).
_CARD_SCHEMA: Mapping[str, Any] = {
    "type": "object",
    "additionalProperties": False,
    "properties": {"title": {"type": "string"}, "description": {"type": "string"}},
    "required": ["title", "description"],
    "propertyOrdering": ["title", "description"],
}


def card_slot(index: int) -> str:
    """그룹 `index`(1부터)의 카드 칸 이름."""
    return f"group_{index}"


def compact_cards_schema(groups: int) -> dict[str, Any]:
    """그룹 수만큼 필수 카드 칸을 가진 응답 스키마 — 칸 순서는 그룹 순서다."""
    slots = [card_slot(index) for index in range(1, groups + 1)]
    return {
        "type": "object",
        "additionalProperties": False,
        "properties": {
            "reasoning": {"type": "string"},
            "cards": {
                "type": "object",
                "additionalProperties": False,
                "properties": {slot: dict(_CARD_SCHEMA) for slot in slots},
                "required": slots,
                "propertyOrdering": slots,
            },
        },
        "required": ["reasoning", "cards"],
        "propertyOrdering": ["reasoning", "cards"],
    }


# 택1 콜의 **미확정 센티널**. 후보 이름과 겹칠 수 없는 표기를 쓴다 — 빈 문자열은 provider가
# enum 값으로 받지 않는다(요청이 400으로 반려된다).
PICK_NONE = "NONE"


def _reraise_run_abort(exc: BaseException) -> None:
    """런 중단 사유(콜 예산 소진·provider 계정 차단)는 경계 실패로 흡수하지 않고 그대로 올린다.

    흡수하면 차단이 「이 용어는 일시 실패」로 접혀 남은 표면 전부가 같은 차단을 한 번씩 맞고, 런은
    멈추지 않은 채 산출만 비어 간다.
    """
    if getattr(exc, "aborts_run", False):
        raise exc


def _clean(text: str | None) -> str | None:
    """LLM 산출 정리 — 빈 값·공백만이면 None(미확보를 빈 문자열로 위장하지 않는다)."""
    if text is None:
        return None
    stripped = text.strip().strip('"').strip()
    return stripped or None


@dataclass(frozen=True)
class PromptedGlossaryLlm:
    """`GlossaryLlm` 프로덕션 구현 — 심판(상위 추론 티어)·음차/용어(생성 경량 티어).

    티어가 갈리는 이유는 생성과 검증 분리다: 심판은 후보 중 택1이라 추론 품질이 결과를 가르고,
    음차·용어 번역은 생성이다.

    경계는 **structured 하나**다(산문 채널 미보유): 심판은 enum 강제, 용어 번역은 2필드 스키마,
    음차는 산문 위생 채널을 탄다.
    """

    generation_model: str
    scoring_model: str
    extraction: StructuredExtractionClient  # 세 콜의 단일 채널(필수 — 산문 폴백 없음)

    def judge_person(self, surface_en: str, shortlist_ko: Sequence[str]) -> str | None:
        """음성 대응 심판 — **후보 목록 안의 값만** 받는다(목록 밖 산출은 미확정으로 본다).

        모델이 목록에 없는 표기를 지어내면 그건 심판이 아니라 생성이다(정체-금지 가드 우회 경로).
        확신이 없을 때의 옳은 결과는 None이고, 호출측이 음차 단계로 내려간다.

        택1의 값 집합을 **provider enum으로 닫는다**: 목록 안에서만 고르라는 요구를 문면으로만
        두면 실 모델이 "에렌(Eren의 표기)" 같은 설명을 붙여 돌려주고, 그 순간 목록 밖 값이라
        전건이 미확정으로 접힌다 — 심판이 죽은 것과 매칭이 없는 것이 같은 None으로 보인다.
        빈 값은 「매칭 없음」이라 어휘에 함께 든다(프롬프트 문면이 요구하는 그 값 — 문면 불변).
        목록 밖 값을 거르는 코드 검사는 그대로 둔다(강제의 안전망).
        """
        shortlist = list(shortlist_ko)
        if not shortlist:
            return None
        prompt = prompts_process.GLOSSARY_JUDGE
        picked = _clean(
            self._pick(
                prompt.system,
                prompt.render(surface_en=surface_en, shortlist="\n".join(shortlist)),
                shortlist,
            )
        )
        return picked if picked in set(shortlist) else None

    def _pick(self, system: str, user: str, shortlist: Sequence[str]) -> str | None:
        """택1 콜 — 후보 ∪ **미확정 센티널**로 닫힌 enum 강제. 실패는 None(미확정 → 음차 단계).

        ⚠️ 미확정을 **빈 문자열로 표현하지 않는다**: provider가 빈 값이 든 enum을 400으로 거부한다
        (실측 — 스칼라·객체 형태 무관하게 요청 자체가 반려된다). 종전엔 그렇게 보내서 이 콜이
        **한 번도 성공한 적이 없었고**, 실패가 `None`(미확정)으로 접히는 바람에 인물 표면이 전량
        음차 단계로 흘렀다. 조용한 실패가 아니라 조용한 우회였다 — 관측 레코드에는 남았지만 그
        레코드를 읽는 곳이 없었다.

        JSON mime로 나가므로 enum 스칼라는 따옴표를 두른 JSON 문자열로 돌아온다 — 파싱해 벗기고,
        파싱이 안 되면 원문을 그대로 쓴다(`_clean`이 따옴표 한 겹을 다시 벗긴다).

        실패를 None으로 접어도 조용하지 않다: 실패 사실은 관측 레코드(`LlmCallRecord.ok=False`)로
        남는다 — 심판이 상시 미확정으로 도는 상태가 지표에서 보인다.
        """
        schema = {"type": "string", "enum": [*shortlist, PICK_NONE]}
        try:
            raw = self.extraction.complete_structured(
                model=self.scoring_model,
                system=system,
                user=user,
                schema=schema,
                purpose="glossary:judge",
            )
        except Exception as exc:  # 경계 실패 = 판정 불가(미확정과 갈라 기존 표기를 지키게 한다).
            _reraise_run_abort(exc)
            raise GlossaryLlmUnavailable(type(exc).__name__) from exc
        try:
            parsed = json.loads(raw)
        except (TypeError, ValueError):
            return raw
        picked = parsed if isinstance(parsed, str) else raw
        # 센티널은 후보가 아니다 — 호출측 `in set(shortlist)` 검사가 걸러 내지만, 여기서 먼저
        # None으로 접어야 「고른 값」과 「못 고름」이 같은 타입으로 섞이지 않는다.
        return None if _clean(picked) == PICK_NONE else picked

    def transliterate(self, surface_en: str) -> str | None:
        """음차 — 실패·빈 산출은 None(호출측이 역로마자화 사후검사로 한 번 더 거른다).

        1값 응답인데도 **산문 위생 채널**(`{reasoning, text}`)을 태운다. 비용은 콜당 reasoning
        몇 낱말이고 모수는 글로서리 표면 수(코퍼스 전량이 아니다)라 상한이 낮은 반면, 이 값은
        글로서리 표기가 되어 뷰 프로즈 전량에 정본 치환으로 되박힌다 — 오염 1건의 반경이 문자열
        하나가 아니라 그 표기를 쓰는 모든 뷰다. 실측 유출 2건 중 하나가 정확히 **짧은 낱말 하나를
        옮기며 후보를 나열한** 형태라, 산출 길이는 이 사고의 방벽이 되지 못한다.
        """
        prompt = prompts_process.GLOSSARY_TRANSLITERATE
        try:
            raw = self.extraction.complete_structured(
                model=self.generation_model,
                system=prompt.system,
                user=prompt.render(surface_en=surface_en),
                schema=PROSE_TEXT_SCHEMA,
                purpose="glossary:transliterate",
            )
        except Exception as exc:  # 경계 실패 = 판정 불가. 관측은 콜 레코드가 남긴다.
            _reraise_run_abort(exc)
            raise GlossaryLlmUnavailable(type(exc).__name__) from exc
        return _clean(prose_text(raw))

    def translate_term(self, surface_en: str, context: TermContext) -> TermTranslation:
        """비인물 용어 번역 — 스키마 강제(의미역/음차 구분이 후속 검사 적용 여부를 가른다).

        재료(`context`)는 작품·코퍼스 용례·이 용어를 품은 확정 표기 셋이다. 없으면 그 자리를
        「없음」·「미상」으로 채운다 — 빈 칸을 남기면 모델이 자기 지식으로 메우는 자리가 되고, 그게
        낱말 하나만 주던 종전 상태다.
        """
        prompt = prompts_process.GLOSSARY_TRANSLATE_TERM
        user = prompt.render(
            work=context.work or "미상",
            surface_en=surface_en,
            usages=_bullets(context.usages) or "없음",
            related=_bullets(f"{en} => {ko}" for en, ko in context.related) or "없음",
            names=_bullets(f"{en} => {ko}" for en, ko in context.name_canons) or "없음",
        )
        try:
            raw = self.extraction.complete_structured(
                model=self.generation_model,
                system=prompt.system,
                user=user,
                schema=TERM_TRANSLATION_SCHEMA,
                purpose="glossary:term",
            )
        except Exception as exc:  # 경계 실패 — 미확보가 아니라 일시 실패(기존 표기 유지·다음 잡 재시도).
            _reraise_run_abort(exc)
            return TermTranslation(None, failed=True)
        try:
            parsed = json.loads(raw)
        except (TypeError, ValueError):  # 산출 형태 위반은 미확보(음차 유지)로 흡수한다.
            return TermTranslation(None)
        if not isinstance(parsed, dict):
            return TermTranslation(None)
        return TermTranslation(
            _clean(parsed.get("display_ko")), is_semantic=bool(parsed.get("is_semantic", False))
        )


@dataclass(frozen=True)
class PromptedSummaryLlm:
    """`SummaryLlm` 프로덕션 구현 — 롤링·재통합·압축 전부 생성 경량 티어(코드 기본값 금지).

    요약 실패는 **예외 그대로** 올린다: 호출측(`pipeline.process.summary`)이 폐기·격리 기록으로
    흡수하는 구조라, 여기서 빈 문자열을 돌려주면 빈 요약이 정상 산출로 영속된다.

    시즌 요약 길이 상한은 **생성자 주입**이다(코드 기본값 금지): 값은 config가
    공급하고 프롬프트 문면은 스토어가 고정한다. 값을 프롬프트 상수로 박으면 운영 재튜닝이 프롬프트
    편집이 되고, 상한만 바꿔도 프롬프트 해시가 흔들려 무관한 Eval 회귀가 돈다.

    **압축 카드는 structured output**을 쓴다(`compact_cards_schema` — 그룹마다 필수 칸 하나): 카드 개수가
    그룹 수와 1:1이고 카드가 자기 그룹에 앉아야 코드가 회차 좌표를 그룹에서 찍을 수 있는데, 자유 서식
    파싱은 그 계약을 못 지킨다. 그래서 경계가 **필수 인자**다 — 산문 폴백을 두면 그 경로에서 파싱이 늘
    실패해 압축이 통째로 raw 폴백으로 굳고, 그것이 조립 결손인지 모델 산출 문제인지 구별되지 않는다.

    **본문 3종(롤링·재통합·recap 압축)도 산문 채널이 아니다**: 요약 본문은 게시 표면이고, 산문
    채널에서는 모델이 본문 앞뒤에 무엇을 붙이든 그것이 곧 게시분이었다(실측 — 시즌 요약 선두의
    편집 라벨). 셋 다 `{reasoning, text}`를 타고 `text`만 본문이 된다.
    """

    model: str
    season_max_sentences: int
    season_max_chars: int
    extraction: StructuredExtractionClient  # 네 콜의 단일 채널(필수 — 산문 폴백 없음)

    def roll(self, previous: str, episode_delta: str, *, violation: str = "") -> str:
        prompt = prompts_process.SUMMARY_ROLLING
        return self._prose(
            prompt.system,
            prompt.render(
                previous=previous,
                episode_delta=episode_delta,
                max_sentences=str(self.season_max_sentences),
                max_chars=str(self.season_max_chars),
                correction=prompts_process.length_correction(violation),
            ),
            purpose="summary:roll",
        )

    def reintegrate(self, delta_texts: Sequence[str], *, violation: str = "") -> str:
        prompt = prompts_process.SUMMARY_REINTEGRATE
        return self._prose(
            prompt.system,
            prompt.render(
                delta_list=_numbered(delta_texts),
                max_sentences=str(self.season_max_sentences),
                max_chars=str(self.season_max_chars),
                correction=prompts_process.length_correction(violation),
            ),
            purpose="summary:reintegrate",
        )

    def compact(self, delta_texts: Sequence[str]) -> str:
        prompt = prompts_process.SUMMARY_COMPACT
        return self._prose(
            prompt.system,
            prompt.render(delta_list=_numbered(delta_texts)),
            purpose="summary:compact",
        )

    def _prose(self, system: str, user: str, *, purpose: str) -> str:
        """요약 본문 1콜 — 게시 본문(`text`)만 돌려주고 `reasoning`은 폐기한다.

        계약 위반은 **예외**다(빈 문자열 아님): 호출측이 폐기·격리로 흡수하는 구조라, 여기서 빈
        요약을 성공으로 돌려주면 그것이 정상 산출로 영속된다(이 바인딩의 실패 규율 그대로).
        """
        raw = self.extraction.complete_structured(
            model=self.model, system=system, user=user, schema=PROSE_TEXT_SCHEMA, purpose=purpose
        )
        text = prose_text(raw)
        if text is None:
            raise ProseChannelViolation(purpose)
        return text

    def compact_cards(
        self,
        groups: Sequence[Sequence[str]],
        *,
        block: str = "",
        max_chars: int = 0,
        violation: str = "",
        language_violation: str = "",
        shape_violation: str = "",
    ) -> Sequence[Mapping[str, Any]]:
        """그룹별 카드 1장 — 개수·그룹 귀속 계약은 호출측(`summary._valid_cards`)이 다시 검증한다.

        `block`은 압축 대상 블록의 슬러그다 — 그 블록의 의미 정의를 콜에 실어 압축이 블록 성격을
        지우지 않게 한다. 빈 값은 정의 미주입(픽스처 경로 하위호환)이라 성격 섹션이 비어 나간다.
        그룹 축 문면도 블록이 정한다 — 세계관 메모만 주제 클러스터(통합·사실 보존), 나머지는 시간순.
        `max_chars`는 카드 길이 가드의 렌더 주입값(0 = 미주입 — 픽스처 하위호환), `violation`은
        길이 재호출의 위반 문구다(시즌 요약 length_correction과 같은 채널). `language_violation`은 카드에
        한국어가 섞였을 때의, `shape_violation`은 카드 형태(빈 제목·설명, 빠진 칸)가 어긋났을 때의 재호출
        문구다(같은 [재작성] 채널에 잇는다). 응답의 그룹 칸은 그룹 순서의 카드 목록(`group` 번호 포함)으로
        되돌린다 — 호출측 검증(`summary._valid_cards`)은 그 모양을 본다.
        """
        prompt = prompts_process.SUMMARY_COMPACT_CARDS
        brief = render_definition(block) if block else ""
        grouping = (
            prompts_process.GROUPING_TOPIC_RULE
            if block in _TOPIC_GROUPED_BLOCKS
            else prompts_process.GROUPING_EPISODE_RULE
        )
        user = prompt.render(
            block_brief=brief,
            grouping_rule=grouping,
            group_list=_grouped(groups),
            card_length_rule=(
                prompts_process.CARD_LENGTH_GUARD.format(max_chars=max_chars) if max_chars else ""
            ),
            correction=prompts_process.shape_correction(shape_violation)
            + prompts_process.length_correction(violation)
            + prompts_process.language_correction(language_violation),
        )
        raw = self.extraction.complete_structured(
            model=self.model,
            system=prompt.system,
            user=user,
            schema=compact_cards_schema(len(groups)),
            purpose="summary:compact_cards",
        )
        return _parse_cards(raw, groups=len(groups))


# 그룹 축이 주제 클러스터인 블록(회차 좌표 부재 — 의미 근접으로만 묶인다). 슬러그 문자열인 이유:
# 이 모듈은 process 계층이라 materialize 상수를 끌어오지 않는다(계층 간 어휘는 슬러그가 계약).
_TOPIC_GROUPED_BLOCKS: frozenset[str] = frozenset({"world-memo"})


def _parse_cards(raw: str, *, groups: int) -> list[dict[str, Any]]:
    """카드 응답 파싱 — 그룹 칸(`group_k`)을 그룹 순서의 카드 목록으로 되돌린다(칸 번호 → `group`).

    빠진 칸·객체가 아닌 칸은 건너뛴다 — 개수가 어긋나 호출측 검증이 형태 위반으로 잡는다(조용히 메우지
    않는다). 형태가 통째로 어긋나면 빈 목록(= 압축 실패 → raw 항목 배열 폴백). 문자열 필드만 옮긴다.
    """
    try:
        parsed = json.loads(raw)
    except (TypeError, ValueError):
        return []
    cards = parsed.get("cards") if isinstance(parsed, dict) else None
    if not isinstance(cards, dict):
        return []
    out: list[dict[str, Any]] = []
    for index in range(1, groups + 1):
        card = cards.get(card_slot(index))
        if isinstance(card, dict):
            out.append({"group": index, **{str(k): v for k, v in card.items() if isinstance(v, str)}})
    return out


def _bullets(lines: Iterable[str]) -> str:
    """재료 목록 한 덩어리 — 빈 목록이면 빈 문자열(호출부가 「없음」으로 채운다)."""
    return "\n".join(f"- {line}" for line in lines)


def _numbered(texts: Sequence[str]) -> str:
    """delta 목록 렌더 — 번호를 붙여 경계를 명확히 한다(모델이 항목을 합치지 않게)."""
    return "\n".join(f"{index}. {text}" for index, text in enumerate(texts, start=1))


def _grouped(groups: Sequence[Sequence[str]]) -> str:
    """항목 그룹 렌더 — 그룹 경계를 번호로 못박는다(그룹 수 = 카드 수 계약의 입력 쪽 표현)."""
    lines: list[str] = []
    for index, group in enumerate(groups, start=1):
        lines.append(f"[그룹 {index}]")
        lines += [f"- {text}" for text in group]
    return "\n".join(lines)
