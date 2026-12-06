"""이름 노출 사실의 **표면 필드** 계약 — 서술문 거부·표기 보존·언어 코드 스탬프.

자막 derive의 이름 노출 사실은 두 값을 함께 낸다: 사람이 읽는 **서술**(`content`)과 그 회차에
실제로 불린 **이름 표면**(`name_surface`). 종전엔 서술 하나뿐이라 그 문자열이 그대로 이름 정책의
키가 되고 reveal 하향의 근거 토큰이 됐는데, 서술은 회차마다 형식·언어가 갈린다 —
일본어 서술문·한국어 완성문·이름 뒤에 '이름 노출'을 붙인 구까지 한 테이블에 섞였다. 문장은 어떤
본문 표면과도 매칭되지 않으므로 그 회차의 마스킹 해제도, reveal 하향도 전부 무력해진다.

그래서 표면 자리에는 **이름만** 들어온다. 서술이 표면 자리에 오면 받지 않고(격리 관례 — 그 값만
버리고 사실 자체는 서술로 남긴다) 근거로도 쓰지 않는다. 실패 방향은 과차단이다: 표면을 잃으면
하향 근거가 없어져 그 이름은 계속 가려진다(노출이 아니라 차단 쪽으로 실패한다).

언어 태그는 **코드 스탬프**다 — 모델이 말한 언어를 믿지 않고 표면의 문자 스크립트에서 결정한다.
회차 좌표를 코드가 찍는 것과 같은 규율이고, 태그가 표면과 어긋나면 교차 스크립트 연결이 통째로
엇나가기 때문이다.
"""

from __future__ import annotations

import re
import unicodedata

# 언어 태그(닫힌 집합 — 표면 스크립트에서 코드가 찍는다).
LANG_KO = "ko"
LANG_JA = "ja"
LANG_EN = "en"
LANG_UNKNOWN = ""

# 이름 표면의 상한. 사람 이름은 어느 언어에서도 이 폭을 넘지 않고, 넘는 값은 예외 없이 서술이다.
MAX_SURFACE_CHARS = 20
MAX_SURFACE_TOKENS = 3

_HANGUL = re.compile(r"[가-힣ᄀ-ᇿ㄰-㆏ꥠ-꥿ힰ-퟿]")
_KANA = re.compile(r"[぀-ヿ]")
_HAN = re.compile(r"[㐀-䶿一-鿿豈-﫿]")
_LATIN = re.compile(r"[A-Za-z]")

# 문장 종결·인용 부호. 이름에는 쓰이지 않고 서술에는 거의 반드시 붙는다.
_SENTENCE_PUNCT = re.compile(r"[.。!?！？…、,，:：;；\"'‘’“”「」『』()（）\[\]{}<>]")

# 「이름이 알려졌다」를 뜻하는 서술 표지의 **닫힌 집합**. 이름 어휘 목록이 아니라 서술 판별 규칙이라
# 이름 우주(중앙 union)와 무관하다 — 여기 실린 낱말이 표면에 있으면 그 값은 이름이 아니라 그 이름을
# 설명하는 문장이다. 넉넉한 쪽이 안전하다: 오탐의 대가는 하향 근거 1건 손실(= 계속 마스킹)이고,
# 누락의 대가는 문장이 정책 키로 승격해 그 회차 마스킹이 통째로 무력해지는 것이다.
_NARRATION_MARKERS: tuple[str, ...] = (
    # 한국어
    "이름", "이릅", "노출", "밝힌", "밝혀", "알려", "등장", "언급", "불린", "불리", "호칭", "판명",
    "소개", "공개",
    # 일본어
    "名前", "名乗", "呼ば", "呼ぶ", "判明", "言及", "紹介", "明かさ", "分かる",
    # 영어(소문자 비교)
    "name", "named", "reveal", "mention", "introduc", "call",
)


def normalize_surface(raw: str) -> str:
    """표면 표기 보존 정규화 — 유니코드 NFC + 앞뒤 공백 제거 + 내부 공백 1칸 접힘.

    표기 자체는 **원문 그대로** 둔다(로마자화·번역·대소문자 변환 없음). 표면이 게이트 매처의 입력이
    되므로 여기서 표기를 바꾸면 그 이름이 본문에서 매칭되지 않는다. 접는 것은 유니코드 표현 흔들림과
    공백뿐이고, 그 둘은 매처가 어차피 접는 축이다.
    """
    return re.sub(r"\s+", " ", unicodedata.normalize("NFC", raw)).strip()


def is_narration(surface: str) -> bool:
    """표면 자리에 온 값이 이름이 아니라 **서술**인지 — 결정적 판별.

    다섯 갈래 중 하나라도 걸리면 서술로 본다: ⓐ 서술 표지 포함 ⓑ 문장 종결·인용 부호 포함
    ⓒ 공백 토큰이 상한 초과 ⓓ 길이 상한 초과 ⓔ 빈 값. 공백 없는 문장(일본어 서술문)은 ⓐ와 ⓓ가
    받고, 짧은 한국어 구('코비 이름 노출')는 ⓐ가 받는다.
    """
    text = normalize_surface(surface)
    if not text:
        return True
    if len(text) > MAX_SURFACE_CHARS:
        return True
    if len(text.split(" ")) > MAX_SURFACE_TOKENS:
        return True
    if _SENTENCE_PUNCT.search(text):
        return True
    lowered = text.lower()
    return any(marker in lowered for marker in _NARRATION_MARKERS)


def accept_surface(raw: str) -> str:
    """표면 자리 값 → 채택 표면(빈 문자열 = 거부).

    거부는 사실 전체를 버리는 것이 아니다 — 서술(`content`)은 그대로 남고 이 사실이 이름 정책·reveal
    하향의 근거가 되지 못할 뿐이다(과차단 방향).
    """
    text = normalize_surface(raw)
    return "" if is_narration(text) else text


def surface_language(surface: str) -> str:
    """표면 스크립트 → 언어 태그(코드 스탬프). 한글 > 가나·한자 > 라틴 순으로 판정.

    한글이 섞이면 한국어 표기다(한자 병기 이름도 한국어 뷰의 표면으로 쓰인다). 가나·한자만이면
    일본어, 라틴만이면 영어, 어느 쪽도 아니면 미상(빈 문자열)이다. 미상 표면도 정책·하향에는 쓰인다 —
    태그는 교차 스크립트 연결의 진단 축이지 자격 조건이 아니다.
    """
    text = normalize_surface(surface)
    if not text:
        return LANG_UNKNOWN
    if _HANGUL.search(text):
        return LANG_KO
    if _KANA.search(text) or _HAN.search(text):
        return LANG_JA
    if _LATIN.search(text):
        return LANG_EN
    return LANG_UNKNOWN
