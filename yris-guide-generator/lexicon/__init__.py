"""영어 일반어 사전 — 「대문자 낱말이 고유명인가 일반어인가」를 결정적으로 가르는 자산.

이름 어휘 검사(추출)와 원문 부재 용어 검사(번역 심판)가 같은 사전을 읽는다. 사전 없이 코퍼스만으로
판정하면 카드 제목의 제목 표기 일반어(「Siege」·「Tribunal」)가 전부 고유명으로 오인된다 —
프로드 1~37화 실측 오탐 23%. 사전을 넣으면 실제 유입(「Paradis」)만 남는다.
"""

from lexicon.english import is_common_word, same_word, same_word_family

__all__ = ["is_common_word", "same_word", "same_word_family"]
