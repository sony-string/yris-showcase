import { createContext, useContext } from 'react'
import type { Language } from '@/lib/i18n'
import type { ChatEpisodeRef, ChatEvidenceItem } from '@/schemas/chat'
import { FRIEREN_DEMO } from './demos/frieren'
import {
  tmdbImageUrl,
  type LocalizedText,
  type TmdbImageSize,
} from './frieren-episodes'

/**
 * 가이드 데모 작품 — 표지 가이드 그림 · 01 가이드 챕터(회차 띠 · 경계 데모) · 챗봇 데모가 함께 쓰는 작품 하나.
 *
 * 랜딩은 처음 온 사람이 아는 작품으로 가이드를 보이려고 작품을 바꿔 끼운다(디시 출발 갤러리 —
 * `pick-landing-demo.ts`). 같이보기 쪽(표지 같이보기 그림 · 02 챕터 · 마무리)은 바꾸지 않는다 — 프리렌 그대로다.
 *
 * 작품마다 값은 `demos/<작품>.ts`에 있고 출처(운영 가이드 응답 · TMDB)와 고른 이유를 그 파일 머리에 적는다.
 * 화면 문면(작품·인물 이름 · 요약 · 챗봇 문답)은 ko·en을 여기 데이터에 그대로 둔다 — 작품마다 번역 키를 늘리지 않는다.
 */

export type LandingDemoSlug =
  'frieren' | 'chainsaw-man' | 'jujutsu-kaisen' | 'edgerunners'

/**
 * 저절로 보여 줘도 되는 마지막 회차(사용자 결정 2026-10-15). 표지 그림·미리 불러 두는 스틸은 이 회차를
 * 넘지 않는다. 경계 데모는 방문자가 직접 눌러 여는 만큼만 연다.
 */
export { AUTO_REVEAL_EPISODE } from './frieren-episodes'

/** 경계 데모 띠의 마지막 회차(1~7화). 그 뒤 회차는 죽음·반전이 걸리기 쉬워 쓰지 않는다. */
export const DEMO_LAST_EPISODE = 7

/** 챗봇 데모가 서 있는 회차 — 바꾸지 않는다(「데모는 1화 고정」). */
export const DEMO_BASIS: ChatEpisodeRef = { season: 1, episode: 1 }

/** 챗봇 데모 재생 속도(SPEC-FDH-306 §3.2) — 타자는 글자마다 90ms, 보낸 뒤 1.1초 기다렸다가 40ms마다 3글자씩. */
export const DEMO_TYPE_INTERVAL_MS = 90
export const DEMO_ANSWER_WAIT_MS = 1100
export const DEMO_STREAM_INTERVAL_MS = 40
export const DEMO_STREAM_CHARS = 3

export interface DemoEpisode {
  episode: number
  title: LocalizedText
  /** TMDB 스틸 경로(`/xxx.jpg`). 없으면 `null` — 띠가 회차 번호 자리표시를 그린다. */
  stillPath: string | null
}

export interface DemoCharacter {
  id: string
  name: LocalizedText
  /** 인물 관계도에 처음 실린 회차. */
  firstEpisode: number
  /**
   * 관계도 좌표(viewBox 400×300) — 주인공을 가운데 두고 둘레에 놓는다. 관계도가 가장 낮은 좁은 화면(높이
   * 135~180px)에서도 7화 인물 전부의 얼굴·이름·꼬리표가 서로 덮이지 않게 고른다.
   */
  x: number
  y: number
  /** 공식 인물 이미지. 없거나 실패하면 이름 첫 글자 칩. */
  imageUrl: string | null
}

/** 관계선 — 응답 `relationLine`의 호감(실선)·중립(점선)·적대(파선). */
export type DemoRelationLine = 'affinity' | 'neutral' | 'hostility'

export interface DemoRelation {
  from: string
  to: string
  /** `[그 회차부터, 선]` — 처음 실린 회차가 첫 항목이고, 관계가 바뀐 회차마다 한 항목씩 뒤에 붙는다. */
  lines: readonly (readonly [number, DemoRelationLine])[]
}

export interface DemoRelationAt {
  from: DemoCharacter
  to: DemoCharacter
  line: DemoRelationLine
}

/** 챗봇 데모가 쓰는 질문의 자리 — 인물(스포 없음) · 앞일(1화 뒤를 묻는 질문). 작품이 바뀌어도 자리는 같다. */
export type DemoQuestionKey = 'who' | 'spoiler'

export interface DemoQuestion {
  key: DemoQuestionKey
  question: LocalizedText
  /** 가이드 챗봇이 1화 기준 새 대화에서 실제로 낸 답을 바탕으로 한다(사람이 다듬었을 수 있지만 사실은 더하지 않는다). */
  answer: LocalizedText
  /**
   * 바탕 답의 근거 이벤트 그대로 — 층 · 회차 · 블록. 항목 수가 답 위 「조각 n개 참조」의 n이고, 층 1이면서
   * 1화인 항목의 블록이 근거 칩이 된다. 언어마다 따로 물었으므로 언어마다 다르다.
   */
  evidence: Readonly<Record<Language, readonly ChatEvidenceItem[]>>
}

export interface LandingDemo {
  slug: LandingDemoSlug
  animeId: number
  /** 작품 이름 — 포스터 응답이 없을 때의 이름표, 표지 그림 설명, 챗봇 리드. */
  title: LocalizedText
  /** 짧은 이름 — CTA(「프리렌 가이드 열기」)와 넘김 안내. */
  shortTitle: LocalizedText
  /** 시즌 1 총 화수(「시즌 1 · 전 n화」). 총 화수·회차 제목은 가이드에서도 게이팅 예외라 보여 줘도 된다. */
  seasonEpisodeCount: number
  /** 시즌 1 회차 — 적어도 1~`DEMO_LAST_EPISODE`화. */
  episodes: readonly DemoEpisode[]
  /** 1~`DEMO_LAST_EPISODE`화 요약 한 줄(앞에서부터 1화) — 운영 `episode-summary` 원문 중 스포일러 없는 줄. */
  summaries: readonly LocalizedText[]
  /** 관계도 인물 — 첫 항목이 주인공(관계도 가운데 · 강조). */
  characters: readonly DemoCharacter[]
  relations: readonly DemoRelation[]
  /** 추천 질문 넷 — 첫 질문을 자동 재생한다. */
  questions: readonly DemoQuestion[]
}

const LandingDemoContext = createContext<LandingDemo>(FRIEREN_DEMO)

export const LandingDemoProvider = LandingDemoContext.Provider

/** 랜딩이 고른 데모 작품. 감싼 쪽이 없으면 프리렌이다. */
export function useLandingDemo(): LandingDemo {
  return useContext(LandingDemoContext)
}

export function findDemoEpisode(
  demo: LandingDemo,
  episode: number,
): DemoEpisode | undefined {
  return demo.episodes.find((item) => item.episode === episode)
}

/** 그 회차 스틸 주소. 회차가 없거나 스틸 경로가 없으면 `null`. */
export function demoStillUrl(
  demo: LandingDemo,
  episode: number,
  size: TmdbImageSize = 'w300',
): string | null {
  const path = findDemoEpisode(demo, episode)?.stillPath ?? null
  return path === null ? null : tmdbImageUrl(path, size)
}

/** 고른 회차까지 관계도에 실린 인물만 — 그 뒤 인물은 아예 그리지 않는다(가이드 게이팅과 같은 규칙). */
export function charactersUpTo(
  demo: LandingDemo,
  episode: number,
): readonly DemoCharacter[] {
  return demo.characters.filter((c) => c.firstEpisode <= episode)
}

/** 고른 회차까지 실린 관계와 그 회차 기준 관계선. 끝 인물이 아직 안 나왔으면 관계도 뺀다. */
export function relationsUpTo(
  demo: LandingDemo,
  episode: number,
): readonly DemoRelationAt[] {
  const shown = charactersUpTo(demo, episode)
  return demo.relations.flatMap((relation) => {
    const current = relation.lines.filter(([from]) => from <= episode).at(-1)
    const from = shown.find((c) => c.id === relation.from)
    const to = shown.find((c) => c.id === relation.to)
    if (current === undefined || from === undefined || to === undefined) {
      return []
    }
    return [{ from, to, line: current[1] }]
  })
}
