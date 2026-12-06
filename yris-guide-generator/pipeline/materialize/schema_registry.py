"""FE view 계약 스키마 레지스트리 — `contracts/fe-view/` 10종 로드·검증(Draft 2020-12).

payload 프로젝션의 **결정적 검증** 정본 지점 — 불통과 = 격리(조용한 성공 금지). 스키마 파일은 머지된 계약이라
**수정 금지**(검증 실패 시 구현이 아니라 보고). `additionalProperties:false`라 선언되지 않은
진단·내부 필드가 FE로 새는 경로를 스키마 수준에서 차단(사용자에게 닿는 모든 바이트가 게이팅 대상).

**코드 소유 필드 집합의 단일 원천**이기도 하다: 계약이 값 모양을 묶어 둔 필드(열거·상수·정규식)를
기계 유도해 `non_translatable_paths`로 낸다. localize가 그 경로를 번역기 입력에서 빼므로, 계약이
개정되면 보호 범위가 따라 움직이고 필드 목록을 파이프라인 코드에 다시 적지 않는다.
"""

from __future__ import annotations

import json
from functools import cache
from pathlib import Path
from typing import TYPE_CHECKING, Any

from jsonschema import Draft202012Validator
from orchestration.hashing import input_hash as _sha256

from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
)

if TYPE_CHECKING:
    from collections.abc import Iterator, Mapping

# 레포 루트 = 이 파일 기준 parents[2](pipeline/materialize/ → 루트). contracts/는 패키지 아님.
_FE_VIEW_DIR = Path(__file__).resolve().parents[2] / "contracts" / "fe-view"

# 블록 타입 → 스키마 파일명(README 표 정합).
_SCHEMA_FILES: dict[str, str] = {
    BLOCK_EPISODE_SUMMARY: "01-episode-summary.schema.json",
    BLOCK_CHARACTER_GRAPH: "02-character-graph.schema.json",
    BLOCK_SEASON_SUMMARY: "03-season-summary.schema.json",
    BLOCK_CLUE_BOARD: "04-clue-board.schema.json",
    BLOCK_TIMELINE: "05-timeline.schema.json",
    BLOCK_MUSIC_RELEASES: "06-music-releases.schema.json",
    BLOCK_WORLD_MEMO: "07-world-memo.schema.json",
    BLOCK_BATTLE_RECORD: "08-battle-record.schema.json",
    BLOCK_DEDUCTION_BOARD: "09-deduction-board.schema.json",
    BLOCK_ABILITY_TABLE: "10-ability-table.schema.json",
}


class UnknownBlockError(KeyError):
    """블록 타입 enum 밖 요청 — 4튜플 정규화 위반(block enum 10종)."""


class SchemaContractError(RuntimeError):
    """계약 스키마를 읽어낼 수 없음(로컬 `$ref` 대상 부재 — 계약 파일이 깨졌다)."""


# ── 코드 소유 필드의 언어 축 ─────────────────────────────────────────
# 코드 소유 = "번역기를 안 태운다"이지 "언어와 무관하다"가 아니다. 두 부류가 섞여 있다.
#
# ⓐ **언어 무관** — 어느 레인에서든 같은 값이다. 열거·상수·기계 형식(`imageMode`·`music.type`),
#    이미지 S3 키, 곡 원제·아티스트·링크 URL이 여기다. 값이 언어를 타면 오히려 계약 위반이다.
# ⓑ **언어 축** — 값 자체가 그 뷰의 언어로 읽힌다. 지금 실제로 스탬프되는 것은 인물 관계도의
#    `animeTitle` 하나이며, 값을 만드는 자리(`store_bridge.projection_context`)가 뷰 키의 `lang`을
#    받아 후보 체인을 가른다. 번역기를 안 지나므로 **거기서 언어를 안 보면 교정할 층이 뒤에 없다**
#    (실측: en 뷰 payload에 남은 한글은 이 필드가 전부였다).
#
# 능력표의 `block`·`rangeLabel`·`caption`도 성격상 ⓑ지만 아직 어느 코드도 스탬프하지 않는다 —
# 생산이 서는 시점에 lang을 받게 해야 한다. 전면 표를 여기 신설하지 않는 이유는 이 모듈의 산출이
# **번역 제외 경로**이고 언어 축 여부는 그 산출을 바꾸지 않기 때문이다(두 축은 직교한다).
#
# ── 코드 소유 필드 경로(번역 금지) ──────────────────────────────────
# 계약이 **스스로** 코드 소유임을 선언하는 키워드다. 고정 어휘(`enum`·`const`)와 기계 형식
# (`pattern`)은 둘 다 값 모양이 묶여 있어, 번역기를 태우면 계약 밖 문자열이 돼 그 뷰가 통째로
# 격리된다. 반대 방향의 오판이 없는 것도 같은 이유다 — 프로즈 필드는 이 계약군에서 정규식·열거로
# 값을 묶지 않는다(묶는 순간 문장을 실을 수 없다).
_CODE_OWNED_KEYWORDS: tuple[str, ...] = ("enum", "const", "pattern")

# 계약이 값 모양을 선언하지 않아 기계 유도로는 잡히지 않는 코드 소유 필드. **이 표가 잔여 전부**이며
# 항목마다 근거가 있다(값 모양 추정으로 늘리지 않는다). 경로는 점 표기이고 배열은 경로를 늘리지
# 않는다(`characters.relations.characterName`) — 추출 어휘 규칙표(`pipeline/extract/block_payload.py`)와
# 같은 표기다.
_MANUAL_CODE_OWNED_PATHS: dict[str, frozenset[str]] = {
    # 인물 표시명은 **resolve 산출**이다(reveal ≤ N 게이팅을 지난 권위 표기). 값 집합 보호가 이미
    # 덮지만, 재수리 재실행이 보호 집합 승계에 실패하면 값 집합이 비어 번역기로 들어간다 —
    # 필드 판별은 그 승계와 무관하게 성립한다.
    # `lineTag`는 간선 감정 축의 **정본 값**(닫힌 4종 열거)이다. 번역기를 태우면 같은 뜻이 회차마다
    # 다른 낱말로 돌아와 뷰 언어 라벨 대응이 끊기고, 그러면 프로젝션이 그 간선의 선 모양을 못 고른다.
    # 종류 축 `typeTag`는 자유 어휘라 번역한다.
    # `tag`는 그 둘을 합쳐 **프로젝션이 만드는** 배열이다(번역 이후에 생긴다). 완성 뷰가 다시 번역
    # 경로를 타는 자리에서 이 배열이 번역되면 감정 라벨이 범례 이름과 어긋나 간선 선 모양이 사라진다 —
    # 종류 라벨의 번역은 합성 전 `typeTag`에서 이미 끝나 있다.
    # `typeTag`도 닫힌 어휘가 됐다(사회적 관계 8종) — 감정 축과 같은 이유로 번역기를 태우지 않고
    # 프로젝션이 뷰 언어 라벨 표로 결정적으로 옮긴다. 어휘 신설 이전 자유 태그는 표 밖이라 원문
    # 그대로 남는다(재추출 시 닫힌 어휘로 수렴).
    BLOCK_CHARACTER_GRAPH: frozenset(
        {
            "characters.name",
            "characters.relations.characterName",
            "characters.relations.lineTag",
            "characters.relations.typeTag",
            "characters.relations.tag",
        }
    ),
    # `scope`는 보드의 대상 축(fold 주제어 원천)이다 — 프로젝션이 뷰에서 제거하므로 게시본에
    # 실리지 않고, 번역하면 콜만 낭비된다(값은 추출 전용).
    BLOCK_DEDUCTION_BOARD: frozenset({"scope"}),
    # `type`은 곡 유형의 고정 어휘(`OP`·`ED`)인데 계약이 열거를 선언하지 않는다 — 계약 개정 전까지
    # 여기가 유일한 원천이다. 링크 URL 두 필드는 코드가 결정적으로 만들고(승인 URL·fallback 검색
    # URL), `artist`는 그 fallback 질의 재료라 번역되면 검색 URL이 변조된다.
    # `title`은 **카탈로그 원제**다(고유명 — artist와 같은 근거이자 같은 질의의 나머지 절반). 번역되면
    # ⓐ 검색 URL이 원곡을 가리키지 못하고 ⓑ 링크 색인이 원제·곡 키로만 대조하므로 승인 링크 조회
    # 자체가 실패해, 검수자가 승인한 URL이 그 언어 뷰에 영원히 반영되지 않는다.
    BLOCK_MUSIC_RELEASES: frozenset(
        {
            "music.title",
            "music.type",
            "music.artist",
            "music.youtubeLink",
            "music.spotifyLink",
        }
    ),
    # 사용자명은 인물 표시명과 같은 resolve 산출이다. 나머지 셋은 코드가 언어별로 찍는 표현 상수
    # (열 헤더 라벨·범위 라벨·각주)라 번역기를 태우면 코드가 정한 문면이 두 번 옮겨진다.
    BLOCK_ABILITY_TABLE: frozenset({"rows.user", "block", "rangeLabel", "caption"}),
    # 시즌 카드 제목은 코드가 언어별로 찍는 표현 상수다("Season N"/"시즌 N" — 결정 표). EN-first에서
    # 카드 골격이 원어 조립 확정분이라 번역 레인 입력에 원어 제목이 실리는데, 번역기를 태우면
    # 호출마다 문면이 흔들린다 — 프로젝션이 뷰 언어로 재스탬프하므로 번역 대상이 아니다.
    BLOCK_SEASON_SUMMARY: frozenset({"season.summaryTitle"}),
}


@cache
def _load_schema(block_type: str) -> dict[str, Any]:
    filename = _SCHEMA_FILES.get(block_type)
    if filename is None:
        raise UnknownBlockError(block_type)
    path = _FE_VIEW_DIR / filename
    return json.loads(path.read_text(encoding="utf-8"))


def fe_view_schema(block_type: str) -> dict[str, Any]:
    """블록의 뷰 계약 스키마(읽기 전용 — 프로젝션이 계약에서 기계 유도하는 값의 원천)."""
    return _load_schema(block_type)


@cache
def _validator(block_type: str) -> Draft202012Validator:
    return Draft202012Validator(_load_schema(block_type))


def validate_view(block_type: str, view: Any) -> list[str]:
    """블록 view를 계약 스키마로 검증. 위반 메시지 목록(빈 목록 = 통과·격리 안 함).

    결정적 — 같은 view → 같은 결과. 스키마 위반 = 격리(조용한 성공 금지). `additionalProperties:false`라
    선언되지
    않은 필드(진단·내부 슬러그)는 위반으로 잡힌다(사용자에게 닿는 모든 바이트가 게이팅 대상).
    """
    errors = sorted(_validator(block_type).iter_errors(view), key=lambda e: list(e.path))
    return [f"{'/'.join(str(p) for p in e.path) or '<root>'}: {e.message}" for e in errors]


def is_valid_view(block_type: str, view: Any) -> bool:
    return not validate_view(block_type, view)


@cache
def schema_content_hash(block_type: str) -> str:
    """FE view 계약 버전 = 해당 블록 스키마의 **콘텐츠 해시**(입력 해시 성분).

    프로젝션 규칙도 렌더 영향 입력이다: 스키마가 개정되면 그 블록 뷰가 다음 잡에서 자동 재물질화되고
    (별도 백필 잡 불요), 구 스키마 payload가 게시에 잔존하지 않는다.

    파일 바이트가 아니라 **파싱 결과**를 정규 직렬화해 해시한다 — 들여쓰기·개행 편집만으로 전 블록
    뷰가 재물질화되는 헛돌이를 막는다(계약 의미가 같으면 같은 버전).
    """
    return _sha256(_load_schema(block_type))


def block_types() -> Iterator[str]:
    return iter(_SCHEMA_FILES)


@cache
def schema_declared_code_owned_paths(block_type: str) -> frozenset[str]:
    """계약 스키마가 **스스로 선언한** 코드 소유 필드 경로(고정 어휘·기계 형식).

    계약이 개정돼 열거·정규식이 늘거나 줄면 이 집합이 따라 움직인다 — 필드 목록을 파이프라인
    코드에 다시 적지 않는다(추출 어휘가 계약에서 유도되는 것과 같은 층위).
    """
    acc: set[str] = set()
    schema = _load_schema(block_type)
    _collect_code_owned(schema, schema, path="", acc=acc)
    return frozenset(acc)


@cache
def non_translatable_paths(block_type: str) -> frozenset[str]:
    """번역기 입력에서 제외할 필드 경로 전부 — **코드 소유 필드 집합의 단일 원천**.

    값이 아니라 **필드**로 판별한다. 값을 긁어모으는 보호는 수집 경로가 하나만 새도 뚫리고, 열거값이
    프로즈와 우연히 겹치면 반대로 프로즈까지 묶는다. localize는 이 경로에 걸린 문자열을 번역기에
    싣지 않으며, 값 집합 보호(resolve 표시명·엔티티 참조·구조 필드 값)는 그대로 남아 이중 방어가 된다.
    """
    return schema_declared_code_owned_paths(block_type) | _MANUAL_CODE_OWNED_PATHS.get(
        block_type, frozenset()
    )


def _collect_code_owned(
    node: Mapping[str, Any], root: Mapping[str, Any], *, path: str, acc: set[str]
) -> None:
    """계약 스키마를 훑어 코드 소유 문자열 필드의 점 경로를 모은다(배열은 경로를 늘리지 않는다)."""
    resolved = _resolve_local_ref(node, root)
    if path and _declares_code_owned(resolved):
        acc.add(path)
    for name, sub in (resolved.get("properties") or {}).items():
        if isinstance(sub, dict):
            _collect_code_owned(sub, root, path=f"{path}.{name}" if path else name, acc=acc)
    items = resolved.get("items")
    if isinstance(items, dict):
        _collect_code_owned(items, root, path=path, acc=acc)


def _declares_code_owned(node: Mapping[str, Any]) -> bool:
    """이 필드가 코드 소유인가 — 문자열을 실을 수 있으면서 값 모양이 묶여 있는가."""
    return _permits_string(node) and any(k in node for k in _CODE_OWNED_KEYWORDS)


def _permits_string(node: Mapping[str, Any]) -> bool:
    """`type` 선언이 문자열을 배제하지 않는가 — 선언이 없으면 배제하지 않는 것으로 본다(보호 우선)."""
    kind = node.get("type")
    if kind is None:
        return True
    if isinstance(kind, str):
        return kind == "string"
    return "string" in kind


def _resolve_local_ref(node: Mapping[str, Any], root: Mapping[str, Any]) -> Mapping[str, Any]:
    """로컬 `$ref`(`#/$defs/...`) 해소 — 추론 보드의 열 정의가 이 형태다."""
    ref = node.get("$ref")
    if not isinstance(ref, str):
        return node
    if not ref.startswith("#/"):
        msg = f"외부 $ref는 유도할 수 없다: {ref}"
        raise SchemaContractError(msg)
    target: Any = root
    for segment in ref[2:].split("/"):
        target = target.get(segment) if isinstance(target, dict) else None
        if target is None:
            msg = f"$ref 대상 부재: {ref}"
            raise SchemaContractError(msg)
    return target


# 코드가 채우는 축 필드 — 심판이 지적할 자리가 아니다(다음 물질화가 다시 덮는다).
_AXIS_FIELDS: frozenset[str] = frozenset(
    {"seasonId", "episodeId", "episodeAbsolute", "epNum", "epTitle", "animeTitle", "meta"}
)


@cache
def view_sections(block_type: str) -> tuple[str, ...]:
    """그 블록 뷰의 **지적 가능한 섹션 이름**(계약에서 유도 — 코드에 어휘를 다시 적지 않는다).

    심판이 지적을 어느 섹션에 걸지 고르게 하려고 연다. 종전엔 지적의 대상 필드가 자유 문자열이라
    모델이 문제가 된 **본문 조각**을 넣었는데, 수리는 그 값을 **섹션 키로 조회**한다 — 한 번도
    맞지 않아 수리가 아무것도 못 고쳤고 재판정에서 같은 지적이 그대로 나왔다(정체 판정의 기전).

    담기는 것은 항목이 실리는 자리(배열·객체)와 프로즈 스칼라뿐이다. 축 필드는 뺀다 — 코드가
    채우는 값이라 사람도 모델도 고칠 대상이 아니고, 어휘에 두면 지적이 갈 곳 없는 자리로 샌다.

    프로즈 스칼라의 판정은 **번역 대상 판정을 그대로 쓴다**(`non_translatable_paths`). 이름이
    "Text"로 끝나는지로 가르던 동안 전투기록의 `note`가 빠졌는데, 실측(live9)에서 오역이 난 문장이
    바로 거기 있었다. 심판은 어휘에 있는 유일한 값 `battle`을 적을 수밖에 없었고, 수리는 그 값을
    그릇 키로 조회해 인용을 못 찾은 뒤 그 섹션 문자열 46개를 통째로 캐시에서 비웠다 — 지적은 어느
    콜에도 안 실리고 무관한 40문장이 다시 번역됐다(순손실). 두 판정을 하나로 묶으면 「번역되는데
    지적은 못 거는」 자리가 원리적으로 사라진다.
    """
    props = (_load_schema(block_type).get("properties") or {}).items()
    code_owned = non_translatable_paths(block_type)
    return tuple(
        sorted(
            name
            for name, spec in props
            if name not in _AXIS_FIELDS
            and (
                spec.get("type") in ("array", "object")
                or name.endswith("Text")
                or (spec.get("type") == "string" and name not in code_owned)
            )
        )
    )
