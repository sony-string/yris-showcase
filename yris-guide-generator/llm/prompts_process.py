"""process 슬라이스 프롬프트 스토어 — 요약·recap·음차·글로서리 심판·곡 해설 번역(b·-c).

**버전 = 콘텐츠 해시**(프롬프트는 중앙 버전드 자산) — 수동 버전 상수 금지(침묵 스테일 차단). 편집 시 해시가
바뀌어 Eval 회귀 재실행이 트리거된다. 파일명은 **슬라이스 스코프**(`prompts_process.py` — 공용
`prompts.py` 금지, 병렬 세션 충돌 방지).

가드: **정체-금지**("음성적 대응만 판단, 정체·스토리 지식 사용 금지" — 음차·심판)
· **재사용-압력 문구 금지**(옳은 지시는 "확신 없으면 음차 유지") · **근거만**(요약은 입력 delta만,
모델 기억 금지). **요약·recap 생성은 EN-base**(추출 언어 유지 — 요약은 물질화의 입력이고 한국어
표시는 물질화 시점 gate①→localize→gate② 소관, — 요약 단계에서 번역하면 이중 번역·게이트 전
스포일러 원문 유입). 음차·글로서리 심판만 출력이 KO. 스포일러 가드·금지 어휘의 결정적 강제는 코드
(역로마자화 사후검사·이름 노출 정책 union) — 프롬프트 약속만으로 두지 않는다. CoT 라인 인용은
근거 인용 있는 호출만(번역·음차는 제외).

**산문 위생**(`llm.prose_channel`): 게시되는 문자열을 내는 콜은 전부 `{reasoning, text}` 구조화
채널을 타고, 그 규율 1문이 system 문면에 실린다. 금지 문구를 열거하지 않는 것이 요점이다 —
모델의 숙고·라벨에 담길 자리를 주고, 소비자는 게시 필드만 읽는다.
"""

from __future__ import annotations

from dataclasses import dataclass

from orchestration.hashing import input_hash

from llm.block_catalog import EPISODE_SCOPE_RULE
from llm.prose_channel import prose_hygiene_rule

# 정체-금지 가드(음차·심판 공통 — 단일 소스). 가면↔본명을 "해결"하지 못하게 하는 프롬프트 층
# (결정적 차단은 역로마자화 사후검사가 담당 — 이중 방어).
IDENTITY_FORBIDDEN_GUARD = """[비공개] 음차·표기 심판에서 인물 정체·스토리 지식 사용을 막는 정체-금지 가드. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 정체-금지 가드의 **비인물 용어판**. 음차·심판판(위)을 그대로 쓸 수 없다: 저쪽 첫 문장이 「음성적
# 대응만 판단한다」인데 용어 채널은 의미역 번역을 함께 하는 자리라 서로 어긋난다(종전에 그 한 문장만
# 잘라 붙여 놔서, 의미역 번역기가 발음만 보라는 지시를 달고 있었다).
#
# 이 채널에는 작품을 알려 준다 — 용례만으로는 「해군」과 「해병대」가 안 갈리고, 공식 한국어 표기에
# 붙으려면 작품을 알아야 하는 용어가 실재한다. 대신 작품 지식이 닿아도 되는 범위를 문면으로 좁힌다:
# **표기 관례까지이고 정체·전개까지는 아니다.** 인물 별칭이 비인물 후보로 잘못 분류돼 이 채널에
# 올라오는 경로가 있어서(스윕은 레지스트리 밖 표면을 담는다) 그 자리가 본명 유출구가 되지 않게 한다.
TERM_IDENTITY_GUARD = """[비공개] 비인물 용어 번역에서 작품 지식을 표기 관례까지만 쓰게 하는 가드. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 문단 규칙 — 설명이 한 덩어리로 길어 읽기 어렵다는 검수 피드백의 처방. 문장마다 줄을 바꾸면
# 어색하고(검수 의견), 짧은 글까지 나누면 빈 문단이 생기므로 길이 조건을 둔다. 문단 구분은 원어
# 산출에서 정해지고 번역이 그대로 옮긴다(localize의 문단 수 검증). 회차 경계에서 코드가 나누는
# 누적 서술(fold `_join_prose`)과 같은 표기(빈 줄 하나)를 쓴다.
PARAGRAPH_RULE = """[비공개] 긴 본문의 문단 나누기 규칙. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# 그라운딩 가드(요약 — 모델 사전지식 근거 금지). 입력 delta 밖 사실·모델 기억 주입 금지.
GROUNDING_GUARD = """[비공개] 입력 delta에만 근거하게 하는 그라운딩 가드. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


@dataclass(frozen=True)
class Prompt:
    """중앙 버전드 프롬프트 자산 — 버전은 콘텐츠 해시(수동 상수 금지)."""

    name: str
    system: str
    user_template: str

    @property
    def version(self) -> str:
        """콘텐츠 해시(system + user_template). 편집 시 자동 변경 → 회귀 재실행 트리거."""
        return input_hash([self.name, self.system, self.user_template])

    def render(self, **fields: str) -> str:
        """user 메시지 렌더(무상태 단발 — system은 별도 전달)."""
        return self.user_template.format(**fields)


# ── 생성(요약·recap) — 근거 인용 없는 호출이라 CoT 미적용 ──
# 길이 상한 가드(시즌 요약). **값은 렌더 시 주입**(🔴 config)이라 문면만 여기 고정한다:
# 상한을 상수로 박으면 운영 재튜닝이 프롬프트 편집이 되고, 프롬프트 해시가 값 변경마다 흔들려
# 무관한 Eval 회귀가 돈다. 결정적 강제는 코드가 따로 한다(프롬프트 약속만으로 두지 않는다).
LENGTH_GUARD = """[비공개] 시즌 요약 분량 상한 가드({max_sentences}문장·{max_chars}자 주입). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# 길이 재호출 문면. 첫 콜에는 실리지 않는다(빈 문자열) — 코드가 위반을 재고 그 사유를 그대로 싣는다.
# 같은 프롬프트를 그대로 다시 태우던 종전에는 모델이 자기가 무엇을 어겼는지 모른 채 답해, 재호출이
# 사실상 같은 길이를 다시 냈다(실측: 경계 1 시즌 요약이 매 잡 3콜을 태우고 전부 초과).
LENGTH_RETRY = """[비공개] 분량 위반({violation}) 뒤 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


def length_correction(violation: str) -> str:
    """재호출 블록(첫 콜은 빈 문자열) — 프롬프트 문면과 코드 판정을 한 값으로 잇는다."""
    return f"\n\n[재작성]\n{LENGTH_RETRY.format(violation=violation)}" if violation else ""


# 압축 카드의 출력 언어 규칙 — 시스템 문면 첫머리에 싣는다.
CARD_LANGUAGE_RULE = """[비공개] 압축 카드 출력 언어 규칙. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 카드에 한글이 섞였을 때의 재호출 문면 — 코드 판정(`summary.compact_block`)이 위반 카드를 짚어 준다.
LANGUAGE_RETRY = """[비공개] 카드 언어 위반({violation}) 뒤 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


# 카드 형태(빈 제목·설명, 빠진 칸)가 어긋났을 때의 재호출 문면 — 코드 판정이 무엇이 어긋났는지 짚어 준다.
SHAPE_RETRY = """[비공개] 카드 형태 위반({violation}) 뒤 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


def shape_correction(violation: str) -> str:
    """형태 재호출 블록(위반이 없으면 빈 문자열) — 길이 재호출과 같은 [재작성] 채널."""
    return f"\n\n[재작성]\n{SHAPE_RETRY.format(violation=violation)}" if violation else ""


def language_correction(violation: str) -> str:
    """언어 재호출 블록(위반이 없으면 빈 문자열) — 길이 재호출과 같은 [재작성] 채널."""
    return f"\n\n[재작성]\n{LANGUAGE_RETRY.format(violation=violation)}" if violation else ""

# 요약 3종은 산문 채널이었다 — 모델이 낸 문자열 전부가 곧 게시 본문이라, 편집 라벨·숙고가 본문에
# 섞여도 걸러지는 자리가 없었다(실측 2건). 이제 (reasoning, text) 구조화 채널을 타고 소비자는
# text만 읽는다. user 템플릿 끝의 산출 표지("[갱신된 요약]" 류)도 함께 걷어낸다: 구조화 채널에서는
# 스키마 필드가 「여기에 쓰라」는 표지라 표지가 이중이고, 실측 유출 1건이 정확히 그 표지 문자열이
# 본문 선두에 복사된 형태였다.
SUMMARY_ROLLING = Prompt(
    name="summary_rolling",
    system="""[비공개] 직전 시즌 요약에 이번 회차 delta를 이어 붙여 갱신하는 편집자 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 롤링 요약 user 메시지 틀(치환 키 {previous}·{episode_delta}·{max_sentences}·{max_chars}·{correction}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

SUMMARY_REINTEGRATE = Prompt(
    name="summary_reintegrate",
    system="""[비공개] 시즌 유닛의 회차 delta 전체를 요약 하나로 재통합하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 재통합 user 메시지 틀(치환 키 {delta_list}·{max_sentences}·{max_chars}·{correction}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

SUMMARY_COMPACT = Prompt(
    name="summary_compact",
    system="""[비공개] 선택된 delta를 뷰 하나로 압축(recap)하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 압축 user 메시지 틀(치환 키 {delta_list}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

# 블록요약 압축 카드 — 산출이 문단이 아니라 **카드 배열**이다(뷰 항목 배열을 대체한다).
# 그룹은 코드가 시간순으로 나눠 넘긴다: 카드의 회차 좌표를 코드가 찍기 위한 전제(회차 좌표는 코드
# 스탬프)이며, 모델은
# 그룹을 재배열·병합·분할하지 않는다. 카드마다 자기 그룹 번호를 되짚게 하는 것은 그 약속을 코드가
# 검증·재정렬할 수 있게 하기 위해서다 — 순서가 뒤바뀐 산출은 개수 검증만으로는 걸러지지 않는다.
#
# **블록 성격을 함께 싣는다**: 블록 무관 편집자로 두면 설정 항목이 사건 서사로 매끄럽게 다듬어져
# 나온다(실측 — 세계관 메모 압축 카드가 전부 사건 서사가 됐다). 성격 문면은 블록 의미 카탈로그
# 하나가 정본이고 렌더 시 주입된다(호출 지점 복사·변형 금지).
SUMMARY_COMPACT_CARDS = Prompt(
    name="summary_compact_cards",
    system="""[비공개] 항목 그룹을 카드 배열로 압축하는 편집자 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 압축 카드 user 메시지 틀(치환 키 {block_brief}·{grouping_rule}·{group_list}·{card_length_rule}·{correction}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

# 그룹 축 문면 — 코드가 나눈 근거를 모델에 밝힌다(축이 다르면 압축의 성격도 다르다).
# 값이 아니라 문면이라 여기 고정한다(카탈로그 복사·변형 금지와 같은 규율).
GROUPING_EPISODE_RULE = """[비공개] 시간순 그룹 축 설명 문면. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
GROUPING_TOPIC_RULE = """[비공개] 주제별 그룹 축 설명 문면. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# 카드 길이 가드 — 시즌 요약 LENGTH_GUARD와 같은 규율: **값은 렌더 시 주입**(🔴 config)이고 문면만
# 여기 고정한다(값을 상수로 박으면 운영 재튜닝이 프롬프트 해시를 흔든다). 결정적 강제는 코드가
# 따로 한다(`summary.compact_block`의 길이 게이트 — 프롬프트 약속만으로 두지 않는다).
CARD_LENGTH_GUARD = """[비공개] 카드 설명 길이 상한 가드({max_chars}자 주입). 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# ── 검증/심판·음차 — 정체-금지 가드 ──
GLOSSARY_JUDGE = Prompt(
    name="glossary_judge",
    system="""[비공개] 영문 인물 이름의 한국어 표기를 후보에서 음성적으로 고르는 심판 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 표기 심판 user 메시지 틀(치환 키 {surface_en}·{shortlist}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

# 음차·용어 번역은 산출이 한 낱말이라 「본문 오염」과 무관해 보이지만, 실측 유출 2건 중 하나가
# 정확히 **짧은 제목 하나를 옮기며 후보를 나열하고 택1을 선언한** 형태였다. 게다가 이 두 채널의
# 산출은 글로서리 표기가 되어 뷰 프로즈 전량에 정본 치환으로 되박히므로, 오염 1건의 반경이 문자열
# 하나가 아니라 그 표기를 쓰는 모든 뷰다. 그래서 같은 규율을 건다.
GLOSSARY_TRANSLITERATE = Prompt(
    name="glossary_transliterate",
    system="""[비공개] 영문 고유명사를 한국어로 음차하는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 음차 user 메시지 틀(치환 키 {surface_en}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

# 낱말 하나만 주던 자리다. 「Marine」만 놓고 보면 해군도 해병도 맞는 번역이라, 같은 작품 같은 코퍼스인데
# 실행마다 답이 갈렸다(실측: 11차 해군 → 12차 해병). 그 흔들림은 뷰 프로즈 전량의 표기를 바꾸고,
# 심판이 「확정 표기 위반」으로 잡으면 수리가 못 고쳐 정체로 끝난다(실측 9건).
#
# 그래서 판단 재료를 준다 — 넷이다: ⓐ **작품**(공식 한국어 표기 관례에 붙기 위한 축. 용례만으로는
# 「해군」과 「해병대」가 안 갈린다) ⓑ 그 용어가 실제로 쓰인 문장(코퍼스 실증) ⓒ 그 용어를 품은
# **이미 확정된 표기**(같은 글로서리 안에서 단독 용어와 복합어가 어긋나던 축 — 실측: `Marine`은
# 「해병」인데 `Shells Town Marine Base`는 「셸즈 타운 해군 기지」였다) ⓓ 이 용어가 **어절 경계로
# 통째로 품은 인물의 확정 표기**(역방향 포함 — ⓒ는 「이 용어를 품은 더 긴 표기」라, 「Ryomen
# Sukuna Incarnation」을 옮길 때 정작 인물 행 「Ryomen Sukuna → 료멘 스쿠나」가 걸러졌고 사후
# 강제는 비울 수만 있어 표기가 확보되지 않았다. 용어가 이미 드러낸 이름만 싣는다 — 전량 주입은
# 별칭 용어 콜에 본명을 건네는 정체 유출구가 된다. 별칭 콜에는 아무것도 싣지 않는다).
#
# 작품을 주는 것은 음차·심판 채널과 **다른 판단**이다. 저쪽은 산출이 인물 표기라 작품을 알면 가면 뒤
# 본명이 새는 직통로가 열리지만, 이쪽은 비인물 용어이고 작품 지식이 닿아도 되는 범위를
# `TERM_IDENTITY_GUARD`가 표기까지로 좁힌다.
GLOSSARY_TRANSLATE_TERM = Prompt(
    name="glossary_translate_term",
    system="""[비공개] 비인물 고유명사를 한국어로 옮기는 용어 번역 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    user_template="""[비공개] 용어 번역 user 메시지 틀(치환 키 {work}·{surface_en}·{usages}·{related}·{names}). 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)

# ── 곡 해설 ko↔en 번역 — 사람이 쓴 1본을 반대 언어로 옮긴다 ──
# 요약·recap과 달리 원문이 모델 산출이 아니라 **사람이 쓴 문장**이다. 그래서 가드의 방향도 다르다:
# 지어내지 말라(그라운딩)가 아니라 **더하거나 빼지 말라**(원문 보존)가 요구다 — 어드민이 검수한 한
# 문장이 언어를 건너며 길어지거나 짧아지면 두 언어 표면이 서로 다른 말을 하게 된다.
# **요약 산출을 바꾸는 프롬프트만** 이 묶음에 든다 — 요약 서브스테이지의 완결도 축
# (`process/node._summary_input_hash`)이 이 버전들을 성분으로 담으므로, 여기 든 프롬프트를 한 줄
# 고치면 그 작품 요약이 통째로 재실행된다.
#
# 글로서리 3종은 여기 없다: 요약은 **원어(영어)로 생성**되고 글로서리 표기는 물질화 localize·gate②가
# 나중에 치환한다 — 표기 문면이 요약 본문을 바꿀 경로가 없다. 종전에는 레지스트리 전량을 담아서
# 용어 번역 프롬프트 한 줄 편집이 전 작품 요약 재실행을 불렀다(문면이 경고하던 바로 그 사고).
SUMMARY_PROMPTS: dict[str, Prompt] = {
    p.name: p
    for p in (SUMMARY_ROLLING, SUMMARY_REINTEGRATE, SUMMARY_COMPACT, SUMMARY_COMPACT_CARDS)
}

GLOSSARY_PROMPTS: dict[str, Prompt] = {
    p.name: p for p in (GLOSSARY_JUDGE, GLOSSARY_TRANSLITERATE, GLOSSARY_TRANSLATE_TERM)
}

PROMPTS: dict[str, Prompt] = {**SUMMARY_PROMPTS, **GLOSSARY_PROMPTS}
