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
  recentTimelineSchema,
  seasonSummarySchema,
  worldMemoSchema,
} from '@/schemas/guide-blocks'
import {
  AbilityTableBlock,
  BattleRecordBlock,
  ClueBoardBlock,
  DeductionBoardBlock,
  EpisodeSummaryBlock,
  MusicReleasesBlock,
  RecentTimelineBlock,
  SeasonSummaryBlock,
  WorldMemoBlock,
} from '@/blocks/renderers'
import { CharacterGraphBlock } from '@/blocks/CharacterGraphBlock'
import type { BlockType as AdminBlockType } from '@/schemas/block-layout'

/**
 * 타입 → 렌더러 레지스트리 (`yris-core-web/src/blocks/registry.tsx` 이식 — FDH-7·118·119).
 *
 * **스키마와 컴포넌트를 한 항목에 묶는다** — 파싱·렌더가 같은 키로 회전하고, 표준 타입 추가
 * 누락이 타입 오류로 잡힌다(Record가 전 키를 강제한다).
 *
 * 키는 어드민 계약의 어휘(`schemas/block-layout.ts`)를 쓴다. 05번 블록의 슬러그가 한동안
 * 두 레포에서 갈렸는데(여기 `timeline` · 사용자 웹 `recent-timeline`) 파이프라인이 게시하는
 * 이름인 `timeline` 으로 정리됐다 — 이제 세 곳이 같은 문자열이다. 표시 이름은 `domain.md` §2
 * 그대로 「최근 타임라인」이다.
 */
export type BlockType = AdminBlockType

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
  // 사용자 웹의 `recent-timeline`과 같은 블록이다 — 위 ⚠ 참고.
  timeline: makeEntry(recentTimelineSchema, RecentTimelineBlock),
  'music-releases': makeEntry(musicReleasesSchema, MusicReleasesBlock),
  'world-memo': makeEntry(worldMemoSchema, WorldMemoBlock),
  'battle-record': makeEntry(battleRecordSchema, BattleRecordBlock),
  'deduction-board': makeEntry(deductionBoardSchema, DeductionBoardBlock),
  'ability-table': makeEntry(abilityTableSchema, AbilityTableBlock),
}
