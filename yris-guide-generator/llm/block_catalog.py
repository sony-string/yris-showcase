"""블록 의미 카탈로그 — 10블록이 각각 **무엇을 담고 무엇을 담지 않는지**의 단일 정본.

파이프라인에는 블록이 무엇을 담는 자리인지에 대한 기계 가독 정의가 없었다. 추출 콜에 실리는
블록 신호가 슬러그 한 줄뿐이라 모델은 같은 원문에서 같은 콜 구조로 10블록을 뽑았고, 그래서
설정 자리에 사건이, 단서 자리에 이미 끝난 사건이 들어왔다(실측). 정의가 없으면 필터도 세울 수
없다 — 이 모듈이 그 정의를 만들어 **추출 콜과 압축 콜 양쪽에 같은 문면으로 전달한다**.

정의마다 **담지 않는 것을 명시 반례로** 적는다. 앞선 시제품에서 경계와 반례가 함께 적힌 블록
(능력 정리)만 깨끗하게 나왔고, "무엇이 아닌가"가 없던 블록(세계관·단서·타임라인)이 줄거리
재요약으로 오염됐다. 포함 조건만으로는 유입이 막히지 않는다.

정의는 여기 하나뿐이다(호출 지점별 복사·변형 금지 — 프롬프트 자산 규약과 같은 축). 계약
스키마의 `description`은 FE 렌더 규칙이라 추출 지시로 쓰지 않는다: 유도 payload 스키마는
description을 통째로 버리고, 의미 지시는 이 카탈로그가 전담한다.

**버전 = 콘텐츠 해시**(수동 상수 금지). 정의를 고치면 버전이 바뀌고, 그 값이 물질화 입력 해시
성분으로 실려 압축 카드 재사용 캐시가 미스 난다. 추출은 프롬프트를 해시 성분으로 담지 않으므로
정의 개정의 반영은 **재발사(전량 재추출)** 몫이다.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass

# 블록 사이 배타 규칙의 등뼈 — 모든 블록 정의에 함께 실린다. 중복 유입(같은 사건이 세 블록에
# 등재되던 실측 파손)은 "이 블록이 무엇을 담는가"만으로는 막히지 않는다. 어디로 보내야 하는지를
# 같이 말해야 모델이 옮겨 담는다.
# 제목류 필드의 형식 규율 — 제목이 문장이면 카드 헤더가 설명과 중복되고 길어진다(실측:
# 타임라인 제목이 사건 서술 전문). 서술은 설명 필드의 몫이다.
TITLE_FORMAT_RULE = """[비공개] 제목류 필드 형식 규율. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

BLOCK_BOUNDARY_RULE = """[비공개] 블록 사이 배타 규칙. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# 회차 범위 규율 — **본편의 끝이 회차의 끝**이다. 원천 문서(위키 줄거리)는 본편 뒤에 다음 이야기
# 예고·쿠키 문단을 이어 붙이는 관례가 있고, 그 문단은 본편 서술과 같은 문체로 붙어 있어 회차
# 경계 표시가 없다. 실측에서 그 문단이 본편처럼 요약에 실렸고(1화 말미의 다음 회차 영입 예고),
# 회차 말미가 다음 회차 사건으로 이어진 산출도 나왔다. 회차 가이드가 그 회차를 본 사람에게
# 보이는 화면이므로, 아직 방영되지 않은 내용이 실리는 것은 곧 전방 누출이다.
#
# 이 규율은 **가장 상류인 추출 콜**에 실린다(블록 정의는 추출·압축 양쪽이 같은 문면으로 받는다) —
# 예고가 delta로 들어오지 않으면 그 뒤 요약·물질화는 실을 것이 없다.
EPISODE_SCOPE_RULE = """[비공개] 회차 본편 범위 규율. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# 행 주체 재언급 금지 — 표 형태 블록의 행은 주체 열(사용자·소유자·대상)을 이미 갖는데, 설명
# 열이 그 주체를 문장 첫머리에서 다시 부르면 같은 이름이 한 행에 두 번 실린다. 화면에서는
# 열 하나가 통째로 중복이고, 좁은 폭에서는 그 중복이 실제 내용을 밀어낸다. 조건절("행이 이미
# 주체를 갖는")이 붙어 있어 주체 열이 없는 블록에서는 저절로 무효다.
ROW_SUBJECT_RULE = """[비공개] 표 행 주체 재언급 금지 규율. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


@dataclass(frozen=True)
class BlockDefinition:
    """한 블록의 의미 정의 — 담는 것·담지 않는 것(명시 반례)."""

    slug: str
    label: str
    includes: tuple[str, ...]
    excludes: tuple[str, ...]

    def render(self) -> str:
        """추출·압축 콜에 실리는 문면(두 호출이 같은 문자열을 쓴다)."""
        lines = [f"[블록] {self.slug} — {self.label}", "[이 블록이 담는 것]"]
        lines += [f"- {item}" for item in self.includes]
        lines += ["[이 블록이 담지 않는 것]"]
        lines += [f"- {item}" for item in self.excludes]
        lines += [BLOCK_BOUNDARY_RULE, TITLE_FORMAT_RULE, EPISODE_SCOPE_RULE, ROW_SUBJECT_RULE]
        return "\n".join(lines)


BLOCK_DEFINITIONS: dict[str, BlockDefinition] = {
    "episode-summary": BlockDefinition(
        slug="episode-summary",
        label="회차별 요약",
        includes=("""[비공개] 회차별 요약 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 회차별 요약 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "character-graph": BlockDefinition(
        slug="character-graph",
        label="인물 관계도",
        includes=("""[비공개] 인물 관계도 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 인물 관계도 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "season-summary": BlockDefinition(
        slug="season-summary",
        label="시즌별 요약",
        includes=("""[비공개] 시즌별 요약 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 시즌별 요약 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "clue-board": BlockDefinition(
        slug="clue-board",
        label="단서 정리",
        includes=("""[비공개] 단서 정리 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 단서 정리 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "timeline": BlockDefinition(
        slug="timeline",
        label="최근 타임라인",
        includes=("""[비공개] 최근 타임라인 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 최근 타임라인 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "music-releases": BlockDefinition(
        slug="music-releases",
        label="삽입곡 정리",
        includes=("""[비공개] 삽입곡 정리 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 삽입곡 정리 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "world-memo": BlockDefinition(
        slug="world-memo",
        label="세계관 메모",
        includes=("""[비공개] 세계관 메모 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 세계관 메모 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "battle-record": BlockDefinition(
        slug="battle-record",
        label="전투 기록",
        includes=("""[비공개] 전투 기록 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 전투 기록 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "deduction-board": BlockDefinition(
        slug="deduction-board",
        label="증거/추론 보드",
        includes=("""[비공개] 증거/추론 보드 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 증거/추론 보드 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
    "ability-table": BlockDefinition(
        slug="ability-table",
        label="능력 정리",
        includes=("""[비공개] 능력 정리 블록이 담는 것 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
        excludes=("""[비공개] 능력 정리 블록이 담지 않는 것(반례) 정의. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",),
    ),
}


def definition_for(slug: str) -> BlockDefinition:
    """블록 슬러그의 의미 정의. 미등재 슬러그는 예외 — 정의 없이 도는 블록을 만들지 않는다."""
    try:
        return BLOCK_DEFINITIONS[slug]
    except KeyError as exc:
        raise KeyError(f"블록 의미 정의 미등재: {slug!r}") from exc


def render_definition(slug: str) -> str:
    """콜에 실리는 정의 문면(추출·압축 공용 — 두 경로가 같은 문자열을 본다)."""
    return definition_for(slug).render()


CATALOG_VERSION = hashlib.sha256(
    "\n\n".join(BLOCK_DEFINITIONS[slug].render() for slug in sorted(BLOCK_DEFINITIONS)).encode(
        "utf-8"
    )
).hexdigest()
