import type { z } from 'zod'
import {
  abilityTableSchema,
  battleRecordSchema,
  characterGraphSchema,
  clueBoardSchema,
  deductionBoardSchema,
  episodeSummarySchema,
  seasonSummarySchema,
  timelineSchema,
  worldMemoSchema,
} from '@/schemas/user-web-blocks'
import {
  describeUserWebIssue,
  formatRelationLinesBroken,
  formatUserWebBlockHidden,
} from './messages'
import { bodyOf, readViewPath } from './view-path'

/**
 * 사용자 웹이 블록마다 파싱하는 스키마 — yris-core-web `src/blocks/registry.tsx`의 슬러그 축이다.
 * 삽입곡은 값 교정이 닫힌 블록이라(곡 저장 탭이 정본) 검사 대상에서 뺀다.
 */
const USER_WEB_SCHEMAS: Record<string, z.ZodType> = {
  'episode-summary': episodeSummarySchema,
  'character-graph': characterGraphSchema,
  'season-summary': seasonSummarySchema,
  'clue-board': clueBoardSchema,
  timeline: timelineSchema,
  'world-memo': worldMemoSchema,
  'battle-record': battleRecordSchema,
  'deduction-board': deductionBoardSchema,
  'ability-table': abilityTableSchema,
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/**
 * 본문 사본의 그 자리 객체에 칸을 얕게 덮는다 — 파이프라인 `view_patch.apply_fields`와 같은
 * 규칙이다(빈 자리는 본문 최상위). 자리가 없거나 객체가 아니면 파이프라인도 거절하는 교정이라
 * `undefined`다.
 */
export function applyViewCorrection(
  body: unknown,
  viewPath: string,
  fields: Record<string, unknown>,
): Record<string, unknown> | undefined {
  if (!isPlainObject(body)) return undefined
  const merged = structuredClone(body)
  const target = readViewPath(merged, viewPath)
  if (!isPlainObject(target)) return undefined
  Object.assign(target, fields)
  return merged
}

function pathOf(issue: z.core.$ZodIssue) {
  return issue.path.map(String).join('.')
}

function issueKey(issue: z.core.$ZodIssue) {
  return `${issue.code}@${pathOf(issue)}`
}

/**
 * 「이 뷰만 고치기」를 얹은 본문을 사용자 웹이 숨기는지 — 숨긴다면 그 경로와 사유를 담은 문장이다.
 *
 * 서버와 파이프라인은 값 형태를 보지 않고 사람이 쓴 값을 그대로 게시하는데, 사용자 웹은 블록
 * 스키마 파싱이 실패하면 그 블록 전체를 숨긴다. 그래서 적재 전에 대표 판 본문에 교정을 얹어
 * 사용자 웹과 같은 스키마로 파싱해 본다. 원본이 이미 어기던 것은 이 교정 탓이 아니므로 교정이
 * 새로 만든 위반만 센다.
 *
 * 인물 이미지는 상세가 완성 주소로 바꿔 내려 주지만, 사용자 웹 스키마가 형식을 보지 않아(빈 값이
 * 아닌 문자열) 되돌리지 않고 그대로 검사한다.
 */
export function userWebHiddenReason(
  blockType: string,
  payload: unknown,
  viewPath: string,
  correctedFields: Record<string, unknown>,
): string | null {
  const schema = USER_WEB_SCHEMAS[blockType]
  if (!schema) return null
  const body = bodyOf(payload)
  const merged = applyViewCorrection(body, viewPath, correctedFields)
  if (merged === undefined) return null

  const after = schema.safeParse(merged)
  if (!after.success) {
    const before = schema.safeParse(body)
    const known = new Set(
      before.success ? [] : before.error.issues.map(issueKey),
    )
    const issue = after.error.issues.find(
      (candidate) => !known.has(issueKey(candidate)),
    )
    if (issue) {
      const path = pathOf(issue)
      return formatUserWebBlockHidden(
        path,
        describeUserWebIssue(issue, readViewPath(merged, path)),
      )
    }
  }
  if (blockType === 'character-graph') {
    const broken = danglingRelations(merged) - danglingRelations(body)
    if (broken > 0) return formatRelationLinesBroken(broken)
  }
  return null
}

/**
 * 상대 인물 이름이 인물 목록에 없는 관계선 수 — 사용자 웹은 그 선을 말없이 건너뛴다(관계선은
 * `characterName`이 다른 인물의 `name`과 같아야 그려진다). 스키마로는 잡히지 않아 따로 센다.
 * 관계선을 지우는 교정은 이 수를 늘리지 않는다.
 */
function danglingRelations(body: unknown) {
  if (!isPlainObject(body) || !Array.isArray(body.characters)) return 0
  const characters = body.characters.filter(isPlainObject)
  const names = new Set(
    characters.flatMap((character) =>
      typeof character.name === 'string' ? [character.name] : [],
    ),
  )
  return characters
    .flatMap((character) =>
      Array.isArray(character.relations) ? character.relations : [],
    )
    .filter(
      (relation) =>
        isPlainObject(relation) &&
        typeof relation.characterName === 'string' &&
        !names.has(relation.characterName),
    ).length
}
