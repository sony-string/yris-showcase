import { tmdbImageUrl, type LocalizedText } from './frieren-episodes'

/**
 * 같이보기 갈래의 장면 줄 — 운영 같이보기 작품 목록에 있는 작품마다 회차 장면 한 장(가로 16:9)
 * (`temp/landing/R4-closing-stills.md`).
 *
 * 출처: TMDB `/3/tv/{id}/season/1`의 `still_path`와 `/3/tv/{id}/season/1/episode/{n}/images`의 stills,
 * 2026-10-15 조회. 저절로 흐르는 자리라 **시즌 1의 1~3화 스틸만** 쓴다(BRIEF §1-3 · constraints C-1 취지).
 * 배경(backdrop)은 뒷 시즌 인물이 섞일 수 있어 쓰지 않는다. 원본을 열어 피·노출·방송사 워터마크·글자·어두운
 * 컷·4화 이후 인물 컷을 뺐다. `animeId`는 우리 작품 id다 — 같이보기 작품 목록(`animeId`)과 맞춰 걸러 낸다.
 * 런타임에 TMDB API는 부르지 않는다 — `image.tmdb.org` 정적 주소만 핫링크한다(푸터에 TMDB 고지가 있다).
 */

export interface CowatchScene {
  /** 우리 작품 id(작품 목록 `animeId`). */
  animeId: number
  /** 작품 이름 — 칸 아래 한 줄에 들어가게 영어는 짧은 표기다. */
  title: LocalizedText
  /** 시즌 1 회차(1~3). */
  episode: 1 | 2 | 3
  /** TMDB 스틸 경로(`/xxx.jpg`). */
  path: string
}

// 흐르는 순서 — 옆 칸끼리 색이 갈리게 섞었다(어두운 칸 · 밝은 칸이 번갈아 온다).
export const COWATCH_SCENES: readonly CowatchScene[] = [
  // 원펀맨(TMDB 63926) 1화 — 주먹을 뻗는 사이타마.
  {
    animeId: 12,
    title: { ko: '원펀맨', en: 'One-Punch Man' },
    episode: 1,
    path: '/r5LjUXSYANLC5f6X9qgvAjeEP2X.jpg',
  },
  // 장송의 프리렌(TMDB 209867) 1화 — 맑은 하늘 아래 마을의 프리렌.
  {
    animeId: 6,
    title: { ko: '장송의 프리렌', en: 'Frieren' },
    episode: 1,
    path: '/973r2kIr8Vg1KsrCOI1j0gAbJz1.jpg',
  },
  // 나 혼자만 레벨업(TMDB 127532) 3화 — 노을 진 하늘 아래 성진우.
  {
    animeId: 11,
    title: { ko: '나 혼자만 레벨업', en: 'Solo Leveling' },
    episode: 3,
    path: '/k2ZJYbwUzBW7HNNMMmWBv3r8RhT.jpg',
  },
  // 사카모토 데이즈(TMDB 207332) 2화 — 손가락으로 가리키는 아오이.
  {
    animeId: 16,
    title: { ko: '사카모토 데이즈', en: 'Sakamoto Days' },
    episode: 2,
    path: '/oEE5uaOpal0SleMPXy8mRxyusgw.jpg',
  },
  // 신세기 에반게리온(TMDB 890) 1화 — 초호기 앞의 리츠코·신지·미사토.
  {
    animeId: 19,
    title: { ko: '신세기 에반게리온', en: 'Neon Genesis Evangelion' },
    episode: 1,
    path: '/71RH9vhaIOwQVFxv09DftCgmwLh.jpg',
  },
  // 주술회전(TMDB 95479) 3화 — 거리의 유지·메구미·노바라.
  {
    animeId: 8,
    title: { ko: '주술회전', en: 'Jujutsu Kaisen' },
    episode: 3,
    path: '/GQPKGSqavRXl76stIfSM4l0aWp.jpg',
  },
  // 체인소 맨(TMDB 114410) 1화 — 덴지와 포치타.
  {
    animeId: 4,
    title: { ko: '체인소 맨', en: 'Chainsaw Man' },
    episode: 1,
    path: '/dDwTq0HNQGMCpEdVQQyksvJvUcP.jpg',
  },
  // 사이버펑크: 엣지러너(TMDB 105248) 1화 — 창밖 도시를 보는 데이비드.
  {
    animeId: 9,
    title: { ko: '사이버펑크: 엣지러너', en: 'Cyberpunk: Edgerunners' },
    episode: 1,
    path: '/egBHU73t79tMg2qrqj3aJof1ibS.jpg',
  },
  // 진격의 거인(TMDB 1429) 1화 — 나뭇잎 그림자 아래 에렌.
  {
    animeId: 3,
    title: { ko: '진격의 거인', en: 'Attack on Titan' },
    episode: 1,
    path: '/1Oyg6mHUuZXh455xBMezrHIXjnB.jpg',
  },
]

/** 장면 `srcSet` — 칸이 268 · 352 · 428px이라 w300·w780 두 벌이면 2배 밀도까지 거의 찬다. */
export function cowatchSceneSrcSet(path: string): string {
  return `${tmdbImageUrl(path, 'w300')} 300w, ${tmdbImageUrl(path, 'w780')} 780w`
}
