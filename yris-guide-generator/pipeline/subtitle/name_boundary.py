"""공백 없는 일본어 대사에서 이름 조각이 **낱말로** 불렸는가 — 문자 체계 경계 검사(결정적).

대사 스캔의 엄격 매처는 가타카나 경계만 본다. 전체 이름(「ロロノア・ゾロ」)은 그것으로 충분하지만, 성이나
이름 한쪽(「ルビー」·「伏黒」·「しのぶ」)은 무관한 낱말 안에서도 같은 글자열로 나온다 —
「スター~~~ト」의 「スター」, 「フォル盆地」의 「フォル」, 「マッドな」의 「マッド」. 그런 자리를 이름
호명으로 세면 아직 안 밝혀진 이름이 열린다. 그래서 조각마다 앞뒤 글자의 문자 체계를 본다:

  - 왼쪽: 가타카나로 시작하는 조각 앞은 가타카나가 아니어야 하고(바로 앞의 물결표 덩어리는 건너뛰고 본다),
    한자로 시작하면 앞이 한자가 아니어야 하며, 히라가나로 시작하면 앞이 히라가나도 한자도 아니어야 한다.
    흔한 가타카나 낱말이 곧 이름인 표기(「キング」)는 앞이 한자여도 안 된다 — 한자어와 이은 합성어다.
  - 뒤에 숫자와 단위(가타카나 두 글자 이상·「%」)가 붙으면 분량이다(「リン800グラム」). 숫자 뒤가 셈말 한자면
    (「1人」·「2等兵」) 호명으로 받는다.
  - 오른쪽(가타카나로 끝나는 조각): 다음 글자가 가타카나면 안 된다. 물결표 덩어리 뒤가 가타카나여도 안
    된다(늘인 낱말이다). 다음이 한자면 그 한자 덩어리가 직함이어야 하고(「ジーク戦士長」은 되고
    「フォル盆地」는 안 된다), 히라가나면 조사·계사·호칭으로 시작해야 한다.
  - 오른쪽(한자로 끝나는 조각): 3자 이상이면 다음이 한자가 아니어야 하고(직함이면 예외), 2자면 다음이 줄 끝·
    문장부호·조사·호칭·가타카나·라틴 중 하나여야 한다 — 두 글자 한자는 더 긴 한자어의 앞머리일 몫이 크다.
  - 오른쪽(히라가나로 끝나는 조각): 다음이 줄 끝·문장부호·조사·호칭·가타카나·한자·라틴 중 하나여야 한다.

직함은 이름 뒤에 붙는 호칭·직함 목록, 끝 글자가 직함인 한자 덩어리, 그리고 조각을 만드는 쪽이 이름에서
떼어 내는 직함 낱말(`TITLE_WORDS` — 「フォル爺」의 「爺」)과 무리 낱말(「三池班」의 「班」)이다. 직함 낱말을
떼어 조각을 만들어 놓고 여기서 받지 않으면 「フォル爺は」 같은 호명을 놓친다. 한 글자 직함(「王」·「爺」)은
뒤 한자 덩어리 전체가 그 낱말일 때만 받는다 — 「王国」의 「王」은 직함이 아니다.

조사 목록은 이름 바로 뒤에 흔히 오는 것을 넓게 받는다(「ルビーじゃない」·「ルビーなら」·「ルビーまで」·
「カリナおばさん」). 이 조각이 이름 정책 표면이 되면 전체 표기 스캔(엄격 매처 — 가타카나 경계만 본다) 대신
이 검사로만 찾으므로, 여기서 진짜 호명을 놓치면 엄격 매처가 잡던 공개가 늦어진다. 막는 것은 낱말 안의 같은
글자열뿐이다(「マッドな」의 형용 어미 「な」).

호칭 앞에서만 받는 두 갈래(`kana_honorific_hit`·`honorific_hit`)는 위 검사로도 오탐이 나는 조각용이다 —
두 글자 히라가나 이름(「なほ」)은 문법 요소와 같은 글자이고, 한자 성명을 2|나머지로 자른 추정 조각(「白鳥」)은
일반 한자어와 같은 글자다. 바로 뒤에 인칭 호칭이 붙은 자리만 이름 호명으로 본다.

동사·형용사 끝 모양인 세 글자 이상 히라가나 이름(「わたる」·「しのぶ」·「ひかる」 — 「渡る」·「忍ぶ」·
「光る」와 같은 글자)은 `kana_word_hit`으로 찾는다. 위 경계 검사를 지킨 자리 가운데 뒤가 줄 끝·문장부호·
공백·호칭·직함인 자리만 받는다 — 동사는 거의 늘 조사·어미를 달고(「この橋 わたるか」) 부르는 이름은 끊어서
쓴다(「わたる 11時方向」·「わたる!」). 조사가 붙은 호명(「わたるは」)은 놓치지만 그 이름의 부름말·호칭이 곧
나온다.

입력 줄은 NFKC로 접힌 대사(화자 표기를 뗀 줄)다. 순수 함수(DB 무접근·LLM 0).
"""

from __future__ import annotations

import re
import unicodedata

_KANJI = "一-鿿㐀-䶿々〆ヶ"
_KATAKANA_LETTER = re.compile(r"[ァ-ヺヽヾー]")
_KATAKANA_WORD = re.compile(r"[ァ-ヺヽヾー]+")
_KANJI_LETTER = re.compile(f"[{_KANJI}]")
_HIRAGANA_LETTER = re.compile(r"[ぁ-ゖ]")
_KANJI_RUN = re.compile(f"^[{_KANJI}]+")
# 물결표 — 「アイシャ~」처럼 이름 끝을 늘이기도 하고 「スター~~~ト」처럼 낱말 가운데를 늘이기도 한다.
_ELONGATION = frozenset("~〜～")

# 이름 바로 뒤에 오는 호칭·직함 — 이 뒤에서 조각이 끝나면 낱말 경계로 본다.
_HONORIFICS = (
    "さん", "くん", "君", "ちゃん", "様", "さま", "殿", "氏", "先生", "先輩", "せんせい", "せんぱい", "たち",
    "達", "隊長", "班長", "兵長", "団長", "分隊長", "司令", "教官", "会長", "部長", "少佐", "中尉", "大尉",
    "少尉", "中佐", "大佐", "博士", "所長", "社長", "嬢", "姫", "王子", "陛下", "上官", "っち", "たん", "卿",
    "殿下",
)
_KATAKANA_NAME_TITLES = (
    "卿", "殿下", "陛下", "閣下", "様", "殿", "君", "氏", "達", "家", "先生",
    "先輩", "博士", "隊長", "副隊長", "小隊長", "班長", "団長", "兵長", "分隊長", "司令", "総督",
    "将軍", "管理官", "長官", "局長", "所長", "社長", "会長", "部長", "大佐", "中佐", "少佐",
    "大尉", "中尉", "少尉", "教官", "王子", "王女", "皇子", "皇女", "姫", "嬢", "夫人",
    "一家", "師匠", "大臣", "監督", "選手", "捜査官", "刑事", "警部", "隊員", "さん", "くん",
    "ちゃん", "さま",
)
# 이름에서 떼어 내는 직함 낱말 — 조각이 될 수 없고(`name_fragments`), 이름 바로 뒤의 한자 덩어리가 이
# 낱말이면 직함으로 받는다. 가타카나 직함(「ドクター」·「キング」)은 조각 자격에만 쓰인다 — 가타카나 조각
# 뒤의 가타카나는 어차피 낱말 경계가 아니다.
TITLE_WORDS = frozenset(
    {
        "博士", "様", "爺", "婆", "姫", "殿", "卿", "王", "王子", "先生", "隊長", "班長", "団長", "教官",
        "兵長", "司祭", "伯爵", "公爵", "男爵", "子爵", "侯爵", "殿下", "陛下", "閣下", "将軍", "師匠",
        "親分", "社長", "首相", "宰相", "総理", "大統領", "皇帝", "国王", "女王", "長老", "族長", "当主",
        "ドクター", "ミスター", "ミセス", "ミス", "キング", "クイーン", "プリンス", "プリンセス", "ボス",
        "マスター", "キャプテン", "サー", "レディ",
    }
)
# 그 자체로 흔한 가타카나 낱말인 직함 — 이 낱말이 곧 원어 전체명인 인물(「キング」·「ボス」·「マスター」)은
# 앞에 한자가 붙은 자리를 호명으로 보지 않는다. 한자어와 이은 합성어다(「上腕二頭キング」 — 괴인 이름,
# 「大ボス」). 다른 가타카나 이름은 앞 한자를 막지 않는다 — 성(「日比野カフカ」)·직함(「騎士ユリウス」)·
# 부사(「当然リヴァイ」) 뒤의 호명이 흔하다.
COMMON_KATAKANA_WORDS = frozenset(word for word in TITLE_WORDS if re.fullmatch(r"[ァ-ヺー]+", word))
# 이름 뒤에 숫자와 단위가 붙으면 이름이 아니라 분량이다 — 「リン800グラム」(원소 인 800그램). 단위는 숫자
# 뒤의 가타카나 두 글자 이상(셈말 「ヶ」·「ヵ」로 시작하는 것은 뺀다)이나 「%」다. 숫자 뒤가 셈말 한자면
# (「クリスタ1人」·「フロイデンベルク2等兵」·「デイビッド5分」) 호명이 맞다.
_MEASURE_AFTER = re.compile(r"\d+(?:[.,]\d+)*(?:[ァ-ヴヷ-ヺ][ァ-ヺー]|%)")
# 이름 바로 뒤에 붙어 그 사람의 무리를 이르는 한자 덩어리 — 「三池班」·「ゲンブ一派」.
_GROUP_RUNS = frozenset({"班", "隊", "組", "一派", "一味", "一族", "一門", "軍"})
# 직함 한자 덩어리의 끝 글자 — 「戦士長」·「司令官」·「伯爵」. 「盆地」 같은 지명·사물은 여기서 갈린다.
_TITLE_ENDINGS = frozenset("長官様殿君氏卿将督士師王姫妃嬢爵帥")
# 조각 뒤에 와도 되는 히라가나 — 조사·계사·호칭·친족 호칭의 첫머리. 「な」 홀로는 받지 않는다(형용 어미).
_KANA_AFTER_NAME = (
    "は", "が", "を", "に", "の", "と", "も", "へ", "や", "か", "よ", "ね", "ぞ",
    "ぜ", "っ", "で", "だ", "さん", "くん", "ちゃん", "さま", "たち", "って", "ってば",
    "じゃ", "なら", "まで", "しか", "こそ", "くらい", "ぐらい", "ほど", "より", "から", "だけ", "とか",
    "など", "なんか", "なんて", "さえ", "すら", "ばかり", "どの", "おじ", "おば", "じい", "ばあ",
)
_PUNCTUATION = frozenset("!?！？…、。,.・･ 　「」『』()（）〜～ー-―\"'“”♪")
# 호칭 앞에서만 받는 조각의 뒤 — 인칭 호칭만 본다(직함·조사는 안 받는다).
_PERSONAL_HONORIFICS = (
    "さん", "くん", "君", "ちゃん", "さま", "様", "殿", "氏", "先輩", "先生", "せんぱい", "せんせい",
)
_KANA_NAME_HONORIFICS = ("さん", "くん", "ちゃん", "さま", "様", "先輩", "先生")
# 동사 기본형(く·ぐ·す·つ·ぬ·ぶ·む·る)과 형용사(い)의 끝 글자 — 이 글자로 끝나는 히라가나 이름은 끊어 쓴
# 자리만 받는다.
_VERB_LIKE_ENDINGS = frozenset("くぐすつぬぶむるい")
_KANA_WORD_MIN_CHARS = 3
_HIRAGANA_WORD = re.compile(r"[ぁ-ゖ]+")


# 한자 사이에서 낱말을 잇는 작은 「ヶ」와 큰 「ケ」는 같은 글자를 달리 적은 것이다 — 출연 목록과 자막이 한
# 집안의 성도 서로 다르게 적는다(「桐ケ谷」·「桐ヶ谷」). NFKC는 둘을 접지 않으므로 이름을 대조하는 자리에서만
# 하나로 접는다. 둘 다 가타카나라 경계 검사의 문자 체계는 그대로이고, 글자 수가 같아 줄 번호·위치도 그대로다.
# 접은 꼴은 대조 좌표일 뿐이다 — 산출 표기는 원래 표기를 쓴다.
_NAME_LINK_FOLD = str.maketrans({"ヶ": "ケ"})


def fold_name_link(text: str) -> str:
    """이름 대조 좌표 — 작은 「ヶ」를 「ケ」로 접는다(「桐ヶ谷紗都子」와 「桐ケ谷紗都子」가 같은 꼴)."""
    return text.translate(_NAME_LINK_FOLD)


def script_of(ch: str) -> str:
    """글자 하나의 문자 체계 — "kata"·"kanji"·"hira"·"latin"·"other"(빈 문자열이면 "")."""
    if not ch:
        return ""
    if _KATAKANA_LETTER.fullmatch(ch):
        return "kata"
    if _KANJI_LETTER.fullmatch(ch):
        return "kanji"
    if _HIRAGANA_LETTER.fullmatch(ch):
        return "hira"
    if ch.isascii() and ch.isalnum():
        return "latin"
    return "other"


def _neighbor_script(ch: str) -> str:
    """경계 판정용 — 물결표는 가타카나 쪽으로 본다(늘인 가타카나 낱말의 일부다)."""
    return "kata" if ch in _ELONGATION else script_of(ch)


def _title_run(rest: str) -> bool:
    """조각 바로 뒤의 한자 덩어리가 직함·무리 낱말인가(「戦士長」·「爺」·「班」) — 「盆地」는 아니다."""
    match = _KANJI_RUN.match(rest)
    if match is None:
        return False
    run = match.group()
    return run[-1] in _TITLE_ENDINGS or run in TITLE_WORDS or run in _GROUP_RUNS


def _fits_at(text: str, start: int, fragment: str) -> bool:
    end = start + len(fragment)
    first, last = script_of(fragment[0]), script_of(fragment[-1])
    next_override: str | None = None
    if last == "kata":
        # 물결표 덩어리 뒤를 본다 — 뒤가 줄 끝이나 가타카나 아닌 글자면 늘인 호명(「アイシャ~」)이고,
        # 가타카나면 늘인 낱말(「スター~~~ト」)이라 물결표 자체를 다음 글자(가타카나 취급)로 둔다.
        stretched = end
        while stretched < len(text) and text[stretched] in _ELONGATION:
            stretched += 1
        if stretched > end and (stretched >= len(text) or script_of(text[stretched]) != "kata"):
            end = stretched
            next_override = text[end] if end < len(text) else ""
    left = start
    if first == "kata":
        while left > 0 and text[left - 1] in _ELONGATION:
            left -= 1
    previous = text[left - 1] if left > 0 else ""
    following = next_override if next_override is not None else (text[end] if end < len(text) else "")
    rest = text[end:]

    previous_script = _neighbor_script(previous)
    if first == "kata" and previous_script == "kata":
        return False
    if previous_script == "kanji" and fragment in COMMON_KATAKANA_WORDS:
        return False
    if _MEASURE_AFTER.match(text, end):
        return False
    if first == "kanji" and previous_script == "kanji":
        return False
    if first == "hira" and previous_script in ("hira", "kanji"):
        return False
    if first == "latin" and previous_script == "latin":
        return False

    titled = rest.startswith(_HONORIFICS) or rest.startswith(_KATAKANA_NAME_TITLES) or _title_run(rest)
    following_script = _neighbor_script(following)
    if last == "kata":
        if following_script == "kata":
            return False
        if following_script == "kanji":
            return titled
        if following_script == "hira":
            return rest.startswith(_KANA_AFTER_NAME)
        return True
    if last == "latin":
        return following_script != "latin"
    if last == "kanji":
        if len(fragment) <= 2:
            return (
                following == ""
                or following in _PUNCTUATION
                or titled
                or rest.startswith(_KANA_AFTER_NAME)
                or following_script in ("kata", "latin")
            )
        return following_script != "kanji" or titled
    if last == "hira":
        return (
            following == ""
            or following in _PUNCTUATION
            or titled
            or rest.startswith(_KANA_AFTER_NAME)
            or following_script in ("kata", "kanji", "latin")
        )
    return True


def boundary_hit(text: str, fragment: str) -> bool:
    """`text`(NFKC 대사 한 줄) 안에서 `fragment`가 앞뒤 문자 체계 경계를 지키며 한 번이라도 나오는가."""
    if not fragment:
        return False
    start = text.find(fragment)
    while start != -1:
        if _fits_at(text, start, fragment):
            return True
        start = text.find(fragment, start + 1)
    return False


def compound_only(text: str, surface: str) -> bool:
    """가타카나 한 낱말 표기가 그 줄(대사 한 줄)에서 **모든 자리에서** 더 긴 말의 일부로만 쓰였나.

    전체 표기 스캔(엄격 매처 — 가타카나 경계만 본다)이 찾은 표기에 거는 확인이다. 뒤에 숫자·단위가 붙은
    분량(「リン800グラム」)과, 흔한 가타카나 낱말인 이름 앞에 한자가 붙은 합성어(「上腕二頭キング」)는 호명이
    아니다. 가타카나로만 된 표기가 아니면(구분자·한자·라틴이 섞이면) 늘 거짓이다. 앞뒤가 가타카나가 아닌
    자리가 하나도 없으면(접힘 차이) 거짓 — 엄격 매처의 판정을 그대로 둔다.
    """
    folded = unicodedata.normalize("NFKC", text or "")
    word = unicodedata.normalize("NFKC", surface or "").strip()
    if not word or not _KATAKANA_WORD.fullmatch(word):
        return False
    seen = False
    start = folded.find(word)
    while start != -1:
        end = start + len(word)
        previous = folded[start - 1] if start > 0 else ""
        following = folded[end] if end < len(folded) else ""
        if script_of(previous) != "kata" and script_of(following) != "kata":
            seen = True
            compound = _MEASURE_AFTER.match(folded, end) is not None or (
                script_of(previous) == "kanji" and word in COMMON_KATAKANA_WORDS
            )
            if not compound:
                return False
        start = folded.find(word, start + 1)
    return seen


def verb_like_kana(fragment: str) -> bool:
    """세 글자 이상 히라가나 조각이 동사 기본형·형용사 끝 모양인가(「わたる」·「しのぶ」·「あおい」).

    「う」로 끝나는 꼴은 넣지 않는다 — 장음으로 끝나는 이름(「りょう」·「しゅう」)이 흔하고, 「う」 동사와
    같은 글자인 세 글자 이름은 드물다.
    """
    return (
        len(fragment) >= _KANA_WORD_MIN_CHARS
        and _HIRAGANA_WORD.fullmatch(fragment) is not None
        and fragment[-1] in _VERB_LIKE_ENDINGS
    )


def kana_word_hit(text: str, fragment: str) -> bool:
    """동사·형용사 끝 모양인 히라가나 이름 — 경계 검사를 지키고 뒤가 줄 끝·문장부호·공백·호칭·직함인 자리."""
    if not fragment:
        return False
    start = text.find(fragment)
    while start != -1:
        rest = text[start + len(fragment) :]
        following = rest[:1]
        stands_alone = (
            following == ""
            or following in _PUNCTUATION
            or rest.startswith(_HONORIFICS)
            or rest.startswith(_KATAKANA_NAME_TITLES)
            or _title_run(rest)
        )
        if stands_alone and _fits_at(text, start, fragment):
            return True
        start = text.find(fragment, start + 1)
    return False


def kana_honorific_hit(text: str, fragment: str) -> bool:
    """두 글자 히라가나 이름 — 앞이 가나·한자가 아니고 바로 뒤에 인칭 호칭이 붙은 자리만(「なほちゃん」)."""
    if not fragment:
        return False
    start = text.find(fragment)
    while start != -1:
        previous = text[start - 1] if start > 0 else ""
        if script_of(previous) not in ("hira", "kanji", "kata") and text[start + len(fragment) :].startswith(
            _KANA_NAME_HONORIFICS
        ):
            return True
        start = text.find(fragment, start + 1)
    return False


def honorific_hit(text: str, fragment: str) -> bool:
    """추정 조각 — 앞이 한자가 아니고 바로 뒤에 인칭 호칭이 붙은 자리만(「白鳥さん」)."""
    if not fragment:
        return False
    start = text.find(fragment)
    while start != -1:
        previous = text[start - 1] if start > 0 else ""
        if script_of(previous) != "kanji" and text[start + len(fragment) :].startswith(_PERSONAL_HONORIFICS):
            return True
        start = text.find(fragment, start + 1)
    return False
