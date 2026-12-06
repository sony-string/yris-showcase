import { containsHangul } from '@/lib/source-value'
import type {
  EntityNames,
  Fact,
  FactCorrectionRequest,
} from '@/schemas/fact-list'
import { buildFieldRows, itemTitlesOf, schemaPathOf } from './field-rows'
import type { FieldRuleIndex, IndexedFieldRule } from './field-rows'

/**
 * 고치기 폼의 순수 모델 — 항목 나무, 시작값, 바뀜·되돌림 판정, 검사, 요청 조립.
 *
 * 폼 값은 칸이 다루는 모양으로 든다 — 글 목록은 「한 줄에 하나」 글로, 나머지는 원래 값 그대로.
 * 비교·전송 때 원래 모양으로 되돌린다(`valueOfControl`).
 */

export const ROOT_PATH = ''
const ROOT_TITLE = '사실 자체 필드'
const REASON_MAX_LENGTH = 1_000

export interface FormItem {
  path: string
  /** 부모 항목 경로 — 루트는 null. 부모 = 항목인 가장 긴 앞 경로(없으면 루트). */
  parent: string | null
  title: string
  /** 이 항목의 칸 규칙(규칙 순) — 하위 항목 배열 규칙은 칸이 아니라 하위 fieldset이다. */
  rules: IndexedFieldRule[]
  /** 규칙이 없는 payload 칸 — 읽기 전용으로 끝에 보인다. */
  outsideFields: { field: string; value: unknown }[]
}

/** 항목 경로 → 칸 → 값. */
export type FormValues = Record<string, Record<string, unknown>>

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

export function valueAt(payload: unknown, path: string): unknown {
  if (path === ROOT_PATH) return payload
  return path.split('.').reduce<unknown>((current, segment) => {
    if (Array.isArray(current)) return current[Number(segment)]
    return isPlainObject(current) ? current[segment] : undefined
  }, payload)
}

/** 부모 항목 — 항목 경로 중 가장 긴 앞 경로, 없으면 루트. */
function parentOf(path: string, itemPaths: ReadonlySet<string>) {
  const segments = path.split('.')
  for (let length = segments.length - 1; length > 0; length -= 1) {
    const prefix = segments.slice(0, length).join('.')
    if (itemPaths.has(prefix)) return prefix
  }
  return ROOT_PATH
}

/** 항목 = 루트 + 지문이 있는 경로 전부. 칸은 규칙 경로가 같은 규칙이다. */
export function listFormItems(
  block: string,
  fact: Fact,
  index: FieldRuleIndex,
  entityNames: EntityNames,
): FormItem[] {
  const titles = itemTitlesOf(
    buildFieldRows(block, fact.payload, index, entityNames),
  )
  const paths = [ROOT_PATH, ...Object.keys(fact.itemDigests)]
  const itemPaths = new Set(paths)
  const blockRules = [...index.entries()]
    .filter(([key]) => key.startsWith(`${block}|`))
    .map(([, rule]) => rule)

  return paths.map((path) => {
    const schemaPath = schemaPathOf(path)
    const rules = blockRules
      .filter(
        (rule) =>
          rule.itemPath === schemaPath && rule.valueKind !== 'item_array',
      )
      .sort((a, b) => a.order - b.order)
    const element = valueAt(fact.payload, path)
    const ruled = new Set(
      blockRules
        .filter((rule) => rule.itemPath === schemaPath)
        .map((rule) => rule.field),
    )
    const outsideFields = isPlainObject(element)
      ? Object.entries(element)
          .filter(([field]) => !ruled.has(field))
          .filter(
            ([, value]) => !Array.isArray(value) || !value.some(isPlainObject),
          )
          .filter(([, value]) => !isPlainObject(value))
          .map(([field, value]) => ({ field, value }))
      : []
    return {
      path,
      parent: path === ROOT_PATH ? null : parentOf(path, itemPaths),
      title: path === ROOT_PATH ? ROOT_TITLE : (titles.get(path) ?? path),
      rules,
      outsideFields,
    }
  })
}

/** 종류의 빈 값 — 없는 칸은 이 값과 같다고 본다. 참거짓 칸은 끔으로만 나타낼 수 있어 거짓이다. */
function emptyOf(valueKind: string): unknown {
  if (valueKind === 'text') return ''
  if (valueKind === 'text_list' || valueKind === 'closed_many') return []
  if (valueKind === 'flag') return false
  return null
}

/** 글 목록 칸의 글 → 배열(빈 줄은 버린다). */
function listOfText(text: string) {
  return text.split('\n').filter((line) => line.trim() !== '')
}

/** 원래 값 → 칸이 다루는 값. */
export function controlOfValue(valueKind: string, value: unknown): unknown {
  if (valueKind === 'text_list') {
    return Array.isArray(value) ? value.map(String).join('\n') : ''
  }
  if (valueKind === 'text') {
    if (value === undefined || value === null) return ''
    return typeof value === 'string' ? value : JSON.stringify(value)
  }
  if (valueKind === 'closed_many') return Array.isArray(value) ? value : []
  if (valueKind === 'flag') return value === true
  return value
}

/** 칸이 다루는 값 → 원래 값. */
export function valueOfControl(valueKind: string, control: unknown): unknown {
  if (valueKind === 'text_list') {
    return typeof control === 'string' ? listOfText(control) : control
  }
  return control
}

function normalized(valueKind: string, value: unknown) {
  return value === undefined ? emptyOf(valueKind) : value
}

/** 같은 값인가 — JSON 같음, 여럿 고르기는 집합 같음, 없는 칸은 종류의 빈 값. */
export function sameValue(valueKind: string, a: unknown, b: unknown) {
  const left = normalized(valueKind, a)
  const right = normalized(valueKind, b)
  if (
    valueKind === 'closed_many' &&
    Array.isArray(left) &&
    Array.isArray(right)
  ) {
    return (
      left.length === right.length &&
      new Set(left).size === new Set([...left, ...right]).size
    )
  }
  return JSON.stringify(left) === JSON.stringify(right)
}

export interface FormSeed {
  /** 지금 활성 값(원래 모양). */
  active: FormValues
  /** 시작값(원래 모양) — 대기 고치기가 있으면 대기 값. */
  start: FormValues
  /** 항목별 대기 고치기 칸(명령 생성 순으로 합친 것). */
  pending: FormValues
}

/**
 * 시작값 — 대기 항목 고치기(회차 있는 것만)를 (생성 시각, 번호) 순으로 합쳐 지금 값 위에 얹는다.
 * 회차 없는 옛 고치기는 대상 전체 범위라 여기 합치지 않는다(대신할 명령에만 보인다).
 */
export function seedForm(items: readonly FormItem[], fact: Fact): FormSeed {
  const corrections = fact.pendingCommands
    .filter(
      (command) => command.scope === 'item' && command.action === 'correct',
    )
    .sort(
      (a, b) =>
        a.createdAt.localeCompare(b.createdAt) ||
        a.commandId.localeCompare(b.commandId),
    )
  const active: FormValues = {}
  const pending: FormValues = {}
  const start: FormValues = {}
  for (const item of items) {
    const element = valueAt(fact.payload, item.path)
    const current = isPlainObject(element) ? element : {}
    active[item.path] = Object.fromEntries(
      item.rules.map((rule) => [rule.field, current[rule.field]]),
    )
    pending[item.path] = Object.assign(
      {},
      ...corrections
        .filter((command) => (command.factPath ?? ROOT_PATH) === item.path)
        .map((command) => command.correctedFields ?? {}),
    )
    start[item.path] = { ...active[item.path], ...pending[item.path] }
  }
  return { active, start, pending }
}

/** 시작값을 칸 값으로. */
export function initialControls(
  items: readonly FormItem[],
  seed: FormSeed,
): FormValues {
  return Object.fromEntries(
    items.map((item) => [
      item.path,
      Object.fromEntries(
        item.rules.map((rule) => [
          rule.field,
          controlOfValue(rule.valueKind, seed.start[item.path]?.[rule.field]),
        ]),
      ),
    ]),
  )
}

export interface DirtyItem {
  path: string
  /** 보낼 칸 — 바꾼 칸 ∪ 그 경로 대기 고치기의 칸(폼 값으로, 원래 모양). */
  fields: Record<string, unknown>
  /** 바꾼 칸 — 목록 밖 값 검사 대상. */
  changed: string[]
  /** 보낼 칸이 전부 지금 값과 같다 — 대기 명령만 거둔다. */
  isRevert: boolean
}

function ruleOf(item: FormItem, field: string) {
  return item.rules.find((rule) => rule.field === field)
}

/** 바뀐 항목 — 손대지 않은 항목은 보내지 않는다(남의 대기 명령을 거두지 않게). */
export function dirtyItems(
  items: readonly FormItem[],
  controls: FormValues,
  seed: FormSeed,
): DirtyItem[] {
  return items.flatMap((item) => {
    const valueOf = (field: string) => {
      const rule = ruleOf(item, field)
      const kind = rule?.valueKind ?? 'unknown'
      const value = valueOfControl(kind, controls[item.path]?.[field])
      const start = seed.start[item.path]?.[field]
      // 집합이 그대로인 여럿 고르기는 시작 배열을 그대로 보낸다 — 순서 바꿈이 명령이 되지 않게.
      return kind === 'closed_many' && sameValue(kind, value, start)
        ? start
        : value
    }
    const changed = item.rules
      .filter((rule) => rule.editable)
      .map((rule) => rule.field)
      .filter(
        (field) =>
          !sameValue(
            ruleOf(item, field)?.valueKind ?? 'unknown',
            valueOf(field),
            seed.start[item.path]?.[field],
          ),
      )
    if (changed.length === 0) return []
    const sentFields = [
      ...new Set([...changed, ...Object.keys(seed.pending[item.path] ?? {})]),
    ].filter((field) => ruleOf(item, field)?.editable)
    const fields = Object.fromEntries(
      sentFields.map((field) => [field, valueOf(field)]),
    )
    const isRevert = sentFields.every((field) =>
      sameValue(
        ruleOf(item, field)?.valueKind ?? 'unknown',
        fields[field],
        seed.active[item.path]?.[field],
      ),
    )
    return [{ path: item.path, fields, changed, isRevert }]
  })
}

export const FORM_MESSAGES = {
  englishOnly: '원천 사실은 영어로 적어 주세요',
  emptyText: '빈 값은 넣을 수 없습니다',
  duplicate: '같은 값을 두 번 고를 수 없습니다',
  reasonTooLong: `사유는 ${REASON_MAX_LENGTH.toLocaleString()}자까지 입력할 수 있습니다`,
}

function countMessage(rule: IndexedFieldRule) {
  if (rule.maxItems !== null && rule.minItems !== null) {
    return `${rule.minItems}~${rule.maxItems}개여야 합니다`
  }
  if (rule.minItems !== null) return `${rule.minItems}개 이상이어야 합니다`
  return `${rule.maxItems}개 이하여야 합니다`
}

/** 목록 밖 값 — 손댄 닫힌 칸에 남아 있으면 저장할 수 없다. */
function outsideValues(rule: IndexedFieldRule, value: unknown) {
  const allowed = new Set(rule.allowedValues.map((option) => option.value))
  const values = Array.isArray(value)
    ? value
    : value == null || value === ''
      ? []
      : [value]
  return values.filter((item) => !allowed.has(String(item)))
}

/** 보낼 칸 하나의 검사 — 사유 문장, 통과면 null. */
export function fieldProblem(
  rule: IndexedFieldRule,
  value: unknown,
  isChanged: boolean,
): string | null {
  if (containsHangul(value)) return FORM_MESSAGES.englishOnly
  const kind = rule.valueKind
  if (kind === 'text' && typeof value === 'string' && value.trim() === '') {
    return rule.allowEmpty ? null : FORM_MESSAGES.emptyText
  }
  if (kind === 'closed_many' && Array.isArray(value)) {
    if (new Set(value).size !== value.length) return FORM_MESSAGES.duplicate
  }
  if ((kind === 'closed_one' || kind === 'closed_many') && isChanged) {
    const outside = outsideValues(rule, value)
    if (outside.length > 0) {
      return `목록 밖 값 ${outside.join(', ')}를 빼야 저장할 수 있습니다`
    }
  }
  if (
    (kind === 'text_list' || kind === 'closed_many') &&
    Array.isArray(value)
  ) {
    const tooFew = rule.minItems !== null && value.length < rule.minItems
    const tooMany = rule.maxItems !== null && value.length > rule.maxItems
    if (tooFew || tooMany) return countMessage(rule)
  }
  return null
}

/** 오류 칸 열쇠 — `{항목 경로}|{칸}`. */
export function errorKeyOf(path: string, field: string) {
  return `${path}|${field}`
}

/** 보낼 항목 전부의 검사 — 칸 열쇠 → 사유. */
export function validateDirty(
  items: readonly FormItem[],
  dirty: readonly DirtyItem[],
): Record<string, string> {
  const errors: Record<string, string> = {}
  for (const entry of dirty) {
    const item = items.find((candidate) => candidate.path === entry.path)
    if (!item) continue
    for (const [field, value] of Object.entries(entry.fields)) {
      const rule = ruleOf(item, field)
      if (!rule) continue
      const problem = fieldProblem(rule, value, entry.changed.includes(field))
      if (problem) errors[errorKeyOf(entry.path, field)] = problem
    }
  }
  return errors
}

export function reasonProblem(reason: string) {
  return reason.trim().length > REASON_MAX_LENGTH
    ? FORM_MESSAGES.reasonTooLong
    : null
}

/** 고치기 요청 — 항목마다 경로·지문(루트는 없음)·보낼 칸, 사유는 비면 싣지 않는다. */
export function buildCorrectionRequest(
  block: string,
  fact: Fact,
  dirty: readonly DirtyItem[],
  reason: string,
): FactCorrectionRequest {
  const trimmed = reason.trim()
  return {
    fact: {
      episode: fact.episode,
      block,
      foldKey: fact.foldKey,
      ordinal: fact.ordinal,
    },
    items: dirty.map((item) =>
      item.path === ROOT_PATH
        ? { path: item.path, fields: item.fields }
        : {
            path: item.path,
            digest: fact.itemDigests[item.path],
            fields: item.fields,
          },
    ),
    ...(trimmed.length > 0 ? { reason: trimmed } : {}),
  }
}
