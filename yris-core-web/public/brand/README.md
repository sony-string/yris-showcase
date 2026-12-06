# 브랜드 로고 원본 (FDH-149 · ARCH-FDH-149 §6 D-4)

이 폴더의 파일은 **각 사 공식 배포처에서 받은 원본을 무수정으로** 둔다. 규격 준수 증빙이 파일 자체다.
파일을 고치지 않는다 — 크기·여백은 CSS(`src/blocks/*LinkButton.tsx`)가 정한다.

| 파일                      | 출처                                                                                                                                                            | 수령일     |
| ------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------- |
| `Full_Logo_Green_RGB.svg` | https://developer.spotify.com/documentation/design → Download Full Logo (`2024-spotify-full-logo.zip`)                                                          | 2026-09-15 |
| `yt_icon_red_digital.png` | https://brand.youtube/youtube-icon → Core YouTube icon (`youtube-icon.zip` · `Digital/01 Red/`)                                                                 | 2026-09-15 |
| `tmdb_blue_short.svg`     | https://www.themoviedb.org/about/logos-attribution → Alt short (blue) - SVG (`blue_short-8e7b30f73a4020692ccca9c88bafe5dcb6f8a62a4c6bc55cd9ba82bb2cd95f6c.svg`) | 2026-10-12 |

- YouTube zip에는 SVG가 없다(벡터는 ai·eps) — 웹용 디지털 PNG 원본을 그대로 쓴다. 다른 형식으로 변환하지 않는다(재그리기 금지 — PRD FR-3).
- 각 사가 배포본을 갱신하면 파일을 교체하고 위 표의 수령일을 갱신한다 — 최소 크기·여백 규정도 함께 재점검(장부 SD-1 구속).
- 로고 색·최소 크기·여백 규정의 정본은 `yris-docs/story/fdh-149-삽입곡-브랜드-버튼/prd.md` FR-6·FR-7.
- TMDB 로고는 공통 푸터(`src/components/Footer.tsx`)의 TMDB 고지 옆에 쓴다. 푸터가 없는 이벤트 화면은 출처 줄(`src/routes/-event/student-council/Credit.tsx`)에서 같은 로고·고지를 쓴다. 원래 파일명 뒤 해시는 파일 내용의 SHA-256과 같다 — 받은 원본 그대로라는 증빙이다. 파일명 앞 `tmdb_`만 붙였다(출처 표시). TMDB 표기 의무의 정본은 `yris-docs/context/constraints.md` C-6.
