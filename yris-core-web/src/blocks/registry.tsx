import type { ComponentType } from 'react'
import type { z, ZodType } from 'zod'
import {
  abilityTableSchema,
  battleRecordSchema,
  characterGraphSchema,
  clueBoardSchema,
  deductionBoardSchema,
  episodeSummarySchema,
  musicReleasesSchema,
  timelineSchema,
  seasonSummarySchema,
  worldMemoSchema,
} from '@/schemas/blocks'
import {
  AbilityTableBlock,
  BattleRecordBlock,
  ClueBoardBlock,
  DeductionBoardBlock,
  EpisodeSummaryBlock,
  MusicReleasesBlock,
  TimelineBlock,
  SeasonSummaryBlock,
  WorldMemoBlock,
} from '@/blocks/renderers'
import { CharacterGraphBlock } from '@/blocks/CharacterGraphBlock'

/**
 * 타입 → 렌더러 레지스트리 (SPEC-FDH-7-block-registry · ARCH §6 LD-4).
 *
 * **스키마와 컴포넌트를 한 항목에 묶는다** — 파싱·렌더가 같은 키로 회전하고, 표준 타입 추가
 * 누락이 타입 오류로 잡힌다(Record가 전 키를 강제한다). 맵에 없는 타입(miss)은 조용히
 * 스킵하되 관측 이벤트를 발행한다 — 실패 방향은 언제나 "과소 렌더"다(스포일러 누출 아님).
 *
 * **키는 파이프라인이 게시하는 슬러그 그대로다.** 05번 블록을 한동안 `recent-timeline`으로
 * 불렀는데, 원천(생성 파이프라인의 뷰 계약)과 어드민은 `timeline`이었다 — 서버가 그 이름으로
 * 내려 주는 블록을 화면은 모르는 타입으로 읽어 건너뛰고 있었다. 표시 이름은 「최근 타임라인」
 * 그대로이고, 바뀐 것은 키뿐이다.
 */
export const BLOCK_TYPES = [
  'episode-summary',
  'character-graph',
  'season-summary',
  'clue-board',
  'timeline',
  'music-releases',
  'world-memo',
  'battle-record',
  'deduction-board',
  'ability-table',
] as const

export type BlockType = (typeof BLOCK_TYPES)[number]

/* eslint-disable @typescript-eslint/no-explicit-any -- 맵 값 자리의 존재 타입: 항목별 스키마 출력과
   컴포넌트 view가 짝임은 makeEntry가 보장하고, 컨테이너는 파싱 결과를 그대로 넘긴다. */
export type BlockRenderer = {
  schema: ZodType<any>
  component: ComponentType<{ view: any; fillerOverlay: unknown }>
}
/* eslint-enable @typescript-eslint/no-explicit-any */

/** 스키마 출력 타입과 컴포넌트 props가 어긋나면 여기서 컴파일 오류가 난다. */
function makeEntry<Schema extends ZodType>(
  schema: Schema,
  component: ComponentType<{ view: z.output<Schema>; fillerOverlay: unknown }>,
): BlockRenderer {
  return { schema, component: component as BlockRenderer['component'] }
}

export const BLOCK_RENDERERS: Record<BlockType, BlockRenderer> = {
  'episode-summary': makeEntry(episodeSummarySchema, EpisodeSummaryBlock),
  'character-graph': makeEntry(characterGraphSchema, CharacterGraphBlock),
  'season-summary': makeEntry(seasonSummarySchema, SeasonSummaryBlock),
  'clue-board': makeEntry(clueBoardSchema, ClueBoardBlock),
  timeline: makeEntry(timelineSchema, TimelineBlock),
  'music-releases': makeEntry(musicReleasesSchema, MusicReleasesBlock),
  'world-memo': makeEntry(worldMemoSchema, WorldMemoBlock),
  'battle-record': makeEntry(battleRecordSchema, BattleRecordBlock),
  'deduction-board': makeEntry(deductionBoardSchema, DeductionBoardBlock),
  'ability-table': makeEntry(abilityTableSchema, AbilityTableBlock),
}
