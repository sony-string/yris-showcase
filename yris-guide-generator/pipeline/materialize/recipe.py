"""물질화 제조법 — 산출 세대 번호 · 뷰별 제조 기록 · v1.2.0 운영 제조법.

입력 해시에는 **내용**만 둔다. 뷰를 무엇으로 만들었는가(번역 프롬프트·모델, 심판 루브릭·모델, 압축
프롬프트·모델, 재수리 상한)는 해시 성분이 아니라 뷰 행의 제조 기록(`build_recipe`)이다. 제조법을 해시에
두던 시절에는 비용을 줄이려고 번역 프롬프트 한 줄을 고치면 기존 작품 전 뷰가 다시 번역되고 다시
채점됐다 — 최적화 하나가 곧 전 작품 재지출이었다.

그 대신 축(번역·압축·루브릭)마다 **산출 세대 번호**를 둔다. 세대는 버전이 아니라 **재생성 의도**다:
산출을 바꾸려는 변경(버그 수정 등)이면 세대를 올려 그 축을 쓰는 뷰를 다시 만들고, 비용만 줄이는
변경이면 세대를 그대로 두어 새로 만드는 뷰부터 적용한다. 어느 쪽인지는 `RECIPE_LEDGER`에 적는다 —
프롬프트가 바뀌었는데 장부에 한 줄도 없으면 시험이 실패한다(침묵 스테일 차단).

v1.2.0 운영 제조법(`V120`)은 이 정의 교체 **이전에 찍힌 해시**를 알아보는 값이다. 그 시절 해시에는
제조법이 섞여 있어서, 지금 제조법으로 옛 산식을 다시 계산하면 제조법이 한 번만 바뀌어도 기존 뷰 전량이
어긋난다. 운영 제조법을 여기 못 박아 두면 옛 행은 언제 다시 봐도 「그때 그대로의 입력인가」로만 판정된다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

# ── 산출 세대 번호(재생성 의도) ─────────────────────────────────────────
# 올리는 것은 **산출을 바꾸려는** 변경뿐이다. 올리면 그 축을 쓰는 뷰 전량이 다시 만들어진다(비용 경고).
TRANSLATION_GENERATION = 1  # 번역(번역 뷰만)
COMPACTION_GENERATION = 1  # 압축 카드(압축 대상 블록의 원어 뷰만)
RUBRIC_GENERATION = 1  # 뷰층 심판 루브릭(심판이 붙는 배선만)

AXIS_TRANSLATION = "translation"
AXIS_COMPACTION = "compaction"
AXIS_RUBRIC = "rubric"

# 전면 재물질화 사유(승인 승계 불가) — 재수리 상한·산출 세대를 올려 옛 판을 다시 태우는 잡.
RECIPE_RERUN = "recipe-rerun"

CHANGE_BASELINE = "baseline"  # 장부의 첫 줄(그 세대의 출발점)
CHANGE_OUTPUT = "output"  # 산출을 바꾸려는 변경 — 세대를 올린다
CHANGE_COST_ONLY = "cost-only"  # 비용만 줄이는 변경 — 세대 그대로, 새 뷰부터 적용


@dataclass(frozen=True)
class RecipeStep:
    """제조법 장부 한 줄 — 그 축의 프롬프트 버전이 무엇으로 바뀌었고 재생성 의도가 무엇이었나."""

    axis: str
    prompt_version: str
    generation: int
    change: str
    note: str


# 축별 프롬프트 버전의 이력. 프롬프트 파일을 고치면 버전(콘텐츠 해시)이 바뀌고, 그러면 여기 한 줄을
# 더해야 시험이 통과한다: 산출을 바꾸려는 변경이면 `CHANGE_OUTPUT`과 함께 세대 상수를 올리고, 비용만
# 줄이는 변경이면 `CHANGE_COST_ONLY`로 세대를 그대로 둔다.
RECIPE_LEDGER: tuple[RecipeStep, ...] = (
    RecipeStep(
        AXIS_TRANSLATION,
        "67517593c6a07945|019e8cc375dcc88b|501c07b275b72f3b",
        1,
        CHANGE_BASELINE,
        "v1.2.0 운영 번역 프롬프트(system · user 고정 문구 · 원천 밖 이름 재번역 노트)",
    ),
    RecipeStep(
        AXIS_TRANSLATION,
        "67517593c6a07945|acbe5305bfe2fdb9|501c07b275b72f3b",
        1,
        CHANGE_COST_ONLY,
        "빈 본문·형태 위반 뒤 재시도에만 싣는 원문 안내(user 고정 문구 추가) — 첫 시도·섞임 재시도 문면과 "
        "system은 그대로라 이미 옮긴 문자열은 다시 옮길 까닭이 없다. 세대 그대로",
    ),
    RecipeStep(
        AXIS_COMPACTION,
        "6a803197a2b91170d13f6906f2d67856fa8b8b4d1a9b1423770a478e50ff85eb"
        "|41f9f4ed33459decba50355b35abcad04c20fc2341b063b5c6bef77ae9e82406",
        1,
        CHANGE_BASELINE,
        "v1.2.0 운영 압축 카드 프롬프트 + 블록 의미 카탈로그",
    ),
    RecipeStep(
        AXIS_COMPACTION,
        "a3b85c2dd99565733b3de6e88ef4685b65a0ef9751cc8637cd1da20a65a1ceeb"
        "|41f9f4ed33459decba50355b35abcad04c20fc2341b063b5c6bef77ae9e82406",
        1,
        CHANGE_COST_ONLY,
        "출력 언어(영어) 규칙을 문면 첫머리로 올림 — 영어로 나온 기존 카드는 이미 이 규칙을 지켜 "
        "다시 만들 까닭이 없다(세대를 올리면 압축 뷰 전량이 카드 재생산·재채점·재번역을 탄다). "
        "한글이 섞인 기존 카드는 블록 재생성으로 고친다. 세대 그대로",
    ),
    RecipeStep(
        AXIS_COMPACTION,
        "3233f6e7d3e200b1be31fb8d8f72c3fa57509fb19ef8e5a3d97c007a594a1057"
        "|41f9f4ed33459decba50355b35abcad04c20fc2341b063b5c6bef77ae9e82406",
        1,
        CHANGE_COST_ONLY,
        "카드를 그룹 번호 칸 대신 그룹마다 필수 칸(group_k)으로 받는 응답 모양에 맞춘 문면 — 카드 내용 "
        "지시는 그대로다. 형태가 맞았던 기존 카드는 다시 만들 까닭이 없다. 세대 그대로",
    ),
    RecipeStep(
        AXIS_RUBRIC,
        "7cb5638c13cdb594b3d15cce93d637df3e140c2c9046e80bbc27ac47b3066397",
        1,
        CHANGE_BASELINE,
        "v1.2.0 운영 뷰층 심판 루브릭",
    ),
)

# 축 → 세대. 읽는 쪽은 이 표 하나만 본다(해시 성분·카드 버전·번역 네임스페이스·옛 정의 수용 판정).
GENERATIONS: dict[str, int] = {
    AXIS_TRANSLATION: TRANSLATION_GENERATION,
    AXIS_COMPACTION: COMPACTION_GENERATION,
    AXIS_RUBRIC: RUBRIC_GENERATION,
}


def translation_prompt_version(system: str, user: str, unsourced_note: str) -> str:
    """번역 축의 프롬프트 버전 한 값 — system · user 고정 문구 · 원천 밖 이름 재번역 노트(장부 비교용).

    system만 보면 user 쪽 문구(등재 용어 적용 규칙·수리 지적 슬롯)를 고친 변경이 장부를 비켜 간다.
    """
    return "|".join((system, user, unsourced_note))


def compaction_prompt_version(versions: Sequence[str]) -> str:
    """압축 축의 프롬프트 버전 한 값 — 카드 프롬프트와 블록 의미 카탈로그를 잇는다(장부 비교용)."""
    return "|".join(versions)


# ── v1.2.0 운영 제조법 ────────────────────────────────────────────────
@dataclass(frozen=True)
class LegacyRecipe:
    """정의 교체 이전 해시를 알아보는 운영 제조법 — 값은 운영 프로파일과 v1.2.0 프롬프트 그대로다."""

    localize: str
    compaction: tuple[str, ...]
    judge: str
    generation_model: str
    scoring_model: str
    k_view: int
    compaction_card_max_chars: int

    @property
    def model_identity(self) -> tuple[tuple[str, str], ...]:
        return (("generation", self.generation_model), ("scoring", self.scoring_model))

    def translation_namespace(self, lang: str) -> str:
        """그 시절 번역 캐시 네임스페이스 — 번역 1세대의 캐시가 사는 자리다(행을 옮기지 않는다)."""
        return f"{lang}|{self.generation_model}|{self.localize}"

    @property
    def translation_origin(self) -> str:
        return recipe_origin(self.generation_model, self.localize)

    @property
    def compaction_origin(self) -> str:
        return compaction_origin(self.generation_model, self.compaction, self.compaction_card_max_chars)

    @property
    def rubric_origin(self) -> str:
        return recipe_origin(self.scoring_model, self.judge)


V120 = LegacyRecipe(
    localize="67517593c6a07945",
    compaction=(
        "6a803197a2b91170d13f6906f2d67856fa8b8b4d1a9b1423770a478e50ff85eb",
        "41f9f4ed33459decba50355b35abcad04c20fc2341b063b5c6bef77ae9e82406",
    ),
    judge="7cb5638c13cdb594b3d15cce93d637df3e140c2c9046e80bbc27ac47b3066397",
    generation_model="gemini-3.5-flash",
    scoring_model="gpt-5.6-terra",
    k_view=2,
    compaction_card_max_chars=600,
)


def recipe_origin(model: str, prompt_version: str) -> str:
    """제조법 한 값의 표기 — 「어느 모델로, 어느 프롬프트 버전으로」(기록·비교 공용)."""
    return f"{model}|{prompt_version}"


def compaction_origin(model: str, versions: Sequence[str], max_chars: int | None) -> str:
    """압축 제조법의 표기 — 모델 · 프롬프트 버전 · 카드 길이 상한(상한도 제조법이다)."""
    origin = recipe_origin(model, compaction_prompt_version(versions))
    return origin if max_chars is None else f"{origin}|chars={max_chars}"


# ── 뷰별 제조 기록 ─────────────────────────────────────────────────────
# 기록 키. 값이 빈 축은 그 뷰가 그 콜을 태우지 않는다는 뜻이다(원어 뷰의 번역, 압축 비대상 블록의 압축).
RECORD_TRANSLATION = "translation"  # 게시본 문자열의 번역 출처 목록(정렬·중복 제거)
RECORD_COMPACTION = "compaction"  # 실린 카드의 출처(카드 미탑재면 빈 값)
RECORD_RUBRIC = "rubric"  # 게시 판정의 출처(심판 미실행·판정 없음이면 빈 값)
RECORD_K_VIEW = "k_view"  # 게시 판정이 돌았던 재수리 상한
RECORD_GENERATIONS = "generations"  # 이 판을 만든 축별 세대


def build_record(
    *,
    translation: Sequence[str] = (),
    compaction: str = "",
    rubric: str = "",
    k_view: int | None = None,
    generations: Mapping[str, int] | None = None,
) -> dict[str, Any]:
    """뷰 행에 남기는 제조 기록(JSON). 해시가 아니라 **무엇으로 만들었나**의 기록이다."""
    record: dict[str, Any] = {
        RECORD_TRANSLATION: sorted({origin for origin in translation if origin}),
        RECORD_COMPACTION: compaction,
        RECORD_RUBRIC: rubric,
        RECORD_GENERATIONS: dict(generations or {}),
    }
    if k_view is not None:
        record[RECORD_K_VIEW] = k_view
    return record


def recorded_k_view(record: Mapping[str, Any]) -> int:
    """그 판의 판정이 돈 재수리 상한 — 기록이 없는 옛 판은 v1.2.0 운영 값이다."""
    value = record.get(RECORD_K_VIEW) if record else None
    return int(value) if isinstance(value, int) else V120.k_view


def recorded_rubric(record: Mapping[str, Any]) -> str:
    """그 판의 판정 출처 — 기록이 없는 옛 판은 v1.2.0 운영 루브릭이다."""
    if not record:
        return V120.rubric_origin
    return str(record.get(RECORD_RUBRIC) or "")


def recorded_compaction(record: Mapping[str, Any]) -> str:
    """그 판이 실은 카드의 출처 — 기록이 없는 옛 판은 v1.2.0 운영 압축 제조법이다."""
    if not record:
        return V120.compaction_origin
    return str(record.get(RECORD_COMPACTION) or "")


@dataclass(frozen=True)
class CurrentRecipe:
    """지금 배선의 제조법 — 새로 만드는 산출의 출처이자 「옛 제조법」 판정의 기준.

    번역은 두 티어가 지금 제조법이다: 첫 번역(`translation`)과 지적·지침이 실린 재번역(`translation_repair`
    — 수리 티어 모델). 수리 번역 보존분은 수리 티어 출처로 기록되므로, 한쪽만 기준으로 삼으면 수리가
    채택된 뷰가 전부 옛 제조법으로 보인다. 섞인 외국 문자 때문에 수리 재번역을 경량 티어로 다시 옮긴
    문자열도 수리 출처로 적힌다 — 둘 다 지금 제조법이라 판정은 같다.
    """

    translation: str = ""
    compaction: str = ""
    rubric: str = ""
    translation_repair: str = ""


def outdated_axes(record: Mapping[str, Any], current: CurrentRecipe) -> tuple[str, ...]:
    """이 판에서 지금 제조법과 다른 출처로 만든 축 — 어드민 「옛 제조법」 표시와 재생성 명령의 재료.

    기록이 없는 옛 판은 v1.2.0 운영 제조법으로 만든 것으로 읽는다(그 이전 제조법의 판은 해시 불일치로
    이미 다시 만들어졌다). 번역 축은 문자열 하나라도 다른 출처면 옛 제조법이다.
    """
    axes: list[str] = []
    translation = (
        tuple(record.get(RECORD_TRANSLATION) or ()) if record else (V120.translation_origin,)
    )
    now = {origin for origin in (current.translation, current.translation_repair) if origin}
    if current.translation and any(origin not in now for origin in translation):
        axes.append(AXIS_TRANSLATION)
    compaction = recorded_compaction(record)
    if current.compaction and compaction and compaction != current.compaction:
        axes.append(AXIS_COMPACTION)
    rubric = recorded_rubric(record)
    if current.rubric and rubric and rubric != current.rubric:
        axes.append(AXIS_RUBRIC)
    return tuple(axes)
