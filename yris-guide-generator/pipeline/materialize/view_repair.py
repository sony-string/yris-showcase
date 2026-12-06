"""뷰층 자기 도구 재수리 — 심판 지적을 받아 **게이트 앞 core를 고치고 레인을 재실행**한다.

종전에는 `repair=None`이라 뷰층 하네스가 「심판 지적 → 수리 → 재심판」 교대 루프가 아니라 **1라운드
심판 + 정체 판정**이었다. 심판이 1건이라도 지적하면 지적 집합이 줄지 않아 `no_progress`로 끝나
`signal_harness`가 사실상 상수가 됐다(재검수 실측 — 뷰 20건 중 19건 참).

## 게이트 우회 차단(구조적)

수리는 **게시본(projected view)을 직접 고치지 않는다**. `_LaneResult.core`(resolve 적용 후·gate①
이전)를 고친 뒤 `node.run_lane`을 통째로 다시 태운다 — gate①(미래 이름 마스킹)·localize·gate②
(재검사·표기 일관성)·project(FE 계약 검증)가 **같은 함수로** 다시 돈다.

⚠️ 재실행은 **보호 표면을 승계**해야 한다(`_LaneResult.protected`). resolve는 이미 resolve된
core에서 표시명을 다시 반환하지 않으므로(entityId가 제거돼 있다), 승계 없이 돌리면 보호 집합이 비어
공식 인물명·능력 사용자명이 번역기로 들어간다 — 게이트가 아니라 **언어 축 통제**의 우회다.

반려 조건(수리본을 버리고 원본 유지 — 파괴 금지):
  - 레인 재실행이 실패(`ok=False` — 번역 실패·프로젝션 오류)
  - 프로젝션 오류가 **새로 생김**
  - **게시본 아이템 합산** 400KB 초과가 새로 생김(메인 단독이 아니라 오버레이 포함 — 게시 판정과 같은 축)
  - 마스킹 폴백이 **새로 생김**(gate①이 가린 표면이 수리본에 되살아남 = 스포일러 누출 방향)
  - 프로즈가 통째로 사라짐(내용 삭제로 지적을 없애는 퇴화 차단)
  - 확정 표기가 **같은 문장 자리에서 다른 표기로 바뀜**(뜻의 축 — 사라진 것만으로는 반려하지
    않는다: 한 번만 나오는 표기가 든 문장을 줄이거나 지우는 수리는 정당하다)

## 지적 종류 → 도구 라우팅

| criterion | 도구 | 성격 |
|---|---|---|
| `translation_quality` | localize 재호출(**지적 섹션만 캐시 우회**) | LLM 재시도 — 실패 번역 재사용 0 |
| `empty_value`·`placeholder` | 빈 값·플레이스홀더 항목 결정적 제거 | 무LLM |
| `summary_faithfulness`·`recap_faithfulness` | **압축 카드 배열 → raw 항목 배열 복원** | 무LLM |

퇴화 판별은 **심판의 결정적 검사기를 그대로 재사용**한다(`harness.checkers`) — 판별 규약이 두 벌이면
심판은 지적하는데 수리는 지울 항목을 못 찾는다(`TODO:`·`(TBD)` 같은 구두점 인접 토큰이 전형).

번역 축 지적을 재번역으로 **안 보내는 경우가 둘** 있다. 둘 다 「다시 시켜도 산출이 글자 그대로
돌아온다」는 같은 모양이고, 그대로 보내면 라운드만 태우고 정체(`no_progress`)가 확정된다. 라우팅
실패로 적어 사람에게 남기되 **사유를 갈라** 적는다 — 처방이 서로 다르기 때문이다.

  - **대상 문자열에 마스킹 토큰이 들어 있을 때**. 그 자리는 아직 안 밝혀진 이름을 게이트가 가린
    것이라 다시 번역해도 같은 토큰이 다시 들어간다. 고칠 수단은 번역이 아니라 그 이름의 노출 회차를
    바로잡는 것이다.
  - **원어 레인일 때**. 그 레인은 localize 자체를 건너뛰므로(`LanePipeline.translates`) 돌릴 번역기가
    없다. 지적 자체는 정당할 수 있으나 — 영문 산출이 실제로 비문인 경우가 있다 — 그것은 옮기는
    과정의 결함이 아니라 원문을 만든 단계의 결함이라 이 도구가 받을 것이 아니다. 심판 루브릭에도
    「원어 뷰에 번역 축을 적용하지 않는다」를 명시해 지적 자체가 덜 나오게 한다.

`assembly_consistency`에는 도구를 두지 않는다: 그 criterion은 **카드 키 중복**으로만 발화하는데
뷰 카드는 dict 최상단 키에서 나와 키가 구조적으로 유일하고, 심판이 참칭한 finding은 기권 필터가
드롭한다. 도달 불가 경로에 항목 삭제 도구를 달아 두면 사문(死文)이면서 잠재 파괴 도구가 된다.

번역 재호출은 **지적 섹션의 원문만** 캐시에서 비우고 나머지는 공유 캐시 값을 그대로 쓴다 — 레인 전
문자열을 재번역하면 비용도 크고 지적과 무관한 문자열이 뷰마다 다른 번역으로 갈린다. 수리 번역은
공유 캐시에 **쓰지 않는다**(한 뷰의 수리 산출이 다른 뷰의 번역으로 새지 않게).

충실성 지적의 수리 수단이 **복원**인 이유: 압축 도구(`process.summary.compact_block`)에는 비판
(critique) 주입 채널이 없어 재호출이 같은 입력의 재생성일 뿐이고, raw 항목 배열 복원은 이미 계약된
폴백이다(압축 실패·누출 폐기 시 그대로 그 배열이 게시된다). 복원 대상은 **압축이 실제로
대체한 뷰**뿐이다: 카드가 실리지 않은 뷰까지 복원 도구가 닿으면 정상 raw 배열을 '복원'이라며 갈아
끼우는 파괴 경로가 생긴다. 비판 주입 재압축은 별개 결정이 선행이다.
"""

from __future__ import annotations

import copy
import difflib
import re
from collections.abc import Callable
from dataclasses import dataclass, field
from dataclasses import replace as dc_replace
from typing import TYPE_CHECKING, Any

from gates.name_exposure import MASK_TOKEN
from harness.checkers import ScoringCard, check_empty_value, check_placeholder
from harness.vocab import Layer, ViewCriterion

from pipeline.materialize.localize import (
    TranslationCache,
    drop_lowercase_only_names,
    glossary_injection_terms,
    name_form_surfaces,
)
from pipeline.materialize.localize_canon import strip_trailing_particle
from pipeline.materialize.node import lane_script_leaks, run_lane
from pipeline.materialize.project import MAX_PAYLOAD_BYTES, payload_bytes

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.harness_loop import ViewFinding, ViewJudgment
    from pipeline.materialize.models import ViewKey
    from pipeline.materialize.node import LanePipeline, _LaneResult

# 번역 재호출 대상 criterion(뷰층 LLM 심판분 중 번역 축).
_TRANSLATION: frozenset[str] = frozenset({ViewCriterion.TRANSLATION_QUALITY.value})
# 결정적 항목 제거 대상(빈 값·플레이스홀더).
_DROP_DEGENERATE: frozenset[str] = frozenset(
    {ViewCriterion.EMPTY_VALUE.value, ViewCriterion.PLACEHOLDER.value}
)
# 압축 카드 복원 대상(충실성 축 — 대상이 압축이 대체한 항목 배열일 때만).
_SUMMARY: frozenset[str] = frozenset(
    {ViewCriterion.SUMMARY_FAITHFULNESS.value, ViewCriterion.RECAP_FAITHFULNESS.value}
)
# 라우팅 실패 기록의 사유 꼬리 — 「도구가 없다」와 「도구가 있어도 원리적으로 못 고친다」를 가른다.
# 뭉쳐 놓으면 마스킹 유래 지적이 미배선 criterion과 한 덩어리로 세어져, 이 경로가 실제로 몇 건인지
# 사람이 세지 못한다.
_MASKED_MARK = "masked"
# 원어 레인의 번역 축 지적 — 그 레인에는 번역기가 아예 돌지 않는다. 마스킹 유래와 사유를 가르는
# 이유도 같다: 처방이 다르다. 저쪽은 그 이름의 노출 회차를 바로잡는 일이고, 이쪽은 심판이 원어
# 뷰에 번역 축을 적용한 것이라 루브릭이 답할 일이다.
_NO_TRANSLATOR_MARK = "source_lang"
# 번역 레인의 core 편집 축 지적 — 항목 집합·내용은 원어 확정분이라 번역 레인이 손댈 수 없다.
# 지적이 정당하면 고칠 자리는 원어 조립이다(EN-first).
_SOURCE_OWNED_MARK = "source_owned"
# resolve 축 블록(인물관계도·능력표)의 항목 제거 지적 — 편집 기반이 resolve 이전 소스 core라
# 퇴화 판정이 **게시본에 실리지 않는 문자열**(미해소 인물로 가는 엣지·상류 전용 필드)까지 보게
# 되고, 그 조각의 플레이스홀더 하나로 정상 항목이 조용히 삭제된다(적대 검증 confirmed —
# 실 시나리오: 미공개 인물로 가는 'TBD' 엣지 때문에 주역 항목이 통째로 소실). 결정적으로 갈라낼
# 축이 없어 이 블록들의 항목 제거는 수리하지 않고 사람에게 남긴다(안전 방향 = 과검수).
_RESOLVE_OWNED_MARK = "resolve_axis"
# 라우팅할 도구 자체가 없는 criterion(아래 `_repair_core`의 마지막 갈래) — 마크가 있는 사유만이
# 「원리적으로 못 받는다」이고, 마크 없는 unrouted(이번 라운드에 지울 자리·되돌릴 재료를 못 찾음)는
# 일시 실패라 수리 불가 키 적립 대상이 아니다(내용이 바뀌면 다음 라운드에 라우팅될 수 있다).
_NO_TOOL_MARK = "no_tool"
# 검수자 수리 지침을 재작성기에 넘길 때의 criterion — 심판 어휘 밖의 값이다. 지침은 심판 지적이
# 아니라 사람의 방향 지시라 판정 기록·진행 판정 어디에도 실리지 않고, 재작성기의 노트 슬롯에만 간다.
REVIEWER_INSTRUCTION = "reviewer_instruction"

# 검수자 지침으로 고쳐 쓴 칸의 반려 축 — 원어 레인 산출은 번역기의 외국 문자 검사(`lane_script_leaks`)를
# 지나지 않아, 지침 재작성이 칸을 망가뜨려도 레인 반려 축이 못 본다. 실측(체인소 맨 10/9): 한국어로 쓴 긴
# 지침이 인물 이름·별칭·소속·구성원 칸까지 하나하나 다시 쓰게 해, 영어 뷰 13장의 짧은 칸이 한국어 마크다운
# 덩어리가 됐고 관계도는 인물이 1~2명만 남았다.
_LEAF_SCRIPTS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("hangul", re.compile("[\u1100-\u11ff\u3130-\u318f\uac00-\ud7af]")),
    ("kana", re.compile("[\u3040-\u30ff]")),
    ("han", re.compile("[\u3400-\u4dbf\u4e00-\u9fff]")),
)
# 게시본 프로즈에 마크다운은 없다 — 머리글·목록 줄(기호·번호)·코드 울타리·굵은 글씨(** · __).
_LEAF_MARKDOWN_RE = re.compile(
    r"(?m)^[ \t]{0,3}(?:#{1,6}[ \t]|(?:[*+-]|\d+[.)])[ \t]+\S|```)|\*\*[^*\n]+\*\*|__[^_\n]+__"
)
# 부풂 한도 — 라벨 칸(문장부호 없이 여섯 낱말 이하: 이름·별칭·소속·제목)은 세 배 + 60자, 문장 칸은
# 네 배 + 240자. 칸 제목(「Bat Devil」 → 「Power's Deal with the Bat Devil」)과 사실을 보탠 문장은 들어오고,
# 이름 한 칸이 문단이 되는 것(「Kishibe」 → 관계도 전체)은 막는다.
_LABEL_GROWTH = (3, 60)
_SENTENCE_GROWTH = (4, 240)
_LABEL_MAX_WORDS = 6
_SENTENCE_MARK_RE = re.compile(r"[.!?。！？]")
# 이 길이 이하이고 문장부호로 끝나지 않는 칸은 안에 마침표가 있어도 라벨이다 — 「Dr. Jaeger」·「Kaiju
# No. 8」의 마침표는 약어라, 그 마침표 하나로 문장 예산(네 배 + 240자)을 받으면 이름 한 칸이 문단이 돼도
# 통과한다. 끝이 문장부호인 짧은 칸(「Akane is killed.」)은 문장이다 — 사실을 보태 늘리는 수정이 정상이다.
_LABEL_MAX_CHARS = 40
_SENTENCE_END_RE = re.compile(r"[.!?。！？][\"'”’)\]]*\s*$")
# 이름 칸(세 낱말 이하)에 새로 생긴 나열 구분자 — 구성원 원소 하나가 명단 전체가 되거나 소속 태그 여러
# 개가 한 원소로 합쳐진 모양이다(「Denji」 → 「Denji, Power, Aki Hayakawa」). 이름에 쉼표·쌍반점은 없다.
_NAME_MAX_WORDS = 3
_LIST_SEPARATOR_RE = re.compile(r"[,;、，；]")
# 내부 참조 id(「작품:종류:이름」 — 예 `42:character:kishibe`). 표시 문자열이 아니라 resolve가 인물·간선·
# 행을 찾는 열쇠다. 지침이 이 칸을 고쳐 쓰면 resolve가 그 항목을 조용히 떨어뜨린다 — 검증 재현에서 영어
# 지침만으로 관계도가 3명 → 1명이 됐고 사유는 0건이었다(문자 축은 한글이 새로 생길 때만 막는다).
_REFERENCE_ID_RE = re.compile(r"\d+:[a-z][a-z_]*:[a-z0-9][a-z0-9_-]*")
_RESOLVE_SHAPED_BLOCKS: frozenset[str] = frozenset({"character-graph", "ability-table"})

# 프로즈 절 재작성기 — (섹션 키, 현재 본문, 지적) → 고쳐 쓴 본문(실패·불변이면 None).
# 미주입(None)이면 종전 거동(미배선 기록)이다 — 픽스처·구형 경로 하위호환.
SectionRewriter = Callable[[str, str, "ViewFinding"], "str | None"]


def _rewrite_section(
    working: dict[str, Any], where: str, finding: ViewFinding, rewrite: SectionRewriter | None
) -> bool:
    """절 재작성 라우팅 — 문자열 절은 통째로, 구조 절은 대상이 앉은 leaf 하나만 고친다.

    구조 절(추론보드 `columns` 류)은 절 전체를 다시 쓰게 하면 지적과 무관한 항목까지 모델 재량에
    들어간다 — 지적 대상 문자열(`finding.target`)을 품은 문자열 leaf를 찾아 **정확히 하나**일 때만
    그 leaf를 재작성한다. 0곳·여러 곳이면 손대지 않는다(과매칭은 파괴 방향 — 미배선 기록으로 남아
    사람에게 보인다).
    """
    if rewrite is None:
        return False
    current = working.get(where)
    if isinstance(current, str) and current.strip():
        updated = rewrite(where, current, finding)
        if not isinstance(updated, str) or not updated.strip() or updated == current:
            return False
        working[where] = updated
        return True
    if isinstance(current, (dict, list)):
        target = " ".join((finding.target or "").split())
        if not target:
            return False
        holders: list[tuple[Any, str | int]] = []
        _find_string_leaves(current, target, holders)
        if len(holders) != 1:
            return False
        container, key = holders[0]
        leaf = container[key]
        updated = rewrite(where, leaf, finding)
        if not isinstance(updated, str) or not updated.strip() or updated == leaf:
            return False
        container[key] = updated
        return True
    return False


def _find_string_leaves(
    node: Any, folded_target: str, out: list[tuple[Any, str | int]]
) -> None:
    """대상 문자열을 품은 문자열 leaf의 (컨테이너, 키) 수집 — 공백 접기 포함 비교(심판 인용 관용)."""
    if isinstance(node, dict):
        for key, value in node.items():
            if isinstance(value, str):
                if folded_target in " ".join(value.split()):
                    out.append((node, key))
            else:
                _find_string_leaves(value, folded_target, out)
    elif isinstance(node, list):
        for index, value in enumerate(node):
            if isinstance(value, str):
                if folded_target in " ".join(value.split()):
                    out.append((node, index))
            else:
                _find_string_leaves(value, folded_target, out)


@dataclass
class ViewRepairTool:
    """한 뷰에 바인딩된 재수리 도구 — core 편집 + 레인 재실행 + 반려 판정.

    `accepted_lane`은 마지막으로 게이트를 다시 통과한 레인 산출이다(수리 0회·전부 반려면 None).
    지휘자(`materialize.node`)는 심판이 `pass` 또는 `unrepairable`로 종결했을 때 이 값을
    게시본으로 채택한다(수리 불가 지적이 성공한 수리를 폐기시키지 않게 — 지적은 검수 사유로 남는다).
    """

    key: ViewKey
    baseline: _LaneResult  # 원본 레인 산출(수리 출발점 core + 반려 판정의 기준선)
    lane: LanePipeline
    # 게시본 아이템에서 메인 뷰 **밖**의 부분(필러 오버레이) — 400KB 판정 축을 게시 판정과 맞춘다.
    companion: Mapping[str, Any] = field(default_factory=dict)
    # 압축 폴백 재료 (항목 배열 키, raw 항목). None = 압축이 대체하지 않은 뷰(복원 도구 미장착).
    compaction: tuple[str, tuple[Any, ...]] | None = None
    # 프로즈 절 재작성기(충실성 지적 — 압축 복원 재료가 없는 블록의 갈래). None = 미장착.
    rewriter: SectionRewriter | None = None
    # 라운드를 넘겨 쓰는 수리 전용 캐시(뷰 하나의 수명). 공유 캐시와 분리돼 있어 산출이 새지 않는다.
    _round_cache: Any = None
    accepted_lane: Any = None
    # 채택된 라운드가 실제로 쓴 번역(원문 → 번역) — 채택 **순간**에 떠 둔다. 라운드 캐시는 다음 라운드가
    # 이어 쓰므로, 나중에 읽으면 반려된 라운드의 번역이 섞인다(뷰 보존분이 이 값을 읽는다).
    accepted_translations: dict[str, str] = field(default_factory=dict)
    # 관측(조용한 실패 금지): 반려 사유 · 라우팅 가능한 도구가 없던 지적 · 압축 되돌림 여부.
    rejected: list[str] = field(default_factory=list)
    unrouted: list[str] = field(default_factory=list)
    # 도구가 **원리적으로** 못 받는 지적의 논리 키(criterion × 섹션-또는-대상 —
    # `ViewFinding.logical_key`와 같은 공간). 루프가 이 집합을 진행·정체 판정 모수에서 빼고,
    # 잔여가 이것뿐이면 unrepairable로 종결한다 — 수리 불가 지적 하나가 성공한 수리까지
    # 폐기시키던 자리를 닫는 축. 적립 규율은 `_adjudicate_unroutable` 참조(라운드마다 교체·
    # 마크 있는 사유만·같은 키의 라우팅된 형제가 있으면 면제 보류).
    unroutable_keys: set[tuple[str, str]] = field(default_factory=set)
    restored_raw: bool = False
    # 검수자 수리 지침이 실제로 고쳐 쓴 절 목록(관측) — 비어 있으면 반영할 프로즈 절이 없었다.
    instruction_sections: tuple[str, ...] = ()

    def __call__(self, view: dict, judgment: ViewJudgment) -> dict:
        """심판 지적 → core 수리 → 레인 재실행. 수리 불가·반려면 **받은 뷰 그대로** 돌려준다."""
        start = self.accepted_lane or self.baseline
        # 편집 기반은 **resolve 이전 소스 core**다(EN-first) — 수리 반영분이 번역 원천(원천 스냅샷)에
        # 그대로 실려야 다른 언어가 수리 전 내용을 번역하는 갈림이 없다. 레인 재실행이 resolve를
        # 새로 돌므로 산출은 종전(resolve된 core 편집)과 같다. 소스가 없는 구형 레인 산출(직접 조립
        # 픽스처)은 종전 기반으로 떨어진다.
        base_core = start.source or start.core
        repaired_core, retranslate_targets, unrouted, restored = _repair_core(
            base_core,
            judgment.findings,
            compaction=self.compaction,
            translates=self.lane.translates,
            resolve_shaped=self.lane.block in _RESOLVE_SHAPED_BLOCKS,
            rewrite=self.rewriter,
        )
        unlocated: set[tuple[str, str]] = set()
        if retranslate_targets:
            # 인용문이 가리키는 문자열을 이번 판에서 못 찾은 지적은 다시 옮길 자리가 없다 — 절을 통째로
            # 다시 번역하던 폴백은 지적도 못 실은 채 같은 요청을 다시 보내는 재추첨이었고, 멀쩡한 문장까지
            # 새로 뽑혀 새 지적을 불렀다. 자리를 못 찾은 지적으로 돌려 사람에게 남긴다(마크 없음 — 판이
            # 바뀌면 다음 라운드에 다시 찾는다).
            located_core = repaired_core if repaired_core is not None else base_core
            rendered_now = dict(start.rendered)
            kept = []
            for where, quoted in retranslate_targets:
                if _locate_finding(located_core, where, quoted, rendered_now):
                    kept.append((where, quoted))
                else:
                    key = (ViewCriterion.TRANSLATION_QUALITY.value, where)
                    unrouted.append((*key, ""))
                    unlocated.add(key)
            retranslate_targets = tuple(kept)
        # 검수 사유 표시 — 자리를 못 찾은 인용문은 판정 마크 없이도 그렇다고 보이게 적는다. 라운드마다 같은
        # 줄을 다시 쌓지 않는다.
        observed = [
            f"{crit}:{where}:{mark or (_UNLOCATED_NOTE if (crit, where) in unlocated else '')}".rstrip(":")
            for crit, where, mark in unrouted
        ]
        self.unrouted += [entry for entry in dict.fromkeys(observed) if entry not in self.unrouted]
        self.unroutable_keys = _adjudicate_unroutable(judgment.findings, unrouted)
        if repaired_core is None and not retranslate_targets:
            return view  # 라우팅 가능한 도구 없음 — 정체(no_progress)로 종결된다.
        core = repaired_core if repaired_core is not None else copy.deepcopy(base_core)
        # **라운드 사이에 캐시를 이어 쓴다**. 종전엔 라운드마다 공유 캐시에서 새로 복사해서, 직전
        # 라운드가 번역한 문자열이 다음 라운드에 없었다 — 같은 문장을 라운드 수만큼 다시 번역했다
        # (실측: 번역 237콜 중 120건이 완전히 같은 프롬프트였고 4~5회 보낸 것도 25건이었다).
        # 수리 캐시는 여전히 인메모리라 산출이 공유 캐시로 새지 않는다.
        lane = self.lane if self._round_cache is None else dc_replace(self.lane, cache=self._round_cache)
        # **지적을 재번역에 싣는다**. 캐시만 비우고 같은 프롬프트로 다시 시키면 같은 오역이 그대로
        # 나온다(실측: "bounty hunter"를 「현금 사냥꾼」으로 옮긴 건이 재판정에서 다시 지적됐다).
        # 심판은 고칠 방향(`repair_note`)까지 주는데 그 값을 아무도 쓰지 않았다.
        #
        # 좌표를 원문으로 옮기는 일이 **무효화보다 먼저**다 — 무효화가 그 원문의 번역본을 캐시에서
        # 지우고 나면 산출 인용을 원문에 이을 실마리가 사라진다.
        rendered = dict(start.rendered)
        # 번역기가 없는 레인에서는 지적을 실을 콜 자체가 없다 — 좌표를 옮기는 일도 헛수고다.
        notes = _located_notes(judgment.findings, core, rendered) if self.lane.translates else ()
        if retranslate_targets:
            lane = _with_targets_uncached(lane, core, retranslate_targets, rendered)
        lane = dc_replace(lane, repair_notes=notes)
        self._round_cache = lane.cache
        result = run_lane(core, lane, inherited_protected=start.protected)
        reason = self._reject_reason(result, start)
        if reason is not None:
            self.rejected.append(reason)
            return view  # 원본 유지(파괴 금지) — 지적이 안 줄어 needs-human으로 종결된다.
        self.accepted_lane = result
        self.accepted_translations = _translations_of(result, lane.cache)
        self.restored_raw = self.restored_raw or restored
        return dict(result.view)

    # ── 검수자 수리 지침 ──────────────────────────────────────────────
    def apply_instruction(self, view: dict, instruction: str) -> dict:
        """검수자 수리 지침 → 프로즈 절 재작성 → 레인 재실행. 반영할 절이 없거나 반려면 **받은 뷰 그대로**.

        사람 지적을 심판 지적과 같은 포맷으로 생성기에 넣는다 — 지침을 절마다 하나의 지적
        (`repair_hint`=지침)으로 만들어 재작성기에 보낸다. 대상은 **사람이 읽는 프로즈 리프 전부**다:
        문자열 절은 통째로, 항목 배열 절은 항목 안의 문자열 리프 하나하나를 각각 고쳐 쓴다. 리프의
        판정은 번역기와 같은 술어를 쓴다(코드 소유 경로 제외·구조값·보호 집합 제외) — 재번역이
        그 뷰의 문자열 전부에 지침을 싣는 것과 같은 반경이라, 어느 언어에서 요청하든 지침이 닿는
        자리가 같다. 절을 통째로 모델 재량에 맡기지 않는 이유는 항목의 집합·순서가 원어 조립이
        확정한 값이기 때문이다(리프만 고치면 그 축이 안 흔들린다). 번역 레인은 지침이 번역
        프롬프트에 실리므로 여기서 할 일이 없다.

        반려 판정은 심판 수리와 같은 축이다(레인 실패·크기 초과·스키마 위반·가려둔 표면 되살아남·
        본문 소실·확정 표기 되돌림) — 지침이 사람의 것이라도 게시 안전 축을 우회하지 않는다.
        """
        from pipeline.materialize.gates import walk_strings
        from pipeline.materialize.harness_loop import ViewFinding
        from pipeline.materialize.localize import _non_prose_values
        from pipeline.materialize.schema_registry import non_translatable_paths, view_sections

        text = (instruction or "").strip()
        if not text or self.lane.translates or self.rewriter is None:
            return view
        base_core = self.baseline.source or self.baseline.core
        core = copy.deepcopy(base_core)
        # 참조 id는 표시 문자열이 아니다 — 고쳐 쓰면 resolve가 그 인물·행을 떨어뜨린다(`_REFERENCE_ID_RE`).
        protected = frozenset(_non_prose_values(core) | _reference_values(core))
        skip = non_translatable_paths(self.lane.block)
        touched: list[str] = []
        for section in view_sections(self.lane.block):
            value = core.get(section)
            if value is None:
                continue
            finding = ViewFinding(
                criterion=REVIEWER_INSTRUCTION,
                target="",
                reason="검수자 수리 지침",
                repair_hint=text,
                section=section,
            )
            walked, changed = walk_strings(
                {section: value},
                lambda leaf, _s=section, _f=finding: self._rewrite_leaf(leaf, _s, _f, protected),
                skip_paths=skip,
            )
            if changed:
                core[section] = walked[section]
                touched.append(section)
        self.instruction_sections = tuple(touched)
        if not touched:
            # 고칠 칸이 있었는데 전부 반려된 경우는 그 반려 표지가 이미 말한다 — 「칸 없음」을 덧붙이면
            # 진단이 어긋난다(칸이 없던 것이 아니라 고친 칸을 버린 것이다).
            if not instruction_leaf_rejected(self.unrouted):
                self.unrouted.append(f"{REVIEWER_INSTRUCTION}::no_prose_leaf")
            return view
        result = run_lane(core, self.lane, inherited_protected=self.baseline.protected)
        reason = self._reject_reason(result, self.baseline)
        if reason is not None:
            self.rejected.append(f"{REVIEWER_INSTRUCTION}:{reason}")
            return view
        self.accepted_lane = result
        return dict(result.view)

    def _rewrite_leaf(
        self, leaf: str, section: str, finding: ViewFinding, protected: frozenset[str]
    ) -> tuple[str, bool]:
        """프로즈 리프 하나를 지침대로 고쳐 쓴다 — 번역 대상이 아닌 리프는 손대지 않는다."""
        from pipeline.materialize.localize import _is_translatable

        if (
            not leaf.strip()
            or not _is_translatable(leaf, protected)
            or _REFERENCE_ID_RE.fullmatch(leaf.strip())
            or self.rewriter is None
        ):
            return leaf, False
        updated = self.rewriter(section, leaf, finding)
        if not isinstance(updated, str) or not updated.strip() or updated == leaf:
            return leaf, False
        reason = instruction_leaf_reject(leaf, updated)
        if reason is not None:
            # 그 칸만 원래대로 둔다 — 같은 뷰의 다른 칸을 멀쩡히 고친 수정까지 버리지 않는다.
            mark = f"{REVIEWER_INSTRUCTION}:leaf_rejected:{reason}"
            if mark not in self.unrouted:
                self.unrouted.append(mark)
            return leaf, False
        return updated, True

    # ── 반려 판정 ──────────────────────────────────────────────────
    def _reject_reason(self, result: _LaneResult, start: _LaneResult) -> str | None:
        base = self.baseline
        if not result.ok:
            # 번역 실패 사유(외국 문자 섞임 등)를 붙인다 — 반려된 라운드의 사유는 게시 판 어디에도 안 남는다.
            causes = getattr(result, "failure_reasons", ()) or ()
            return f"lane_failed:{causes[0]}" if causes else "lane_failed"
        if self._oversize(result) and not self._oversize(base):
            return "oversize"
        if result.errors and not base.errors:
            return "schema_reject"
        if result.masking_fallback and not base.masking_fallback:
            # gate①이 가린 표면이 수리본에 되살아났다 — 스포일러 누출 방향은 절대 채택하지 않는다.
            return "masking_fallback"
        # 수리가 원문에 없는 외국 문자를 **새로** 섞었다 — 번역기가 경량 티어로 한 번 다시 옮기고도 남긴
        # 것이다. 수리 전 판은 멀쩡한 한국어였으니 그 판을 남긴다(운영: 「cord」 지적을 고치며 「8층」을
        # 벵골어 「আট층」으로 바꾼 수리본이 채택됐다). **원문 단위로** 가른다: 출발점에서 이미 섞여 있던
        # 원문은 캐시에 없어 라운드마다 다시 옮겨지고 그때마다 다른 낱말이 섞일 수 있다 — 그건 수리 탓이
        # 아니라서, 그 때문에 다른 문장을 멀쩡히 고친 수리를 버리지 않는다.
        already = {source for source, _, _ in lane_script_leaks(self.lane, start)}
        grown = {
            run for source, _, run in lane_script_leaks(self.lane, result) if source not in already
        }
        if grown:
            return "foreign_script:" + "·".join(sorted(grown))
        # 퇴화는 **이번 라운드 출발점** 대비로 본다(라운드를 넘어 누적 삭제되는 경로를 잡는다).
        if _prose_len(result.view) == 0 < _prose_len(start.view):
            return "degenerate"
        swapped = self._replaced_canon(result, start)
        if swapped:
            return f"canon_replaced:{swapped}"
        return None

    def _replaced_canon(self, result: _LaneResult, start: _LaneResult) -> str:
        """수리본이 **확정 표기를 다른 표기로 바꿨는가** — 위 다섯 축이 못 보는 뜻의 축.

        나머지 축은 전부 구조를 본다(레인 실패·덩치·스키마·가림·본문 소실). 그래서 수리가 옳은
        표기를 틀린 표기로 되돌려 놓아도 통과했다. 실측(live8): 심판이 「학장」을 오역이라 잘못
        짚자 수리가 세 뷰에서 「교장」으로 바꿨고, 다섯 축 전부를 지나 그대로 게시됐다. 같은 원문을
        쓰는 형제 뷰는 수리를 안 돌아 「학장」으로 남아, 한 런 안에서 두 벌이 됐다.

        판정은 「사라짐」이 아니라 **「그 자리에 다른 표기가 들어섬」**이다. 사라짐으로 보면 뷰에
        한 번만 나오는 확정 표기(live9 ko 뷰 30장 중 27장이 그렇다)가 든 문장을 줄이거나 지우는
        정당한 수리까지 반려된다 — 위 사고는 치환이었지 삭제가 아니었다. 표기가 뷰 어딘가에 한
        번이라도 남아 있으면 볼 것도 없이 통과다(성만·이름만 쓰는 축약은 심판도 위반으로 안 친다).

        확정 표기는 한국어 표기 축이라 원어 레인에서는 주입 맵이 비어 이 축이 발화하지 않는다.

        원문이 보통 낱말로만 쓴 이름 행의 표기는 지키지 않는다(`lowercase_only_mention`) — 「crave power」를
        「파워를 갈망」으로 잘못 옮긴 뷰에서 「파워→힘」 수리가 「확정 표기 바꿈」으로 반려됐다(파워가 그
        문장에만 나오는 1화 뷰). 원문이 그 이름을 대문자로 부르거나 아예 안 부르는 행은 그대로 지킨다.
        """
        rows = getattr(self.lane, "glossary", ()) or ()
        terms = glossary_injection_terms(rows)
        if not terms:
            return ""
        names = name_form_surfaces(rows)
        if names:
            source_text = " ".join(
                leaf
                for lane_result in (start, result)
                for leaf in _string_leaves(
                    getattr(lane_result, "source", None) or getattr(lane_result, "core", None) or {}
                )
            )
            terms = drop_lowercase_only_names(source_text, terms, names)
        before = [_folded(leaf) for leaf in _string_leaves(start.view)]
        after = [_folded(leaf) for leaf in _string_leaves(result.view)]
        before_text, after_text = " ".join(before), " ".join(after)
        for ko in dict.fromkeys(terms.values()):
            if not ko or ko not in before_text or ko in after_text:
                continue
            other = _replaced_notation(ko, before, after)
            if other:
                return f"{ko}→{other}"
        return ""

    def _oversize(self, lane_result: _LaneResult) -> bool:
        """게시본 아이템(메인 + 오버레이) 합산 400KB — 게시 판정(`assemble_view`)과 같은 축."""
        if lane_result.oversize:
            return True
        return payload_bytes({"view": lane_result.view, **self.companion}) > MAX_PAYLOAD_BYTES


@dataclass(frozen=True)
class ViewRepairBinderImpl:
    """`ViewRepairBinder` 구현 — 뷰마다 도구를 새로 바인딩한다(수리 상태가 뷰를 넘지 않게)."""

    # 프로즈 절 재작성기(조립 배선 주입 — 전 뷰 공유·무상태). None = 종전 거동(미배선 기록).
    rewriter: SectionRewriter | None = None

    def bind(
        self,
        key: ViewKey,
        baseline: _LaneResult,
        lane: LanePipeline,
        *,
        companion: Mapping[str, Any] | None = None,
        compaction: tuple[str, tuple[Any, ...]] | None = None,
    ) -> ViewRepairTool:
        return ViewRepairTool(
            key=key,
            baseline=baseline,
            lane=lane,
            companion=dict(companion or {}),
            compaction=compaction,
            rewriter=self.rewriter,
        )


def _adjudicate_unroutable(
    findings: Sequence[ViewFinding], unrouted: Sequence[tuple[str, str, str]]
) -> set[tuple[str, str]]:
    """이번 라운드 산출로 수리 불가 키를 판정한다 — 누적이 아니라 **교체**다.

    세 규율이 전부 fail-safe 방향(면제 좁힘)이다:
      ① 마크 있는 사유만 후보다 — 마크 없는 unrouted(지울 자리·되돌릴 재료를 이번 라운드에 못
        찾음)는 일시 실패라, 내용이 바뀌면 다음 라운드에 라우팅될 수 있다(영구 면제 금지).
      ② 같은 키로 접힌 지적 중 **하나라도 라우팅됐으면** 그 키는 면제하지 않는다 — 라우팅 판정은
        지적(대상 문자열) 단위인데 키는 루프의 논리 키(criterion × 섹션)라 더 좁힐 수 없다.
        마스킹 유래 지적 1건으로 섹션 키를 면제하면 같은 섹션의 라우팅 가능한 형제 지적(다른
        오역)까지 시도 없이 봉쇄된다(반증 확인).
      ③ 라운드마다 교체 — 직전 라운드의 판정을 이월하면 수리가 내용을 바꿔 다시 라우팅 가능해진
        키가 영구 면제로 남는다.
    """
    finding_counts: dict[tuple[str, str], int] = {}
    for finding in findings:
        key = finding.logical_key
        finding_counts[key] = finding_counts.get(key, 0) + 1
    marked_counts: dict[tuple[str, str], int] = {}
    for criterion, where, mark in unrouted:
        if mark:
            key = (criterion, where)
            marked_counts[key] = marked_counts.get(key, 0) + 1
    # ①·②를 함께: 키의 지적 **전부**가 마크 있는 사유로 못 받혀야 면제다 — 마크 없는 일시 실패(자리를 못
    # 찾은 인용문 등)가 하나라도 섞이면 그 키는 다음 라운드에 다시 시도한다.
    return {key for key, count in marked_counts.items() if count == finding_counts.get(key, 0)}


# ── core 수리(결정적 편집 + 번역 재호출 대상) ──────────────────────────
def _repair_core(
    core: dict[str, Any],
    findings: Sequence[ViewFinding],
    *,
    compaction: tuple[str, tuple[Any, ...]] | None = None,
    translates: bool = True,
    resolve_shaped: bool = False,
    rewrite: SectionRewriter | None = None,
) -> tuple[dict[str, Any] | None, tuple[str, ...], list[tuple[str, str, str]], bool]:
    """지적 집합 → (수리된 core | None, 재번역 대상 섹션, 라우팅 실패 지적, 압축 되돌림 여부).

    라우팅 실패분은 (criterion, 자리, 마크) 구조로 돌려준다 — 문자열 렌더는 관측용이고, (criterion,
    자리) 쌍이 루프의 진행 판정 제외 키가 된다. 라우팅 실패분을 돌려주는 이유는 P9다 — 도구가
    없어서 못 고친 것과 고쳤는데 안 줄어든 것은 다른 사건이고, 전자가 조용히 지나가면 "수리를
    배선했는데 신호가 그대로"의 원인을 못 가린다.
    """
    working = copy.deepcopy(core)
    touched = False
    restored = False
    retranslate: list[str] = []
    unrouted: list[tuple[str, str, str]] = []
    for finding in findings:
        criterion = finding.criterion
        # **자리는 섹션이 가리킨다**. 대상 문자열은 사람이 읽는 근거라 섹션 키로 쓸 수 없다 —
        # 실측에서 심판이 넣은 값이 "해병에 입대하기를 바란다…" 같은 본문 조각이었고, 그것으로
        # 섹션을 조회하니 한 번도 맞지 않아 수리가 통째로 무력했다. 섹션이 없는 옛 판정은
        # 종전 거동(대상 문자열)으로 떨어진다.
        where = finding.section or finding.target
        if criterion in _TRANSLATION:
            if not translates:
                # 원어 레인에는 번역기가 돌지 않는다(`run_lane`이 localize를 건너뛴다). 캐시를 비워도
                # 다시 옮길 주체가 없어 산출이 글자 그대로 돌아오고, 그 라운드가 통째로 정체가 된다
                # (실측: 영문 추론 보드 2판이 같은 지적으로 no_progress). 지적 자체는 정당할 수
                # 있으나 — 영문 산출이 실제로 비문인 경우가 있다 — 그것은 번역이 아니라 추출·조립이
                # 답할 축이라 이 도구가 받을 것이 아니다.
                unrouted.append((criterion, where, _NO_TRANSLATOR_MARK))
                continue
            if _is_mask_derived(finding.target):
                # 마스킹 토큰이 든 문자열은 재번역이 **원리적으로** 못 고친다 — 다시 번역해도
                # gate②가 같은 이름을 같은 토큰으로 다시 가리므로 산출이 글자 그대로 돌아온다.
                # 그 지적을 재번역으로 보내면 라운드만 태우고 지적 집합이 안 줄어 정체가 확정된다
                # (실측 10차: 마스킹 토큰 10건과 정체 9건이 같은 뷰들에서 났다).
                unrouted.append((criterion, where, _MASKED_MARK))
                continue
            # **반경은 지적된 문자열 하나**다. 섹션을 통째로 다시 번역하면 심판이 문장 하나를
            # 지적해도 그 섹션 전 문자열이 다시 돈다(실측: 수리 라운드가 돌기 시작하자 번역 콜
            # 148 → 277로 늘었고 그중 131건이 완전히 같은 프롬프트의 재호출이었다).
            # 섹션은 자리를 찾는 축이고 대상 문자열이 고칠 값이다 — 둘을 갈라 둔 이유가 여기다.
            # 대상이 비면 섹션으로 떨어진다(옛 판정 호환).
            retranslate.append((where, finding.target))
        elif criterion in _DROP_DEGENERATE:
            if translates:
                # 번역 레인은 core를 편집할 권한이 없다(EN-first — 항목 집합은 원어가 확정했다).
                # 여기서 항목을 지우면 두 언어 게시본의 항목 수가 갈린다 — 이번 재설계가 없애려는
                # 사고의 재발 경로라, 지적은 사람에게 남기고 손대지 않는다.
                unrouted.append((criterion, where, _SOURCE_OWNED_MARK))
                continue
            if resolve_shaped:
                # resolve 축 블록은 소스 항목의 퇴화 판정이 게시본과 갈린다(모듈 상단 상수 주석)
                # — 지우지 않고 사람에게 남긴다.
                unrouted.append((criterion, where, _RESOLVE_OWNED_MARK))
                continue
            dropped = _drop_degenerate_items(working, where)
            touched |= dropped
            if not dropped:
                unrouted.append((criterion, where, ""))
        elif criterion in _SUMMARY:
            reverted = _restore_raw_items(working, where, compaction)
            touched |= reverted
            restored |= reverted
            if not reverted:
                # 압축 복원 재료가 없는 블록(회차 요약 등 — 압축 비대상)의 충실성 지적은 재작성
                # 도구로 간다: 지적 사유·수리 노트를 그 절에만 반영해 고쳐 쓴다(실측: 이 갈래
                # 부재로 summary_faithfulness:synopsisText가 전부 미배선 정체였다).
                rewritten = _rewrite_section(working, where, finding, rewrite)
                touched |= rewritten
                if not rewritten:
                    unrouted.append((criterion, where, ""))
        else:
            # 이 criterion에는 도구 자체가 없다(언어 위생 등) — 원리적 불가 마크를 단다. 마크 없는
            # 위 두 갈래(자리·재료를 이번 라운드에 못 찾음)와 자격이 다르다(`_adjudicate_unroutable`).
            unrouted.append((criterion, where, _NO_TOOL_MARK))
    return (working if touched else None), tuple(dict.fromkeys(retranslate)), unrouted, restored


def _is_mask_derived(target: str) -> bool:
    """지적 대상이 **게이트가 넣은 마스킹 토큰**을 품고 있는가 — 재번역 축이 아닌 지적의 판별식.

    심판은 게이트를 지난 게시본을 채점하므로, 아직 안 밝혀진 이름이 가려진 자리를 「말이 안 되는
    번역」으로 읽고 번역 축에 싣는다. 그 문장은 다시 번역해도 같은 자리가 같은 토큰으로 다시 가려져
    글자 하나 안 바뀐다.

    같은 문장의 **다른 어색함**을 지적한 경우까지 함께 떨어진다는 것이 이 판별식의 대가다. 문면을
    읽어 주제를 가르는 일은 결정적으로 할 수 없고, 그 대가는 「고칠 수 있었던 것을 못 고침」인 반면
    반대쪽 대가는 「매 라운드를 태우고 정체로 끝남」이다. 떨어진 지적은 조용히 사라지지 않고
    라우팅 실패로 기록돼 사람에게 보인다.
    """
    return MASK_TOKEN in (target or "")


def _drop_degenerate_items(core: dict[str, Any], target: str) -> bool:
    """대상 섹션에서 빈 값·플레이스홀더 항목 제거(결정적). 섹션을 통째로 비우지 않는다."""
    items = core.get(target)
    if not isinstance(items, list) or not items:
        return False
    kept = [item for item in items if not _is_degenerate_item(item)]
    if len(kept) == len(items) or not kept:
        return False  # 변화 없음 · 전멸(퇴화)은 수리로 치지 않는다.
    core[target] = kept
    return True


def _restore_raw_items(
    core: dict[str, Any], target: str, compaction: tuple[str, tuple[Any, ...]] | None
) -> bool:
    """압축 카드 배열 → raw 항목 배열 복원(계약된 fail-safe). 압축이 대체한 그 배열일 때만.

    이미 복원된 상태(카드가 없다)면 변화가 없으므로 수리로 치지 않는다 — 같은 지적으로 라운드마다
    같은 값을 다시 써 넣으면 정체 판정(`no_progress`)이 서지 않는다.
    """
    if compaction is None:
        return False
    array_key, raw_items = compaction
    if target != array_key or not raw_items:
        return False
    current = core.get(array_key)
    if isinstance(current, list) and current == list(raw_items):
        return False
    core[array_key] = copy.deepcopy(list(raw_items))
    return True


# ── 판정 보조 ──────────────────────────────────────────────────────────
def _translations_of(result: Any, cache: TranslationCache | None) -> dict[str, str]:
    """그 레인 산출이 쓴 원문의 번역(캐시에 있는 값) — 번역기가 없는 레인·캐시 없음이면 빈 값."""
    if cache is None:
        return {}
    out: dict[str, str] = {}
    for source, _ in getattr(result, "rendered", ()) or ():
        text = cache.get(source)
        if text is not None:
            out[source] = text
    return out


def _with_targets_uncached(
    lane: LanePipeline,
    core: dict[str, Any],
    targets: Sequence[tuple[str, str]],
    rendered: Mapping[str, str] | None = None,
) -> LanePipeline:
    """지적된 **원문만** 비운 캐시로 교체 — 그 문자열만 재번역된다.

    `targets` 원소는 (섹션, 지적 문자열)이다. 지적 문자열이 그 섹션의 원문과 맞으면 그것만 비운다.
    정확·포함으로 못 맞히면 글자가 가장 많이 겹치는 문자열을 쓴다(`_locate_quote`). 그래도 못 찾은
    지적은 호출부가 라우팅 전에 걸러 낸다 — 섹션 전체를 비우던 폴백은 없다.

    반경이 섹션 통째였을 때 실측이 이랬다: 심판이 문장 하나를 지적해도 그 섹션 전 문자열이 다시
    번역돼, 수리 라운드가 돌기 시작하자 번역 콜이 148 → 277로 늘고 그중 131건이 완전히 같은
    프롬프트의 재호출이었다. 심판은 문제가 된 문자열을 이미 알려 주고 있었다.

    나머지는 공유 캐시 값을 그대로 쓴다(비용 + 뷰 간 표기 일관성). 수리 캐시는 인메모리라
    산출이 공유 캐시로 새지 않는다.
    """
    shared = lane.cache
    entries = dict(shared.entries) if shared is not None else {}
    for section, quoted in targets:
        for source in _locate_finding(core, section, quoted, rendered):
            entries.pop(source, None)
    return dc_replace(lane, cache=TranslationCache(entries=entries))


def _sources_for_quote(
    sources: Sequence[str], quoted: str, rendered: Mapping[str, str] | None
) -> list[str]:
    """지적 문자열이 가리키는 원문들 — 원문과 **그 원문의 번역본** 양쪽으로 대조한다.

    심판은 자기가 채점한 산출을 인용한다. 그래서 번역 뷰의 지적은 번역된 말로 적혀 오는데
    (실측: 'Superior'를 「우수」로 옮긴 건의 대상 문자열이 「우수」였다) 여기 있는 원문 목록은
    번역 전 문자열이다. 원문끼리만 대조하면 한 번도 못 맞혀 섹션 전체가 다시 번역되고, 같은
    이유로 지적도 어디에 실을지 못 찾는다 — 캐시만 비운 채 완전히 같은 프롬프트가 다시 나갔다
    (실측: 수리 번역 47콜 전부가 통상 패스와 바이트 단위로 동일했고 지적이 실린 콜은 0이었다).

    번역이 없는 원어 뷰는 원문 쪽이 맞고, 번역 뷰는 번역본 쪽이 맞는다. 정확 일치를 먼저 보고
    없을 때만 포함으로 넓힌다 — 한 단어짜리 지적이 그 단어를 품은 문장을 전부 끌고 오면 반경을
    좁힌 의미가 없어진다.
    """
    if not quoted:
        return []
    exact: list[str] = []
    loose: list[str] = []
    for source in sources:
        translated = rendered.get(source) if rendered else None
        candidates = [text for text in (source, translated) if text]
        if any(_folded(text) == _folded(quoted) for text in candidates):
            exact.append(source)
        elif any(_same_prose(text, quoted) for text in candidates):
            loose.append(source)
    return exact or loose


# 인용문 최근접 — 정확·포함으로 못 맞힌 인용문의 자리. 이어진 글자 조각(세 글자 이상)만 세어 흩어진 같은
# 글자가 긴 문장에 높은 점수를 주지 않게 한다. 짧은 인용문(열 글자 미만)은 이름 꼬리 하나로도 하한을 넘어
# 엉뚱한 문장을 고르므로(「지크 예거」가 「엘런 예거」 문장에) 최근접을 하지 않는다. 하한·동점 폭·상한은
# 진격거 v1.1.9·9/26 잡 실측(못 맞힌 인용문 35건 중 34건이 0.7 이상, 나머지 1건은 0.22 — 뷰에 없는
# 문장)으로 정했다.
_CLOSEST_MIN = 0.6
_CLOSEST_TIE = 0.05
_CLOSEST_BLOCK = 3
_CLOSEST_MAX = 2
_CLOSEST_MIN_QUOTE = 10
_CLOSEST_MIN_RUN = 6
# 자리를 못 찾은 번역 지적의 관측 표시 — 수리 불가 판정용 마크가 아니라(그러면 면제 후보가 된다) 검수 사유용.
_UNLOCATED_NOTE = "unlocated"


def _locate_finding(
    core: Mapping[str, Any], where: str, quoted: str, rendered: Mapping[str, str] | None
) -> list[str]:
    """번역 지적 하나가 가리키는 원문들 — 재번역 대상·지적 실을 자리·라우팅 판정이 **같은 답**을 쓴다.

    인용문이 비었거나 절 이름 그대로면 절 전체다(섹션 없는 옛 판정). 아니면 그 절에서 정확·포함·최근접으로
    찾고(`_locate_quote`), 없으면 뷰 전체에서 **인용문을 통째로 품은** 문자열만 찾는다 — 심판이 절 이름을
    잘못 단 지적이다. 뷰 전체 탐색에 최근접·「문자열이 인용문 안에 든다」를 쓰지 않는 이유는, 짧은 이름
    문자열(「Eren」)이 긴 인용문 안에 들어 엉뚱한 자리에 지적이 붙기 때문이다.
    """
    sources = list(_string_leaves(core.get(where)))
    if _names_whole_section(where, quoted):
        return sources
    located = _locate_quote(sources, quoted, rendered)
    if located:
        return located
    target = _folded(quoted)
    if len(target) < _CLOSEST_MIN_QUOTE:
        return []
    return [
        source
        for source in _string_leaves(core)
        if any(
            target in _folded(text)
            for text in (source, rendered.get(source) if rendered else None)
            if text
        )
    ][:_CLOSEST_MAX]


def _locate_quote(
    sources: Sequence[str], quoted: str, rendered: Mapping[str, str] | None
) -> list[str]:
    """지적 문자열이 가리키는 원문들 — 정확·포함 대조(`_sources_for_quote`), 없으면 최근접 한두 개.

    심판은 문장을 조금 바꿔 인용한다(표기 한 글자, 두 문자열에 걸친 인용, 게시 직전 치환 전 문면). 그
    자리를 못 찾으면 종전에는 절 전체를 지적 없이 다시 번역했다. 가장 많이 겹치는 문자열 하나(동점이면
    둘까지)에만 지적을 실어 다시 옮긴다. 겹침이 모자라거나 인용문이 짧으면 빈 목록 — 자리를 못 찾은 지적이다.
    """
    matched = _sources_for_quote(sources, quoted, rendered)
    if matched or not quoted:
        return matched
    target = _folded(quoted)
    if len(target) < _CLOSEST_MIN_QUOTE:
        return []
    scored = []
    for index, source in enumerate(sources):
        texts = [text for text in (source, rendered.get(source) if rendered else None) if text]
        best = max((_overlap(target, _folded(text)) for text in texts), default=(0.0, 0))
        scored.append((best, index, source))
    scored = [row for row in scored if row[0][1] >= _CLOSEST_MIN_RUN]
    scored.sort(key=lambda row: (-row[0][0], row[1]))
    if not scored or scored[0][0][0] < _CLOSEST_MIN:
        return []
    top = scored[0][0][0]
    return [source for (score, _), _, source in scored if score >= top - _CLOSEST_TIE][:_CLOSEST_MAX]


def _names_whole_section(section: str, quoted: str) -> bool:
    """지적이 절 **전체**를 가리키는가 — 인용문이 비었거나 절 이름 그대로다(섹션 없는 옛 판정 호환)."""
    return not quoted.strip() or quoted.strip() == section


def _overlap(quoted: str, text: str) -> tuple[float, int]:
    """(인용문 글자 가운데 `text`와 **이어진 조각**(세 글자 이상)으로 겹치는 비율, 가장 긴 조각 길이)."""
    blocks = difflib.SequenceMatcher(None, quoted, text, autojunk=False).get_matching_blocks()
    runs = [block.size for block in blocks if block.size >= _CLOSEST_BLOCK]
    return sum(runs) / len(quoted), max(runs, default=0)


def _located_notes(
    findings: Sequence[ViewFinding], core: dict[str, Any], rendered: Mapping[str, str] | None
) -> tuple[tuple[str, str], ...]:
    """번역 지적을 **원문 문자열 좌표의 (원문, 지적)** 쌍으로 — 재번역 대상과 같은 자리에 싣는다.

    번역기는 문자열 하나를 옮기면서 "이 문자열에 걸린 지적이 있나"를 원문으로 묻는다. 지적은 번역된 말로
    오므로 원문으로 옮겨 줘야 실린다. 자리를 따로 찾으면(지적은 뷰 전체에서, 재번역은 절 안에서) 지적이
    다시 옮기지 않는 문자열에 붙고, 정작 다시 옮기는 문자열은 지적 없이 돈다 — 같은 답을 쓴다.

    못 옮긴 지적은 인용 그대로 둔다 — 원어 뷰는 인용이 곧 원문이고, 캐시에 없는 문자열은 어차피 새로
    번역되는 자리라 잃을 것이 없다.
    """
    out: list[tuple[str, str]] = []
    for finding, note in _translation_note_findings(findings):
        quoted = finding.target.strip()
        where = finding.section or finding.target
        whole = _names_whole_section(where, quoted)
        located = [] if whole else _locate_finding(core, where, quoted, rendered)
        out += [(source, note) for source in located] or [(quoted, note)]
    return tuple(dict.fromkeys(out))


def _folded(text: str) -> str:
    """공백을 접은 비교용 표현 — 심판은 줄바꿈을 공백으로 바꿔 인용한다."""
    return " ".join(text.split())


_SENTENCE_END = re.compile(r"(?<=[.!?。！？])\s+")
_LETTER = re.compile(r"[^\W\d_]")
# 문장 짝의 닮음 하한 — 수리는 대개 지적 문장만 손대므로 그 문장의 수리본은 원문과 크게 닮는다(한 자
# 교체는 0.9대, 성만 남기는 축약도 0.6대). 통째로 다시 쓴 문장은 짝이 없다.
_TWIN_RATIO = 0.5
# 표기 크기 상한(어절) — 맞은편이 이보다 길면 표기 하나가 바뀐 게 아니라 문장이 다시 쓰인 것이다.
_NOTATION_MAX_WORDS = 4


def _replaced_notation(canon: str, before: Sequence[str], after: Sequence[str]) -> str:
    """`canon`이 수리본에서 **같은 문장 자리의 다른 표기**로 바뀌었으면 그 표기, 아니면 빈 문자열.

    문장 단위로 짝을 짓고(수리는 대개 지적 문장만 손댄다) 짝 안에서 글자 정렬로 표기 자리의 맞은편
    조각을 읽는다. 맞은편이 조사·구두점뿐이거나 표기의 일부(성만·이름만)면 삭제·축약이지 교체가
    아니다. 표기가 든 문장이 통째로 사라졌거나 다시 쓰여 짝이 없으면 교체로 보지 않는다.
    """
    old_sentences = _sentences(before)
    changed = [s for s in _sentences(after) if s not in set(old_sentences)]
    for sentence in old_sentences:
        if canon not in sentence:
            continue
        twin = _closest(sentence, changed)
        if twin is None:
            continue
        # 짝은 상호-최선일 때만이다 — 표기 문장을 지우면서 형제 문장을 손댄 수리에서, 그 형제
        # 수정본이 상투 구조의 어중간한 닮음으로 짝에 잡히면 일어나지도 않은 치환이 반려 사유가
        # 된다(반증 재현). 수정본의 최선 원문이 지금 문장이 아니면 이 문장은 삭제로 접는다.
        if _closest(twin, old_sentences) != sentence:
            continue
        other = _counterpart(canon, sentence, twin)
        if other:
            return other
    return ""


def _sentences(leaves: Sequence[str]) -> list[str]:
    """리프마다 문장으로 가른다 — 리프 경계는 문장부호 없이도 문장 경계다(제목·라벨 리프)."""
    out: list[str] = []
    for leaf in leaves:
        out += [s for s in _SENTENCE_END.split(leaf) if s.strip()]
    return out


def _closest(sentence: str, candidates: Sequence[str]) -> str | None:
    best, best_ratio = None, _TWIN_RATIO
    for cand in candidates:
        ratio = difflib.SequenceMatcher(None, sentence, cand, autojunk=False).ratio()
        if ratio >= best_ratio:
            best, best_ratio = cand, ratio
    return best


def _counterpart(canon: str, sentence: str, twin: str) -> str:
    """`sentence`의 `canon` 자리에 `twin`이 놓은 조각 — 교체된 표기면 그 표기, 아니면 빈 문자열.

    글자 정렬은 「학장→교장」의 「장」처럼 겹치는 글자를 같음으로 맞추므로, 표기 자리에 걸친 조각을
    전부 모아 맞은편 구간으로 읽는다. 조사는 뗀다 — 축약(「야가 마사미치 학장이」→「야가가」)에서
    정렬이 조사까지 한 덩이로 바꿔 놓기 때문이다.
    """
    opcodes = difflib.SequenceMatcher(None, sentence, twin, autojunk=False).get_opcodes()
    canon_letters = "".join(_LETTER.findall(canon))
    start = sentence.find(canon)
    while start >= 0:
        end = start + len(canon)
        bounds: list[int] = []
        for tag, i1, i2, j1, j2 in opcodes:
            inserted_inside = tag == "insert" and start < i1 < end
            # 표기 경계에 맞닿은 교체·삽입도 맞은편이다 — 정렬이 표기 꼬리 글자를 교체 표기의
            # 머리 글자와 같음으로 맞추면(「학장」→「장로」의 「장」) 걸친 조각이 한 글자로 준다.
            adjacent = tag != "equal" and (i2 == start or i1 == end)
            if not inserted_inside and not adjacent and (i2 <= start or i1 >= end):
                continue
            if tag == "equal":
                bounds += [j1 + max(start, i1) - i1, j1 + min(end, i2) - i1]
            else:
                bounds += [j1, j2]
        other = twin[min(bounds) : max(bounds)].strip(" ,.;:!?·「」()") if bounds else ""
        stem = strip_trailing_particle(other)
        stem_letters = "".join(_LETTER.findall(stem))
        raw_letters = "".join(_LETTER.findall(other))
        # 축약 판정은 **어간**으로 한다 — 「야가가」는 어간 「야가」가 표기 안에 있으니 축약(통과)
        # 이고, 「레이가」는 어간 「레이」가 표기 밖이니 교체다. 조사를 뗀 값 하나로만 크기까지
        # 재면 이름이 조사 모양 글자로 끝나는 표기(「레이」→「레」)가 문턱 아래로 떨어져 놓친다.
        if stem_letters and stem_letters in canon_letters:
            start = sentence.find(canon, end)
            continue
        pick = stem if len(stem_letters) >= 2 else other
        pick_letters = stem_letters if len(stem_letters) >= 2 else raw_letters
        if len(pick_letters) >= 2 and len(pick.split()) <= _NOTATION_MAX_WORDS:
            return pick
        start = sentence.find(canon, end)
    return ""


def _same_prose(source: str, quoted: str) -> bool:
    """지적 문자열이 이 원문을 가리키는가 — 공백을 접어 비교하고 포함도 허용한다.

    심판은 본문을 그대로 옮겨 적지 않는다(앞뒤를 자르거나 줄바꿈을 공백으로 바꾼다). 정확 일치만
    보면 거의 못 맞혀 매번 섹션 폴백으로 떨어진다.
    """
    a, b = _folded(source), _folded(quoted)
    return bool(a) and bool(b) and (a == b or b in a or a in b)


def _is_degenerate_item(item: Any) -> bool:
    """항목이 빈 값·플레이스홀더인지 — **심판의 결정적 검사기 그대로**(판별 규약 단일화).

    프로즈가 아예 없는 항목(숫자 좌표만 든 구조 항목)은 판정 대상이 아니다 — 심판도 그 항목을
    카드로 만들지 않고, 여기서 지우면 정상 데이터가 소실된다.
    """
    leaves = list(_string_leaves(item))
    if not leaves:
        return False
    card = ScoringCard(key="item", content=" ".join(leaves).strip())
    return bool(check_empty_value(Layer.VIEW, card) or check_placeholder(Layer.VIEW, card))


def _string_leaves(value: Any) -> list[str]:
    """구조 무관 문자열 리프 수집(키 정렬 — 결정적). 비문자 리프는 담지 않는다."""
    if isinstance(value, str):
        return [value]
    if isinstance(value, dict):
        out: list[str] = []
        for k in sorted(value, key=str):
            out += _string_leaves(value[k])
        return out
    if isinstance(value, (list, tuple)):
        out = []
        for v in value:
            out += _string_leaves(v)
        return out
    return []


def instruction_leaf_rejected(marks: Sequence[str]) -> bool:
    """지침으로 고친 칸 중 하나라도 반려됐는가 — 표지(`reviewer_instruction:leaf_rejected:…`)로 판정한다."""
    prefix = f"{REVIEWER_INSTRUCTION}:leaf_rejected:"
    return any(mark.startswith(prefix) for mark in marks)


def _reference_values(value: Any) -> set[str]:
    """참조 id 필드(`entityId`·`characterEntityId`·`userEntityId`)에 실린 문자열 전수(중첩 포함)."""
    from pipeline.materialize.fold import _ITEM_REFERENCE_KEYS

    found: set[str] = set()
    if isinstance(value, dict):
        for key, sub in value.items():
            if key in _ITEM_REFERENCE_KEYS and isinstance(sub, str):
                found.add(sub)
            else:
                found |= _reference_values(sub)
    elif isinstance(value, list):
        for item in value:
            found |= _reference_values(item)
    return found


def instruction_leaf_reject(original: str, rewritten: str) -> str | None:
    """지침으로 고쳐 쓴 칸을 버려야 하는 이유 — 없으면 None(결정적).

    전부 「원래 칸에 없던 것이 새로 생겼나」로 본다. 원래부터 있던 문자·형식은 수정 탓이 아니다.
      - 원래 칸에 없던 한글·가나·한자가 생겼다 — 원어(영어) 뷰에 지침 언어가 샌 것이다.
      - 마크다운(머리글·목록 줄·굵은 글씨)이 생겼다 — 게시본 프로즈 형식이 아니다.
      - 라벨 칸(이름·별칭·소속·제목)에 줄바꿈이 생겼거나, 이름 칸에 나열 구분자가 생겼다 — 칸 하나가 여러
        항목을 받아 적은 것이다.
      - 한도를 넘게 부풀었다(라벨 칸 세 배 + 60자, 문장 칸 네 배 + 240자) — 칸 하나가 지침 전체를 받아
        적은 것이다.
    지침 문구가 그대로 들어갔는지는 보지 않는다 — 검수자가 원하는 문장을 따옴표 없이 적기도 해서, 그 문장이
    들어간 정상 수정까지 버리게 된다.
    """
    for name, pattern in _LEAF_SCRIPTS:
        if pattern.search(rewritten) and not pattern.search(original):
            return f"script:{name}"
    if _LEAF_MARKDOWN_RE.search(rewritten) and not _LEAF_MARKDOWN_RE.search(original):
        return "markdown"
    words = len(original.split())
    unpunctuated = not _SENTENCE_MARK_RE.search(original)
    label = (unpunctuated and words <= _LABEL_MAX_WORDS) or (
        len(original) <= _LABEL_MAX_CHARS and not _SENTENCE_END_RE.search(original)
    )
    if label and "\n" in rewritten.strip() and "\n" not in original:
        return "newline"
    if (
        unpunctuated
        and words <= _NAME_MAX_WORDS
        and _LIST_SEPARATOR_RE.search(rewritten)
        and not _LIST_SEPARATOR_RE.search(original)
    ):
        return "list"
    ratio, slack = _LABEL_GROWTH if label else _SENTENCE_GROWTH
    if len(rewritten) > ratio * len(original) + slack:
        return "growth"
    return None


def _prose_len(value: Any) -> int:
    return len(" ".join(_string_leaves(value)).split())


# 지적 문면에 **틀린 조각을 함께 인용하는** 길이 상한. 상한을 두는 이유는 비용이다: 지적이 길어지면
# 그 문자열의 번역 프롬프트가 그만큼 길어지고, 그 축에서 이미 타임아웃 13건을 겪었다. 게다가 대상이
# 문장 전체면 번역기가 `[text]`로 그 문장을 이미 보고 있어 인용이 아무것도 더하지 않는다 — 인용이
# 값을 갖는 것은 **문장 안의 조각**을 가리킬 때다.
_QUOTED_TARGET_MAX_CHARS = 40


def _note_text(finding: ViewFinding) -> str:
    """수리 콜에 실을 지적 한 줄 — **무엇이 틀렸는지와 어떻게 고칠지를 함께** 적는다.

    종전에는 고칠 방향(`repair_hint`)만 실었다. 그러면 번역기가 받는 것이 「이 점을 고쳐 다시
    옮긴다: 현상금 사냥꾼」 한 줄이라, 지금 산출의 무엇이 그 자리인지 말해 주지 않는다 — 번역기는
    자기 직전 산출을 보지도 못한다(입력은 원문과 이 한 줄뿐이다). 실측: 「bounty hunter」를 「현금
    사냥꾼」으로 옮긴 건이 지적을 받고도 그대로 돌아와 정체로 끝났다.

    인용은 조각일 때만 붙인다(위 상한) — 대상이 문장 전체면 번역기가 이미 보고 있는 값이다.
    """
    quoted = (finding.target or "").strip()
    hint = (finding.repair_hint or "").strip()
    reason = (finding.reason or "").strip()
    direction = hint or reason
    if not direction:
        return ""
    if not quoted or len(quoted) > _QUOTED_TARGET_MAX_CHARS:
        return direction
    return f"「{quoted}」 → 「{hint}」" if hint else f"「{quoted}」: {reason}"


def _translation_notes(findings: Sequence[ViewFinding]) -> tuple[tuple[str, str], ...]:
    """번역 축 지적을 **(지적된 문자열, 지적 문면)** 쌍으로 모은다.

    쌍인 이유는 비용이다: 지적을 뷰 전체에 싣던 동안 멀쩡한 문자열의 프롬프트까지 길어져 번역
    타임아웃이 13건 났다(직전 실행 0건). 지적은 그 문자열을 옮길 때만 필요하다.

    다른 축 지적은 싣지 않는다 — 재번역이 할 일이 아니다. 지침이 없으면 사유를 쓴다(둘 다 없으면
    실을 것이 없다). 중복은 접는다.
    """
    pairs = ((f.target.strip(), note) for f, note in _translation_note_findings(findings))
    return tuple(dict.fromkeys(pairs))


def _translation_note_findings(findings: Sequence[ViewFinding]) -> list[tuple[ViewFinding, str]]:
    """지적을 실을 번역 축 지적과 그 문면 — 마스킹 유래·문면 없는 지적은 뺀다.

    마스킹 유래 지적은 재번역 대상에서 이미 빠졌다 — 지침만 실으면 번역기가 고칠 수 없는 자리를 두고
    프롬프트만 길어진다(그 비용이 이 함수를 쌍으로 좁힌 이유와 같다).
    """
    out = []
    for f in findings:
        eligible = f.criterion in _TRANSLATION and not _is_mask_derived(f.target)
        if not eligible or not (f.repair_hint or f.reason):
            continue
        note = _note_text(f)
        if note:
            out.append((f, note))
    return out
