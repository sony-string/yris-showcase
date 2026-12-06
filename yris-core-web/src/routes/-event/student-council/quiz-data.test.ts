import { describe, expect, it } from 'vitest'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'
import {
  HEROINE_IDS,
  HEROINES,
  QUESTIONS,
  heroineById,
  isHeroineId,
} from './quiz-data'

/** 퀴즈 목록 — 문항·보기·결과 문구를 고칠 때 빠뜨리기 쉬운 것을 잡는다. */

/**
 * 레포에 둔 장면 컷 — `node:fs` 대신 Vite의 `import.meta.glob`으로 목록만 읽는다(앱 tsconfig에 node 타입이
 * 없다). 열쇠는 `/public/...` 경로다.
 */
const PUBLIC_STILLS = Object.keys(
  import.meta.glob('/public/images/event/student-council/still-*.webp'),
)

/** 학생회 이벤트 문구 전부(두 언어) — 화면·공유 미리보기 제목·설명. */
const EVENT_MESSAGES = [ko, en].flatMap((messages) =>
  Object.entries(messages as Record<string, string>)
    .filter(
      ([key]) =>
        key.startsWith('event.studentCouncil.') ||
        key.startsWith('meta.eventStudentCouncil.'),
    )
    .map(([key, value]) => ({ key, value })),
)

/**
 * 쓰지 않을 낱말 — 등장인물이 고등학생이라 신체·외모 치수·노출·성적 암시·스킨십·연애 수위를 묻거나 말하는
 * 문구를 두지 않는다. 오토리 탄은 가이드 관계도의 성적 설정(음란한 발언, 남자를 함정에 빠뜨린다는 설정)과
 * 성적 뉘앙스의 별명을 쓰지 않는다. 문구를 새로 쓸 때 놓치기 쉬운 것을 간단한 낱말 대조로 잡는다(전부를 막는
 * 장치는 아니다).
 */
const BANNED_KO = [
  '가슴',
  '몸매',
  '몸무게',
  '체형',
  '허벅지',
  '엉덩이',
  '다리',
  '노출',
  '수영복',
  '속옷',
  '비키니',
  '섹시',
  '야한',
  '음란',
  '음담',
  '외설',
  '스킨십',
  '키스',
  '뽀뽀',
  '포옹',
  '껴안',
  '연애',
  '데이트',
  '사귀',
  '고백',
  '애인',
  '결혼',
  '함정',
  '유혹',
  '메스가키',
  '짝짓기',
  '교미',
  '좌약',
  '여장',
]
const BANNED_EN =
  /\b(breasts?|chest|bust|body|bodies|figure|thighs?|legs?|butt|curves?|swimsuits?|bikinis?|underwear|lingerie|sexy|lewd|naughty|obscene|dirty|kiss(es|ing)?|hugs?|cuddl\w*|dating|date|girlfriend|boyfriend|romance|romantic|flirt\w*|marry|married|traps?|trapping|seduc\w*|mesugaki|brat|mating|suppositor\w*|crossdress\w*|femboy)\b/i

describe('취향 히로인 퀴즈 목록', () => {
  it('결과 후보는 5명(히사코·아리스·코마로·사토미·탄)이고 주인공 미즈노에 우메는 없다', () => {
    expect(HEROINES.map((entry) => entry.id)).toStrictEqual([...HEROINE_IDS])
    expect([...HEROINE_IDS]).toStrictEqual([
      'hisako',
      'arisu',
      'komaro',
      'satomi',
      'tan',
    ])
    expect(isHeroineId('tan')).toBe(true)
    expect(isHeroineId('ume')).toBe(false)
    expect(
      EVENT_MESSAGES.filter(({ key }) => key.includes('.ume')),
    ).toStrictEqual([])
    expect(heroineById('tan').id).toBe('tan')
  })

  it('반전 문구는 오토리 탄에만 있고 「참고: 남자입니다」와 「취향에 성별은 상관없죠!」다', () => {
    expect(
      HEROINES.filter((entry) => entry.twist !== undefined).map(
        (entry) => entry.id,
      ),
    ).toStrictEqual(['tan'])
    const twist = heroineById('tan').twist
    expect(twist).toBeDefined()
    if (twist === undefined) return
    expect((ko as Record<string, string>)[twist.noteKey]).toBe(
      '(참고: 남자입니다)',
    )
    expect((ko as Record<string, string>)[twist.lineKey]).toBe(
      '취향에 성별은 상관없죠!',
    )
    expect((en as Record<string, string>)[twist.noteKey]).toBe(
      "(FYI: he's a boy)",
    )
  })

  it('6~8문항에 보기가 후보 수(5개)만큼이고 문항마다 다섯 후보가 하나씩 다 있다', () => {
    expect(QUESTIONS.length).toBeGreaterThanOrEqual(6)
    expect(QUESTIONS.length).toBeLessThanOrEqual(8)
    expect(QUESTIONS.map((entry) => entry.number)).toStrictEqual(
      QUESTIONS.map((_, index) => index + 1),
    )
    for (const entry of QUESTIONS) {
      const ids = entry.options.map((option) => option.heroineId)
      expect([...ids].sort()).toStrictEqual([...HEROINE_IDS].sort())
    }
  })

  it('히로인마다 보기가 같은 수만큼 있어 어느 히로인도 결과에서 불리하지 않다', () => {
    const counts = HEROINE_IDS.map(
      (id) =>
        QUESTIONS.flatMap((entry) => entry.options).filter(
          (option) => option.heroineId === id,
        ).length,
    )

    expect(new Set(counts).size).toBe(1)
  })

  it('결과 문구는 히로인마다 「약한 타입」 한 줄과 풀이 3줄, 매력 포인트 3줄이다', () => {
    for (const entry of HEROINES) {
      expect(entry.weakLineKeys).toHaveLength(3)
      expect(entry.charmKeys).toHaveLength(3)
    }
  })

  it('모든 문구 키가 두 언어 번들에 있다', () => {
    const keys = [
      ...HEROINES.flatMap((entry) => [
        entry.nameKey,
        entry.roleKey,
        entry.weakForKey,
        ...entry.weakLineKeys,
        ...entry.charmKeys,
        ...(entry.twist === undefined
          ? []
          : [entry.twist.noteKey, entry.twist.lineKey]),
      ]),
      ...QUESTIONS.flatMap((entry) => [
        entry.promptKey,
        ...entry.options.map((option) => option.labelKey),
      ]),
    ]

    expect(keys.filter((key) => !(key in ko) || !(key in en))).toStrictEqual([])
  })

  it('관계도 그림은 asset.yris.live 주소이고 장면 컷은 레포 public 아래 webp 사본이다', () => {
    for (const entry of HEROINES) {
      expect(entry.imageUrl).toMatch(
        /^https:\/\/asset\.yris\.live\/character\/25\//,
      )
      expect(entry.stillSrc).toMatch(
        /^\/images\/event\/student-council\/still-[a-z]+-320\.webp$/,
      )
      expect(PUBLIC_STILLS).toContain(`/public${entry.stillSrc}`)
    }
  })

  it('문항·보기·시작 화면 문구는 탄의 성별을 미리 밝히지 않는다(반전은 결과에서만)', () => {
    const beforeResult = EVENT_MESSAGES.filter(
      ({ key }) =>
        /^event\.studentCouncil\.q\d+\./.test(key) ||
        key === 'event.studentCouncil.description' ||
        key === 'event.studentCouncil.kicker',
    )

    expect(beforeResult.length).toBeGreaterThan(0)
    expect(
      beforeResult.filter(({ value }) =>
        /남자|남성|\b(he|his|him|boy|male)\b/i.test(value),
      ),
    ).toStrictEqual([])
  })

  it('학생회 이벤트 문구에 신체·노출·성적 암시·스킨십·연애 수위 낱말이 없다', () => {
    const found = EVENT_MESSAGES.filter(
      ({ value }) =>
        BANNED_KO.some((word) => value.includes(word)) || BANNED_EN.test(value),
    )

    expect(found).toStrictEqual([])
  })
})
