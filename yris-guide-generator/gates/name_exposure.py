"""이름 노출 정책 union — 중앙 단일 소스 구현 + 이름 마스킹 매처 **정본**.

스캐폴드 골격 `gates.policy.NameExposurePolicy`(자리 확보)를 이 슬라이스의
`name_exposure_policy` 데이터로 채운다(규율 — gates/ 중앙 union 자리를 process가 채움, 별도 어휘
목록 신설 금지). **가이드 gate①·요약·recap·챗봇 출력·하네스 안전판정이 전부 이 union을 공유**
(이름 우주 중앙화 — 게이팅 회귀 직결). process는 이 union의 **데이터 생성**과 **읽기 표면**을 소유하되,
gate①·②
검사 **실행**은(materialize) 소관이다(process는 gate② 데이터 제공만).

마스킹 판정: 이름은 `reveal_start`가 None(sentinel)이거나 `reveal_start > N`이면 회차 N에서 마스킹.
요약·recap 생성 게이트의 누출 검사가 이 판정으로 프로즈 내 미래 이름을 잡는다.

**이름 마스킹 매처 정본(마커 #7 단일화 완료)**: 접힘-인식 검출(`contains_surface`·`prose_leaks`)과
치환(`mask_text`)이 **한 매처**(`_match_spans`)를 공유한다 — 전에 materialize(`name_matching`)에 있던
쌍둥이 구현은 이 모듈로 이관하고 materialize는 위임한다. 정규화
없는 exact `in`은 매크론·NFC/NFD 표기 변형을 놓쳐 under-block(게이팅 회귀 금지)이라 금지 — 접힘 span 맵으로
원문
span을 되짚어 결정적으로 대체한다. 접힘은 NFKD 후 **NFC 재조합**(한글 음절 자모 분해 과차단 방지) +
결합문자·**zero-width(Cf) 제거**('His\u200btoria' 우회 차단).

**두 축의 분리자 반경(A-1b·A-1c)**: 한 매처가 `strict` 인자 하나로 갈린다 — 검출은 넓게, 치환은
좁게. 실패 방향이 다르기 때문이다: 검출 과매칭은 "요약 폐기 → 원문 뷰 폴백"(fail-safe)이지만 **치환
과매칭은 사용자에게 게시되는 텍스트 훼손**이다. 그래서 치환은 문단 교차·긴 공백 런·마크 낀 경계를
**접힘 문자열 위에서** 가로지르지 않는다 — 코어 사이 인라인 마크 1개 · CJK 토큰 사이 스페이스 1칸 ·
라틴 토큰 사이 공백류 런 2단위(그중 줄바꿈 1개)까지이고, 그 위에 **span 전체 공백류 예산**(줄바꿈
총 1개 — `_within_ws_radius`)이 한 번 더 걸린다. 검출은 통일 전 `_norm`(분리자 전역 제거)의 커버리지를
그대로 유지한다. 발산은 **검출 ⊇ 치환** 한 방향만 허용한다 —
역방향(치환은 잡는데 검출이 놓침)은 C-1이고, 두 축이 같은 토큰·같은 경계를 쓰고 조인 클래스·수량자만
좁아지므로 구조적으로 불가능하다. 발산 지점 목록은 `_STRICT_LATIN_JOIN` 위 주석.

치환 축의 CJK 표면에는 **스크립트별 형태 경계**가 하나 더 선다. 한국어는 비대칭이다
(`_STRICT_KO_LEFT`/`_STRICT_KO_RIGHT`) — 좌측은 한글 음절 직결 금지, 우측은 한글이면 조사·접미
허용 목록 시작만 허용. 어절 **내부**를 갈라 게시 프로즈를 파괴하던 무경계 부분문자열 치환
('가로지르며'→'가[???]르며')을 닫는다. 일본어는 대칭이다(`_STRICT_KANA_LEFT`/`_STRICT_KANA_RIGHT`)
— 카타카나 런 **안**에서 시작하지도 끝나지도 않는다('バージョン'⊃'ジョン'·'ナミダ'⊃'ナミ' 차단).
조사·호칭이 히라가나·한자라 우측 허용 목록이 필요 없다. 세 번째 축 `mask_exact`(전체 일치)는
프로즈 치환 목록에서 제외된 짧은 표면을 구조 필드에서만 가린다.
"""

from __future__ import annotations

import itertools
import re
import unicodedata
from dataclasses import dataclass, field
from functools import lru_cache
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Collection, Iterable, Mapping, Sequence

    from pipeline.process.models import NamePolicyRow

MASK_TOKEN = "[???]"

# ── 검출 축 분리자(넓은 반경) ──────────────────────────────────────────────────────
# 표면 토큰 구분자 — 공백·ASCII 하이픈·**유니코드 대시류**(U+2010~2015 하이픈/피겨/en/em/바 · U+2212
# 마이너스 · U+FF0D 전각 하이픈)·가운뎃점(· ・)·**마침표·아포스트로피**(. ' ’). 'Jean-Pierre'↔
# 'Jean Pierre'↔'Jean–Pierre' 접힘 + CJK 분리자-내성('카·이·도'↔'카이도'). NFKD가 정규화하는
# 대시(전각→ASCII 등)는 접힘이 이미 흡수하고, 남는 대시(en/em/바/마이너스)를 이 클래스가 관용한다.
#
# ⚠️ 마침표·아포스트로피는 **검출 축의 통일 방향 보존**에 필수다: 단일화 전 검출 경로(`_norm`)가
# `[\s·・\-'’.]`를 전역 제거해 '카.이.도'를 누출로 잡았고 치환은 놓쳤다(발산). 이 셋을 빼면 검출이
# 치환 쪽으로 **내려앉아** 마침표 삽입 미래 이름이 요약 게이트를 통과한다(가시적 게이팅 회귀 누출 — 적대
# 검토 confirmed). 부작용인 문장 경계 과매칭('가미. 사람'⊃'미사')은 단일화 전 검출도 갖던 성질이고,
# 실패 방향이 누출이 아니라 과차단이 되도록 하는 규율에 부합한다 — **검출 축에
# 한해서**. 치환 축은 `_STRICT_*`가 따로 좁힌다(A-1b — 게시 텍스트 훼손은 fail-safe가 아니다).
_SEP = r"[\s\-‐-―−－·・.'’]"

# 라틴 **다토큰** 표면의 토큰 분해·조인 축 — 마침표·아포스트로피 제외(양축 공통). 라틴 토큰 경계에서
# 마침표는 분리자가 아니라 **문장 종결**이고('Ken. Taro nodded.' ⊅ 'Ken Taro' — 기준도 양축 False),
# 아포스트로피는 소유격이다. A-1이 이 둘을 _SEP에 넣으며 라틴 토큰 조인에도 전파된 부작용을 되돌린다.
# 단일 토큰 라틴 표면은 이 클래스 무관(경계만 적용).
_LATIN_SEP = r"[\s\-‐-―−－·・]"

# ── 치환 축 분리자(좁은 반경 — A-1b) ───────────────────────────────────────────────
# 치환이 관용하는 것은 "이름 **내부** 표기 변형"뿐이다. 반경 규칙 셋:
#   ① 코어/토큰 사이 인라인 마크는 **최대 1개**(런 상한 — '카…이…도'의 '...'(U+2026 NFKD)는 3개라 탈락,
#      '카·이·도'·'카.이.도'·'카–이–도'·"카'이'도"는 1개라 통과).
#   ② **공백 계열은 CJK 코어 사이에서 전면 제외** — 한글·CJK는 음절 사이에 공백이 없다. 이 축이
#      '의미 사이'⊃'미사'·'자유 리더'⊃'유리'·목록/문단 교차·무제한 삼킴 전부의 원인이었다.
#   ③ 공백은 **표면이 스스로 토큰 경계를 선언한 자리**에서만('Jean Pierre'↔'Jean-Pierre'는 정당한
#      표기 변형 / '사쿠라기 하나미치'처럼 공백 낀 CJK 표면의 자기 표기도 여기). 허용 폭은 두 경로가
#      다르다 — **라틴 토큰 경계는 공백류 런 2단위까지(줄바꿈은 1개까지)**, CJK 토큰 경계는 스페이스
#      1칸까지. 라틴만 넓은 이유는 A-1c 아래 주석 참조(기준 커버리지 복원 범위가 거기까지다).
# ①②③의 합으로 치환은 개행·연속 공백·문장 경계(마침표+공백)를 **접힘 문자열 위에서** 가로지르지
# 않는다. ⚠️ 단, 이 반경은 **접힘 이후**에 적용되므로 접힘이 지워버리는 문자는 규칙을 통과한다 —
# 아래 '남은 구멍 ⓐ' 참조(A-1b 범위 밖 · 적대 검토 confirmed).
_STRICT_MARK = r"[\-‐-―−－·・.'’]"  # CJK 코어 사이 인라인 마크(검출 _SEP에서 공백만 뺀 것)
_STRICT_LATIN_MARK = r"[\-‐-―−－·・]"  # 라틴 토큰 사이 인라인 마크(마침표·아포스트로피 제외)
# 스페이스 **1칸만**. 탭은 뺀다 — 이름은 탭으로 쓰지 않고, 탭은 목록·표의 열 구분자라 관용하면 개행과
# 같은 종류의 접합 훼손('항목\t항목')이 난다(차분 퍼즈 20만건이 잡은 축). NBSP·U+2002~200A·U+3000 등
# 나머지 공백류는 NFKD 접힘이 이미 스페이스로 정규화해 여기 걸린다. 마크 주변 공백은 이 폭 그대로다
# (' - '는 되고 ' \n- '는 안 된다 — 마크가 낀 경계에 줄바꿈까지 얹으면 목록 접합이 열린다).
_HSPACE = r" "

# ── A-1c: 라틴 토큰 경계의 공백류 런 복원 ─────────────────────────────────────────
# A-1b 규칙 ③은 이 경계를 '스페이스 1칸'으로 묶었는데, 그건 **기준(9935950) 치환도 잡던 것을 좁힌
# 유일한 지점**이었다('Jean\nPierre'·'Jean  Pierre' ⊃ 'Jean Pierre'). A-1b는 이 손실을 "검출 축이
# 잡아 요약 폐기 → 원문 폴백으로 받는다"로 정당화했지만 **그 백스톱은 요약/recap 경로에만 있다**:
# `prose_leaks` 소비처는 `pipeline/process/summary.py` 하나뿐이고, 사용자 게시 payload 경로
# (`pipeline/materialize/node.py` → `apply_gate1`/`apply_gate2`)는 mask_text만 호출하며 `passed`에
# 무조건 True를 넣는다. 즉 payload에서 **mask_text가 유일한 통제**이고, 좁힌 만큼이 그대로 미래 이름
# 노출(under-block)이다 — 실패 방향은 과차단이어야 한다는 규율 위반. 로스터 로마자 병기 표면
# ('Sakuragi Hanamichi' 등 `all_surfaces` 산출)이 프로즈에서 줄바꿈으로 갈리면 gate①·② 둘 다
# 통과해 게시된다.
#
# 그래서 라틴 토큰 경계에 한해 공백류 런을 되돌리되 **반경은 짧게 묶는다**: 공백류 **2단위**까지,
# 그중 **줄바꿈은 1개**까지. CRLF는 한 단위로 센다(자막·번역 아티팩트에서 흔하다).
#   허용 집합 = {' ', '  ', '\n', ' \n', '\n '} (+ \r·\r\n 동형)
# 이 상한이 금지 목록을 그대로 지킨다: '\n\n'(문단 교차)·'   '(공백 3)·'\t'는 단위/종류에서 탈락,
# '- Ken\n- Taro'(목록 접합)와 'Ken. Taro'(문장 교차)는 경계에 **마크가 섞여** 공백류 런이 아니라
# 탈락한다 — 규칙 ①(마크 1개)의 공백 폭은 `_HSPACE`(스페이스 1칸) 그대로라 둘이 겹치지 않는다.
#
# ⚠️ CJK 토큰 경계는 **넓히지 않는다**(스페이스 1칸 유지). 기준 CJK 치환은 접힌 표면의 exact find라
# '사쿠라기 하나미치'를 공백 1칸 형태로만 잡았다 — 줄바꿈·연속공백은 기준도 무변경이라 **복원할
# 커버리지가 없다**. 여기서 넓히면 기준 대비 순증 과차단이 되므로 A-1c 범위 밖이다(같은 구조의
# under-block이 CJK 다토큰 표면에는 남는다 — 기준 동작이며 별도 판단 사항).
#
# ⚠️ 조인별 상한만으로는 부족하다: 토큰이 3개 이상인 표면은 **조인마다** 줄바꿈을 써서 여러 줄을 한
# span으로 삼킬 수 있다('Pierre\nPierre\nKen' ⊃ 'Pierre Pierre Ken' — 목록 3항목 접합. 차분 퍼즈
# 25만건이 잡은 축). 그래서 조인 상한과 별개로 **span 전체 예산**을 둔다 — `_within_ws_radius`.
# 이름이 줄바꿈 **하나**를 타고 넘는 것(줄바꿈 워드랩)은 허용, 여러 줄에 흩어진 것은 불허다.
_NL = r"(?:\r\n|[\n\r])"
_STRICT_WS_RUN = r"(?:" + _NL + r" ?| " + _NL + r"|  ?)"
#
# 토큰 사이 조인은 A-1c에서 **라틴과 CJK가 갈렸다** — 아래 두 상수가 그 갈림이다:
#   · CJK(`_STRICT_TOKEN_JOIN`) = "공백1? 마크1 공백1?" 또는 "공백1" 또는 없음. 연속 공백은 마크가
#     사이에 있을 때만 생기고(' - '), 그조차 개행은 못 낀다(규칙 ③의 CJK 폭 = 스페이스 1칸).
#   · 라틴(`_STRICT_LATIN_JOIN`) = 같은 마크 조인 **또는** 공백류 런(`_STRICT_WS_RUN` — 공백 2단위·
#     줄바꿈 1개까지). 마크가 낀 경계의 공백 폭은 `_HSPACE` 그대로라 ' \n- '류 목록 접합은 여전히
#     탈락하고, 조인마다 줄바꿈을 하나씩 쓰는 누적은 span 예산(`_within_ws_radius`)이 떨군다.
# 어느 쪽이든 표면이 스스로 선언한 토큰 경계에서만 쓴다(①의 마크 상한과 독립).
#
# ⚠️ **검출 ⊇ 치환 발산 지점**(전부 "검출 True / 치환 무변경". 역방향 0):
#   · CJK 코어 사이 공백:      '카 이 도'·'카\n이\n도'·'카'+공백×1000+'이' → 검출만
#   · 분리자 런 2개 이상:      '카…이…도'(U+2026→'...')·'가미. 사람'⊃'미사' → 검출만
#   · 라틴 토큰 사이 공백류 3단위 이상·문단 교차·탭: 'Jean   Pierre'·'Jean\n\nPierre'·'Jean\tPierre'
#   · 경계에 마크가 섞인 접합:  '- Ken\n- Taro'·'Ken. Taro' ⊃ 'Ken Taro' → 검출만(전자)
#   · 한글 어절 내부:          '가로지르며'⊃'로지'·'신임'⊃'임'·'지니게'⊃'지니' → 검출만
#   · 카타카나 런 내부:        'バージョン'⊃'ジョン'·'ナミダ'⊃'ナミ'·'ルフィーッ'⊃'ルフィ' → 검출만
#   (A-1c에서 'Jean  Pierre'·'Jean\nPierre'는 이 목록에서 **빠졌다** — 치환이 되찾았다.)
#
# ⚠️ 이 발산이 fail-safe인 곳은 **요약/recap 경로뿐**이다. `prose_leaks`(검출) 소비처는
# `pipeline/process/summary.py` 하나이고, gate①·② payload 경로는 mask_text 단독 통제다(`passed`는
# 무조건 True). 즉 발산을 넓힐수록 **게시 payload의 under-block이 그만큼 커진다** — 발산 목록에
# 항목을 더할 때는 "검출이 받는다"가 그 경로에서 참인지 먼저 확인할 것(A-1c가 이 오해로 생긴 결함).
# 양축에서 함께 좁아진 것(기준 대비 커버리지 손실 아님 — 기준도 False): 라틴 토큰 사이 마침표·
# 아포스트로피('Ken. Taro' ⊅ 'Ken Taro').
#
# ⚠️ **A-1b가 닫지 **못한** 과차단 구멍 2종**(적대 검토 confirmed — 둘 다 이 커밋 범위 밖. 오케스트
# 레이터 판단 필요):
#   ⓐ **zero-width(Cf)가 규칙 ②를 통째로 우회**: 접힘이 Cf를 **삭제**하므로 코어 사이 zero-width는
#      "분리자 0개"가 되어 반경 검사 자체를 못 만난다. '의미<ZWSP>사이'⊃'미사' → '의[???]이의…'로
#      규칙 ②가 막으려던 바로 그 훼손이 재현된다(기준 9935950은 무변경 — Cf 미제거라 find 실패).
#      유입은 e0154e3(Cf 제거 도입)이고 A-1b의 분리자 축과 독립이다. 닫으려면 "치환 축 CJK 경로는
#      span 안의 Cf를 거부"가 최소 수술이며, 그 대가로 '카<ZWSP>이<ZWSP>도' 치환 마스킹을 잃는다
#      (= 기준 동작으로 복귀 — 기준도 이 둘 다 무변경이었다. 검출은 계속 잡으므로 fail-safe).
#      라틴 경로('His<ZWSP>toria')는 토큰 리터럴 매칭이라 그 수술에 영향받지 않는다.
#   ⓑ **마크 1개 관용의 원리적 대가**: '.'·'’'는 유지 필수 목록('카.이.도'·"카'이'도")이 요구하는데,
#      2음절 CJK 표면에는 조인이 하나뿐이라 '이름 내부 마크'와 '프로즈 구두점'을 국소적으로 구별할
#      방법이 없다. 그래서 '‘나미’와'⊃'미와'·'가미.사람'⊃'미사'가 치환된다(둘 다 기준은 무변경).
#      한국어 프로즈의 닫는 따옴표(’)는 현실 빈도가 낮지 않다. 마크 집합에서 '.'·'’'를 빼는 것과
#      유지 필수 목록은 **동시에 만족 불가**다 — 어느 쪽을 접을지는 정책 결정이다.
_STRICT_LATIN_JOIN = (
    r"(?:" + _HSPACE + r"?" + _STRICT_LATIN_MARK + _HSPACE + r"?|" + _STRICT_WS_RUN + r")?"
)
_STRICT_TOKEN_JOIN = r"(?:" + _HSPACE + r"?" + _STRICT_MARK + _HSPACE + r"?|" + _HSPACE + r")?"
_STRICT_CORE_JOIN = _STRICT_MARK + r"?"

# ── 라틴 다토큰 표면의 병렬 구문 — 공유 머리어 ──────────────────────────────────
# 영어는 머리어가 같은 이름을 나란히 부를 때 머리어를 **한 번만** 쓴다: 'the Armored and Colossal
# Titans'·'the Colossal, Armored, and Female Titans'·'Eren and Zeke Jaeger'. 이 형태에는 정확 표면
# ('Armored Titan')이 연속으로 없어 토큰 조인 패턴이 비껴가고, 그 문장은 gate①을 그대로 통과한다
# (프로드 실측: 진격의 거인 번역 콜 2,616건 중 「갑옷 거인」이 산출된 12건의 11건이 이 한 형태였다 —
# 원문에 정확 표면이 든 콜은 0건이라 정확 표면 치환 자체는 건전했다). 번역기는 병렬 구문을 각 이름의
# 온전한 표기로 풀어 옮기므로 번역 뷰에서는 이름이 통째로 산다.
#
# 그래서 표면의 **앞 토큰(머리어를 뺀 부분)**이 곧바로 병렬 접속(쉼표·and·or·&)에 이어지고, 그 뒤
# 세 낱말 안에 머리어(복수·소유격 허용)가 오면 앞 토큰을 그 이름의 등장으로 센다. 치환 span은 앞
# 토큰뿐이다 — '[???] and Colossal Titans'로 다른 이름의 표기는 보존된다. 검출 축은 간격에 공백류
# 런을 허용하고 치환 축은 스페이스 1칸만 허용해 **치환 ⊆ 검출**을 그대로 지킨다.
#
# 오폭 반경은 앞 토큰이 병렬 접속에 **직결**될 때뿐이다('armored vehicles and the titans'는 앞
# 토큰 뒤에 다른 낱말이 있어 탈락). 정책 표면은 이름이라 앞 토큰이 보통명사인 경우가 드물고,
# 걸리더라도 실패 방향은 과차단(앞 낱말 하나가 가려짐)이지 노출이 아니다.
_COORD_WORD_BUDGET = 3
# 간격 패턴 자체는 라틴 경계 문자 클래스(`_LATIN`) 뒤에서 조립한다(아래).

_WS_RUN_RE = re.compile(r"\s+")


def _within_ws_radius(folded_span: str) -> bool:
    """치환 span **전체**의 공백류 예산 — 런 2단위 이하·탭류 0·줄바꿈 총 1개 이하(A-1c).

    조인별 상한(`_STRICT_WS_RUN`)이 못 막는 "조인마다 한 줄씩" 누적을 span 단위에서 묶는다.
    접힘 문자열 기준으로 센다(패턴이 실제로 매칭한 축) — NBSP·U+3000 등은 접힘이 이미 스페이스로
    정규화했고 줄바꿈·탭은 접힘이 보존하므로, 원문 span의 공백류 성질과 어긋나지 않는다.

    ⚠️ 이 검사는 **걸러내기 전용**이다 — 탈락한 매치는 `_match_spans`의 스캔 위치를 소비하지 않는다
    (A-1d: `search(pos)` 루프가 `pos = m.start + 1`로 되돌린다). 여기서 False를 주는 것이 곧
    "그 구간에 적법 등장이 없다"는 뜻은 아니기 때문이다.
    """
    breaks = 0
    for run in _WS_RUN_RE.findall(folded_span):
        unit = run.replace("\r\n", "\n")  # CRLF는 줄바꿈 1단위
        if len(unit) > 2 or any(ch in unit for ch in "\t\v\f"):
            return False
        breaks += unit.count("\n") + unit.count("\r")
    return breaks <= 1


# 라틴 경계 파괴 문자 = ASCII 영숫자·밑줄 + NFKD로 분해 안 되는 비ASCII 라틴 글자(ß æ ø ł þ ð œ ı 등 —
# 접힘 후에도 잔존). 한글·CJK·가나는 이 클래스 밖이라 조사 접합('Historia가')은 매칭하되, 라틴 단어
# 내부/확장 부분매칭('his' in 'history', 'Rei' in 'reißen', 'ken' in 'token_ken')은 차단한다 — `\w`가
# 한글을 포함해 라틴↔한글에 경계가 안 서는 파이썬 `\b`를 대체.
_LATIN = r"A-Za-z0-9_À-ɏḀ-ỿ"

# 병렬 구문 공유 머리어의 간격(위 `_COORD_WORD_BUDGET` 주석) — 검출은 공백류 런, 치환은 스페이스 1칸.
# 간격 안 **마지막 낱말**(머리어 바로 앞)을 `pre` 그룹으로 잡는다 — 이름 대소문자 검사(`_cased_ok`)가
# 「병렬로 놓인 것이 다른 이름의 앞 토큰인가」를 그 낱말의 첫 글자로 본다. 매칭 범위는 종전과 같다.
_COORD_GAP = (
    r"(?:\s*,\s*|\s+(?:and|or|&)\s+)(?:(?:[" + _LATIN + r"]+\s+){0,"
    + str(_COORD_WORD_BUDGET - 1) + r"}?(?P<pre>[" + _LATIN + r"]+)\s+)??"
)
_STRICT_COORD_GAP = (
    r"(?:, ?| (?:and|or|&) )(?:(?:[" + _LATIN + r"]+ ){0,"
    + str(_COORD_WORD_BUDGET - 1) + r"}?(?P<pre>[" + _LATIN + r"]+) )??"
)

# ── 치환 축 한국어 형태 경계 ────────────────────────────────────────────────
# CJK 표면의 치환 축은 여기까지 **경계가 전무**했다(`return re.compile(body)` — 순수 부분문자열).
# 그 대가는 실검수에서 실측됐다: ko 뷰 프로즈가 어절 **내부**에서 갈려 나갔다 —
# '가로지르며'⊃'로지' → '가[???]르며' · '신임'⊃'임' → '신[???]' · '속임수'⊃'임' · '지니게'⊃'지니'.
# 라틴 표면은 `_LATIN` 경계가 이미 같은 종류의 파손('his' in 'history')을 막고 있었고, CJK만 무방비였다.
#
# 한국어는 교착어라 라틴식 양측 경계를 그대로 쓸 수 없다 — 이름 뒤에 조사가 **붙어서** 온다
# ('카이도의'·'나미가'). 그래서 경계를 비대칭으로 둔다:
#   · **좌경계 = 한글 음절 전면 금지.** 이름 앞에 한글이 직결되는 형태는 한국어에 없다(어절 시작이
#     아니면 이름이 아니다). 실측 오폭 3건('가'로지·'신'임·'속'임)이 이 한 줄에서 전부 떨어진다.
#   · **우경계 = 한글이면 조사·접미 허용 목록으로 시작할 때만.** 전면 금지는 '카이도의'류 정상 마스킹
#     까지 죽여 누출 방향이 되므로 기각됐다(대안 기각). '지니게'의 '게'는 목록 밖이라 탈락한다.
# 비한글 우측(공백·구두점·라틴·문장 끝)은 무조건 통과 — 경계가 이미 서 있다.
#
# ⚠️ **검출 축(strict=False)에는 걸지 않는다** — 모듈 불변식 「검출 ⊇ 치환」이 그 방향을 요구한다.
# 이 경계는 치환을 좁히므로 발산 목록에 CJK 어절 내부 매칭이 추가된다(검출만 True). 요약/recap
# 경로에서는 fail-safe지만 gate①·② payload 경로에서는 좁힌 만큼이 곧 under-block이다(A-1c 주석) —
# 그 저울질은 확정 시 명시적으로 했다: 어절 내부에서 시작하는 CJK 이름 등장은 한국어에 존재하지
# 않으므로 좌경계의 under-block 대가는 0에 가깝고, 우경계는 조사 목록만큼만 좁다.
#
# ⚠️ 이 경계는 **어절 단독 오폭을 못 막는다**('보물 원피스를'류 · 실측 '지니'·'로지'가 어절 단독으로
# 등장하는 경우). 그 축은 표면 **적격**의 문제이고(2음절 이하 CJK 표면의 프로즈 치환 제외 —
# `pipeline/materialize/gates.py`)이 담당한다. 두 층은 병행이 전제다.
# 한글 = 음절(U+AC00~D7A3) + 자모 3블록(U+1100~11FF 초성/중성/종성 · U+3130~318F 호환 · U+A960~A97F·
# U+D7B0~D7FF 확장). 접힘이 NFC 재조합하므로 실제로는 음절만 만나지만, 재조합되지 않은 잔여 자모가
# 경계 검사를 우회하면 '가[???]르며'가 되살아나므로 자모까지 경계 문자로 센다.
_HANGUL = r"가-힣ᄀ-ᇿ㄰-㆏ꥠ-꥿ힰ-퟿"

# 우경계 허용 목록 = 조사·접미의 **첫 음절**(닫힌 문법 집합 — 어휘 사전이 아니라 매처 경계 정의라
# 「별도 어휘 목록 신설 금지」비저촉. 사용자 확정).
# "로 **시작**할 때만"이 결정 문면이라 접두 하나가 그 계열 전체를 덮는다 —
# '이' ⊃ 이다/이라고/이랑/이나/이든 · '에' ⊃ 에서/에게/에게서 · '로' ⊃ 로서/로써 · '만' ⊃ 만큼 ·
# '부' 계열은 '부터'만 실재하므로 2음절로 둔다. 그래서 목록은 **접두 최소 집합**이고, 여기 없는
# 2음절 항목은 그 첫 음절이 목록에 없는 것들뿐이다.
#
# ⚠️ **목록은 넉넉한 쪽이 안전하다**: 여기 실린 음절은 "마스킹을 **허용**"하므로 추가의 대가는
# 과차단이고, 누락의 대가는 **미래 이름 노출**(gate 경로는 mask_text 단독 통제)이다. 그래서
# 조사에서 멈추지 않고 **파생·호칭 접미의 첫 음절까지** 싣는다 — '카이도답게'·'카이도스러운'·
# '카이도적'·'카이도네'가 목록 밖이면 이름이 그대로 게시된다. 반대로 실측 오폭이 요구하는 배제는
# '지니게'의 '게' 하나뿐이고, 그 계열(1~2음절 표면의 어절 단독 오폭)은 표면 적격 판정이
# 먼저 떨군다. 즉 이 목록의 정확한 크기는 과차단 미세조정이지 안전 축이 아니다.
_KO_PARTICLE_PREFIXES: tuple[str, ...] = (
    # 격조사·보조사(1음절 — 뒤따르는 활용은 접두 매칭이 덮는다)
    "의", "은", "는", "이", "가", "을", "를", "에", "와", "과", "도", "만", "나",
    "로", "라", "야", "요", "께", "랑", "든", "네",
    # 2음절 이상(첫 음절이 위 목록에 없는 것만)
    "으로", "처럼", "보다", "부터", "까지", "조차", "마저", "마냥", "밖에", "커녕",
    "대로", "한테", "쯤",
    # 복수·호칭 접미
    "들", "씨", "님", "군", "양", "뿐", "짱",
    # 파생 접미(이름에 직결되는 형태 — 누락 시 그대로 노출된다)
    "답", "스", "적", "식", "풍", "류", "측", "하",
)

_STRICT_KO_LEFT = r"(?<![" + _HANGUL + r"])"
_STRICT_KO_RIGHT = (
    r"(?:(?![" + _HANGUL + r"])|(?=" + "|".join(re.escape(p) for p in _KO_PARTICLE_PREFIXES) + r"))"
)

# ── 치환 축 가나 경계 ──────────────────────────────────────────────────────
# 위 형태 경계는 한글에만 서므로 가나 표면은 여기까지 무경계 부분문자열이었다. 대가는 실행에서
# 실측됐다: 자막 파일 머리 안내 줄 「バージョン情報」의 バージョン 안에서 등장인물 표기 ジョン이
# 잡혀 그 이름이 1화에 공개된 것으로 기록됐고, 같은 문장의 마스킹은 「バー[???]情報」로 본문을
# 갈랐다. 접힘이 탁점을 떨구므로 실제 대조는 'ハーション' ⊃ 'ション'이고, 왼쪽에 붙은 것은 장음부호다.
#
# 그래서 카타카나 런 경계를 세운다 — 매치 직전이나 직후가 카타카나면 탈락. 한국어와 달리 **우측
# 허용 목록이 필요 없다**: 일본어의 조사·호칭은 히라가나거나 한자라(「ナミの地図」·「ゾロは剣士だ」)
# 이 클래스 밖이고, 카타카나가 바로 뒤에 붙는다는 것은 단어가 아직 안 끝났다는 뜻이다(「ナミダ」·
# 「モーション」). 그래서 규칙이 좌우 대칭으로 선다.
#
# 클래스에서 **가운뎃점(U+30FB)은 뺀다** — 매처가 이미 토큰 분리자로 다루는 문자라 경계로 세면
# 「ロロノア･ゾロ」에서 ゾロ만 가리는 정상 마스킹이 죽는다. 장음부호(ー)·반복부호(ヽヾ)는 런의
# 일부이므로 넣는다(실측 오탐이 바로 그 장음부호 뒤에서 났다).
#
# ⚠️ **히라가나에는 세우지 않는다** — 조사가 히라가나라 좌우 어느 쪽으로도 경계가 서지 않는다.
# 히라가나 표기(로스터의 「くいな」류)는 무경계로 남고, 그 축은 짧은 표면의 프로즈 치환 제외 판정이
# 담당한다(두 층 병행이 전제인 것은 한국어 경계와 같다).
#
# ⚠️ 잃는 것은 장음으로 늘여 부르는 호명이다(「ルフィーッ」의 ルフィ). 자막 스캔 축에서 실패 방향이
# 과차단이고(못 잡으면 이름이 더 오래 가려질 뿐이며 이 스캔은 모델 산출을 더하는 축이라 모델이
# 여전히 잡는다), 반대로 장음부호를 예외로 허용하면 「モーター」류 외래어에서 이름이 접두사로 걸려
# **아직 안 밝혀진 이름이 열린다** — 지금 닫는 사고와 같은 종류라 예외를 두지 않는다(사용자 확정).
_KATAKANA = r"ァ-ヺー-ヿㇰ-ㇿ"

_STRICT_KANA_LEFT = r"(?<![" + _KATAKANA + r"])"
_STRICT_KANA_RIGHT = r"(?![" + _KATAKANA + r"])"


def _fold(text: str) -> str:
    """유니코드 발음기호 접힘 + 소문자 — 'Rentarō'→'rentaro'(EN-base 요약은 매크론을 상시 떨굼).

    `_fold_with_map`의 문자열 산출과 **동일**(맵 없이) — 두 매칭 경로(표면·텍스트)가 같은 접힘을 공유해
    발음기호·표기 변형에서 누출을 놓치는 false negative(under-block)를 막는다.
    """
    return _fold_with_map(text)[0]


def _fold_with_map(text: str) -> tuple[str, list[tuple[int, int]]]:
    """접힌 문자열 + 원문 span 맵(folded[i] → 원문 (start, end) span). 마스킹 span 되짚기용.

    NFKD 분해로 발음기호를 떨구되(매크론 'ō'→'o' 등) **한글 음절은 자모로 분해된 채 두지 않고 NFC로
    재조합**한다 — 조합형 음절을 자모(U+1100 블록)로 두면 '미사'(ㅁㅣㅅㅏ)가 '미산에'(ㅁㅣㅅㅏㄴㅔ)의
    부분문자열이 되는 과차단(over-block)이 난다. **결합문자(NFD 악센트)와 zero-width(Cf: ZWSP·ZWNJ·
    ZWJ·BOM·word-joiner·soft-hyphen 등)는 접힘에서 제거**한다 — 후자는 'His\u200btoria'류 우회를 막는다.
    분해·재조합·제거로 접힌 인덱스≠원문 인덱스라, 재조합 문자마다 원문 (start,end) span을 실어 결정적
    치환한다. **NFD-CJK**(macOS 파일계 — 한 음절이 여러 원문 코드포인트)도 재조합이 관통하도록 span
    end는 소비한 마지막 조각의 원문 인덱스+1이다.
    """
    # 1) 원문 문자별 NFKD 분해 + 결합문자·zero-width 제거 + 소문자 — 잔존 조각마다 원문 인덱스 기록.
    pieces: list[str] = []
    piece_origin: list[int] = []
    for oi, ch in enumerate(text):
        for dch in unicodedata.normalize("NFKD", ch):
            if unicodedata.combining(dch) or unicodedata.category(dch) == "Cf":
                continue  # 결합 악센트·zero-width 포맷문자는 접힘에서 탈락(원문 인덱스는 '구멍'으로 남음).
            pieces.append(dch.lower())
            piece_origin.append(oi)
    # 2) 조각열을 NFC로 재조합 — 재조합 문자마다 자기가 소비한 조각들의 원문 span(min..max+1)을 실음.
    folded = unicodedata.normalize("NFC", "".join(pieces))
    spans: list[tuple[int, int]] = []
    j = 0
    for fch in folded:
        recomposed = [c for c in unicodedata.normalize("NFKD", fch) if not unicodedata.combining(c)]
        consume = max(1, len(recomposed))
        last = min(j + consume - 1, len(piece_origin) - 1)  # 정합 불변식 하 last==j+consume-1(방어적 클램프).
        spans.append((piece_origin[j], piece_origin[last] + 1))
        j = last + 1
    # 탈락 문자(NFD 악센트·zero-width)는 pieces에 안 실려 원문 인덱스에 '구멍'으로 남는다 — 앞 베이스
    # 문자의 span end를 다음 folded 문자 시작(마지막이면 텍스트 끝)까지 늘려 그 구멍을 마스킹 span에
    # 포함시킨다. 구멍은 탈락 문자뿐이라(잔존 조각은 전부 pieces에 실림) 인접 실문자는 안 먹는다 →
    # 마스킹 후 고아 악센트·잔류 zero-width 0('José' NFD → '[???]', 'His​toria' → '[???]').
    for i in range(len(spans)):
        next_start = spans[i + 1][0] if i + 1 < len(spans) else len(text)
        if spans[i][1] < next_start:
            spans[i] = (spans[i][0], next_start)
    return folded, spans


_SEP_RE = re.compile(_SEP)


def surface_match_core(surface: str) -> tuple[str, str]:
    """표면의 **매칭 좌표** — (접힘 문자열, 분리자 제거 코어). 표면 적격 판정이 이 좌표를 공유한다.

    `_surface_pattern`이 표면을 다루는 방식이 그대로다: 먼저 `_fold`(NFKD → 결합·Cf 제거 → NFC 재조합
    → 소문자)하고, 라틴/CJK 경로를 `folded.isascii`로 가른 뒤 `_SEP`로 토큰을 쪼개 다시 잇는다.
    즉 매처가 실제로 세는 이름 문자는 `core`이고 경로를 가르는 것은 `folded`다.

    ⚠️ 표면 **적격**을 다른 좌표(원표면 NFC 길이 등)에서 판정하면 접힘·토큰화가 지우는 문자 하나로
    판정이 뒤집힌다 — 적격은 '지니.'을 3자로 세어 프로즈 축에 남기는데 매처는 접힘 후 정확히 '지니'로
    잡아 어절을 가른다(무력화). 반대 부호도 같은 뿌리다: 전각 라틴('Ａｃ')·발음기호 로마자
    ('Yū')는 원표면이 비ASCII라 CJK로 세어지지만 매처는 접힘이 ASCII라 라틴 경로로 태운다. 그래서
    셈 단위·경로 분기를 이 함수 한 곳에서 낸다 — 소비처는 `pipeline/materialize/gates.py`
    `_is_short_cjk`(프로즈 치환 제외 판별식).
    """
    folded = _fold(surface.strip())
    return folded, _SEP_RE.sub("", folded)


# `_surface_pattern` 메모이제이션 상한. 표면 축 = 로스터 26~130명 × 다표면(KO display + 로마자 병기)
# + glossary 합집합이라 1천 단위가 현실 규모고, 검출·치환 두 축이 각자 패턴을 가지므로 ×2다.
# 4096이면 한 잡의 표면 우주를 통째로 담고도 남되 무한 성장은 하지 않는다(LRU 축출).
_PATTERN_CACHE_SIZE = 4096


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def _surface_pattern(surface: str, strict: bool) -> re.Pattern[str] | None:
    """표면 → 접힘 텍스트용 정규식. `strict`(치환 축)면 분리자 반경을 좁힌다(A-1b).

    ⚠️ **메모이제이션 필수(A-1b 결함2)**: `_match_spans`가 (텍스트 × 표면)마다 이 함수를 부르는데,
    `re.compile`은 CPython `re._MAXCACHE`(512) 내부 캐시에 의존한다. 표면이 512개를 넘는 순간
    캐시가 전량 미스로 돌아 **호출마다 정규식을 재컴파일**한다 — 표면 500개 6.3µs/표면이 520개에서
    166µs/표면으로 26배 튀는 절벽이 여기서 났다(prose_leaks 600표면 98.8ms → 1.5ms). 반환값은
    불변 `re.Pattern`(또는 None)이라 캐시 공유가 안전하다.

    라틴(ASCII) 표면: 토큰을 `_LATIN_SEP`로 쪼개 다시 이어 'Jean-Pierre'↔'Jean Pierre' 관용,
    `_LATIN` 명시 경계로 'Ken'∉'broken'·'his'∉'history'는 차단하되 후행 소유격 's·조사 접합
    ('Historia가')은 잡는다.
    CJK(비ASCII) 표면: 표면이 스스로 선언한 토큰 경계(`_SEP`)로 쪼갠 뒤, 토큰 **안**의 코어 문자
    사이와 토큰 **사이**에 분리자를 끼워 '카·이·도'↔'카이도'를 잡는다. 검출 축은 여기에 경계를 두지
    않는다(조사 부착 대비 부분문자열). 치환 축만 스크립트별 형태 경계를 더 건다 — 한국어는 비대칭
    (좌측 금지·우측 조사 허용 목록), 일본어는 대칭(카타카나 런 내부 금지).

    검출 축(`strict=False`)의 조인은 `[_SEP]*`·`[_LATIN_SEP]*` — 통일 전 `_norm`(분리자 전역 제거)
    검출과 동치라 기준 커버리지를 잃지 않는다. 치환 축(`strict=True`)의 조인은 `_STRICT_*` — 같은
    토큰·같은 경계 위에서 조인 클래스와 수량자만 좁으므로 **치환 ⊆ 검출**이 구조적으로 성립한다.
    """
    folded = _fold(surface.strip())
    if not folded:
        return None
    if folded.isascii():
        tokens = [t for t in re.split(_LATIN_SEP + "+", folded) if t]
        if not tokens:
            return None
        join = _STRICT_LATIN_JOIN if strict else _LATIN_SEP + r"*"
        body = join.join(re.escape(t) for t in tokens)
        left = r"(?<![" + _LATIN + r"])"
        right = r"(?:'?s)?(?![" + _LATIN + r"])"
        if len(tokens) < 2:
            return re.compile(left + body + right)
        # 병렬 구문 공유 머리어 — 앞 토큰이 접속에 직결되고 세 낱말 안에 머리어가 따르면 앞 토큰만
        # 매치한다(위 `_COORD_GAP` 주석). 온전한 표면이 먼저 서므로 연속 표기는 종전 그대로다.
        lead = join.join(re.escape(t) for t in tokens[:-1])
        gap = _STRICT_COORD_GAP if strict else _COORD_GAP
        shared_head = (
            r"(?P<lead>" + lead + r")(?=" + gap + r"(?P<head>" + re.escape(tokens[-1]) + r")" + right + r")"
        )
        return re.compile(left + r"(?:" + body + right + r"|" + shared_head + r")")
    tokens = [t for t in re.split(_SEP + "+", folded) if t]
    if not tokens:
        return None
    core_join = _STRICT_CORE_JOIN if strict else _SEP + r"*"
    token_join = _STRICT_TOKEN_JOIN if strict else _SEP + r"*"
    body = token_join.join(core_join.join(re.escape(ch) for ch in t) for t in tokens)
    if strict:
        # 스크립트별 형태 경계 — 치환 축만. 검출 축은 무경계 부분문자열 그대로다(검출 ⊇ 치환).
        return re.compile(
            _STRICT_KANA_LEFT + _STRICT_KO_LEFT + body + _STRICT_KO_RIGHT + _STRICT_KANA_RIGHT
        )
    return re.compile(body)


def _match_spans(
    surface: str,
    folded_text: str,
    spans: list[tuple[int, int]],
    *,
    strict: bool,
    text: str | None = None,
    word_text: str | None = None,
) -> list[tuple[int, int]]:
    """접힌 텍스트에서 표면의 원문 span 목록(라틴·CJK 단일 경로). 비겹침 등장 전수.

    `spans[i]` = folded 문자 i가 되짚는 원문 (start, end). 매칭 span은 (spans[f_start].start,
    spans[f_end-1].end)로 원문 구간을 복원한다(NFD-CJK 다코드포인트 음절·분리자 삽입 구간도 정확히 덮음).
    `strict` = 치환 축(좁은 분리자 반경) / False = 검출 축.

    치환 축은 패턴 매칭 뒤 **span 전체 공백류 예산**(`_within_ws_radius`)을 한 번 더 건다 — 조인별
    상한이 못 막는 "조인마다 한 줄씩" 누적을 여기서 떨군다(A-1c). 걸러내기만 하므로 검출 ⊇ 치환은
    그대로다.

    ⚠️ 그래서 순회는 `finditer`가 아니라 **`search(pos)` 루프**다(A-1d 회귀 수술). `finditer`는 매치를
    반환하는 순간 스캔 위치를 span 끝으로 옮기므로, 예산 탈락분을 `continue`로 버리면 **그 span이
    소비된 채** 남는다 — 예산을 통과하는 적법 등장이 탈락 span 안에서 시작하면 통째로 스킵돼 게시
    payload에 미래 이름이 그대로 남는다(라틴 3+토큰 표면 且 첫 토큰 반복에서 도달. gate①·②는
    mask_text 단독 통제라 백스톱이 없다). 채택이면 `pos = m.end`(비겹침 유지), **탈락이면
    `pos = m.start + 1`로 소비를 취소**해 탈락 span 내부의 뒤 등장을 다시 찾는다.
    """
    pattern = _surface_pattern(surface, strict)
    if pattern is None:
        return []
    out: list[tuple[int, int]] = []
    pos = 0
    while (m := pattern.search(folded_text, pos)) is not None:
        f_start, f_end = m.start(), m.end()
        if f_start >= f_end:
            pos = f_start + 1  # 폭 0 매치(현 패턴에선 불가 — 방어적 전진: 무한 루프 차단).
            continue
        if (strict or word_text is not None) and not _within_ws_radius(folded_text[f_start:f_end]):
            # 소비 취소 — 탈락 span 안에서 시작하는 적법 등장을 재탐색. 낱말 축도 같은 예산을 받는다: 그
            # 축이 찾은 구간은 그대로 가려지므로(`mask_word_text`) 문단을 넘는 구간이면 본문이 지워진다.
            pos = f_start + 1
            continue
        if text is not None and not _cased_ok(surface, m, text, spans):
            pos = f_start + 1  # 이름 꼴이 아닌 등장(보통 낱말) — 소비 취소, 뒤 등장을 재탐색.
            continue
        if word_text is not None and not _word_shaped(
            surface, folded_text[f_start:f_end], word_text, spans[f_start][0], spans[f_end - 1][1]
        ):
            pos = f_start + 1  # 이름 꼴이 아닌 등장(앞 낱말·뒤 낱말의 음절) — 소비 취소, 뒤 등장을 재탐색.
            continue
        # 한 음절 이름은 어절 꼬리 전체가 조사·서술격으로 읽혀야 한다 — 치환 축·낱말 축 둘 다(치환 ⊆ 낱말).
        syllable = _one_syllable_hangul(surface) if (strict or word_text is not None) else ""
        if syllable and not one_syllable_tail_ok(syllable, _HANGUL_RUN_RE.match(folded_text, f_end).group()):
            pos = f_start + 1
            continue
        out.append((spans[f_start][0], spans[f_end - 1][1]))
        pos = f_end
    return out


def _starts_upper(text: str, spans: list[tuple[int, int]], f_index: int) -> bool:
    """접힘 인덱스 f_index가 되짚는 원문 첫 글자가 대문자인가(대소문자 구별이 없는 글자는 참)."""
    ch = text[spans[f_index][0]]
    return ch.isupper() or not ch.islower()


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def _surface_is_cased_latin(surface: str) -> tuple[bool, bool]:
    """(라틴 경로인가, 표면 첫 글자가 대문자인가) — 이름 대소문자 검사의 적용 조건."""
    stripped = surface.strip()
    folded = _fold(stripped)
    if not folded or not folded.isascii():
        return False, False
    first = next((c for c in stripped if c.isalpha()), "")
    return True, first.isupper()


_HANGUL_CHAR_RE = re.compile("[" + _HANGUL + "]")
# 앞 낱말에 「붙었다」고 보는 글자 — 완성형 음절만. 호환 자모(「ㅡ」·「ㆍ」)는 문장부호 대용으로 쓰여 경계다.
_SYLLABLE_RUN_RE = re.compile(r"[가-힣]+$")
_SYLLABLE_HEAD_RE = re.compile(r"[가-힣]")
_WHITESPACE_RE = re.compile(r"\s")
# 이름 앞에 붙는 한자어 접두 한 음절(닫힌 문법 집합) — 「반마레 의용병」(Anti-Marleyan)·「친마레파」처럼
# 이름이 어절 첫머리가 아니어도 이름이다. 이름 앞에 붙은 음절 덩어리 **전체**가 접두 하나일 때만 인정한다
# (「기반마레」의 「기반」은 아니다). 목록을 넓히면 보통 낱말이 되살아난다(「주요한」→「요한」·
# 「고아이다」→「아이」).
_KO_NAME_PREFIXES = frozenset("반친비탈범항대전구신현원")
# 앞 문맥 창 — NFD 원문(한 음절이 코드포인트 셋)에서도 두 음절 접두와 그 앞 경계가 들어오는 폭.
_LEFT_WINDOW = 16
# 낱말 축에서 한 토큰 표면이 받는 형태 조건의 문턱(접힘 코어 글자 수).
#   · 오른쪽 조건(두 음절 이하): 뒤에 붙은 한글 음절이 조사·접미·서술격 축약일 때만 이름이다.
#   · 띄어 쓴 변형(세 음절 이상만): 표면에 없는 공백이 등장 안에 껴도 이름일 수 있다
#     (「땅 울림」·「트로스트 구」).
_WORD_RIGHT_MAX = 2
_WORD_SPACED_MIN = 3
# 두 음절 이상 이름 뒤에 붙어도 이름으로 보는 음절 — 치환 축의 조사·접미 목록에 더해:
#   · 서술격 「이다」의 축약형: 받침 없는 이름 뒤에서 줄어 붙는다(「우도다」·「우도였다」·「지크며」·
#     「지크고」·「덴지면」·「레제지만」·「레제니까」·「지크란」·「마레인 병사」·「마레임을」·「마레일 것」).
#   · 부르는 말(「에렌아」·「지크여」)과 무리·쪽·관계 접미(「지크파」·「마레쪽」·「지크형」).
# 목록에 없는 음절이 붙은 자리는 이름이 아니라 더 긴 보통 낱말의 앞부분이다(「마이너스」·「기적같은」).
# 한 음절 표면은 치환 축의 조사·접미 목록만 받는다 — 축약·접미 음절까지 열면 「진지한」·「진형」·「진다」처럼
# 그 음절로 시작하는 보통 낱말이 전부 이름이 된다.
_COPULA_CONTRACTIONS: tuple[str, ...] = ("다", "였", "며", "고", "면", "지", "니", "란", "인", "임", "일")
_WORD_RIGHT_PREFIXES: tuple[str, ...] = (
    *_KO_PARTICLE_PREFIXES,
    *_COPULA_CONTRACTIONS,
    "여", "아",
    "파", "쪽", "형",
    # 고유명에 바로 붙는 한자어 명사 첫 음절 — 나라·학교·팀·편·말·반·도시(「마레국」·「교토교」·「교토팀」·
    # 「레제편」·「마레어」·「교토시」). 두 음절 이름이 이 음절과 붙어 더 긴 보통 낱말이 되는 꼴은 드물다.
    "국", "교", "팀", "편", "어", "반", "시",
)
# 대상 언어의 **보통 낱말과 같은 용어 표기**(능력 「Miracles」→「기적」, 「Psychic Abilities」→
# 「초능력」)가 이름으로 쓰인 자리로 보는 뒤 음절 — 조사·접미와 서술격 축약만. 부르는 말·무리 접미·
# 합성 명사는 사람·지명 이름의 꼴이라 뺀다(「프로파일링」의 「파」). 한 낱말 용어는 「하」·「적」도 뺀다 —
# 보통 명사 뒤의 「하다」·「-적」은 그 낱말을 보통 낱말로 쓴 자리다(「공명하여」·「출발하여」·「기적적으로」).
NOUN_RIGHT_PREFIXES: tuple[str, ...] = (*_KO_PARTICLE_PREFIXES, *_COPULA_CONTRACTIONS)
PLAIN_NOUN_RIGHT_PREFIXES: tuple[str, ...] = tuple(p for p in NOUN_RIGHT_PREFIXES if p not in ("하", "적"))
# 여러 낱말 용어 표기(「사멸회유」·「영역 전개」)는 고유한 합성 명칭이라 이름 뒤에 붙는 보조사·명사 음절도
# 받는다(「사멸회유편」·「영역 전개마다」·「주령조술사」). 보통 낱말과 겹치는 「장」
# (「교류회장」)은 뺀다.
COMPOUND_NOUN_RIGHT_PREFIXES: tuple[str, ...] = (*NOUN_RIGHT_PREFIXES, "끼리", "마다", "같", "편", "사")
_KATAKANA_CHAR_RE = re.compile("[" + _KATAKANA + "]")

# ── 한 음절 이름 뒤 어절 꼬리 문법 ─────────────────────────────────────────────────
# 한 음절 이름(「진」·「슌」)은 뒤 음절 하나만 보면 더 긴 낱말·다른 이름의 머리와 갈리지 않는다 —
# 「진이치를」의 「이」, 「진의를」의 「의」, 「진가를」의 「가」는 조사처럼 보이지만 「진이치」·「진의」·
# 「진가」라는 다른 낱말이다. 그래서 이름 뒤의 **어절 꼬리 전체**가 「호칭·접미? + (조사 | 겹조사 |
# 서술격)」으로 읽힐 때만 이름으로 본다. 조사 목록은 닫힌 문법 집합이다(낱말 목록이 아니다).
_ONE_SYLLABLE_HONORIFIC_RE = re.compile(
    r"씨|님|군|양|짱|들|측|네|답게|다운|다워|스러운|스럽게|스러워|식|풍|류"
)
_ONE_SYLLABLE_PARTICLE_RE = re.compile(
    # 홑조사(뒤에 다른 조사가 못 오는 것) — 격조사·보조사·호격
    r"(?:은|는|이|가|을|를|의|도|야|여|아|이여|이야|나|이나|든|이든|라도|이라도|요|이요)"
    # 겹칠 수 있는 조사 + 뒤따르는 조사 하나(「에게는」·「까지도」·「만을」·「으로부터」)
    r"|(?:에게서|에게|에서|에|께서|께|한테서|한테|와|과|이랑|랑|하고|까지|부터|처럼|보다|만큼|만"
    r"|으로서|으로써|으로|로서|로써|로|조차|마저|밖에|대로|마냥|쯤|뿐)"
    r"(?:는|은|도|만|의|이|을|까지|부터|서|이나|라도|으로|로|처럼)?"
)
# 서술격 「이다」의 활용 — 받침 있는 말 뒤에서는 「이」가 줄지 않는다(「진이었다」, 「진다」는 아니다).
_COPULA_ENDING = r"(?:다|었|였|라|란|며|고|면|지|니|므|기|자|든|야|여|요|에|네|던|어)"
_COPULA_ADNOMINAL = r"|인|임(?:을|이|은|에|도)?|일(?:지|까|세)?"
_COPULA_AFTER_CONSONANT_RE = re.compile(r"이" + _COPULA_ENDING + r"[가-힣]*" + _COPULA_ADNOMINAL)
_COPULA_AFTER_VOWEL_RE = re.compile(r"(?:이)?" + _COPULA_ENDING + r"[가-힣]*" + _COPULA_ADNOMINAL)
_HANGUL_RUN_RE = re.compile(r"[가-힣]*")


def _has_final(syllable: str) -> bool:
    """완성형 한글 음절에 받침이 있는가."""
    return "가" <= syllable <= "힣" and (ord(syllable) - ord("가")) % 28 != 0


def one_syllable_tail_ok(name: str, tail: str) -> bool:
    """한 음절 이름 뒤의 어절 꼬리가 이름에 붙는 꼴(호칭·접미 + 조사·서술격)로 읽히는가 — 「에게는」·「님은」·
    「이었다」는 그렇고, 「이치를」(진이치)·「의를」(진의)·「가를」(진가)·「하게」(진하게)는 아니다."""
    if not tail:
        return True
    base = name
    honorific = _ONE_SYLLABLE_HONORIFIC_RE.match(tail)
    if honorific is not None:
        base, tail = honorific.group(), tail[honorific.end() :]
        if not tail:
            return True
    if _ONE_SYLLABLE_PARTICLE_RE.fullmatch(tail):
        return True
    copula = _COPULA_AFTER_CONSONANT_RE if _has_final(base[-1]) else _COPULA_AFTER_VOWEL_RE
    return copula.fullmatch(tail) is not None


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def _one_syllable_hangul(surface: str) -> str:
    """표면이 한글 한 음절이면 그 음절, 아니면 빈 문자열."""
    core = surface_match_core(surface)[1]
    return core if len(core) == 1 and "가" <= core <= "힣" else ""


def _word_shaped(surface: str, matched: str, text: str, start: int, end: int) -> bool:
    """비라틴 표면의 검출 축 등장이 **이름 꼴인가** — 번역 산출의 이름 판정(낱말 축) 전용.

    이 축이 찾은 자리는 재번역 뒤에도 남으면 그대로 가려진다(`mask_word_text`). 그래서 이름 꼴은 「놓치지
    않기」와 「본문을 덜 깨기」 둘 다를 본다.

    왼쪽: 한국어 이름은 어절 첫머리에서 시작한다 — 한글 음절에 붙은 자리는 앞 낱말의 음절이다(「~으로
    그의」의 「로 그」·「싸우도록」의 「우도」). 예외는 붙은 음절 덩어리 전체가 접두 하나인 자리다
    (「반마레」 — `_KO_NAME_PREFIXES`). 한 음절 표면은 이 예외를 받지 않는다 — 접두 한 음절 + 이름 한
    음절은 두 음절 한자어와 구별되지 않는다(주술회전 「진」: 「전진을」).

    오른쪽: 세 음절 이상 표면은 열어 둔다 — 조사·서술격·접미가 무엇이든 붙는다(「히스토리아
    레이스임을」·「조사병단원이」). 두 음절 이하는 더 긴 보통 낱말의 앞머리와 같아서(「마이너스」·
    「기적같은」), 뒤에 붙은 음절이 조사·접미·서술격 축약일 때만 이름으로 본다(`_WORD_RIGHT_PREFIXES`).
    이 조건이 치환 축의 오른쪽 경계를 포함하므로 「치환 축 ⊆ 낱말 축」은 그대로다.

    사이: 한 토큰 표면의 등장 안에 낀 것은 공백뿐이거나 인라인 마크뿐이어야 한다 — 둘이 섞이면 문장
    경계를 넘은 이음이다(「엘디아. 인구」의 「엘디아. 인」). 공백이 낀 변형은 세 음절 이상만 이름이고
    (「전 사단」의 「전 사」는 아니다), 그때도 등장이 낱말 경계에서 끝나야 한다(「조사병단 원정대」의
    「조사병단 원」은 아니다).

    가나·한자 표면은 치환 축과 같은 가타카나 경계만 받는다(「ジークフリート」 안의 「ジーク」는 아니다).
    앞뒤 문맥은 NFC로 되돌려 본다(NFD 원문의 「반」도 「반」이다).
    """
    folded, core = surface_match_core(surface)
    if not core or folded.isascii():
        return True
    before = unicodedata.normalize("NFC", text[max(0, start - _LEFT_WINDOW) : start])
    after = unicodedata.normalize("NFC", text[end : end + _LEFT_WINDOW])
    left, right = (unicodedata.normalize("NFKC", ch) for ch in (before[-1:], after[:1]))
    if _KATAKANA_CHAR_RE.match(left) or _KATAKANA_CHAR_RE.match(right):
        return False
    if not _HANGUL_CHAR_RE.match(core[0]):
        return True
    glued = _SYLLABLE_RUN_RE.search(before)
    if glued is not None and (len(core) < 2 or glued.group() not in _KO_NAME_PREFIXES):
        return False
    gaps = [ch for ch in matched if _SEP_RE.fullmatch(ch)]
    spaced = not _WHITESPACE_RE.search(folded) and any(ch.isspace() for ch in gaps)
    if spaced and (len(core) < _WORD_SPACED_MIN or not all(ch.isspace() for ch in gaps)):
        return False
    if spaced or len(core) <= _WORD_RIGHT_MAX:
        followers = _WORD_RIGHT_PREFIXES if len(core) >= 2 else _KO_PARTICLE_PREFIXES
        if _SYLLABLE_HEAD_RE.match(after) and not after.startswith(followers):
            return False
    return True


def _cased_ok(surface: str, m: re.Match[str], text: str, spans: list[tuple[int, int]]) -> bool:
    """치환 축의 **이름 꼴** 검사 — 라틴 표면이 원문에서 이름처럼 쓰였는가.

    매처는 접힌(소문자) 문자열 위에서 돌아 동사 'attack'·명사 'beam'이 이름 'Attack Titan'·'Beam'과
    같아진다. 대문자로 시작하는 라틴 표면에 한해 원문 첫 글자를 되짚어 두 자리만 거른다.
      · 한 낱말 표면: 원문 등장이 대문자로 시작해야 한다('a beam of light'는 탈락, 'Beam'은 유지).
      · 병렬 구문 공유 머리어: 앞 토큰·머리어, 그리고 머리어 바로 앞 낱말(있으면)이 모두 대문자로
        시작해야 한다('the Armored and Colossal Titans'는 유지, 'attack and kill other Titans'·
        "jaw and defeat the Armored Titan"·'Female Titan, throwing'은 탈락).
    여러 낱말 표면의 온전한 등장('the attack titan')은 대소문자를 보지 않는다(종전 그대로).
    """
    is_latin, cased = _surface_is_cased_latin(surface)
    if not is_latin or not cased:
        return True
    groups = m.re.groupindex
    if "head" in groups and m.start("head") != -1:
        if not (_starts_upper(text, spans, m.start("lead")) and _starts_upper(text, spans, m.start("head"))):
            return False
        return m.start("pre") == -1 or _starts_upper(text, spans, m.start("pre"))
    if "head" in groups:
        return True  # 여러 낱말 표면의 온전한 등장 — 대소문자 무관(종전 그대로).
    start = spans[m.start()][0]
    if start > 0 and text[start - 1] in ":/":
        return True  # 기계 키 안의 슬러그('3:character:pieck.<해시>.img') — 대소문자 무관(종전 그대로).
    return _starts_upper(text, spans, m.start())


def mask_text(
    text: str, surfaces: list[str], *, shields: Sequence[str] = ()
) -> tuple[str, list[str]]:
    """텍스트에서 표면들을 마스킹 토큰으로 접힘-인식 치환(NFKD·단어경계·분리자·소유격).

    긴 표면 우선(부분 마스킹 방지). 원문 span은 접힘 인덱스 맵으로 복원해 오른쪽부터 치환(인덱스
    안정). 치환된 표면 목록 반환.

    **치환 축(`strict=True`)**: 분리자 반경이 검출보다 좁다 — 문단 교차·긴 공백 런·마크 낀 경계를
    가로지르지 않는다(A-1b·A-1c, 모듈 docstring). gate①·②가 이 함수로 사용자 게시 payload를 고치므로
    과매칭이 곧 텍스트 훼손이다.

    ⚠️ **여기서 못 지운 분을 받아주는 백스톱은 없다**: gate①·② payload 경로(`materialize/node.py` →
    `apply_gate1`/`apply_gate2`)는 검출 축(`prose_leaks`)을 부르지 않고 `passed`에 무조건 True를
    넣는다 — payload에서 mask_text가 **유일한 통제**다. "검출이 잡아 요약 폐기로 받는다"는 fail-safe는
    요약/recap 경로(`process/summary.py`)에만 있다. 따라서 반경을 좁힐 때의 실패 방향은 이 경로에서
    곧 **미래 이름 노출(under-block)**이며, 좁히는 판단은 과차단 피해와 직접 저울질해야 한다(A-1c).
    """
    return _mask_matches(text, surfaces, word=False, shields=shields)


def mask_word_text(
    text: str,
    surfaces: Sequence[str],
    *,
    bounded: Mapping[str, Sequence[str]] | None = None,
    unspaced: Collection[str] = (),
    shields: Sequence[str] = (),
) -> tuple[str, list[str]]:
    """**낱말 축**(`present_surfaces(strict=False, word=True)`) 등장을 마스킹 토큰으로 — 번역 누출 잔존 전용.

    번역 누출 검사(`pipeline/materialize/gates.py` `translation_name_leaks`)는 이 축으로 이름을 찾는다.
    치환 축(`mask_text`)은 오른쪽에 조사·접미 목록 경계를 두고 공백을 넘지 않아, 그 검사가 찾은 자리
    가운데 서술격·접미가 붙은 이름(「히스토리아 레이스임을」·「조사병단원이」)과 띄어 쓴 변형(「트로스트
    구」)을 못 가린다. 재번역 뒤에도 남은 표면을 치환 축으로만 가리면 찾은 이름이 그대로 게시된다. 그래서
    잔존 표면은 **찾은 축 그대로** 가린다 — 찾은 자리 = 가린 자리.

    치환·병합 규칙은 `mask_text`와 같다(긴 표면 우선·겹침 병합·오른쪽부터 치환).

    `bounded`(표면 → 뒤에 와도 되는 음절)에 든 표면은 그 음절이 뒤따르는 자리만 가린다 — 보통 낱말과 같은
    용어 표기가 더 긴 낱말의 앞머리로 쓰인 자리(「초능력자」·「프로파일링」)는 이름이 아니라 그 낱말이다.
    `unspaced`(사람 이름)에 든 표면은 표면에 없는 공백이 낀 등장을 가리지 않는다(「하나 미만」).
    """
    return _mask_matches(
        text, surfaces, word=True, bounded=bounded, unspaced=unspaced, shields=shields
    )


def word_spans(text: str, surfaces: Sequence[str]) -> list[tuple[str, int, int]]:
    """**낱말 축** 등장 구간 — (표면, 시작, 끝). `present_surfaces(word=True)`와 같은 매처."""
    if not text or not surfaces:
        return []
    folded_text, spans_map = _fold_with_map(text)
    out: list[tuple[str, int, int]] = []
    for surface in dict.fromkeys(s for s in surfaces if s):
        for start, end in _match_spans(surface, folded_text, spans_map, strict=False, word_text=text):
            out.append((surface, start, end))
    return out


def ends_as(text: str, end: int, followers: Sequence[str]) -> bool:
    """`end` 자리 뒤가 한글 음절이 아니거나, `followers` 가운데 하나로 시작하는가(NFC로 되돌려 본다)."""
    after = unicodedata.normalize("NFC", text[end : end + _LEFT_WINDOW])
    return not _SYLLABLE_HEAD_RE.match(after) or after.startswith(tuple(followers))


def _mask_matches(
    text: str,
    surfaces: Sequence[str],
    *,
    word: bool,
    bounded: Mapping[str, Sequence[str]] | None = None,
    unspaced: Collection[str] = (),
    shields: Sequence[str] = (),
) -> tuple[str, list[str]]:
    """치환 축(`word=False`) 또는 낱말 축(`word=True`) 등장을 마스킹 토큰으로 바꾼다 — (산출, 치환된 표면)."""
    if not text or not surfaces:
        return text, []
    folded_text, spans_map = _fold_with_map(text)
    shielded = _shield_spans_folded(text, folded_text, spans_map, shields)
    ordered = sorted({s for s in surfaces if s}, key=lambda s: (-len(s), s))
    replacements: list[tuple[int, int]] = []
    matched: list[str] = []
    for surface in ordered:
        if word:
            spans = _match_spans(surface, folded_text, spans_map, strict=False, word_text=text)
            if bounded and surface in bounded:
                spans = [(start, end) for start, end in spans if ends_as(text, end, bounded[surface])]
            if surface in unspaced and not _WHITESPACE_RE.search(surface):
                spans = [(start, end) for start, end in spans if not _WHITESPACE_RE.search(text[start:end])]
        else:
            spans = _match_spans(surface, folded_text, spans_map, strict=True, text=text)
        spans = outside_shields(spans, shielded)
        if spans:
            matched.append(surface)
            replacements.extend(spans)
    if not replacements:
        return text, []
    # 겹침 제거 + 오른쪽부터 치환(원문 인덱스 안정).
    merged = merge_spans(replacements)
    out = text
    for start, end in sorted(merged, key=lambda s: -s[0]):
        out = out[:start] + MASK_TOKEN + out[end:]
    return out, matched


def mask_spans(
    text: str, surfaces: Sequence[str], *, shields: Sequence[str] = ()
) -> list[tuple[str, int, int]]:
    """`mask_text`가 치환할 원문 구간을 **표면별로** 돌려준다 — (표면, 시작, 끝), 병합 전.

    매처·반경·순회가 `mask_text`와 같다(같은 `_match_spans(strict=True)`). 쓰임은 치환 문자열을 구간마다
    다르게 고르는 호출(공개된 짧은 이름으로 물러나기)뿐이고, `mask_text` 자체의 동작은 바꾸지 않는다.
    """
    if not text or not surfaces:
        return []
    folded_text, spans_map = _fold_with_map(text)
    shielded = _shield_spans_folded(text, folded_text, spans_map, shields)
    out: list[tuple[str, int, int]] = []
    for surface in sorted({s for s in surfaces if s}, key=lambda s: (-len(s), s)):
        spans = _match_spans(surface, folded_text, spans_map, strict=True, text=text)
        for start, end in outside_shields(spans, shielded):
            out.append((surface, start, end))
    return out


def _shield_spans_folded(
    text: str, folded_text: str, spans_map: list[tuple[int, int]], shields: Sequence[str]
) -> list[tuple[int, int]]:
    """공개된 이름 방패의 원문 구간 — **방패 전용 매처**(`_shield_pattern`)로 찾는다."""
    out: list[tuple[int, int]] = []
    for shield in dict.fromkeys(s for s in shields if s):
        pattern = _shield_pattern(shield)
        if pattern is None:
            continue
        for match in pattern.finditer(folded_text):
            if match.end() > match.start():
                out.append((spans_map[match.start()][0], spans_map[match.end() - 1][1]))
    return out


def shield_spans(text: str, shields: Sequence[str]) -> list[tuple[int, int]]:
    """방패 등장의 원문 구간 — 가림 축 밖에서 찾은 자리(번역 누출 검사)에 같은 방패를 걸 때 쓴다."""
    if not text or not shields:
        return []
    folded_text, spans_map = _fold_with_map(text)
    return _shield_spans_folded(text, folded_text, spans_map, shields)


# 방패 토큰 사이에 허용하는 연결 — 공백 한 칸 또는 이름 안 가운뎃점(「에렌·예거」). 가림 축의 넓은 연결
# (`_STRICT_TOKEN_JOIN`: 마침표·따옴표·줄표, `_STRICT_LATIN_JOIN`: 줄바꿈)은 쓰지 않는다. 그 너그러움은
# 가림 쪽에서 「더 가리는」 방향이라 정당했지만, 방패는 가림을 **빼는** 쪽이라 같은 너그러움이 누출이
# 된다 — 「아들의 이름은 에렌. 예거는 의사였다」의 「에렌. 예거」가 공개 이름으로 묶이면 따로 선 미공개
# 「예거」가 풀린다.
_SHIELD_JOIN = r"[ \u00a0·・･]"
_SHIELD_SPLIT_RE = re.compile(r"[\s·・･]+")


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def _shield_pattern(shield: str) -> re.Pattern[str] | None:
    """방패 하나의 접힌 텍스트 패턴 — 왼쪽은 낱말 경계, 토큰 사이는 `_SHIELD_JOIN` 한 칸, 오른쪽은 연다.

    오른쪽을 여는 이유는 한국어 이름 뒤에 조사·서술격·접미가 무엇이든 붙기 때문이다(「에렌 예거였다」). 가림
    축마다 오른쪽 경계가 다르므로(치환 축은 조사 목록, 낱말 축은 서술격 축약까지) 방패가 어느 한쪽 경계를
    따르면 다른 축의 가림 구간을 못 덮는다. 방패가 덮는 것은 공개 이름 자체의 자리라 뒤에 붙은 말은 판정과
    무관하다.
    """
    tokens = [t for t in _SHIELD_SPLIT_RE.split(_fold(shield.strip())) if t]
    if not tokens:
        return None
    return re.compile(r"(?<![^\W_])" + _SHIELD_JOIN.join(re.escape(t) for t in tokens))


def outside_shields(
    spans: Sequence[tuple[int, int]], shielded: Sequence[tuple[int, int]]
) -> list[tuple[int, int]]:
    """방패 구간 **안에 통째로 든** 가림 구간을 뺀다 — 걸치기만 한 구간은 남긴다(가리는 쪽이 이긴다).

    방패는 그 회차에 이미 공개된 이름의 등장이다(「에렌 예거」). 그 안의 토막(「예거」)이 아직 공개 전인
    다른 이름의 표기와 같아도, 그 자리는 공개된 이름의 일부라 가릴 것이 아니다. 걸친 구간까지 빼면
    공개된 이름 바로 뒤에 붙은 미공개 이름이 풀린다.
    """
    if not shielded:
        return list(spans)
    return [
        (start, end)
        for start, end in spans
        if not any(s_start <= start and end <= s_end for s_start, s_end in shielded)
    ]


def detect_spans(
    text: str, surfaces: Sequence[str], *, cased: Collection[str] = ()
) -> list[tuple[str, int, int]]:
    """**검출 축**(`present_surfaces(strict=False)`와 같은 매처) 등장 구간 — (표면, 시작, 끝).

    `present_surfaces`는 있다·없다만 답한다. 등장끼리 겹치는지를 봐야 하는 판정(짧은 등재 표면이 더
    긴 등재 표면 안에서만 불렸는가)이 같은 매처·같은 축으로 구간을 받게 한다.

    `cased`에 든 표면은 **이름 꼴 등장만** 센다(`present_surfaces(cased=True)`와 같은 검사) — 이름 행의
    원어가 보통 낱말로 쓰인 자리(「crave power」)를 그 이름의 등장으로 치지 않는 판정이 구간도 같은 기준으로
    받게 한다.
    """
    if not text or not surfaces:
        return []
    folded_text, spans_map = _fold_with_map(text)
    out: list[tuple[str, int, int]] = []
    for surface in dict.fromkeys(s for s in surfaces if s):
        named = text if surface in cased else None
        for start, end in _match_spans(surface, folded_text, spans_map, strict=False, text=named):
            out.append((surface, start, end))
    return out


def mask_exact(text: str, surfaces: Sequence[str]) -> tuple[str, list[str]]:
    """문자열 **전체**가 표면과 접힘-일치할 때만 마스킹 — 구조 필드 전용 축.

    `mask_text`(부분문자열 치환)와 달리 이 축은 리프 전체 일치만 본다. 쓰임은 하나다: **프로즈 치환
    목록에서 제외된 짧은 CJK 표면**(로스터·자막 출처 2음절 이하)을 그래도 구조 필드에서는 계속 가리는
    것. 이름 필드(`name`·`alias`·`members`·`characterName`류)는 리프가 곧 이름 하나라 전체 일치로
    잡히고, 프로즈 리프는 문장이라 2음절 표면과 전체 일치할 수 없다 — 그래서 **필드 어휘를
    하드코딩하지 않고** 리프 전체 일치만으로 두 축이 갈린다.

    접힘은 `mask_text`와 같은 축(`_fold`)이라 표기 변형·zero-width 우회가 여기서도 막힌다. 앞뒤
    공백은 비교에서 떨군다(구조 필드의 패딩은 이름의 일부가 아니다).

    ⚠️ **토큰 0 표면은 이 축도 잡지 않는다**(불변식 「검출 ⊇ 치환」): 접힘 후 분리자·구두점만 남는
    표면('·'·'－'·' - ' — 상류 위생 실패분)은 `_surface_pattern`이 None을 주어 검출·프로즈 두 축이
    매칭을 포기하는데, 전체 일치만 보면 같은 잡음 리프(표 셀의 자리표시 '·')를 통째로 마스킹 토큰으로
    바꿔 검출이 못 잡는 치환이 생긴다(역방향 = 불변식 위반). 표면만 비활성이고 정책 행·검출 축은
    그대로다.
    """
    if not text or not surfaces:
        return text, []
    folded = _fold(text).strip()
    if not folded:
        return text, []
    for surface in sorted({s for s in surfaces if s}, key=lambda s: (-len(s), s)):
        if _surface_pattern(surface, True) is None:
            continue  # 검출·프로즈 축이 포기하는 표면 — 전체 일치 축도 손대지 않는다.
        if _fold(surface).strip() == folded:
            return MASK_TOKEN, [surface]
    return text, []


def merge_spans(spans: list[tuple[int, int]]) -> list[tuple[int, int]]:
    """겹치는 span 병합(중복·중첩 마스킹 방지) — 결정적."""
    merged: list[tuple[int, int]] = []
    for start, end in sorted(set(spans)):
        if merged and start <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(merged[-1][1], end))
        else:
            merged.append((start, end))
    return merged


def contains_surface(text: str, surface: str) -> bool:
    """표면이 텍스트에 (접힘-인식) 등장하는지 — 검출 축(`mask_text`와 한 매처·넓은 분리자 반경).

    치환이 잡는 것은 여기서도 반드시 잡힌다(검출 ⊇ 치환). 역은 성립하지 않는다 — 발산 지점 목록은
    모듈 docstring·`_STRICT_LATIN_JOIN` 주석.
    """
    folded_text, spans_map = _fold_with_map(text)
    return bool(_match_spans(surface, folded_text, spans_map, strict=False))


def contains_surface_strict(text: str, surface: str) -> bool:
    """표면이 텍스트에 **치환 축**(좁은 반경)으로 등장하는지 — 게이트가 실제로 가릴 등장만 True.

    쓰임은 검출 축(`contains_surface`)과 반대 방향이다. 검출은 "누출일 수 있는가"를 넓게 보고 실패
    방향이 과차단이지만, 여기 물음은 "**원문이 이 이름을 이미 썼는가**"이고 그 답이 참이면 마스킹이
    풀린다 — 넓은 반경으로 오탐하면 아직 안 밝혀진 이름이 노출된다. 그래서 게이트가 그 문장에서
    실제로 `[???]`로 바꿀 등장(`mask_text`와 같은 축·같은 경계)만 등장으로 센다. 두 축은
    「검출 ⊇ 치환」 불변식으로 묶여 있어 이쪽이 언제나 더 좁다.
    """
    folded_text, spans_map = _fold_with_map(text)
    return bool(_match_spans(surface, folded_text, spans_map, strict=True))


def present_surfaces(
    text: str, surfaces: Sequence[str], *, strict: bool, cased: bool = False, word: bool = False
) -> list[str]:
    """한 텍스트에 등장하는 표면들 — **접힘을 한 번만** 하고 표면 다건을 훑는다(단건 판정과 동치).

    `contains_surface(_strict)`를 표면마다 부르면 같은 텍스트를 표면 수만큼 다시 접는다. 접힘은
    문자마다 NFKD 분해·재조합을 도는 자리라 표면 우주가 1천 단위인 축(수집 로스터 전량 × 2표기)에서는
    그 반복이 매칭 자체보다 비싸진다 — 자막 한 회차(수백 줄) × 표면 천여 개면 접힘만 수십만 회다.
    패턴은 이미 메모이제이션돼 있으므로 남는 반복은 접힘뿐이고, 이 함수가 그것을 한 번으로 줄인다.

    판정은 단건 함수와 **같은 매처·같은 축**이다(`_match_spans`) — 결과가 갈리지 않는다.

    `word`는 한글 표면에 어절 첫머리 조건을 더한다(`_word_shaped`) — 번역 산출에서 이름을 찾는 자리 전용이다.
    검출 축(`strict=False`)과 함께 쓰면 치환 축과 검출 축 사이에 선다: 치환 축이 잡는 것은 여기서도 잡히고,
    검출 축이 띄어쓰기·어절을 넘어 이어 붙인 음절은 떨어진다.
    """
    folded_text, spans_map = _fold_with_map(text)
    return [
        surface
        for surface in surfaces
        if surface
        and _match_spans(
            surface,
            folded_text,
            spans_map,
            strict=strict,
            text=text if cased else None,
            word_text=text if word else None,
        )
    ]


def possible_surfaces(text: str, surfaces: Sequence[str]) -> list[str]:
    """그 텍스트에서 **매칭이 가능하기라도 한** 표면만 — 싸고 **한쪽으로만 틀리는** 선별기.

    `present_surfaces`가 정확하지만 표면마다 정규식을 돌려, 표면 우주가 수백~수천인 축에서는 그
    자체가 비싸다. 그런데 매처의 필요조건은 문자열 연산만으로 값싸게 셀 수 있다:

      · CJK 경로 — 패턴이 코어 문자를 하나씩 잇는다. 그러니 **코어 문자가 전부 텍스트에 있어야** 한다.
      · 라틴 경로 — 패턴이 토큰을 순서대로 잇는다. 그러니 **각 토큰이 부분문자열로 있어야** 한다.

    둘 다 **필요조건**이라 여기서 떨어진 표면은 매처로도 결코 안 잡힌다 — 즉 이 선별기는 놓치지
    않는다(과포함은 하되 과소는 안 한다). 그래서 마스킹처럼 실패 방향이 누출인 축에서도 앞단에
    안전하게 세울 수 있다. 정확한 판정은 통과분에 대해서만 매처가 마저 한다.

    접힘은 텍스트 한 번뿐이다(표면 접힘은 메모이제이션된 패턴 쪽과 달리 여기서 매번 도는데, 짧아서
    무시할 수 있다).
    """
    folded_text = _fold(text)
    chars = set(folded_text)
    out: list[str] = []
    for surface in surfaces:
        probe = _surface_probe(surface)
        if probe is None:
            continue
        needles, is_latin = probe
        if is_latin:
            if all(t in folded_text for t in needles):
                out.append(surface)
        elif all(ch in chars for ch in needles):
            out.append(surface)
    return out


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def _surface_probe(surface: str) -> tuple[tuple[str, ...], bool] | None:
    """표면 → (필요조건 조각들, 라틴 경로인가). 빈 표면은 None.

    선별기가 표면마다 접힘을 다시 돌면 그 접힘이 비용의 대부분이 된다 — 표면 우주는 뷰가 바뀌어도
    거의 그대로라 패턴 캐시와 같은 이유로 여기도 메모이제이션한다(반환값 불변 튜플이라 공유 안전).
    """
    folded = _fold((surface or "").strip())
    if not folded:
        return None
    if folded.isascii():
        tokens = tuple(t for t in re.split(_LATIN_SEP + "+", folded) if t)
        return (tokens, True) if tokens else None
    core = _SEP_RE.sub("", folded)
    return (tuple(core), False) if core else None


def _fv_norm(term: str) -> str:
    """forward-vocab 정규화 축 — 하네스 소비(`harness.safety._norm`)와 동일(NFC + casefold)."""
    return unicodedata.normalize("NFC", term).casefold()



def _masks_surfaces(row: NamePolicyRow) -> bool:
    """이 행의 표면이 마스킹·누출 검사 대상인가 — 레지스트리 행은 **인물 엔티티**만.

    노출 회차(`reveal_episode`)는 모든 행이 준다(안전 union이 전투·능력 참조의 회차를 읽는다). 표면을
    가리는 것은 사람 이름의 일이다: 능력·용어·전투 엔티티의 표면(「Titan Throwing」·「Ring blade」)까지
    가리면 그 이름이 처음 민팅된 회차 앞의 요약이 「누출」로 폐기된다(실측: 13~24화 recap·3기 시즌
    요약이 36·84화에 민팅된 능력명 때문에 원문 폴백). 로스터·자막 행은 이름 행이라 그대로다.
    """
    if getattr(row.source, "value", row.source) != "registry":
        return True  # 로스터·자막 행(name_key = 표면 이름) — 이름 행이다.
    if getattr(row, "masks_surfaces", True) is False:
        # 인물 종류로 민팅된 집단·서술 지칭(「Scout Regiment」·「the King」) — 사람 이름이 아니다.
        return False
    parts = row.name_key.split(":")
    return len(parts) < 3 or parts[1] == "character"


@dataclass
class NameExposurePolicyTable:
    """`NameExposurePolicy` + 하네스 `SafetyUnion` 구현 — name_exposure_policy 기반 중앙 union.

    `_by_entity`: (anime_id, name_key) → reveal_start(레지스트리 행). `_surfaces`: anime_id →
    (reveal_start, 원 표면) 목록 — 프로즈 누출 검사용. reveal_start None = sentinel(전 회차 마스킹).
    `_forward_vocab`: 미래 암시 어휘 정규화 집합 — 안전판정 `is_forward_vocab` 소비(주입·기본 공집합,
    아래 판정 규칙 주석 참조).
    """

    _by_entity: dict[tuple[int, str], int | None] = field(default_factory=dict)
    _surfaces: dict[int, list[tuple[int | None, str]]] = field(default_factory=dict)
    _forward_vocab: frozenset[str] = frozenset()
    # 작품별 정책 행 원본 — 회차별 철자 변형 색인(`policy_spelling_variants`)의 재료(색인은 회차마다 기억).
    _rows: dict[int, list[NamePolicyRow]] = field(default_factory=dict)
    _variants: dict[tuple[int, int], tuple[tuple[tuple[str, ...], str], ...]] = field(default_factory=dict)

    @classmethod
    def from_rows(
        cls, rows: Iterable[NamePolicyRow], *, forward_vocab: Iterable[str] = ()
    ) -> NameExposurePolicyTable:
        table = cls(_forward_vocab=frozenset(_fv_norm(t) for t in forward_vocab if t))
        for row in rows:
            table._by_entity[(row.anime_id, row.name_key)] = row.reveal_start
            table._rows.setdefault(row.anime_id, []).append(row)
            if not _masks_surfaces(row):
                continue
            # 다표면 — 로스터 이름의 로마자 병기까지 전부 색인(EN-base 프로즈 누출 검사).
            for surface in row.all_surfaces():
                if surface:
                    table._surfaces.setdefault(row.anime_id, []).append((row.reveal_start, surface))
        return table

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None:
        """엔티티의 노출 허용 시작 회차(as-of-N). 미등재/sentinel = None(보수적 미노출).

        `gates.policy.NameExposurePolicy`·하네스 `SafetyUnion` Protocol 구현 — 미확정이면 None.
        """
        return self._by_entity.get((anime_id, entity_id))

    def is_forward_vocab(self, term: str) -> bool:
        """미래 암시 어휘(훗날·복선 등 — 단일 어절)인지 — 안전판정 forward-vocab union 소비 계약.

        ⚠️ **판정 규칙·어휘 소스는 스펙 미정의(보고 사항)**: forward-vocab은 이름 노출 정책(고유명사
        마스킹)과 **별개 층**(context/ai/ai-pipeline.md §용어 — "미래를 암시하는 어휘")이나,
        spec은 이 층의 판정 규칙도 어휘 생산 슬라이스도 정의하지 않는다. 임의 어휘 하드코딩은 "별도
        어휘 목록 신설 금지"(프롬프트는 중앙 버전드 자산)에도 저촉되므로, 여기서는 **주입 가능한 union 읽기
        표면만**
        확정하고(FakeSafetyUnion과 동형 — 정규화 집합 멤버십) 규칙 확정 시 데이터를 주입한다. 기본
        공집합 = 어휘 미배선(전량 False) — 정본 union이 정하는 것 외에는 판정하지 않는다(정합).
        """
        return _fv_norm(term) in self._forward_vocab

    def has_entity(self, anime_id: int, entity_id: str) -> bool:
        """이 엔티티의 정책 행이 있는가 — 「행이 없다」와 「행이 sentinel이다」를 가르는 축."""
        return (anime_id, entity_id) in self._by_entity

    def is_masked_at(self, anime_id: int, entity_id: str, boundary_n: int) -> bool:
        """엔티티가 회차 N에서 마스킹 대상인지 — sentinel(None) 또는 reveal_start > N."""
        if (anime_id, entity_id) not in self._by_entity:
            return True  # 미등재 = 보수적 마스킹(fail-safe)
        reveal = self._by_entity[(anime_id, entity_id)]
        return reveal is None or reveal > boundary_n

    def masked_surfaces_at(self, anime_id: int, boundary_n: int) -> list[str]:
        """회차 N에서 마스킹 대상인 이름 표면 목록(프로즈 누출 검사용)."""
        return [
            surface
            for reveal, surface in self._surfaces.get(anime_id, [])
            if reveal is None or reveal > boundary_n
        ]

    def prose_leaks(self, text: str, anime_id: int, boundary_n: int) -> list[str]:
        """프로즈 텍스트에 회차 N 마스킹 이름이 등장하는지 — 누출 이름 목록(빈 목록 = 안전).

        요약·recap 생성 게이트가 이 검사로 미래 이름을 잡는다(누출 1줄이라도 → 요약 폐기,
        원문 뷰 폴백). **검출은 치환(`mask_text`)과 한 매처**(`_match_spans`)이고 분리자 반경만 더
        넓다(검출 ⊇ 치환 = — 치환이 못 지운 분까지 여기서 잡혀 요약이 폐기된다). 라틴 표면은
        단어 경계, CJK 표면은 분리자-내성 부분매칭. 결정적.
        """
        folded_text, spans_map = _fold_with_map(text)
        leaked: list[str] = []
        seen: set[str] = set()
        for reveal, surface in self._surfaces.get(anime_id, []):
            if not (reveal is None or reveal > boundary_n):
                continue  # 노출 허용(마스킹 아님)
            if surface in seen or not _match_spans(surface, folded_text, spans_map, strict=False):
                continue
            seen.add(surface)
            leaked.append(surface)
        # 철자 변형 — 게이트가 가리는 구간(`spelling_variant_hits`)을 여기서도 누출로 센다(검출 ⊇ 치환).
        for _, surface in spelling_variant_hits(text, self.spelling_variants_at(anime_id, boundary_n)):
            if surface not in seen:
                seen.add(surface)
                leaked.append(surface)
        return leaked

    def spelling_variants_at(
        self, anime_id: int, boundary_n: int
    ) -> tuple[tuple[tuple[str, ...], str], ...]:
        """회차 N의 철자 변형 색인(`policy_spelling_variants`) — 회차마다 한 번만 만든다."""
        key = (anime_id, boundary_n)
        if key not in self._variants:
            self._variants[key] = policy_spelling_variants(self._rows.get(anime_id, ()), boundary_n)
        return self._variants[key]


# ── 철자 변형 축 ───────────────────────────────────────────────────────────────
# 같은 원어 이름의 로마자는 소스마다 흔들린다 — 장음(「Ryuu」·「Ryū」·「Ryu」, 「Souichirou」·「Soichiro」),
# 겹자음(「Ackermann」·「Ackerman」), l/r·v/b. 정책 행은 한 소스의 철자만 싣기 때문에(출연 목록 「Ryuu
# Tadera」), 본문이 다른 철자(「Ryu Tadera」)로 부르면 매처가 그 이름을 보지 못하고 공개 전 회차에 그대로
# 게시됐다. 이 축은 정책 표면과 **낱말마다 철자 키가 같은** 본문 구간을 찾아 그 구간을 표면으로 더한다.
#
# 과차단을 막는 조건이 넷이다.
#   · 키는 장음·겹자음·l/r·v/b만 접는다(`spelling_key`). 다른 소리를 같은 이름으로 보지 않는다.
#   · 여러 낱말 이름이거나 키가 `_VARIANT_SINGLE_MIN_KEY`자 이상인 한 낱말만 — 짧은 한 낱말은 키가 같은
#     보통 낱말·다른 이름이 흔하다(「Rira」·「Lila」).
#   · 이 회차에 **가리지 않는** 표면(공개된 이름·사람 아닌 행·집단 지칭) 가운데 키가 같은 것이 하나라도
#     있으면 그 키는 쓰지 않는다 — 공개된 다른 사람(또는 같은 사람의 공개된 다른 행)을 부른 것일 수 있다.
#   · 본문 구간의 낱말은 표면 낱말이 대문자로 시작하면 대문자로 시작해야 하고, 숫자·밑줄이 붙은 낱말은
#     이름으로 보지 않는다. 표면과 접힘까지 같은 구간은 기존 매처가 이미 잡으므로 더하지 않는다(가린 표면
#     기록이 흔들리지 않게).
# 가려진 사람끼리 키가 같은 경우는 막지 않는다 — 어느 쪽 이름이든 이 회차에 가려야 하는 이름이다.
#
# 공개 근거를 못 찾은 명단·자막 행(`_unevidenced_sentinel`)은 변형을 가리지 않는다. 그런 행에는
# 철자 차이로 근거를 놓친 이름(원천이 1화부터 다른 철자로 부른 최애의 아이 「Ryosuke Sugano」,
# 명단은 「Ryousuke Sugano」)과 아직 원천에 안 나온 이름(미래 인물, 레지스트리가 아직 만들지 않은
# 정체 본명)이 섞여 있고 둘을 가를 열이 없다. 앞쪽은 변형 축이 원천이 공개한 철자까지 전 회차 가려
# 오가림을 만들고, 뒤쪽의 변형 누출은 관측된 적이 없어 보험성 가림으로 보고 뺀다. 그 행의 표면
# 그대로는 기존 매처가 계속 가린다. 막는 쪽에도 넣지 않는다 — 같은 사람의 다른 행(공개 회차가 있는
# 레지스트리 행 등)이 변형을 가리는 것까지 막으면 안 된다.
_VARIANT_SINGLE_MIN_KEY = 6
_VARIANT_WORD_RE = re.compile(r"[" + _LATIN + r"]+")
# 본문에서 한 이름의 낱말 사이로 보는 간격 — 스페이스·탭 런 또는 붙임표(앞뒤 공백 허용). 줄바꿈은 넘지 않는다.
_VARIANT_GAP_RE = re.compile(r"[ \t]*[\-‐-―−－][ \t]*|[ \t]+")
_LATIN_SEP_RE = re.compile(_LATIN_SEP + "+")


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def spelling_key(word: str) -> str:
    """라틴 이름 낱말의 철자 대조 키 — 같은 원어 이름의 로마자 흔들림을 한 키로 접는다.

    부호 제거·소문자·글자만 → 장음(ou·oo·자음 앞 oh → o, uu → u) → 같은 글자 연속 하나로 → l/r·v/b 합침.
    「Ryuu」와 「Ryu」, 「Souichirou」와 「Soichiro」, 「Leno」와 「Reno」가 같은 키다.
    """
    plain = re.sub(r"[^a-z]", "", _fold(word))
    plain = re.sub(r"ou|oo|oh(?=[^aeiou]|$)", "o", plain)
    plain = plain.replace("uu", "u")
    plain = re.sub(r"(.)\1+", r"\1", plain)
    return plain.replace("l", "r").replace("v", "b")


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def _surface_words(surface: str) -> tuple[str, ...]:
    """라틴 표면의 낱말(원래 대소문자) — 라틴 경로가 아닌 표면은 빈 튜플."""
    stripped = (surface or "").strip()
    folded = _fold(stripped)
    if not folded or not folded.isascii():
        return ()
    return tuple(w for w in _LATIN_SEP_RE.split(stripped) if w)


@lru_cache(maxsize=_PATTERN_CACHE_SIZE)
def surface_spelling_key(surface: str) -> tuple[str, ...] | None:
    """표면의 낱말별 철자 키 — 라틴 표면이 아니거나 글자 없는 낱말이 끼면 None."""
    words = _surface_words(surface)
    keys = tuple(spelling_key(w) for w in words)
    if not keys or not all(keys):
        return None
    return keys


def spelling_variant_index(
    masked: Iterable[str], allowed: Iterable[str]
) -> tuple[tuple[tuple[str, ...], str], ...]:
    """가리는 표면 → 철자 키 색인 `((키, 표면), …)` — 위 조건을 통과한 키만, 결정적 정렬.

    `allowed`는 이 회차에 가리지 않는 표면 전부다. 그중 키가 같은 것이 있으면 그 키를 뺀다.
    """
    blocked = {key for surface in allowed if surface and (key := surface_spelling_key(surface))}
    out: dict[tuple[str, ...], str] = {}
    for surface in sorted({s for s in masked if s}, key=lambda s: (-len(s), s)):
        key = surface_spelling_key(surface)
        if key is None or key in blocked:
            continue
        if len(key) == 1 and len(key[0]) < _VARIANT_SINGLE_MIN_KEY:
            continue
        out.setdefault(key, surface)
    return tuple(sorted(out.items()))


def policy_spelling_variants(
    rows: Iterable[NamePolicyRow], boundary_n: int
) -> tuple[tuple[tuple[str, ...], str], ...]:
    """정책 행에서 회차 N의 철자 변형 색인 — 중앙 union(검출)과 물질화 게이트(치환)가 같은 함수를 쓴다.

    가리는 쪽은 **사람 이름 행**(`_masks_surfaces`)의 미공개 표면이고, 나머지 행의 표면은 전부 막는 쪽이다
    (공개된 이름, 사람 아닌 행, 집단 지칭). 공개 근거 없는 명단·자막 sentinel 행(`_unevidenced_sentinel`)은
    어느 쪽에도 넣지 않는다. 소비처가 전부 이 정의 하나를 쓰므로 검출과 치환이 같은 키를 본다.
    """
    masked: list[str] = []
    allowed: list[str] = []
    for row in rows:
        if _unevidenced_sentinel(row):
            continue
        surfaces = [s for s in row.all_surfaces() if s]
        hidden = row.reveal_start is None or row.reveal_start > boundary_n
        (masked if hidden and _masks_surfaces(row) else allowed).extend(surfaces)
    return spelling_variant_index(masked, allowed)


def _unevidenced_sentinel(row: NamePolicyRow) -> bool:
    """공개 근거를 못 찾아 전 회차 가림으로 남은 명단·자막 행인가 — 철자 변형 색인에서 뺀다.

    레지스트리 행(엔티티 이름의 공개 회차가 권위 — 가면↔본명의 본명이 여기 든다)과 어드민 수동 행(의도한
    가림)은 sentinel이어도 그대로 변형까지 가린다. 근거 열이 비지 않은 행은 근거가 있는 행이다.
    """
    if row.reveal_start is not None or row.reveal_basis is not None:
        return False
    return getattr(row.source, "value", row.source) in ("roster", "subtitle")


def spelling_variant_hits(
    text: str, variants: Sequence[tuple[tuple[str, ...], str]]
) -> list[tuple[str, str]]:
    """본문에서 철자 키가 가리는 표면과 같은 구간 — `[(본문 구간, 가리는 표면), …]`, 나온 순서·중복 제거.

    구간은 낱말이 `_VARIANT_GAP_RE` 간격으로만 이어진 것이다. 표면과 접힘까지 같은 구간은 내지 않는다.
    """
    if not text or not variants:
        return []
    by_key = dict(variants)
    lengths = sorted({len(key) for key in by_key}, reverse=True)
    words = [(m.start(), m.end(), m.group()) for m in _VARIANT_WORD_RE.finditer(text)]
    out: dict[str, str] = {}
    for i in range(len(words)):
        for n in lengths:
            window = words[i : i + n]
            if len(window) < n:
                continue
            if not all(_VARIANT_GAP_RE.fullmatch(text[a[1] : b[0]]) for a, b in itertools.pairwise(window)):
                continue
            if not all(w.isalpha() for _, _, w in window):
                continue
            key = tuple(spelling_key(w) for _, _, w in window)
            surface = by_key.get(key)
            if surface is None:
                continue
            surface_words = _surface_words(surface)
            pairs = zip(surface_words, window, strict=True)
            if any(s[:1].isupper() and not w[:1].isupper() for s, (_, _, w) in pairs):
                continue
            literal = text[window[0][0] : window[-1][1]]
            if [_fold(w) for _, _, w in window] == [_fold(s) for s in surface_words]:
                continue  # 표면 그대로 — 기존 매처의 몫.
            out.setdefault(literal, surface)
            break
    return list(out.items())
