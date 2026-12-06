/**
 * 장송의 프리렌 시즌 1 회차 — 랜딩 회차 띠(`EpisodeStrip`)와 데모들이 함께 쓰는 원본.
 *
 * 출처: 운영 `GET https://api.yris.live/v1/anime/6/episodes?lang=ko|en`, 2026-10-15 조회.
 * 회차 번호·제목은 가이드에서도 게이팅 예외라(D-22) 몇 화든 화면에 보여도 된다.
 *
 * 스틸(`stillPath`)은 TMDB 회차 스틸의 경로(`/abc.jpg` 꼴)다. 출처: TMDB TV 209867
 * `/3/tv/209867/season/1`의 `still_path`, 2026-10-15 조회(1~28화 번호·제목이 Yris와 일치).
 * 3화만 같은 회차의 추가 스틸(`/episode/3/images`)이다 — 저절로 보이는 마지막 칸이라 밝은 장면을 골랐다.
 * 런타임에 TMDB API는 부르지 않는다 — `image.tmdb.org` 정적 주소만 핫링크한다(푸터에 TMDB 고지가 있다).
 */

export const FRIEREN_ANIME_ID = 6

/** 시즌 1 총 화수. */
export const FRIEREN_SEASON1_EPISODE_COUNT = 28

/**
 * 저절로 보여 줘도 되는 마지막 회차(사용자 결정 2026-10-15). 표지 그림·미리 불러 두는 스틸은 이 회차를
 * 넘지 않는다. 경계 데모는 방문자가 직접 눌러 여는 만큼만 연다.
 */
export const AUTO_REVEAL_EPISODE = 3

export interface LocalizedText {
  ko: string
  en: string
}

export interface FrierenEpisode {
  episode: number
  title: LocalizedText
  /** TMDB 스틸 경로(`/xxx.jpg`). 없으면 `null` — 띠가 회차 번호 자리표시를 그린다. */
  stillPath: string | null
}

export const FRIEREN_EPISODES: readonly FrierenEpisode[] = [
  {
    episode: 1,
    title: { ko: '모험의 끝', en: "The Journey's End" },
    stillPath: '/7SfqQVmW125ugsktoRVTnRXpAkd.jpg',
  },
  {
    episode: 2,
    title: {
      ko: '딱히 마법이 아니어도...',
      en: "It Didn't Have to Be Magic...",
    },
    stillPath: '/jVeDv4dZI5KbRQw3eD8RRiojUZ5.jpg',
  },
  {
    episode: 3,
    title: { ko: '사람을 죽이는 마법', en: 'Killing Magic' },
    // 대표 스틸(크발 정면)은 어둡고 무거워 같은 회차 추가 스틸로 바꿨다 — 창가에서 페른이 프리렌 머리를
    // 빗기는 장면. 출처: TMDB `/3/tv/209867/season/1/episode/3/images`의 stills, 2026-10-15 조회.
    stillPath: '/yZSUCydmyzkAxCdY4ZNjMuFYeFH.jpg',
  },
  {
    episode: 4,
    title: { ko: '혼이 잠드는 땅', en: 'The Land Where Souls Rest' },
    stillPath: '/nYFUXvyrxCRwcOdIiqRdLJtVScj.jpg',
  },
  {
    episode: 5,
    title: { ko: '죽은 자의 환영', en: 'Phantoms of the Dead' },
    stillPath: '/ioJWXpvWXAEjK1ues1ZZBwdYOA0.jpg',
  },
  {
    episode: 6,
    title: { ko: '마을의 영웅', en: 'The Hero of the Village' },
    stillPath: '/veuq90RbYrizOYc6RWjZHqhf2ii.jpg',
  },
  {
    episode: 7,
    title: { ko: '옛날이야기 같은 것', en: 'Like a Fairy Tale' },
    stillPath: '/qTS0N4eauUgqa64LVXJoJjfvpo6.jpg',
  },
  {
    episode: 8,
    title: { ko: '장송의 프리렌', en: 'Frieren the Slayer' },
    stillPath: '/6m8vHkqJ8lESCxneLeXPNq5V08f.jpg',
  },
  {
    episode: 9,
    title: { ko: '단두대의 아우라', en: 'Aura the Guillotine' },
    stillPath: '/yUeaBIwxbsPSri1oVBr2hNXVPYQ.jpg',
  },
  {
    episode: 10,
    title: { ko: '강한 마법사', en: 'A Powerful Mage' },
    stillPath: '/5Sryn4O6eO6bsdWbz30NK84PrnQ.jpg',
  },
  {
    episode: 11,
    title: { ko: '북부 제국의 겨울', en: 'Winter in the Northern Lands' },
    stillPath: '/jUtZqIcrvFhI7XkBA3I1tZtCWDH.jpg',
  },
  {
    episode: 12,
    title: { ko: '진짜 용사', en: 'A Real Hero' },
    stillPath: '/4YV6QgyVjXx0KcmPoT535hOhCWv.jpg',
  },
  {
    episode: 13,
    title: { ko: '동족 혐오', en: "Aversion to One's Own Kind" },
    stillPath: '/jwkQw81qj1CNYEkW4ukZmK1YePC.jpg',
  },
  {
    episode: 14,
    title: { ko: '젊은이의 특권', en: 'Privilege of the Young' },
    stillPath: '/mQEU8qSpVEadU4Dl9j0Wkpfgwuv.jpg',
  },
  {
    episode: 15,
    title: { ko: '성가신 일의 냄새', en: 'Smells Like Trouble' },
    stillPath: '/cOfKOSmmgXgvO0Mu2OwlVKsj7hU.jpg',
  },
  {
    episode: 16,
    title: { ko: '오랜 친구', en: 'Long-Lived Friends' },
    stillPath: '/k8lmaH6EWTTGiRUKJVWx44Ydhhh.jpg',
  },
  {
    episode: 17,
    title: { ko: '그럼 건강해라', en: 'Take Care' },
    stillPath: '/2LGPjsA3qfxrQRNyA1Hy2J6pMPY.jpg',
  },
  {
    episode: 18,
    title: { ko: '1급 마법사 선발 시험', en: 'First-Class Mage Exam' },
    stillPath: '/91NiTkE2yWsplPPI8LrjhAqRRfG.jpg',
  },
  {
    episode: 19,
    title: { ko: '공들인 계획', en: 'Well-Laid Plans' },
    stillPath: '/xJKt0TxvyUw9QjTiRNYJXmD5Gl5.jpg',
  },
  {
    episode: 20,
    title: { ko: '필요한 살인', en: 'Necessary Killing' },
    stillPath: '/8jNWhj11csvsG0wctcSso9phJkF.jpg',
  },
  {
    episode: 21,
    title: { ko: '마법의 세계', en: 'The World of Magic' },
    stillPath: '/piGXoFe6uSWRqiV1Kv40fJnepGb.jpg',
  },
  {
    episode: 22,
    title: { ko: '다음부터는 적', en: 'Future Enemies' },
    stillPath: '/xUbTT9y3ZsDh2HEmyQd8UfvNEA1.jpg',
  },
  {
    episode: 23,
    title: { ko: '던전 공략', en: 'Conquering the Labyrinth' },
    stillPath: '/tafHSu4qbxNwyRCKFhSBJgtJUhN.jpg',
  },
  {
    episode: 24,
    title: { ko: '완벽한 복제체', en: 'Perfect Replicas' },
    stillPath: '/ynN96chZ1anKjrmeFlkWvHGLK0O.jpg',
  },
  {
    episode: 25,
    title: { ko: '치명적인 허점', en: 'A Fatal Vulnerability' },
    stillPath: '/t7NXmWJL9a4uyPQuv0vAvPvd5td.jpg',
  },
  {
    episode: 26,
    title: { ko: '마법의 정점', en: 'The Height of Magic' },
    stillPath: '/kovGQEJxKlJwG0YBvQn4JPLqwtP.jpg',
  },
  {
    episode: 27,
    title: { ko: '인간의 시대', en: 'An Era of Humans' },
    stillPath: '/gU8G4cvHREYWQa3d0EhUvJSP2T8.jpg',
  },
  {
    episode: 28,
    title: {
      ko: '다시 만났을 때 쑥스러우니까',
      en: 'It Would Be Embarrassing When We Met Again',
    },
    stillPath: '/rwVIbR6WXbsslVHcG3t4nvS1T53.jpg',
  },
]

/** TMDB 이미지 크기 — 스틸은 `w300`이면 띠 한 칸(최대 168px)의 2배 밀도를 거의 채운다. */
export type TmdbImageSize = 'w185' | 'w300' | 'w780' | 'w1280' | 'original'

/**
 * 큰 장면 이미지의 `srcSet` — w780·w1280에 원본을 더한다. 넓은 화면에서 w1280을 늘려 흐려지지 않게
 * 원본 폭(`originalWidth`, TMDB 응답의 `width`)까지 브라우저가 고른다.
 */
export function tmdbSceneSrcSet(path: string, originalWidth: number): string {
  return [
    `${tmdbImageUrl(path, 'w780')} 780w`,
    `${tmdbImageUrl(path, 'w1280')} 1280w`,
    `${tmdbImageUrl(path, 'original')} ${originalWidth}w`,
  ].join(', ')
}

/** TMDB 정적 이미지 주소 — `path`는 TMDB 응답의 `still_path`·`file_path` 그대로(`/`로 시작). */
export function tmdbImageUrl(
  path: string,
  size: TmdbImageSize = 'w300',
): string {
  return `https://image.tmdb.org/t/p/${size}${path}`
}

/** 그 회차 스틸 주소. 회차가 없거나 스틸 경로가 아직 없으면 `null`. */
export function frierenStillUrl(
  episode: number,
  size: TmdbImageSize = 'w300',
): string | null {
  const path = findFrierenEpisode(episode)?.stillPath ?? null
  return path === null ? null : tmdbImageUrl(path, size)
}

export function findFrierenEpisode(
  episode: number,
): FrierenEpisode | undefined {
  return FRIEREN_EPISODES.find((item) => item.episode === episode)
}

/**
 * 장면 이미지 — TMDB TV 209867에서 고른 것(2026-10-15). 저절로 보이는 자리에 쓰므로 3화까지
 * 등장 인물(프리렌·힘멜·하이터·페른·크발)만 보이거나 인물이 없는 그림만 골랐다.
 * - `heroBackdrop`: 1기 키 비주얼(글자 없음) — 성벽 위 트렁크 든 프리렌 혼자, 아래로 도시.
 * - `playerStill`: 2화 장면 — 벽난로 앞에서 차를 마시는 하이터와 프리렌.
 * 슈타르크·아이젠·플람메가 보이는 배경은 인기 상위여도 뺐다(4화 이후 인물).
 */
export const FRIEREN_SCENES = {
  heroBackdrop: '/c0y8ScAJnSs5xMZ9b1lm2k9gSwz.jpg',
  playerStill: '/gXUXjcrarTPIJ4f7Cg9wrvWmhD.jpg',
} as const

/** 위 장면들의 원본 폭(px) — TMDB 응답의 `width`. `tmdbSceneSrcSet`이 원본 후보의 폭으로 쓴다. */
export const FRIEREN_SCENE_WIDTH: Record<keyof typeof FRIEREN_SCENES, number> =
  {
    heroBackdrop: 1800,
    playerStill: 1920,
  }
