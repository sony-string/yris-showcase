"""블록별 delta payload 스키마 — FE 뷰 계약(`contracts/fe-view/`)에서 기계 유도.

payload 필드 어휘의 **정본은 FE 뷰 계약의 항목 스키마**다. 이 모듈은 그 계약 파일에서 블록별
payload 스키마를 유도한다 — 어휘를 파이프라인 코드에 다시 적지 않는다(계약이 개정되면 유도
결과가 따라 바뀌고, 골든 테스트가 그 변화를 드러낸다). 코드에 남는 것은 **코드가 채우는 필드의
선언**뿐이며, 그것이 곧 아래 규칙표다:

  - **축 스탬프**(회차 좌표는 코드 스탬프): 회차·시즌 숫자는 delta 좌표·회차 축 매핑에서 코드가 찍는다. LLM
  출력에
    회차 숫자 필드를 두지 않는다.
  - **resolve 산출**: 엔티티 표시명·이미지는 reveal ≤ N 게이팅을 지난 뒤에만 뷰에 실린다(게이팅 회귀 금지).
  - **링크 URL·집계·표현 전용**: 승인 URL·fallback 검색 URL, 열별 카운트, 범례는 결정적 산출이다.

**엔티티 이름은 payload에 남지 않는다**(게이팅 회귀 금지). 항목 자신의 엔티티는 봉투 `delta.name`이 이미
가리키므로 payload 어휘에서 빼고 코드가 참조 id를 주입한다. 다른 엔티티를 가리키는 이름 슬롯
(02 `relations[].characterName` · 10 `rows[].user`)은 **추출 전용**이라 민팅 직후 참조 id로
치환된다(`inject_entity_refs`) — LLM이 낸 raw 이름이 뷰 코어까지 살아남는 경로가 없다.

봉투→블록 변환은 **항등**이다: 물질화는 이 어휘를 병합·축 스탬프·resolve·strip만 하고 필드를
옮겨 담지 않는다(매핑표 부재가 곧 어휘 정본이 하나라는 뜻).
"""

from __future__ import annotations

import copy
import json
from dataclasses import dataclass, field
from functools import cache
from pathlib import Path
from typing import TYPE_CHECKING, Any

from pipeline.extract.vocab import RELATION_EMOTIONS, RELATION_TYPES, Block

if TYPE_CHECKING:
    from collections.abc import Callable, Iterator, Mapping

# 계약 파일 디렉토리(레포 루트 기준 — contracts/는 패키지가 아니다).
_FE_VIEW_DIR = Path(__file__).resolve().parents[2] / "contracts" / "fe-view"

# 유도 시 버리는 계약 전용 키워드(파일 신원·문서 제목 — payload 스키마의 의미가 아니다).
# `description`도 여기 든다: 계약의 설명문은 **FE 렌더 규칙**(배열 정렬·항목 상한·압축 카드 대체·
# 이미지 폴백)이라 추출 지시로 읽히면 모델이 뷰 조립 규칙을 사실인 양 따라간다(실측 — 루트만
# 걷어내고 하위는 그대로 새어 나갔다). 추출에 필요한 의미 지시는 블록 의미 카탈로그가 전담하고,
# 코드가 직접 더하는 추출 전용 필드(`BlockPayloadRule.added`)만 자기 설명문을 유지한다.
#
# 항목 배열의 하한·상한도 버린다: 두 층이 그 수를 **다른 이유로** 정하기 때문이다. 계약의 하한은
# 「이 블록이 비면 게시 결함이다」라는 산출물 불변식이고(회차 요약·인물 관계도·시즌 요약·타임라인),
# 추출의 하한은 「콜 하나가 낼 수 있는 항목 수」다. 계약 값이 그대로 새어 들어가면 뷰 계약을 조일
# 때마다 추출 콜의 강제 조건이 함께 바뀐다 — 여기서 끊고, 추출 축의 값은 `BlockPayloadRule.
# array_bounds`가 단독으로 정한다.
_DROPPED_KEYWORDS = frozenset(
    {"$schema", "$id", "title", "description", "minItems", "maxItems"}
)


class BlockContractError(RuntimeError):
    """계약 파일을 payload 스키마로 유도할 수 없음(파일 부재·규칙과 계약 불일치)."""


@dataclass(frozen=True)
class NameRef:
    """다른 엔티티를 가리키는 **추출 전용 이름 슬롯** — 민팅 후 참조 id로 치환된다(게이팅 회귀 금지).

    `path`는 항목 배열의 점 경로, `name_field`는 LLM이 raw 이름을 싣는 계약 필드,
    `ref_field`는 치환 결과가 들어갈 내부 참조 필드다(프로젝션이 resolve해 다시 표시명으로 만든다).
    """

    path: str
    name_field: str
    ref_field: str


@dataclass(frozen=True)
class SubjectRef:
    """delta 주체 엔티티의 참조 주입 위치 — 항목마다 민팅된 fold 키를 코드가 찍는다."""

    path: str
    ref_field: str


@dataclass(frozen=True)
class BlockRefs:
    """블록별 엔티티 참조 배선(주체 주입 + 이름 슬롯 치환). 둘 다 없으면 payload는 그대로다."""

    subject: SubjectRef | None = None
    names: tuple[NameRef, ...] = ()


@dataclass(frozen=True)
class TopicSpec:
    """**주제어 출처** — 주제 키(`{작품ID}:{블록}:{주제어 슬러그}`)의 마지막 성분(규약).

    규약이 요구하는 「주제어 필드 1개 지정」의 이행 자리다(비인물 7블록 필수). `path`는 payload 안
    주제어 필드의 점 경로이며 항목 배열 안 필드는 배열 경로에 이어 붙인다(`music.title`) — 지정된
    필드는 유도 스키마의 **필수 필드**가 된다(주제어가 없으면 키를 만들 수 없다).

    `constant`는 **요약 계열 블록**(회차·시즌 요약)의 고정 상수다(허용 — 회차 축은 delta 체인이
    이미 가지므로 주제어가 상수여도 접히는 축이 흔들리지 않는다). 둘 중 정확히 하나만 채운다.
    """

    path: str = ""
    constant: str = ""


@dataclass(frozen=True)
class BlockPayloadRule:
    """블록별 유도 규칙 — 계약 어휘에서 **코드 소유 필드를 빼고** 추출 전용 필드를 더한다.

    경로는 점 표기이며 배열 항목의 필드는 배열 경로에 이어 붙인다(`characters.relations.tag`).
    `hoist`는 배열 루트가 **코드가 묶는 축**이라 항목 어휘를 payload 루트로 올리는 블록에 쓴다
    (시즌 카드는 회차 단위 추출 콜의 항목이 아니다). `topic`은 주제 키 블록의 주제어 출처 지정이다.

    `max_deltas`는 **콜 하나가 낼 수 있는 delta 상한**이다(payload 안이 아니라 콜 산출의 축이라
    항목 상한과 다른 자리다). 회차 요약처럼 "그 회차 하나를 통째로 요약한다"가 곧 블록 정의인 곳은
    다건 산출 자체가 정의 위반이고, fold 키가 상수인 블록에서 다건이 나오면 키가 겹쳐 한 건만 남고
    나머지가 조용히 사라진다(실측 — 12건 중 11건 소실).
    """

    code_owned: frozenset[str] = frozenset()
    added: Mapping[str, Mapping[str, Any]] = field(default_factory=dict)
    added_required: frozenset[str] = frozenset()
    array_bounds: Mapping[str, tuple[int, int | None]] = field(default_factory=dict)
    hoist: str = ""
    topic: TopicSpec | None = None
    max_deltas: int | None = None


# 축 스탬프 3종 — 프로즈 카드 루트의 회차 좌표(물질화가 경계 N·회차 축 매핑으로 찍는다).
_ROOT_AXES = ("seasonId", "episodeId", "episodeAbsolute")
# 요약 계열 블록의 고정 주제어(주제어 필드가 상수여도 되는 두 블록). 블록 성분이 이미 키를
# 가르므로(`{작품ID}:episode-summary:summary` vs `:season-summary:summary`) 값은 같아도 충돌하지 않는다.
_SUMMARY_TOPIC = "summary"

BLOCK_PAYLOAD_RULES: dict[Block, BlockPayloadRule] = {
    # 회차 카드 — 회차 번호·제목은 축 스탬프. 줄거리와 요약 카드가 추출 어휘다.
    # **콜당 delta 1건**: 이 블록은 그 회차 하나를 통째로 요약하는 자리라 주제별로 쪼갤 축이 없다
    # (fold가 접을 것도 없다). 다건이 나오면 고정 주제어 탓에 fold 키가 전부 같아져 한 건만 남고
    # 나머지는 소실된다 — 상한을 콜 경계에서 막아 그 소실 자체가 일어나지 않게 한다.
    #
    # **조각 하한 1**: 빈 요약이 '성공'으로 저장되는 길을 막는다(실측 — 작품 17 47화가
    # `{"synopsisText": "", "summaryBase": []}`로 스키마·그라운딩·채점을 다 지나 활성 판이 됐고, 활성
    # 판이 있으니 어느 잡도 그 회차를 다시 뽑지 않았다). music 하한과 같은 축이다. 리드 문단의 빈 값은
    # 길이 제약을 못 받는 provider 방언이 있어 파서가 확인한다(`summary_body_missing`).
    Block.EPISODE_SUMMARY: BlockPayloadRule(
        code_owned=frozenset({"epNum", "epTitle"}),
        array_bounds={"summaryBase": (1, None)},
        topic=TopicSpec(constant=_SUMMARY_TOPIC),
        max_deltas=1,
    ),
    # 인물 관계도 — 인물 표시명·이미지는 resolve 산출, 좌표·색·범례는 표현 전용(결정적 산출).
    # 관계 대상 이름은 추출 전용 슬롯이라 어휘에 남긴다(민팅 후 characterEntityId로 치환).
    #
    # **간선 태그는 두 축을 한 배열에 담는다** — 관계의 종류(동료·스승·가족)와 감정의 결(호감·적대·
    # 중립·복합)이다. 한 배열을 자유롭게 채우게 두면 모델이 둘 중 하나만 낸다(실측: `["Enemy"]`·
    # `["Family"]`처럼 종류만, 또는 `["Hostile"]`처럼 감정만). 그러면 FE는 간선 색과 선 모양 중
    # 하나를 못 정하고, 감정 축이 빠진 간선은 관계선 범례에 걸릴 값이 없다.
    #
    # 그래서 추출 시점에 **두 슬롯으로 갈라 받고** 배열 합성은 코드가 한다: 종류는 최소 1개 배열,
    # 감정은 닫힌 4종 중 하나(단일 문자열)라 provider 스키마가 "빠짐 없이 정확히 하나"를 구조로
    # 강제한다. 한 배열에 담은 채로는 이 강제가 불가능하다 — 열거 안 값이 몇 개 들었는지를 provider
    # 스키마 어휘로 셀 수 없다.
    Block.CHARACTER_GRAPH: BlockPayloadRule(
        code_owned=frozenset(
            {
                "animeTitle",
                *_ROOT_AXES,
                "imageMode",
                "relationType",
                "relationLine",
                "characters.name",
                "characters.image",
                "characters.color",
                "characters.x",
                "characters.y",
                # 두 축을 합쳐 만드는 최종 배열 — 프로젝션이 채운다(추출 어휘에서 뺀다).
                "characters.relations.tag",
            }
        ),
        # 이름 슬롯의 계약 description은 **뷰 기준**(resolve 결과)이라 추출 지시로 오독된다 —
        # 같은 필드명에 추출 시점 의미를 덮어 쓴다(어휘가 아니라 지시문만 코드 소유).
        added={
            "characters.relations.characterName": {
                "type": "string",
                "description": """[비공개] 관계 대상 이름 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            },
            "characters.relations.typeTag": {
                "type": "array",
                # 자유 어휘는 서술어까지 종류가 되어 범례가 폭발했다(실측: 「기생충」·「우수한」) —
                # 사회적 관계 8종으로 닫는다. 표시용 자유 라벨은 실측 품질이 낮아 철거됐다.
                "items": {"type": "string", "enum": list(RELATION_TYPES)},
                "minItems": 1,
                "description": """[비공개] 관계 종류(typeTag) 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            },
            "characters.relations.lineTag": {
                "type": "string",
                "enum": list(RELATION_EMOTIONS),
                "description": """[비공개] 관계 감정(lineTag) 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            },
        },
        added_required=frozenset(
            {"characters.relations.typeTag", "characters.relations.lineTag"}
        ),
        # delta 하나 = 인물 하나(민팅된 fold 키 1개) — 항목이 늘면 주체 참조가 갈라진다.
        array_bounds={"characters": (1, 1)},
    ),
    # 시즌 카드 — **추출 어휘가 없다**(카드 전량을 코드가 만든다). 번호·구간은 회차 축, 본문은 롤링
    # 요약(reading_summary), 제목은 시즌 번호에서 만든 표기다.
    #
    # 제목까지 코드가 가져온 이유: 모델이 뽑던 값은 제목 하나뿐인데 그건 회차마다 생기는 값이 아니다.
    # 그래서 모델은 「이 회차엔 새 시즌이 없다」는 옳은 판단으로 0건을 돌려줬고, 요약 계열은 부재
    # 선언이 금지돼 있어 그 0건이 실패로 잡혀 격리됐다. 반대로 값을 낼 때는 회차 사건을 시즌 제목
    # 자리에 적었고, 주제어가 상수라 회차마다 같은 카드의 제목이 덮어써졌다(실측: 1화가 회차 사건,
    # 2·3화가 실제 시즌명). 원천이 잘못된 자리라 어느 방향으로도 옳게 돌 수 없었다.
    Block.SEASON_SUMMARY: BlockPayloadRule(
        code_owned=frozenset(
            {
                "season.seasonNum",
                "season.summaryTitle",
                "season.startEpNum",
                "season.endEpNum",
                "season.summaryDescription",
            }
        ),
        hoist="season",
        topic=TopicSpec(constant=_SUMMARY_TOPIC),
        max_deltas=1,
    ),
    Block.CLUE_BOARD: BlockPayloadRule(
        code_owned=frozenset({*_ROOT_AXES, "clue.seasonNumber", "clue.episodeNumber"}),
        topic=TopicSpec(path="clue.title"),
    ),
    Block.TIMELINE: BlockPayloadRule(
        code_owned=frozenset({*_ROOT_AXES, "timeline.seasonNumber", "timeline.episodeNumber"}),
        topic=TopicSpec(path="timeline.title"),
    ),
    # 삽입곡 — 링크 URL은 승인 URL·fallback 검색 URL로 코드가 채운다. 가수는 링크 매칭·질의
    # 재료라 추출 어휘에 더하고(계약에는 없다) 프로젝션이 뷰에서 제거한다.
    Block.MUSIC_RELEASES: BlockPayloadRule(
        code_owned=frozenset({*_ROOT_AXES, "music.youtubeLink", "music.spotifyLink"}),
        added={
            "music.artist": {
                "type": "string",
                "description": """[비공개] 가수 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            }
        },
        added_required=frozenset({"music.artist"}),
        # delta 하나 = 곡 하나(character-graph 동형). 하한은 **빈 배열 성공 차단**이고
        # (실측: `{"music": []}` 13건이 '성공'으로 통과), 상한은 **주제어 단일성**이다 — 곡 여러 건이
        # 한 delta에 들어오면 주제 키를 첫 곡에서 취하게 돼 재추출 순서로 키가 갈린다.
        array_bounds={"music": (1, 1)},
        topic=TopicSpec(path="music.title"),
    ),
    Block.WORLD_MEMO: BlockPayloadRule(
        code_owned=frozenset(_ROOT_AXES), topic=TopicSpec(path="worldMemo.title")
    ),
    # 전투 기록 — 시작·종료 회차는 delta 좌표에서 코드가 찍는다. 두 표시는 추출 전용이다(프로젝션이
    # 뷰에서 제거 — artist 동형). 둘 다 **이번 회차에서 본 것**만 묻는다: 「교전이 있었나」와
    # 「회차가 끝나는 시점에 끝나 있나」. 미래를 예측하는 물음(「다음 회차로 이어지나」)은 모델이 알 수
    # 없어 국면 전환마다 결판으로 찍혔고, fold가 그것을 카드 경계로 믿어 한 전투가 여러 장으로
    # 갈렸다(실측 진격거 전투 5개). 카드의 끝 회차는 마지막 교전 회차이고 경계는 new만 만든다.
    Block.BATTLE_RECORD: BlockPayloadRule(
        code_owned=frozenset({"battle.startEp", "battle.endEp"}),
        added={
            "battle.fought": {
                "type": "boolean",
                "description": """[비공개] 전투 교전 여부(fought) 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            },
            "battle.concluded": {
                "type": "boolean",
                "description": """[비공개] 전투 종료 여부(concluded) 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            },
        },
        added_required=frozenset({"battle.fought", "battle.concluded"}),
    ),
    # 추론 보드 — 열별 카운트는 열 길이 집계(코드). **보드 대상(scope)이 주제어다**: 헤더 제목·부제는
    # 여러 대상의 사실을 모으는 표면에 단일 제목을 붙이는 자리라 항상 어긋났고(실측: 제목=조로인데
    # 열은 루피·코비·알비다), 계약에서 걷어내 FE 고정 라벨로 넘겼다. 남는 대상 축이 scope 하나뿐이라
    # 제목과 대상이 서로 다른 것을 가리키는 경합 자체가 사라진다(주제어 지정이 곧 필수화다).
    Block.DEDUCTION_BOARD: BlockPayloadRule(
        code_owned=frozenset({"meta"}), topic=TopicSpec(path="scope")
    ),
    # 능력 정리 — 헤더 라벨류는 표현 전용. 사용자 이름은 추출 전용 슬롯(민팅 후 userEntityId).
    Block.ABILITY_TABLE: BlockPayloadRule(
        code_owned=frozenset({"block", "rangeLabel", "caption"}),
        added={
            "rows.user": {
                "type": "string",
                "description": """[비공개] 능력 사용자 이름 필드 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            }
        },
        array_bounds={"rows": (1, None)},
    ),
}

BLOCK_ENTITY_REFS: dict[Block, BlockRefs] = {
    Block.CHARACTER_GRAPH: BlockRefs(
        subject=SubjectRef(path="characters", ref_field="entityId"),
        names=(
            NameRef(
                path="characters.relations",
                name_field="characterName",
                ref_field="characterEntityId",
            ),
        ),
    ),
    # 능력 delta의 주체는 능력이라 주입 대상이 아니다 — 행의 사용자만 인물 참조다.
    Block.ABILITY_TABLE: BlockRefs(
        names=(NameRef(path="rows", name_field="user", ref_field="userEntityId"),)
    ),
}


@cache
def view_contract(block: Block) -> dict[str, Any]:
    """블록의 FE 뷰 계약 스키마(파일명 슬러그 = 블록 슬러그 — README 표와 같은 대응)."""
    matches = sorted(_FE_VIEW_DIR.glob(f"*-{block.value}.schema.json"))
    if len(matches) != 1:
        msg = f"블록 {block.value}의 뷰 계약 파일이 유일하지 않다: {[p.name for p in matches]}"
        raise BlockContractError(msg)
    return json.loads(matches[0].read_text(encoding="utf-8"))


@cache
def block_is_code_owned(block: Block) -> bool:
    """카드 전량을 코드가 만드는 블록인가 — 계약 필드가 **하나도** 추출 어휘로 남지 않는다.

    목록을 따로 두지 않고 규칙표에서 판정한다: 별도 목록은 규칙표가 바뀔 때 조용히 어긋나고,
    그러면 부를 콜이 없는 블록을 계획 단위로 남기거나(매 회차 빈손 → 격리) 반대로 어휘가 있는
    블록의 추출을 건너뛴다. 판정 근거를 규칙표 하나로 두면 그 갈림이 생기지 않는다.
    """
    rule = BLOCK_PAYLOAD_RULES[block]
    contract = view_contract(block)
    derived = _derive(contract, contract, path="", rule=rule)
    if rule.hoist:
        derived = _hoist(derived, rule.hoist, block)
    return not derived.get("properties")


@cache
def payload_schema(block: Block) -> dict[str, Any]:
    """블록 payload의 JSON schema(계약 유도 — structured output 강제·구조 검증 공용).

    유도 결과는 항상 **필수 필드가 하나 이상**이다: 그래야 provider 강제와 파싱 검증 양쪽에서
    빈 payload가 '성공'으로 통과하지 못한다(빈 delta 성공 금지의 payload판).

    카드 전량을 코드가 만드는 블록은 애초에 이 스키마를 쓸 자리가 없다 — 부르는 것 자체가 배선
    오류라 어휘 결손과 다른 문면으로 거부한다(규칙표가 계약과 어긋난 것으로 오독되면 그 블록에
    없어도 되는 어휘를 되살리는 방향으로 고치게 된다).
    """
    rule = BLOCK_PAYLOAD_RULES[block]
    contract = view_contract(block)
    derived = _derive(contract, contract, path="", rule=rule)
    if rule.hoist:
        derived = _hoist(derived, rule.hoist, block)
    if not derived.get("properties"):
        msg = (
            f"블록 {block.value}는 추출 어휘가 없다(카드 전량 코드 소유) — 추출 스키마를 부를 자리가"
            " 아니다"
            if block_is_code_owned(block)
            else f"블록 {block.value} payload 어휘가 비었다 — 규칙표가 계약과 어긋난다"
        )
        raise BlockContractError(msg)
    if not derived.get("required"):
        msg = f"블록 {block.value} payload에 필수 필드가 없다 — 빈 payload를 거부할 수 없다"
        raise BlockContractError(msg)
    return derived


def payload_required(block: Block) -> tuple[str, ...]:
    """payload 최상단 필수 필드(빈 payload 거부의 결정적 기준)."""
    return tuple(payload_schema(block).get("required", ()))


def max_deltas(block: Block) -> int | None:
    """이 블록의 콜당 delta 상한(없으면 None — 상한 없는 블록)."""
    return BLOCK_PAYLOAD_RULES[block].max_deltas


def has_topic_field(block: Block) -> bool:
    """주제어가 payload 필드에서 오는가 — 상수 주제어 블록(회차·시즌 요약)은 거짓.

    상수 블록은 주제어가 매 회차 같은 값이라 키가 회차 체인 하나로 고정된다: 「이미 쓰인 주제어」
    목록을 만들 대상이 아니다. 필드 지정 블록만 모델의 표현에 따라 키가 갈리므로 그 목록이 필요하다.
    """
    spec = BLOCK_PAYLOAD_RULES[block].topic
    return spec is not None and bool(spec.path)


def topic_word(block: Block, payload: Mapping[str, Any]) -> str | None:
    """주제 키의 주제어 — 그 블록이 지정한 주제어 필드 값. 없거나 비면 None(민팅 불가).

    상수 지정 블록은 그 상수를 그대로 돌려준다. 필드 지정 블록에서 필드가 항목 배열 안이면 **첫
    항목**에서 취한다 — 주제어는 delta당 하나여야 하고, 이 지점의 단일성은 그 블록의 항목 상한이
    보장한다(music = 1건 상한). 상한 없는 블록에서 항목이 여럿이면 첫 항목의 주제어로 접힌다.
    """
    spec = BLOCK_PAYLOAD_RULES[block].topic
    if spec is None:
        return None
    if spec.constant:
        return spec.constant
    parent, _, leaf = spec.path.rpartition(".")
    holder = next(_items_at(payload, parent), None) if parent else dict(payload)
    if holder is None:
        return None
    value = holder.get(leaf)
    return value if isinstance(value, str) and value.strip() else None


def summary_body_missing(block: Block, payload: Mapping[str, Any]) -> bool:
    """회차 요약 본문이 비었나 — 리드 문단(공백만 포함)이나 소주제 조각이 없으면 그 회차 요약은 없는 것이다.

    파서(새 산출 거부)와 추출 노드 `exists`(하한 전에 저장된 빈 판 재추출)가 같은 정의를 쓴다. 회차 요약 밖
    블록은 언제나 거짓이다 — 다른 블록 payload엔 이 칸들이 없다.
    """
    if block is not Block.EPISODE_SUMMARY:
        return False
    synopsis = payload.get("synopsisText")
    return not (isinstance(synopsis, str) and synopsis.strip()) or not payload.get("summaryBase")


def payload_without_topic(block: Block, payload: Mapping[str, Any]) -> Mapping[str, Any]:
    """주제어 필드를 뺀 payload — **산문 증거만** 봐야 하는 소비자용(글로서리 스윕 스캔).

    주제어는 모델이 짓는 라벨이라 산문 실증이 아니다. 스윕이 주제어 필드까지 리프로 보면 라벨
    자리에만 있는 표면이 「문장 중간 출현」으로 세어져 용어 후보 자격을 스스로 만든다(실측 —
    추론 보드 대상 「The Walls of Paradis」가 그 한 리프로 후보가 되어 글로서리에 올랐다). 상수
    주제어 블록·필드 없는 블록은 그대로 돌려준다. 원본은 바꾸지 않는다(복사본).
    """
    spec = BLOCK_PAYLOAD_RULES[block].topic
    if spec is None or not spec.path:
        return payload
    parent, _, leaf = spec.path.rpartition(".")
    if not parent:
        return {k: v for k, v in payload.items() if k != leaf}
    return _strip_at(payload, parent.split("."), leaf)


def _strip_at(node: Any, path: list[str], leaf: str) -> Any:
    """경로 끝 항목(객체·배열 원소)에서 leaf 키를 뺀 깊은 복사본."""
    if not isinstance(node, dict):
        return node
    if not path:
        return {k: v for k, v in node.items() if k != leaf}
    head, rest = path[0], path[1:]
    out = dict(node)
    value = node.get(head)
    if isinstance(value, list):
        out[head] = [_strip_at(v, rest, leaf) if isinstance(v, dict) else v for v in value]
    elif isinstance(value, dict):
        out[head] = _strip_at(value, rest, leaf)
    return out


def inject_entity_refs(
    block: Block,
    payload: Mapping[str, Any],
    *,
    subject_id: str,
    mint_name: Callable[[str], str | None],
) -> dict[str, Any]:
    """payload의 엔티티 이름을 **참조 id로 치환**한다(raw 이름 비영속).

    주체 항목에는 민팅된 fold 키(`subject_id`)를 찍고, 다른 엔티티를 가리키는 이름 슬롯은
    `mint_name`(레지스트리 민팅)으로 얻은 참조 id로 바꾼다. 이름이 비었거나 민팅이 키를 내지
    못하면 **그 항목을 버린다** — 가리키는 대상 없는 관계·행은 뷰에서 의미가 없고, 이름을 그대로
    남기면 미래 인물 표기가 뷰 코어에 들어간다.
    """
    refs = BLOCK_ENTITY_REFS.get(block)
    out = copy.deepcopy(dict(payload))
    if refs is None:
        return out
    if refs.subject is not None:
        for item in _items_at(out, refs.subject.path):
            item[refs.subject.ref_field] = subject_id
    for name_ref in refs.names:
        _replace_names(out, name_ref, mint_name)
    return out


# ── 유도 내부 ────────────────────────────────────────────────────────
def _derive(node: Mapping[str, Any], root: Mapping[str, Any], *, path: str, rule: BlockPayloadRule):
    resolved = _resolve_ref(node, root)
    kind = resolved.get("type")
    if kind == "object":
        return _derive_object(resolved, root, path=path, rule=rule)
    if kind == "array":
        return _derive_array(resolved, root, path=path, rule=rule)
    return {k: v for k, v in resolved.items() if k not in _DROPPED_KEYWORDS}


def _derive_object(
    node: Mapping[str, Any], root: Mapping[str, Any], *, path: str, rule: BlockPayloadRule
) -> dict[str, Any]:
    properties: dict[str, Any] = {}
    for name, sub in (node.get("properties") or {}).items():
        child = f"{path}.{name}" if path else name
        if child in rule.code_owned:
            continue
        properties[name] = _derive(sub, root, path=child, rule=rule)
    added_required: list[str] = []
    for child, schema in rule.added.items():
        parent, _, name = child.rpartition(".")
        if parent != path:
            continue
        properties[name] = dict(schema)
        if child in rule.added_required:
            added_required.append(name)
    required = [r for r in node.get("required", ()) if r in properties] + added_required
    # 주제어 필드는 그 자리에서 **필수**가 된다 — 계약에서 선택 필드여도 주제 키의 성분이라
    # 결손이면 fold 키 자체를 만들 수 없다(provider 강제 + 파서 재확인, 주제 키 규약).
    topic_name = _topic_field_at(rule, path)
    if topic_name is not None and topic_name in properties and topic_name not in required:
        required.append(topic_name)
    out: dict[str, Any] = {
        k: v
        for k, v in node.items()
        if k not in _DROPPED_KEYWORDS and k not in ("properties", "required", "$defs")
    }
    out["type"] = "object"
    out["properties"] = properties
    out["additionalProperties"] = False
    if required:
        out["required"] = required
    return out


def _topic_field_at(rule: BlockPayloadRule, path: str) -> str | None:
    """이 경로가 그 블록 주제어 필드의 부모인가 — 맞으면 필드명(필수화 대상), 아니면 None."""
    if rule.topic is None or not rule.topic.path:
        return None
    parent, _, name = rule.topic.path.rpartition(".")
    return name if parent == path else None


def _derive_array(
    node: Mapping[str, Any], root: Mapping[str, Any], *, path: str, rule: BlockPayloadRule
) -> dict[str, Any]:
    out = {k: v for k, v in node.items() if k not in _DROPPED_KEYWORDS and k != "items"}
    # 항목 필드는 배열과 같은 경로를 쓴다(`characters.relations.tag`).
    out["items"] = _derive(node.get("items") or {}, root, path=path, rule=rule)
    bounds = rule.array_bounds.get(path)
    if bounds is not None:
        minimum, maximum = bounds
        out["minItems"] = minimum
        if maximum is not None:
            out["maxItems"] = maximum
    return out


def _resolve_ref(node: Mapping[str, Any], root: Mapping[str, Any]) -> Mapping[str, Any]:
    """로컬 `$ref`(`#/$defs/...`) 해소 — provider 방언은 `$defs`를 받지 않는다."""
    ref = node.get("$ref")
    if not isinstance(ref, str):
        return node
    if not ref.startswith("#/"):
        msg = f"외부 $ref는 유도할 수 없다: {ref}"
        raise BlockContractError(msg)
    target: Any = root
    for segment in ref[2:].split("/"):
        target = target.get(segment) if isinstance(target, dict) else None
        if target is None:
            msg = f"$ref 대상 부재: {ref}"
            raise BlockContractError(msg)
    return target


def _hoist(derived: dict[str, Any], root_key: str, block: Block) -> dict[str, Any]:
    """배열 루트의 항목 어휘를 payload 루트로 승격(코드가 묶는 축의 항목 = 추출 단위 아님)."""
    array = (derived.get("properties") or {}).get(root_key)
    if not isinstance(array, dict) or array.get("type") != "array":
        msg = f"블록 {block.value}의 승격 대상 {root_key}이 배열이 아니다"
        raise BlockContractError(msg)
    return array["items"]


# ── 참조 주입 내부 ───────────────────────────────────────────────────
def _items_at(container: Any, path: str) -> Iterator[dict[str, Any]]:
    """점 경로가 가리키는 항목 dict를 순회한다(중간 경로는 배열·객체 모두 지난다)."""
    nodes: list[Any] = [container]
    for segment in path.split("."):
        nxt: list[Any] = []
        for node in nodes:
            if not isinstance(node, dict):
                continue
            value = node.get(segment)
            if isinstance(value, list):
                nxt.extend(v for v in value if isinstance(v, dict))
            elif isinstance(value, dict):
                nxt.append(value)
        nodes = nxt
    yield from (n for n in nodes if isinstance(n, dict))


def _replace_names(
    container: dict[str, Any], ref: NameRef, mint_name: Callable[[str], str | None]
) -> None:
    """이름 슬롯 → 참조 id 치환. 대상 항목 배열을 제자리에서 재구성한다(치환 불가 항목은 드롭)."""
    parent_path, _, leaf = ref.path.rpartition(".")
    parents = _items_at(container, parent_path) if parent_path else iter((container,))
    for parent in parents:
        items = parent.get(leaf)
        if not isinstance(items, list):
            continue
        kept: list[dict[str, Any]] = []
        for item in items:
            if not isinstance(item, dict):
                continue
            raw = item.get(ref.name_field)
            entity_id = mint_name(raw) if isinstance(raw, str) and raw.strip() else None
            if entity_id is None:
                continue  # 가리킬 대상 없음 — 항목 드롭(raw 이름 잔존 금지).
            replaced = {k: v for k, v in item.items() if k != ref.name_field}
            replaced[ref.ref_field] = entity_id
            kept.append(replaced)
        parent[leaf] = kept
