import watchTypes from './watch-types.json'

/**
 * 「내 애니 시청 유형」 테스트의 문항·유형·채점 — 서버 없이 이 파일 하나가 정본이다.
 *
 * 축 4개 × 2 = 16유형. 축마다 양쪽 글자가 있고, 네 글자를 이은 것이 유형 코드다(`BATO` 등). 코드는
 * 채점·궁합 계산용이고 화면에는 내지 않는다 — 사람은 호칭(「여운 과금러」)과 태그 4개를 본다.
 * 주소에는 코드 대신 호칭을 옮긴 영문 슬러그(`afterglow-keeper`)를 쓴다.
 *
 * - 속도(0): B 정주행 · S 음미
 * - 끌림(1): A 전개·세계관 · E 감정·인물
 * - 스포일러(2): T 떡밥 수집 · P 무결 시청
 * - 방식(3): O 혼자 · C 같이
 *
 * 문항은 4지선다이고 선택지마다 가중치 묶음이 붙는다. 한 선택지가 두 축에 걸칠 수 있어 어느 축을 재는지
 * 드러나지 않는다. 축 합이 0 이상이면 앞 글자다. 선택지마다 해석 한 줄(`reading`)이 있어, 결과 화면이
 * 내 유형을 가장 잘 드러낸 답 몇 개를 「내 답에서 보였어요」로 되짚는다.
 *
 * 유형 문구(`watch-types.json`)는 한국어 전용이다 — 결과 공유 페이지를 만드는 빌드 스크립트
 * (`scripts/gen-watch-type-share.mjs`)도 같은 JSON을 읽는다.
 */

export type AxisIndex = 0 | 1 | 2 | 3

/** 축 글자. 앞이 합 0 이상, 뒤가 음수. */
export const AXIS_LETTERS = [
  ['B', 'S'],
  ['A', 'E'],
  ['T', 'P'],
  ['O', 'C'],
] as const

export type AxisLetter = (typeof AXIS_LETTERS)[number][number]

/** 결과 화면의 태그 — 코드 글자 하나에 한국어 태그 하나. */
export const AXIS_TAG: Record<AxisLetter, string> = {
  B: '정주행파',
  S: '음미파',
  A: '전개파',
  E: '감정파',
  T: '떡밥 수집',
  P: '무결 시청',
  O: '혼자 보기',
  C: '같이 보기',
}

/** 선택지 하나의 가중치 — `[축, 더할 값]`. */
export type OptionWeight = readonly [AxisIndex, number]

export interface QuizOption {
  readonly text: string
  readonly weights: readonly OptionWeight[]
  /** 이 답을 고른 사람에 대한 해석 한 줄 — 「내 답에서 보였어요」. */
  readonly reading: string
}

export interface QuizQuestion {
  /** 질문 — `\n`은 문항 화면에서 의미 단위로 줄을 나누는 자리다(낱말 사이 아무 데서나 꺾이지 않게). */
  readonly text: string
  readonly options: readonly QuizOption[]
}

export const QUESTIONS: readonly QuizQuestion[] = [
  {
    text: '금요일 밤 11시,\n1화를 봤는데 생각보다 재밌다.',
    options: [
      {
        text: '오늘 잠은 포기하고 끝까지 달린다',
        weights: [[0, 2]],
        reading: '재밌으면 끝을 봐야 잠이 와요.',
      },
      {
        text: '딱 2화만 더 보려다 4화까지 보고 잔다',
        weights: [
          [0, 1],
          [1, -1],
        ],
        reading: '한 편만 더 보다가 새벽을 맞는 편이에요.',
      },
      {
        text: '오늘은 여기까지, OST부터 찾아 듣는다',
        weights: [
          [0, -2],
          [1, -1],
        ],
        reading: '좋은 건 아껴 두고 여운부터 즐겨요.',
      },
      {
        text: '결말이 어떻게 되는지부터 검색해 본다',
        weights: [
          [2, 2],
          [0, 1],
        ],
        reading: '재밌을수록 끝부터 확인해야 안심이 돼요.',
      },
    ],
  },
  {
    text: '3화가 끝났는데\n주인공 눈빛이 뭔가 수상하다.',
    options: [
      {
        text: '생각할 틈도 없이 바로 다음 화를 튼다',
        weights: [
          [0, 2],
          [2, -1],
        ],
        reading: '궁금하면 일단 다음 화부터 틀어요.',
      },
      {
        text: '커뮤니티 고찰 글을 찾아 읽는다',
        weights: [
          [2, 2],
          [3, -1],
        ],
        reading: '작은 장면 하나도 다른 사람 해석이 궁금해요.',
      },
      {
        text: '친구한테 “3화 봤어?” 하고 바로 톡한다',
        weights: [[3, -2]],
        reading: '놀라운 장면은 바로 누군가에게 말해야 해요.',
      },
      {
        text: '무슨 뜻일지 혼자 곰곰이 추리해 본다',
        weights: [
          [2, 1],
          [3, 2],
        ],
        reading: '남의 해석보다 내 추리가 먼저예요.',
      },
    ],
  },
  {
    text: '오프닝이 시작된다.',
    options: [
      {
        text: '본편이 급하니까 바로 넘긴다',
        weights: [[0, 2]],
        reading: '오프닝 1분 30초도 아까워요.',
      },
      {
        text: '처음 몇 번만 보고 그다음부턴 넘긴다',
        weights: [[0, 1]],
        reading: '노래는 좋아하지만 시간도 아까운 편이에요.',
      },
      {
        text: '가사까지 외워서 매번 따라 부른다',
        weights: [
          [0, -2],
          [1, -1],
        ],
        reading: '오프닝까지 작품의 일부라고 생각해요.',
      },
      {
        text: '오프닝 장면에 숨은 복선을 찾아본다',
        weights: [
          [2, 2],
          [0, -1],
        ],
        reading: '오프닝 장면에도 복선이 있는지 살펴봐요.',
      },
    ],
  },
  {
    text: '한 작품에서\n가장 오래 남는 장면은?',
    options: [
      {
        text: '세계관이 뒤집히는 반전',
        weights: [
          [1, 2],
          [2, 1],
        ],
        reading: '모든 게 뒤집히는 반전에 가장 크게 반응해요.',
      },
      {
        text: '주인공이 처음으로 이기는 전투',
        weights: [[1, 2]],
        reading: '참고 참다 터지는 장면에 약해요.',
      },
      {
        text: '누군가를 떠나보내는 장면',
        weights: [[1, -2]],
        reading: '이별 장면이 오래 마음에 남는 편이에요.',
      },
      {
        text: '별일 없는데 괜히 울컥했던 일상 장면',
        weights: [
          [1, -2],
          [0, -1],
        ],
        reading: '큰 사건보다 사소한 장면이 더 오래 기억나요.',
      },
    ],
  },
  {
    text: '친구한테 추천할 때 하는 말은?',
    options: [
      {
        text: '“설정 미쳤어, 3화까지만 참고 봐”',
        weights: [[1, 2]],
        reading: '추천할 때 설정 얘기부터 꺼내요.',
      },
      {
        text: '“나 이거 보고 울었어, 너도 보고 얘기하자”',
        weights: [
          [1, -2],
          [3, -1],
        ],
        reading: '보고 나서 같이 얘기할 사람이 필요해요.',
      },
      {
        text: '“아무것도 찾아보지 말고 그냥 봐”',
        weights: [[2, -2]],
        reading: '친구도 아무것도 모르고 보길 바라요.',
      },
      {
        text: '“고찰 영상까지 봐야 진짜 재밌어”',
        weights: [
          [2, 2],
          [3, -1],
        ],
        reading: '본편 다음에 보는 고찰도 재미의 반이에요.',
      },
    ],
  },
  {
    text: '최애가 생기는 순간은?',
    options: [
      {
        text: '압도적으로 강한 모습을 봤을 때',
        weights: [[1, 2]],
        reading: '강한 캐릭터에게 끌려요.',
      },
      {
        text: '숨겨진 과거 이야기가 나왔을 때',
        weights: [[1, -2]],
        reading: '과거 이야기가 나오면 그 캐릭터에게 빠져요.',
      },
      {
        text: '혼자 뭔가 숨기고 있는 게 보일 때',
        weights: [
          [2, 2],
          [1, 1],
        ],
        reading: '뭔가 숨기는 캐릭터부터 눈에 들어와요.',
      },
      {
        text: '친구가 하도 좋다길래 보다 보니',
        weights: [[3, -2]],
        reading: '친구 영업에 잘 넘어가는 편이에요.',
      },
    ],
  },
  {
    text: '완결까지 40화 남았다.\n결말이 너무 궁금하다.',
    options: [
      {
        text: '결말부터 찾아보고 마음 편히 본다',
        weights: [[2, 2]],
        reading: '결말을 알아도 재미가 줄지 않아요.',
      },
      {
        text: '해피엔딩인지만 살짝 확인한다',
        weights: [
          [2, 1],
          [1, -1],
        ],
        reading: '슬픈 결말이면 마음의 준비를 해 두고 싶어요.',
      },
      {
        text: '직접 볼 때까지 절대 안 찾아본다',
        weights: [[2, -2]],
        reading: '결말은 내 눈으로 직접 봐야 해요.',
      },
      {
        text: '궁금해서 남은 40화를 밤새 몰아본다',
        weights: [
          [2, -1],
          [0, 2],
        ],
        reading: '궁금하면 찾아보기보다 끝까지 달려요.',
      },
    ],
  },
  {
    text: '친구가 “그거 사실…” 하고\n말을 꺼낸다.',
    options: [
      {
        text: '“뭔데? 말해 줘”',
        weights: [[2, 2]],
        reading: '궁금한 건 지금 바로 알아야 해요.',
      },
      {
        text: '친구 입부터 막는다',
        weights: [[2, -2]],
        reading: '스포일러는 듣기 전에 막아요.',
      },
      {
        text: '“딱 힌트만 줘”',
        weights: [[2, 1]],
        reading: '다 알긴 싫지만 아예 모르는 것도 답답해요.',
      },
      {
        text: '“같이 보면서 얘기해 줘”',
        weights: [[3, -2]],
        reading: '얘기는 같이 보면서 듣고 싶어요.',
      },
    ],
  },
  {
    text: '애니를 주로 보는 자리는?',
    options: [
      {
        text: '불 끄고 이어폰 끼고 혼자 내 방에서',
        weights: [[3, 2]],
        reading: '혼자 집중해서 봐야 제대로 본 것 같아요.',
      },
      {
        text: '친구랑 통화 켜 놓고',
        weights: [[3, -2]],
        reading: '멀리 있어도 같이 보는 사람이 있어야 해요.',
      },
      {
        text: '가족들이 오가는 거실에서 편하게',
        weights: [
          [3, -1],
          [0, 1],
        ],
        reading: '주변이 좀 시끄러워도 잘 봐요.',
      },
      {
        text: '출퇴근길 지하철에서 한 편씩',
        weights: [
          [3, 1],
          [0, -2],
        ],
        reading: '자투리 시간에 한 편씩 챙겨 봐요.',
      },
    ],
  },
  {
    text: '마지막 화를 다 봤다.\n바로 하는 일은?',
    options: [
      {
        text: '한동안 멍하니 앉아 있는다',
        weights: [
          [3, 2],
          [1, -1],
        ],
        reading: '크레딧이 다 올라가도 한동안 못 일어나요.',
      },
      {
        text: '바로 친구한테 전화해서 다 봤다고 말한다',
        weights: [
          [3, -2],
          [1, -1],
        ],
        reading: '다 보고 나면 누군가와 얘기해야 마음이 정리돼요.',
      },
      {
        text: '감독 인터뷰랑 후기, 고찰까지 다 찾아본다',
        weights: [[2, 2]],
        reading: '다 보고 나서도 한참 더 파고들어요.',
      },
      {
        text: '바로 다음에 볼 작품을 찾는다',
        weights: [[0, 2]],
        reading: '여운보다 다음 작품이 더 궁금해요.',
      },
    ],
  },
  {
    text: '지금 이 화를 보고 있는 사람이\n나 말고도 있다면?',
    options: [
      {
        text: '신경 안 쓰고 내 속도대로 본다',
        weights: [[3, 2]],
        reading: '남들과 상관없이 내 속도로 봐요.',
      },
      {
        text: '같이 보면서 반응을 나누고 싶다',
        weights: [[3, -2]],
        reading: '같이 놀라고 웃어야 더 재밌어요.',
      },
      {
        text: '그 사람은 어떻게 봤는지 궁금하다',
        weights: [
          [3, -1],
          [2, 2],
        ],
        reading: '같은 장면도 남은 다르게 봤을까 궁금해요.',
      },
      {
        text: '같이 보되 얘기는 다 보고 나서 한다',
        weights: [
          [3, -1],
          [0, -1],
        ],
        reading: '같이 봐도 보는 동안은 집중하고 싶어요.',
      },
    ],
  },
  {
    text: '2기가 2년 만에 나왔다.\n1기 내용이 가물가물하다.',
    options: [
      {
        text: '1기부터 다시 정주행한다',
        weights: [[0, 2]],
        reading: '복습할 때도 처음부터 다 봐요.',
      },
      {
        text: '10분짜리 요약 영상만 보고 시작한다',
        weights: [
          [0, 1],
          [2, 1],
        ],
        reading: '필요한 것만 빠르게 챙겨요.',
      },
      {
        text: '기억 안 나도 그냥 본다',
        weights: [
          [2, -1],
          [0, 1],
        ],
        reading: '기억이 안 나도 보다 보면 떠오른다고 생각해요.',
      },
      {
        text: '줄거리 찾아보다가 스포 당하고 화난다',
        weights: [
          [2, -2],
          [1, -1],
        ],
        reading: '찾아보다가 스포 당하는 게 제일 억울해요.',
      },
    ],
  },
]

/** 추천작 — Yris 가이드가 있는 작품만. 주소는 1화 가이드다(어디부터 봐도 스포일러가 없는 입구). */
export interface RecommendedAnime {
  readonly key: string
  readonly title: string
  /** 1화 가이드 주소 경로. */
  readonly path: string
  readonly animeId: number
  /**
   * 작품 표지(가이드와 같은 자산). 목록 API를 부르지 않고 주소를 박아 둔다 — 부르면 이 화면이 서버에 기대게 되고
   * 공유 폭주 때 그 요청이 먼저 넘친다. 표지가 바뀌면 옛 주소도 자산 서버에 남아 있어 깨지지 않는다.
   */
  readonly cover: string
}

export const ANIME: Record<string, RecommendedAnime> = {
  aot: {
    key: 'aot',
    title: '진격의 거인',
    path: '/anime/3/guide/1/1',
    animeId: 3,
    cover: 'https://asset.yris.live/cover/3/cover.932f3c64d2627711.img',
  },
  sg: {
    key: 'sg',
    title: '슈타인즈 게이트',
    path: '/anime/10/guide/1/1',
    animeId: 10,
    cover: 'https://asset.yris.live/cover/10/cover.049a49cfe042da4b.img',
  },
  fma: {
    key: 'fma',
    title: '강철의 연금술사 BROTHERHOOD',
    path: '/anime/13/guide/1/1',
    animeId: 13,
    cover: 'https://asset.yris.live/cover/13/cover.09c746c5a20828dc.img',
  },
  dan: {
    key: 'dan',
    title: '단다단',
    path: '/anime/5/guide/1/1',
    animeId: 5,
    cover: 'https://asset.yris.live/cover/5/cover.7c2f2f9a904852d9.img',
  },
  k8: {
    key: 'k8',
    title: '괴수 8호',
    path: '/anime/14/guide/1/1',
    animeId: 14,
    cover: 'https://asset.yris.live/cover/14/cover.1e3f5d0f1ca364b1.img',
  },
  csm: {
    key: 'csm',
    title: '체인소 맨',
    path: '/anime/4/guide/1/1',
    animeId: 4,
    cover: 'https://asset.yris.live/cover/4/cover.5345e41ca6ea5c12.img',
  },
  sl: {
    key: 'sl',
    title: '나 혼자만 레벨업',
    path: '/anime/11/guide/1/1',
    animeId: 11,
    cover: 'https://asset.yris.live/cover/11/cover.34614aea9aad17da.img',
  },
  opm: {
    key: 'opm',
    title: '원펀맨',
    path: '/anime/12/guide/1/1',
    animeId: 12,
    cover: 'https://asset.yris.live/cover/12/cover.b54c68954940ad74.img',
  },
  jjk: {
    key: 'jjk',
    title: '주술회전',
    path: '/anime/8/guide/1/1',
    animeId: 8,
    cover: 'https://asset.yris.live/cover/8/cover.6c510d4c63cdef78.img',
  },
  sak: {
    key: 'sak',
    title: '사카모토 데이즈',
    path: '/anime/16/guide/1/1',
    animeId: 16,
    cover: 'https://asset.yris.live/cover/16/cover.d76290044f0bb08d.img',
  },
  onk: {
    key: 'onk',
    title: '【최애의 아이】',
    path: '/anime/7/guide/1/1',
    animeId: 7,
    cover: 'https://asset.yris.live/cover/7/cover.6c1f54bd3e5deac2.img',
  },
  mt: {
    key: 'mt',
    title: '무직전생',
    path: '/anime/17/guide/1/1',
    animeId: 17,
    cover: 'https://asset.yris.live/cover/17/cover.d2a222fc7de8edc5.img',
  },
  edg: {
    key: 'edg',
    title: '사이버펑크: 엣지러너',
    path: '/anime/9/guide/1/1',
    animeId: 9,
    cover: 'https://asset.yris.live/cover/9/cover.d0711453753abf0a.img',
  },
  eva: {
    key: 'eva',
    title: '신세기 에반게리온',
    path: '/anime/19/guide/1/1',
    animeId: 19,
    cover: 'https://asset.yris.live/cover/19/cover.0427f199758221ae.img',
  },
  fri: {
    key: 'fri',
    title: '장송의 프리렌',
    path: '/anime/6/guide/1/1',
    animeId: 6,
    cover: 'https://asset.yris.live/cover/6/cover.f15da93ab27bd2c2.img',
  },
  sbr: {
    key: 'sbr',
    title: '스틸 볼 런',
    path: '/anime/21/guide/1/1',
    animeId: 21,
    cover: 'https://asset.yris.live/cover/21/cover.ca8c38c3e1755e8f.img',
  },
  tsu: {
    key: 'tsu',
    title: '황천의 츠가이',
    path: '/anime/15/guide/1/1',
    animeId: 15,
    cover: 'https://asset.yris.live/cover/15/cover.e41bc289f6004031.img',
  },
  kur: {
    key: 'kur',
    title: 'FX 전사 쿠루미',
    path: '/anime/24/guide/1/1',
    animeId: 24,
    cover: 'https://asset.yris.live/cover/24/cover.d12a85de085111ac.img',
  },
  sei: {
    key: 'sei',
    title: '학생회에도 구멍은 있다!',
    path: '/anime/25/guide/1/1',
    animeId: 25,
    cover: 'https://asset.yris.live/cover/25/cover.ab3f5cba1a093a86.img',
  },
}

/**
 * 「나와 닮은 애니 캐릭터」 — 1화 가이드 관계도에 이미 나온 인물만 쓴다. 닮은 이유(`why`)도 그 1화에서 보이는
 * 모습으로만 쓴다(1화를 안 본 사람에게도 줄거리 반전을 알려 주지 않는 선). 그림은 가이드와 같은 자산이다.
 */
export interface WatchTypeCharacter {
  readonly animeId: number
  readonly animeTitle: string
  readonly name: string
  /** 링크 문구에 붙이는 짧은 이름(「프리렌 나오는 1화 가이드」). */
  readonly shortName: string
  readonly image: string
  readonly why: string
  /** 그 캐릭터가 나오는 1화 가이드. */
  readonly guidePath: string
}

export interface WatchType {
  readonly character: WatchTypeCharacter
  readonly code: string
  readonly slug: string
  /** 유형 그림 — 같은 낙서 캐릭터가 그 유형다운 시청 장면에 있는 그림(`public/event/watch-type/types/`). */
  readonly image: string
  readonly name: string
  readonly tagline: string
  /** 「이런 사람이에요」 — 그 유형이 보는 모습을 구체적인 장면으로. */
  readonly traits: readonly string[]
  /** 「자주 듣는 말」 — 공유 문구에도 싣는다. */
  readonly quote: string
  readonly happy: string
  readonly sad: string
  readonly plus: string
  readonly minus: string
  readonly goodWhy: string
  readonly badWhy: string
  readonly recommendations: readonly string[]
}

export const WATCH_TYPES: readonly WatchType[] = watchTypes

const BY_CODE = new Map(WATCH_TYPES.map((type) => [type.code, type]))
const BY_SLUG = new Map(WATCH_TYPES.map((type) => [type.slug, type]))

export function typeByCode(code: string): WatchType {
  const type = BY_CODE.get(code)
  if (type === undefined) throw new Error(`없는 유형 코드: ${code}`)
  return type
}

export function typeBySlug(slug: string): WatchType | null {
  return BY_SLUG.get(slug) ?? null
}

/**
 * 시작 화면에 늘어놓는 유형 그림 넷 — 웃음 포인트가 가장 잘 보이는 장면들. 「유형을 찾는 중」 화면도 이 넷을
 * 돌려 쓴다(시작 화면에서 이미 받아 둔 그림이라 새로 받지 않는다).
 */
export const PREVIEW_TYPES: readonly WatchType[] = [
  'prepared-crier',
  'cave-diver',
  'reaction-crew',
  'blind-binger',
].flatMap((slug) => {
  const type = BY_SLUG.get(slug)
  return type === undefined ? [] : [type]
})

/** 답 묶음(문항마다 고른 선택지 번호)의 축별 합 — 결과 화면의 성향 막대가 쓴다. */
export function axisSums(
  answers: readonly number[],
): [number, number, number, number] {
  const sums: [number, number, number, number] = [0, 0, 0, 0]
  answers.forEach((choice, index) => {
    const option = QUESTIONS[index]?.options[choice]
    if (option === undefined) return
    for (const [axis, weight] of option.weights) sums[axis] += weight
  })
  return sums
}

/** 축 합으로 유형 코드를 낸다. 합이 0이면 앞 글자다. */
export function codeOfSums(sums: readonly number[]): string {
  return sums
    .map((sum, axis) =>
      sum >= 0 ? AXIS_LETTERS[axis][0] : AXIS_LETTERS[axis][1],
    )
    .join('')
}

/** 답 묶음으로 유형 코드를 낸다. */
export function scoreAnswers(answers: readonly number[]): string {
  return codeOfSums(axisSums(answers))
}

/**
 * 축별 최대 합 — 한 축에서 가장 치우친 답만 골랐을 때의 절댓값 중 큰 쪽. 성향 막대의 100%다.
 * 정반대로만 골랐을 때 음수 쪽이 더 클 수 있어 양쪽을 다 보고 큰 값을 쓴다.
 */
export const AXIS_MAX: readonly number[] = [0, 1, 2, 3].map((axis) => {
  let max = 0
  let min = 0
  for (const question of QUESTIONS) {
    const sums = question.options.map((option) =>
      option.weights
        .filter(([a]) => a === axis)
        .reduce((total, [, w]) => total + w, 0),
    )
    max += Math.max(...sums)
    min += Math.min(...sums)
  }
  return Math.max(max, -min)
})

/**
 * 축 합을 앞 글자 쪽 비율(0~100)로 — 50이 가운데, 100이면 앞 글자(정주행·전개·떡밥·혼자) 끝.
 * 합이 없으면(공유 링크로 들어와 답을 모르면) 유형 글자 쪽으로 기운 기본값 68·32을 준다.
 */
export function axisPercents(
  code: string,
  sums: readonly number[] | null,
): number[] {
  return [0, 1, 2, 3].map((axis) => {
    if (sums === null) return code[axis] === AXIS_LETTERS[axis][0] ? 68 : 32
    const ratio = Math.max(-1, Math.min(1, (sums[axis] ?? 0) / AXIS_MAX[axis]))
    return Math.round(50 + ratio * 50)
  })
}

/** 선택지 번호 0~3을 주소에 싣는 글자. 숫자로만 된 값은 라우터가 따옴표를 씌워 주소가 지저분해진다. */
const ANSWER_LETTERS = 'abcd'

/**
 * 답 묶음을 주소에 싣는 짧은 꼴(문항마다 한 글자, `cadbbcaadcba`)과 그 반대.
 * 결과 화면의 성향 막대와 「내 답에서 보였어요」가 쓴다. 모양이 틀리면 null.
 */
export function encodeAnswers(answers: readonly number[]): string {
  return answers.map((choice) => ANSWER_LETTERS[choice]).join('')
}
export function decodeAnswers(value: string | undefined): number[] | null {
  if (value === undefined) return null
  if (!new RegExp(`^[a-d]{${QUESTIONS.length}}$`).test(value)) return null
  return value.split('').map((letter) => ANSWER_LETTERS.indexOf(letter))
}

/** 성향 막대 아래 한 줄 — 기운 쪽 글자마다 [반반에 가까움, 뚜렷함, 아주 강함]. */
const AXIS_LINES: Record<AxisLetter, readonly [string, string, string]> = {
  B: [
    '몰아보는 쪽이지만, 아껴 보고 싶은 작품도 있어요.',
    '주말엔 몰아보고, 평일엔 참아 보려고 노력은 해요.',
    '재밌으면 끝을 봐야 자요. “한 편만 더” 하다가 해가 뜬 적도 있어요.',
  ],
  S: [
    '아껴 보는 쪽이지만, 터지는 회차에선 못 참고 달려요.',
    '하루 한두 편이 딱 좋아요. 다음 화는 내일 보려고 남겨 둬요.',
    '한 편 보면 하루를 그 여운으로 살아요. 몰아보기는 아까워서 못 해요.',
  ],
  A: [
    '전개를 따라가는 편이지만, 인물에 마음이 가는 순간도 많아요.',
    '탄탄한 설정과 전개에 끌려요. 그래도 최애는 하나쯤 있어요.',
    '세계관이 뒤집히는 순간에 소름이 돋아요. 인물보다 판이 궁금해요.',
  ],
  E: [
    '인물에 마음이 가는 편이지만, 전개가 엉성하면 식어요.',
    '인물의 사연이 나오면 몰입도가 확 올라가요.',
    '인물이 울면 같이 울어요. 최애가 생기면 그 작품에서 못 빠져나와요.',
  ],
  T: [
    '결말까진 아니어도, 분위기 정도는 미리 알아 둬요.',
    '궁금하면 고찰 글부터 찾아봐요. 결말은 몰라도 떡밥은 알고 싶어요.',
    '결말을 먼저 알아야 마음 놓고 봐요. 스포일러가 오히려 반가워요.',
  ],
  P: [
    '되도록 모르고 보려 하지만, 궁금하면 살짝 검색해요.',
    '스포일러는 피해 다녀요. 커뮤니티는 다 보고 나서 들어가요.',
    '아무것도 모르고 봐야 해요. 스포한 사람과는 절교 각이에요.',
  ],
  O: [
    '주로 혼자 보지만, 같이 볼 사람이 있으면 마다하지 않아요.',
    '보는 건 혼자, 얘기는 다 보고 나서 가끔 해요.',
    '불 끄고 이어폰 끼고 혼자 보는 게 제일 좋아요.',
  ],
  C: [
    '같이 보면 더 좋지만, 혼자서도 잘 봐요.',
    '보고 나면 누군가와 얘기해야 끝이 나요.',
    '같이 봐야 재밌어요. 반응을 나눌 사람이 없으면 시작을 미뤄요.',
  ],
}

export interface AxisReading {
  readonly front: AxisLetter
  readonly back: AxisLetter
  /** 기운 쪽 글자와 그쪽 비율(50~100). */
  readonly lean: AxisLetter
  readonly percent: number
  readonly line: string
}

/**
 * 축마다 기운 쪽과 그 정도에 맞는 한 줄. 반반에 가까운 축(60% 미만)은 단정하지 않는 문장을 쓴다 —
 * 55%로 겨우 넘은 축에 「결말은 미리 봐요」라고 못 박으면 맞히는 느낌이 깨진다.
 */
export function axisReadingsOf(percents: readonly number[]): AxisReading[] {
  return AXIS_LETTERS.map(([front, back], axis) => {
    const frontPercent = percents[axis] ?? 50
    const isFront = frontPercent >= 50
    const lean = isFront ? front : back
    const percent = isFront ? frontPercent : 100 - frontPercent
    const level = percent < 60 ? 0 : percent < 80 ? 1 : 2
    return { front, back, lean, percent, line: AXIS_LINES[lean][level] }
  })
}

export interface RevealedAnswer {
  readonly questionIndex: number
  readonly question: QuizQuestion
  readonly option: QuizOption
}

/**
 * 「내 답에서 보였어요」 — 고른 답 가운데 이 유형 쪽으로 가장 세게 민 답 `count`개(문항 순서대로).
 * 답마다 유형 글자 쪽 가중치는 더하고 반대쪽은 빼서 센다. 유형과 반대로 민 답은 고르지 않는다.
 *
 * 되도록 서로 다른 축을 드러낸 답을 고른다 — 점수가 같다고 앞 문항부터 고르면 「아껴 보기」 답만 셋이 나와
 * 같은 말을 세 번 하게 된다. 축마다 하나씩 먼저 고르고, 모자라면 남은 답으로 채운다.
 */
export function revealedAnswers(
  type: WatchType,
  answers: readonly number[],
  count = 3,
): RevealedAnswer[] {
  const scored = answers
    .flatMap((choice, questionIndex) => {
      const question = QUESTIONS[questionIndex]
      const option = question?.options[choice]
      if (question === undefined || option === undefined) return []
      const aligned = option.weights.map(
        ([axis, weight]) =>
          [
            axis,
            type.code[axis] === AXIS_LETTERS[axis][0] ? weight : -weight,
          ] as const,
      )
      const score = aligned.reduce((total, [, weight]) => total + weight, 0)
      // 이 답이 주로 드러낸 축 — 유형 쪽으로 가장 세게 민 축.
      const mainAxis = aligned.reduce((best, current) =>
        current[1] > best[1] ? current : best,
      )[0]
      return score > 0
        ? [{ questionIndex, question, option, score, mainAxis }]
        : []
    })
    .sort((a, b) => b.score - a.score || a.questionIndex - b.questionIndex)
  const usedAxes = new Set<number>()
  const firstPerAxis = scored.filter((item) => {
    if (usedAxes.has(item.mainAxis)) return false
    usedAxes.add(item.mainAxis)
    return true
  })
  const rest = scored.filter((item) => !firstPerAxis.includes(item))
  return [...firstPerAxis, ...rest]
    .slice(0, count)
    .sort((a, b) => a.questionIndex - b.questionIndex)
    .map(({ questionIndex, question, option }) => ({
      questionIndex,
      question,
      option,
    }))
}

const FLIP: Record<AxisLetter, AxisLetter> = {
  B: 'S',
  S: 'B',
  A: 'E',
  E: 'A',
  T: 'P',
  P: 'T',
  O: 'C',
  C: 'O',
}

function letters(code: string): AxisLetter[] {
  return code.split('') as AxisLetter[]
}

/**
 * 잘 맞는 유형 — 속도·스포일러 태도·보는 방식이 같고 끌리는 것만 반대. 같이 봐도 싸울 일이 없고,
 * 서로 추천해 줄 작품이 다르다.
 */
export function goodMatchOf(type: WatchType): WatchType {
  const [speed, pull, spoiler, mode] = letters(type.code)
  return typeByCode(`${speed}${FLIP[pull]}${spoiler}${mode}`)
}

/** 안 맞는 유형 — 네 축 전부 반대. */
export function badMatchOf(type: WatchType): WatchType {
  return typeByCode(
    letters(type.code)
      .map((letter) => FLIP[letter])
      .join(''),
  )
}

/**
 * 두 유형의 궁합(%) — 속도·스포일러 태도가 같으면 각 25, 보는 방식이 같으면 20, 끌리는 것이 다르면 17
 * (서로 추천할 게 있다), 같으면 10. 바탕 13. 잘 맞는 짝은 100, 같은 유형은 93, 정반대 짝은 30이다.
 */
export function compatibilityOf(a: WatchType, b: WatchType): number {
  const la = letters(a.code)
  const lb = letters(b.code)
  let score = 13
  if (la[0] === lb[0]) score += 25
  if (la[2] === lb[2]) score += 25
  if (la[3] === lb[3]) score += 20
  score += la[1] === lb[1] ? 10 : 17
  return score
}

/** 궁합 카드의 한 줄 조언 — 두 유형이 다른 축 가운데 같이 볼 때 가장 부딪히는 것 하나에 맞춘다. */
const COMPAT_TIP: Record<'speed' | 'spoiler' | 'mode', string> = {
  spoiler: '같이 볼 땐 “스포 금지” 규칙 하나만 정하면 돼요.',
  speed: '같이 볼 땐 진도만 맞추면 돼요. 빠른 쪽이 조금만 기다려 주면 돼요.',
  mode: '보는 동안은 조용히, 끝나고 수다로 타협하면 딱 좋아요.',
}

export interface CompatSummary {
  /** 두 유형이 같은 축의 태그(「정주행파」…). */
  readonly alike: readonly string[]
  /** 다른 축마다 [내 태그, 친구 태그]. */
  readonly differ: readonly (readonly [string, string])[]
  /** 한 줄 — 잘 맞는 짝·정반대 짝은 그 유형 문구, 그 밖은 가장 부딪히는 축의 조언. */
  readonly line: string
}

/**
 * 궁합 카드의 같은 점·다른 점·한 줄. 고정 문장 셋 중 하나를 고르던 방식은 두 축이 다른데 「하나가 달라요」라고
 * 하는 식으로 틀렸다 — 축을 실제로 맞대 본다. 같은 유형이면 `line`은 비워 두고 화면이 따로 쓴다.
 */
export function compatSummaryOf(
  mine: WatchType,
  friend: WatchType,
): CompatSummary {
  const lm = letters(mine.code)
  const lf = letters(friend.code)
  const alike: string[] = []
  const differ: (readonly [string, string])[] = []
  lm.forEach((letter, axis) => {
    if (letter === lf[axis]) alike.push(AXIS_TAG[letter])
    else differ.push([AXIS_TAG[letter], AXIS_TAG[lf[axis]]] as const)
  })
  const line =
    friend.code === goodMatchOf(mine).code
      ? mine.goodWhy
      : friend.code === badMatchOf(mine).code
        ? mine.badWhy
        : lm[2] !== lf[2]
          ? COMPAT_TIP.spoiler
          : lm[0] !== lf[0]
            ? COMPAT_TIP.speed
            : lm[3] !== lf[3]
              ? COMPAT_TIP.mode
              : ''
  return { alike, differ, line }
}

/** 둘이 같이 보면 좋은 작품 — 두 유형의 추천작을 번갈아 섞어 셋. */
export function sharedRecommendations(
  a: WatchType,
  b: WatchType,
): RecommendedAnime[] {
  const keys: string[] = []
  for (let i = 0; i < 3; i += 1) {
    for (const key of [a.recommendations[i], b.recommendations[i]]) {
      if (key !== undefined && !keys.includes(key)) keys.push(key)
    }
  }
  return keys.slice(0, 3).map((key) => ANIME[key])
}

export function recommendationsOf(type: WatchType): RecommendedAnime[] {
  return type.recommendations.map((key) => ANIME[key])
}

export function tagsOf(type: WatchType): string[] {
  return letters(type.code).map((letter) => AXIS_TAG[letter])
}
