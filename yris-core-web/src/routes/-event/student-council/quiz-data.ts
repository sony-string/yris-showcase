/**
 * 「학생회에도 구멍은 있다!」 내 취향 히로인 찾기 — 결과 후보 5명과 7문항.
 *
 * 결과 후보는 가이드 1~3화 인물 관계도의 학생회 인물 가운데 주인공(미즈노에 우메)을 뺀 다섯이다. 오토리 탄은
 * 원작에서 여자아이처럼 귀여운 남자아이라, 결과로 나오면 「참고: 남자입니다」 반전 문구를 덧붙인다(원작 개그를
 * 살린 것이다 — 놀림·비하로 쓰지 않는다). 취향은 성격·말투·행동·분위기로만 묻는다 — 신체·외모·노출·연애
 * 수위를 묻는 문항과 문구는 두지 않는다(학생회 멤버는 고등학생이다).
 *
 * 문구는 번역 키(`event.studentCouncil.*`)로만 둔다. 그림은 두 가지다.
 * - 관계도 그림: 가이드 인물 관계도와 같은 공식 이미지(230×345). 이미지 서버가 CORS 헤더를 주지 않으므로
 *   `<img>`로만 보이고 canvas로 합성하지 않는다.
 * - 장면 컷: TMDB 공식 회차 스틸·포스터에서 얼굴·상반신만 잘라 둔 사본(320×320, `public/` 아래).
 */

export const HEROINE_IDS = [
  'hisako',
  'arisu',
  'komaro',
  'satomi',
  'tan',
] as const

export type HeroineId = (typeof HEROINE_IDS)[number]

export interface Heroine {
  id: HeroineId
  nameKey: string
  roleKey: string
  /** 결과 「당신은 ~한 타입에 약한 사람」 한 줄. */
  weakForKey: string
  /** 결과 「약한 타입」 풀이 3줄. */
  weakLineKeys: readonly string[]
  /** 결과 「매력 포인트」 3줄(성격·명장면). */
  charmKeys: readonly string[]
  /** 가이드 관계도 그림(2:3 세로). */
  imageUrl: string
  /** TMDB 장면 컷(1:1, 얼굴·상반신). */
  stillSrc: string
  /**
   * 반전 문구 — 결과가 예상 밖인 후보(오토리 탄)만 둔다. 결과 카드와 친구의 결과 카드에서 이름 아래
   * 덧붙인다. `noteKey`는 「(참고: 남자입니다)」, `lineKey`는 그 뒤에 붙는 한 줄이다.
   */
  twist?: { noteKey: string; lineKey: string }
}

export interface QuizOption {
  /** 이 보기를 고르면 점수를 얻는 히로인 — 한 문항 안에서 겹치지 않는다. */
  heroineId: HeroineId
  labelKey: string
}

export interface QuizQuestion {
  /** 1부터 센 문항 번호. */
  number: number
  promptKey: string
  options: readonly QuizOption[]
}

const KEY = 'event.studentCouncil'
const LINES = [1, 2, 3] as const

function heroine(
  id: HeroineId,
  imageUrl: string,
  { hasTwist = false }: { hasTwist?: boolean } = {},
): Heroine {
  const base = `${KEY}.heroine.${id}`
  return {
    id,
    nameKey: `${base}.name`,
    roleKey: `${base}.role`,
    weakForKey: `${base}.weakFor`,
    weakLineKeys: LINES.map((line) => `${base}.weak${line}`),
    charmKeys: LINES.map((line) => `${base}.charm${line}`),
    imageUrl,
    stillSrc: `/images/event/student-council/still-${id}-320.webp`,
    ...(hasTwist && {
      twist: { noteKey: `${base}.twistNote`, lineKey: `${base}.twistLine` },
    }),
  }
}

/** 시작 화면 그림 줄도 이 순서다. */
export const HEROINES: readonly Heroine[] = [
  heroine(
    'hisako',
    'https://asset.yris.live/character/25/25:character:hisako-kotobuki.58e42ff99fb9d150.img',
  ),
  heroine(
    'arisu',
    'https://asset.yris.live/character/25/25:character:arisu-terui.beef895ad7fb0de0.img',
  ),
  heroine(
    'komaro',
    'https://asset.yris.live/character/25/25:character:komaro-michinoku.a69ef1d464b3638d.img',
  ),
  heroine(
    'satomi',
    'https://asset.yris.live/character/25/25:character:satomi-hiratsuka.d3b2bb28c74597cf.img',
  ),
  heroine(
    'tan',
    'https://asset.yris.live/character/25/25:character:tan-otori.396e2e123cf26157.img',
    { hasTwist: true },
  ),
]

export function heroineById(id: HeroineId): Heroine {
  const found = HEROINES.find((entry) => entry.id === id)
  if (found === undefined) {
    throw new Error(`등록하지 않은 히로인이에요: ${id}`)
  }
  return found
}

export function isHeroineId(value: unknown): value is HeroineId {
  return (HEROINE_IDS as readonly unknown[]).includes(value)
}

function question(
  number: number,
  heroineIds: readonly HeroineId[],
): QuizQuestion {
  return {
    number,
    promptKey: `${KEY}.q${number}.prompt`,
    options: heroineIds.map((heroineId) => ({
      heroineId,
      labelKey: `${KEY}.q${number}.option.${heroineId}`,
    })),
  }
}

/**
 * 문항마다 다섯 후보의 보기를 하나씩 둔다 — 아무렇게나 골라도 다섯 명이 같은 확률로 1위가 된다. 보기는 이
 * 순서로 보인다(늘 같은 자리에 같은 후보가 오지 않게 섞어 둔다).
 */
export const QUESTIONS: readonly QuizQuestion[] = [
  question(1, ['hisako', 'arisu', 'komaro', 'satomi', 'tan']),
  question(2, ['arisu', 'tan', 'satomi', 'hisako', 'komaro']),
  question(3, ['komaro', 'hisako', 'tan', 'satomi', 'arisu']),
  question(4, ['satomi', 'komaro', 'arisu', 'tan', 'hisako']),
  question(5, ['tan', 'hisako', 'komaro', 'arisu', 'satomi']),
  question(6, ['arisu', 'satomi', 'hisako', 'komaro', 'tan']),
  question(7, ['komaro', 'tan', 'satomi', 'hisako', 'arisu']),
]
