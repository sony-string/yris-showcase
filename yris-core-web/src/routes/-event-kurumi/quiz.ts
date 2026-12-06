/**
 * 투자 성향 테스트 「내 투자 성향, 누구랑 닮았을까?」 — 객관식 5문항, 보기마다 인물 넷 가운데 하나에 1점이다.
 * 문구는 locales `event.kurumi.quiz.<문항>.<인물>`·`event.kurumi.quiz.character.<인물>.*`에 있다.
 *
 * 인물은 『FX 전사 쿠루미』 공식 사이트(fxkurumi-info.com) 인물 소개와 Yris 가이드 1~3화 관계도로 성격을
 * 확인한 넷이다 — 쿠루미·모치코·메부키·야스코. 쿠루미의 어머니는 어떤 형태로도 쓰지 않는다(기획 정본
 * `temp/urgent-1028/event-v4/PLAN.md`). 그림 출처는 `temp/urgent-1028/tmdb/kurumi/SOURCES-v4-quiz.md`.
 *
 * 점수가 가장 높은 인물이 결과다. 동점이면 `QUIZ_CHARACTERS`의 앞 인물이 이긴다 — 같은 답이면 늘 같은
 * 결과가 나와야 공유한 결과와 다시 해 본 결과가 어긋나지 않는다. 아무것도 저장하지 않는다.
 */

/** 인물 키 — 공유 주소 `?t=`에 그대로 싣는다. 순서가 동점 판정 순서다. */
export const QUIZ_CHARACTERS = [
  'kurumi',
  'mochiko',
  'mebuki',
  'yasuko',
] as const

export type QuizCharacter = (typeof QUIZ_CHARACTERS)[number]

export interface QuizQuestion {
  id: string
  /** 보기 순서 — 문항마다 섞어 두어 같은 인물이 늘 같은 자리에 오지 않게 한다. */
  options: readonly QuizCharacter[]
}

export const QUIZ_QUESTIONS: readonly QuizQuestion[] = [
  { id: 'q1', options: ['kurumi', 'mochiko', 'mebuki', 'yasuko'] },
  { id: 'q2', options: ['mochiko', 'kurumi', 'yasuko', 'mebuki'] },
  { id: 'q3', options: ['mebuki', 'yasuko', 'kurumi', 'mochiko'] },
  { id: 'q4', options: ['yasuko', 'mebuki', 'mochiko', 'kurumi'] },
  { id: 'q5', options: ['kurumi', 'yasuko', 'mochiko', 'mebuki'] },
]

export interface QuizCharacterProfile {
  /** 결과 그림 — 회차 스틸에서 얼굴만 잘라 낸 정사각형(320). */
  image: string
  /** 잘 맞는 인물 · 안 맞는 인물 — 이유 문구는 `character.<인물>.matchReason`·`mismatchReason`. */
  match: QuizCharacter
  mismatch: QuizCharacter
}

export const QUIZ_PROFILES: Record<QuizCharacter, QuizCharacterProfile> = {
  kurumi: {
    image: '/images/event/kurumi/quiz/kurumi.webp',
    match: 'yasuko',
    mismatch: 'mochiko',
  },
  mochiko: {
    image: '/images/event/kurumi/quiz/mochiko.webp',
    match: 'mebuki',
    mismatch: 'kurumi',
  },
  mebuki: {
    image: '/images/event/kurumi/quiz/mebuki.webp',
    match: 'kurumi',
    mismatch: 'yasuko',
  },
  yasuko: {
    image: '/images/event/kurumi/quiz/yasuko.webp',
    match: 'mebuki',
    mismatch: 'mochiko',
  },
}

/** 결과 그림의 원본 크기 — 받기 전에 자리를 잡는다. */
export const QUIZ_IMAGE_SIZE = 320

/** 가장 많이 고른 인물 — 동점이면 `QUIZ_CHARACTERS` 순서로 앞 인물. `answers[i]`는 i+1번 문항의 답이다. */
export function scoreQuiz(answers: readonly QuizCharacter[]): QuizCharacter {
  const counts = new Map<QuizCharacter, number>(
    QUIZ_CHARACTERS.map((character) => [character, 0]),
  )
  for (const answer of answers) {
    counts.set(answer, (counts.get(answer) ?? 0) + 1)
  }
  return QUIZ_CHARACTERS.reduce((best, character) =>
    (counts.get(character) ?? 0) > (counts.get(best) ?? 0) ? character : best,
  )
}
