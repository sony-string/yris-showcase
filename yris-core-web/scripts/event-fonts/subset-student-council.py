#!/usr/bin/env python3
"""
경로: scripts/event-fonts/subset-student-council.py

학생회 이벤트(/event/student-council) 전용 웹폰트를 만든다 — 화면과 공유 미리보기 원판, 결과 카드
이미지(canvas, src/routes/-event/student-council/share/draw-result-card.ts)에 쓰는 글자만 남긴 woff2 4벌을
public/fonts/event/ 에 쓴다. 카드도 이 글꼴로 그리므로 카드 문구를 바꿔도 다시 돌린다.

  - Black Han Sans Regular, Gothic A1 Black·Bold·Medium (Google Fonts, SIL OFL 1.1)
  - 남길 글자: src/locales/ko.json·en.json 중 키가 `event.studentCouncil.`·`meta.eventStudentCouncil.`·
    `event.share.`로 시작하는 값 전부 + 아래 EXTRA(locale 밖의 미리보기 원판 글자·기호)
    + 인쇄 가능한 ASCII 전부(주소·영어)
  - 한글·자간에 쓰는 레이아웃 기능(GSUB·GPOS)은 fontTools 기본값대로 남기고 힌팅은 뺀다

원본 TTF는 google/fonts 저장소에서 받는다(빌드에 물리지 않는다 — 문구를 바꾸면 손으로 다시 돌리고
결과 woff2를 커밋한다).

  https://raw.githubusercontent.com/google/fonts/main/ofl/blackhansans/BlackHanSans-Regular.ttf
  https://raw.githubusercontent.com/google/fonts/main/ofl/gothica1/GothicA1-{Black,Bold,Medium}.ttf

돌리는 법 — 전역 설치 말고 가상환경에서:

  python3 -m venv /tmp/venv-fonts
  /tmp/venv-fonts/bin/pip install fonttools brotli
  /tmp/venv-fonts/bin/python -I scripts/event-fonts/subset-student-council.py <원본 TTF 폴더>

원본 폴더 안에서 파일 이름으로 찾으므로(하위 폴더 포함) google/fonts 배치 그대로 둬도 된다.
"""

import json
import sys
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parents[2]
LOCALES = [ROOT / 'src/locales/ko.json', ROOT / 'src/locales/en.json']
KEY_PREFIXES = ('event.studentCouncil.', 'meta.eventStudentCouncil.', 'event.share.')
OUT_DIR = ROOT / 'public/fonts/event'

# 원본 TTF 파일 이름 → 출력 woff2 이름(화면이 /fonts/event/<이름>으로 읽는다 — 바꾸지 말 것)
FONTS = {
    'BlackHanSans-Regular.ttf': 'BlackHanSans-Regular.subset.woff2',
    'GothicA1-Black.ttf': 'GothicA1-Black.subset.woff2',
    'GothicA1-Bold.ttf': 'GothicA1-Bold.subset.woff2',
    'GothicA1-Medium.ttf': 'GothicA1-Medium.subset.woff2',
}

# locale 밖에서 쓰는 글자 — 화면 문구는 모두 locale에 있다(TMDB 고지는 영어 원문이라 ASCII로 덮인다)
EXTRA = [
    # 기호
    '✔→·「」',
]

ASCII = ''.join(chr(code) for code in range(0x20, 0x7F))


def collect_text():
    text = [ASCII, *EXTRA]
    for path in LOCALES:
        messages = json.loads(path.read_text(encoding='utf-8'))
        text += [
            value
            for key, value in messages.items()
            if key.startswith(KEY_PREFIXES) and isinstance(value, str)
        ]
    return ''.join(text)


def find_source(src_dir, name):
    matches = sorted(src_dir.rglob(name))
    if not matches:
        sys.exit(f'원본을 찾지 못했다: {name} ({src_dir} 아래)')
    return matches[0]


def make_options():
    options = subset.Options()
    options.flavor = 'woff2'
    options.hinting = False
    options.desubroutinize = True
    # 기본(0~6)에 라이선스 설명·주소(13·14)를 더 남긴다
    options.name_IDs = [0, 1, 2, 3, 4, 5, 6, 13, 14]
    return options


def main():
    if len(sys.argv) != 2:
        sys.exit('사용법: python -I subset-student-council.py <원본 TTF 폴더>')
    src_dir = Path(sys.argv[1]).resolve()
    chars = sorted(set(collect_text()) - {'\n', '\t'})
    wanted = [char for char in chars if not char.isspace()]
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    print(f'남길 글자 {len(chars)}자')
    for source_name, out_name in FONTS.items():
        font = TTFont(find_source(src_dir, source_name))
        cmap = font.getBestCmap()
        missing = ''.join(char for char in wanted if ord(char) not in cmap)

        subsetter = subset.Subsetter(make_options())
        subsetter.populate(unicodes=[ord(char) for char in chars])
        subsetter.subset(font)
        out_path = OUT_DIR / out_name
        font.flavor = 'woff2'
        font.save(out_path)

        glyphs = len(font.getGlyphOrder())
        size_kb = out_path.stat().st_size / 1024
        line = f'{out_name:40} {size_kb:7.1f} KB  글립 {glyphs}'
        if missing:
            line += f'  (원본에 없는 글자: {missing})'
        print(line)


if __name__ == '__main__':
    main()
