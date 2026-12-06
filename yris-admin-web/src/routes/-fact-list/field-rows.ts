import type {
  EntityNames,
  FactFieldRule,
  FactFieldRules,
} from '@/schemas/fact-list'

/** 규칙에 응답 안 순서를 붙인 것 — 응답이 블록·정렬 순이라 그 순서가 곧 표시 순서다. */
export type IndexedFieldRule = FactFieldRule & { order: number }
export type FieldRuleIndex = Map<string, IndexedFieldRule>

export function ruleKeyOf(block: string, itemPath: string, field: string) {
  return `${block}|${itemPath}|${field}`
}

export function indexFieldRules(rules: FactFieldRules | undefined) {
  const index: FieldRuleIndex = new Map()
  let order = 0
  for (const block of rules?.blocks ?? []) {
    for (const rule of block.fields) {
      index.set(ruleKeyOf(block.blockType, rule.itemPath, rule.field), {
        ...rule,
        order,
      })
      order += 1
    }
  }
  return index
}

/** 실제 경로에서 숫자 마디를 뺀 규칙 경로 — `characters.0.relations.2` → `characters.relations`. */
export function schemaPathOf(path: string) {
  return path
    .split('.')
    .filter((segment) => segment !== '' && !/^\d+$/.test(segment))
    .join('.')
}

export function joinPath(parent: string, key: string | number) {
  return parent === '' ? String(key) : `${parent}.${key}`
}

export type FieldRow =
  | {
      kind: 'field'
      label: string
      value: string
      path: string
      /** 코드가 채우는 값 — 고칠 수 없어 흐리게 그린다. */
      isMuted: boolean
    }
  | { kind: 'items'; label: string; path: string; items: FieldItem[] }

export interface FieldItem {
  path: string
  title: string
  cells: FieldRow[]
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function asJson(value: unknown) {
  return typeof value === 'string' ? value : (JSON.stringify(value) ?? '')
}

/** 참조 값 한 개 — 등록 이름 `영어 (한국어)`, 없으면 이름 없음 표시. */
export function describeEntity(id: unknown, entityNames: EntityNames) {
  if (typeof id !== 'string') return asJson(id)
  const name = entityNames[id]
  if (!name) return `이름 없음 · ${id}`
  return name.ko ? `${name.en} (${name.ko})` : name.en
}

function describeClosed(value: unknown, rule: FactFieldRule) {
  const allowed = rule.allowedValues.find((option) => option.value === value)
  if (!allowed) return `${asJson(value)} (목록 밖)`
  return allowed.labelKo
    ? `${allowed.value} (${allowed.labelKo})`
    : allowed.value
}

/** 값 종류별 표시 — 모르는 종류는 JSON 그대로. */
export function describeFieldValue(
  value: unknown,
  rule: FactFieldRule | undefined,
  entityNames: EntityNames,
) {
  switch (rule?.valueKind) {
    case 'text':
      return value === '' ? '(비어 있음)' : asJson(value)
    case 'text_list':
      if (!Array.isArray(value)) return asJson(value)
      return value.length === 0 ? '(비어 있음)' : value.map(asJson).join(', ')
    case 'closed_one':
      return describeClosed(value, rule)
    case 'closed_many':
      if (!Array.isArray(value)) return asJson(value)
      return value.map((item) => describeClosed(item, rule)).join(', ')
    case 'flag':
      return value === true ? '예' : value === false ? '아니오' : asJson(value)
    case 'ref':
      return Array.isArray(value)
        ? value.map((id) => describeEntity(id, entityNames)).join(', ')
        : describeEntity(value, entityNames)
    default:
      return asJson(value)
  }
}

interface WalkContext {
  block: string
  index: FieldRuleIndex
  entityNames: EntityNames
}

interface OrderedRow {
  row: FieldRow
  /** 규칙이 없는 칸은 null — 규칙 있는 칸 뒤에 이름순으로 선다. */
  order: number | null
  name: string
}

/**
 * 항목 제목 — 주제 칸의 값 → 첫 참조 칸의 등록 이름 → 「{배열 이름표} {번호}」.
 */
function itemTitleOf(
  element: unknown,
  schemaPath: string,
  fallback: string,
  context: WalkContext,
) {
  if (!isPlainObject(element)) return fallback
  const rules = Object.keys(element)
    .map((field) =>
      context.index.get(ruleKeyOf(context.block, schemaPath, field)),
    )
    .filter((rule) => rule !== undefined)
    .sort((a, b) => a.order - b.order)
  const topic = rules.find(
    (rule) => rule.topic && typeof element[rule.field] === 'string',
  )
  if (topic && element[topic.field] !== '') return String(element[topic.field])
  const ref = rules.find((rule) => rule.valueKind === 'ref')
  if (ref) {
    const id = element[ref.field]
    return describeEntity(Array.isArray(id) ? id[0] : id, context.entityNames)
  }
  return fallback
}

function walk(
  value: Record<string, unknown>,
  schemaPath: string,
  actualPath: string,
  context: WalkContext,
): OrderedRow[] {
  return Object.entries(value).flatMap(([field, fieldValue]): OrderedRow[] => {
    const rule = context.index.get(ruleKeyOf(context.block, schemaPath, field))
    const path = joinPath(actualPath, field)
    const childSchemaPath = joinPath(schemaPath, field)
    const label = rule?.labelKo ?? field
    const order = rule?.order ?? null

    const isItemArray =
      Array.isArray(fieldValue) &&
      (rule?.valueKind === 'item_array' ||
        (rule === undefined && fieldValue.some(isPlainObject)))
    if (isItemArray) {
      const items = (fieldValue as unknown[]).map((element, position) => {
        const itemPath = joinPath(path, position)
        return {
          path: itemPath,
          title: itemTitleOf(
            element,
            childSchemaPath,
            `${label} ${position + 1}`,
            context,
          ),
          cells: isPlainObject(element)
            ? sortRows(walk(element, childSchemaPath, itemPath, context))
            : [
                {
                  kind: 'field' as const,
                  label,
                  value: asJson(element),
                  path: itemPath,
                  isMuted: false,
                },
              ],
        }
      })
      return [
        { row: { kind: 'items', label, path, items }, order, name: field },
      ]
    }

    // 규칙 없는 중간 객체는 내려가 그 안의 칸을 같은 목록에 세운다(`columns.fact` 같은 자리).
    if (rule === undefined && isPlainObject(fieldValue)) {
      return walk(fieldValue, childSchemaPath, path, context)
    }

    return [
      {
        row: {
          kind: 'field',
          label,
          value: describeFieldValue(fieldValue, rule, context.entityNames),
          path,
          isMuted: rule?.valueKind === 'code_owned',
        },
        order,
        name: field,
      },
    ]
  })
}

function sortRows(rows: OrderedRow[]) {
  return [...rows]
    .sort((a, b) => {
      if (a.order !== null && b.order !== null) return a.order - b.order
      if (a.order !== null) return -1
      if (b.order !== null) return 1
      return a.name.localeCompare(b.name)
    })
    .map((entry) => entry.row)
}

/**
 * 사실 payload를 필드 목록으로 — 규칙 있는 칸(규칙 순) → 규칙 없는 칸(이름순, 이름표 = 키,
 * 값 = JSON). 항목 배열은 항목 하나를 한 줄로 펼친다. 규칙을 못 읽었으면 전부 원래 이름으로 선다.
 */
export function buildFieldRows(
  block: string,
  payload: Record<string, unknown>,
  index: FieldRuleIndex,
  entityNames: EntityNames,
): FieldRow[] {
  return sortRows(walk(payload, '', '', { block, index, entityNames }))
}

/** 항목 경로 → 항목 제목 — 대기 명령 단추 이름에 항목 제목을 넣는다. */
export function itemTitlesOf(
  rows: FieldRow[],
  titles = new Map<string, string>(),
) {
  for (const row of rows) {
    if (row.kind !== 'items') continue
    for (const item of row.items) {
      titles.set(item.path, item.title)
      itemTitlesOf(item.cells, titles)
    }
  }
  return titles
}
