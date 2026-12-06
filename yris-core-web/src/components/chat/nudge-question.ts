import { josa } from 'es-hangul'
import type { TFunction } from 'i18next'
import type { ChatNudgeBlock } from '@/lib/analytics'
import { characterGraphSchema, worldMemoSchema } from '@/schemas/blocks'
import type { GuideBlock } from '@/schemas/guide'

/** 첫 강조 말풍선의 안내 한 줄과 질문 칩 — `blockType`이 null이면 회차 공통 질문이다. */
export interface NudgePrompt {
  blockType: ChatNudgeBlock | null
  line: string
  question: string
}

/** 질문 틀에 넣을 이름 · 용어 — 블록마다 틀을 만들 수 있을 때만 있다. */
export type NudgeTemplates = Partial<
  Record<ChatNudgeBlock, Record<string, string>>
>

/**
 * 지금 보는 회차의 가이드 응답에서 질문 틀의 빈칸을 고른다(SPEC-FDH-306 §3.3) — 이름 · 용어를 이 회차의
 * 응답에서만 가져오므로 본 데를 넘지 않는다(`domain.md §0`).
 *
 * 인물 관계도 = 관계가 하나 이상 있는 첫 인물(a)과 그 첫 관계의 상대(b), 세계관 메모 = 첫 항목의 제목(term).
 * 블록 데이터를 읽지 못하거나 빈칸을 못 고르면 그 블록은 없는 것으로 본다.
 */
export function nudgeTemplates(blocks: readonly GuideBlock[]): NudgeTemplates {
  const templates: NudgeTemplates = {}
  const graph = characterGraphSchema.safeParse(
    blocks.find((block) => block.type === 'character-graph')?.view,
  )
  const pair = graph.success
    ? graph.data.characters.find((character) => character.relations.length > 0)
    : undefined
  if (pair !== undefined) {
    templates['character-graph'] = {
      a: pair.name,
      b: pair.relations[0].characterName,
    }
  }
  const memo = worldMemoSchema.safeParse(
    blocks.find((block) => block.type === 'world-memo')?.view,
  )
  const term = memo.success ? memo.data.worldMemo[0]?.title : undefined
  if (term !== undefined) templates['world-memo'] = { term }
  return templates
}

/**
 * 말풍선 문구 — 조사는 앞말의 끝 글자로 고른다(es-hangul). `rang` · `ga`는 한국어에만 있는 보간 자리라 영어
 * 문구는 받지 않는다.
 */
export function nudgePrompt(
  blockType: ChatNudgeBlock | null,
  templates: NudgeTemplates,
  t: TFunction,
): NudgePrompt | null {
  if (blockType === null) {
    return {
      blockType,
      line: t('chat.nudge.line.common'),
      question: t('chat.nudge.question.common'),
    }
  }
  const values = templates[blockType]
  if (values === undefined) return null
  const particles =
    blockType === 'character-graph'
      ? {
          rang: josa.pick(values.a, '이랑/랑'),
          ga: josa.pick(values.b, '이/가'),
        }
      : { ga: josa.pick(values.term, '이/가') }
  return {
    blockType,
    line: t(`chat.nudge.line.${blockType}`),
    question: t(`chat.nudge.question.${blockType}`, {
      ...values,
      ...particles,
    }),
  }
}
