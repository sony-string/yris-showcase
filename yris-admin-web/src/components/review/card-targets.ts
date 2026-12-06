import { cardTargetSchema } from '@/schemas/review'
import type { CardTarget } from '@/schemas/review'
import { isCorrectionBlocked } from './correction-policy'
import { previewCardsOf } from './renderers/block-renderers'
import type { PreviewModel } from './renderers/model'
import { bodyOf, readViewPath } from './view-path'

/**
 * 보강이 넓히지 않는 칸 — 상세가 준 칸이면 그대로 둔다.
 * - `image`: 상세가 저장 키를 완성 주소로 바꿔 내려 준다. 화면 값 그대로 보내면 게시본에 주소가
 *   두 번 붙는다.
 * - `name`·`characterName`·`user`: 글로서리가 정본인 표기다. 사용자 웹은 관계선을 이름이 같은
 *   인물끼리 잇기 때문에(`characterName` = `name`) 한 뷰에서만 바꾸면 다른 인물의 선이 끊긴다.
 */
const NEVER_WIDENED_FIELDS = new Set(['image', 'name', 'characterName', 'user'])

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isPrimitive(value: unknown) {
  return value !== undefined && (value === null || typeof value !== 'object')
}

/** 본문 최상위에서 넓혀도 되는 값 — 문장·숫자 같은 원시 값만이다. */
function isScalar(value: unknown) {
  return typeof value === 'string' || typeof value === 'number'
}

/** 순서를 지키며 합친다 — 앞 목록의 순서가 먼저 서고 처음 보는 이름만 뒤에 붙는다. */
function mergeFields(...lists: string[][]) {
  return [...new Set(lists.flat())]
}

/**
 * 자리를 객체 자리로 맞춘다. 원시 값(문자열 등)을 가리키면 부모 자리 + 마지막 마디 한 칸으로
 * 바꾼다(빈 문자열 = 본문 최상위가 부모). 부모가 객체가 아니면(배열 원소 등) 그대로 둔다.
 */
function objectPathOf(
  body: unknown,
  viewPath: string,
): { viewPath: string; fields: string[] } {
  if (viewPath === '' || !isPrimitive(readViewPath(body, viewPath))) {
    return { viewPath, fields: [] }
  }
  const segments = viewPath.split('.')
  const field = segments.pop() ?? ''
  const parent = segments.join('.')
  return isPlainObject(readViewPath(body, parent))
    ? { viewPath: parent, fields: [field] }
    : { viewPath, fields: [] }
}

/**
 * 화면이 클릭 자리를 세우는 자리 — 카드(열 보드 포함)와 계약 값에서 온 리드·캡션. 리드는 문장이
 * 비면 그리지 않는다.
 */
function drawnPathsOf(model: PreviewModel) {
  return [
    ...previewCardsOf(model).map((card) => card.viewPath),
    model.lead?.text ? model.lead.viewPath : undefined,
    model.caption?.viewPath,
  ].filter((viewPath) => viewPath !== undefined)
}

/** 본문 최상위 자리에서 맨 앞에 세울 칸 — 리드·캡션 문장을 낸 키다. */
function topLevelHintsOf(model: PreviewModel) {
  return [model.lead, model.caption].flatMap((sentence) =>
    sentence?.viewPath === '' && sentence.field ? [sentence.field] : [],
  )
}

/**
 * 원소가 따로 행이나 카드로 서는 배열 칸인가 — 그 칸 아래 자리(`<칸>.<번호>…`)를 가리키는 행·그린
 * 카드가 하나라도 있으면 참이다(`summaryBase` → `summaryBase.0`, `relations` → `characters.0.relations.1`).
 */
function hasElementRows(elementPaths: string[], fieldPath: string) {
  const prefix = `${fieldPath}.`
  return elementPaths.some((path) => path.startsWith(prefix))
}

/**
 * 넓힐 칸을 세우는 순서 — 문자열 값 칸이 먼저, 그 밖(숫자·목록·객체)이 뒤다. 본문 최상위는 원시 값
 * 칸만 넓힌다.
 */
function widenedFieldsOf(value: Record<string, unknown>, isTopLevel: boolean) {
  const names = Object.keys(value).filter(
    (name) =>
      !NEVER_WIDENED_FIELDS.has(name) && (!isTopLevel || isScalar(value[name])),
  )
  return [
    ...names.filter((name) => typeof value[name] === 'string'),
    ...names.filter((name) => typeof value[name] !== 'string'),
  ]
}

/**
 * 카드 지목 행 보강 — 화면이 그린 모든 카드를 값 교정 대상으로 연다.
 *
 * 파이프라인은 일부 블록·일부 칸에만 지목 행을 준다(타임라인·시즌 요약은 0건). 서버는 교정의
 * 자리·칸을 형식만 보고 소화기도 칸을 가리지 않으므로, 화면이 다음처럼 행을 채운다.
 * - 그린 카드에 행이 없으면 그 자리로 새 행을 세운다 — 근원 축이 없어 「이 뷰만 고치기」만 열린다.
 * - 고칠 칸은 그 자리 객체의 키로 넓힌다 — 받은 칸 → 리드·캡션 문장 키 → 문자열 값 칸 → 그 밖
 *   순서다. 문자열이 아닌 값은 폼이 JSON 원문으로 편집해 형태를 지킨다. 이미지·이름 칸은 넓히지
 *   않는다(`NEVER_WIDENED_FIELDS`).
 * - 본문 최상위 행은 리드·캡션 문장 키와 원시 값 칸만 연다. 원소가 따로 행·카드로 서는 배열 칸은
 *   깊이와 무관하게 받은 칸이어도 뺀다 — 배열을 통째로 고치면 카드 삭제의 보호 장치를 건너뛰고,
 *   같은 뷰의 원소 교정과 소화 순서가 정해져 있지 않아 한쪽 교정이 사라진다.
 * - 원시 값을 가리키는 행은 부모 자리 + 그 칸 하나로 바꾼다(이 뷰만 고치기 전용).
 *
 * 삽입곡 블록은 정본이 곡 저장 탭이라(서버도 값 교정을 거절한다) 받은 행을 그대로 돌려준다.
 */
export function withFallbackCardTargets(
  cardTargets: CardTarget[],
  payload: unknown,
  model: PreviewModel,
): CardTarget[] {
  if (isCorrectionBlocked(model.slug)) return cardTargets

  const body = bodyOf(payload)
  const rows = new Map<string, CardTarget>()
  function put(row: CardTarget) {
    const existing = rows.get(row.viewPath)
    rows.set(
      row.viewPath,
      existing
        ? {
            ...existing,
            editableFields: mergeFields(
              existing.editableFields,
              row.editableFields,
            ),
          }
        : row,
    )
  }

  // 부모로 옮긴 행은 근원 축을 버린다 — 서버가 근원 방식에서 자리로 카드 대응을 다시 읽으므로
  // 옮긴 자리로는 짝이 맞지 않는다. 상세가 준 부모 행이 있으면 그 행의 축을 지키도록 뒤에 합친다.
  const moved: CardTarget[] = []
  for (const target of cardTargets) {
    const { viewPath, fields } = objectPathOf(body, target.viewPath)
    if (viewPath === target.viewPath) put(target)
    else
      moved.push(cardTargetSchema.parse({ viewPath, editableFields: fields }))
  }
  moved.forEach(put)
  for (const drawnPath of drawnPathsOf(model)) {
    const { viewPath, fields } = objectPathOf(body, drawnPath)
    if (!isPlainObject(readViewPath(body, viewPath))) continue
    put(cardTargetSchema.parse({ viewPath, editableFields: fields }))
  }

  const topLevelHints = topLevelHintsOf(model)
  const elementPaths = [...new Set([...rows.keys(), ...drawnPathsOf(model)])]
  return [...rows.values()].map((row) => {
    const value = readViewPath(body, row.viewPath)
    if (!isPlainObject(value)) return row
    const isTopLevel = row.viewPath === ''
    // 원소가 따로 행·카드로 서는 배열 칸은 받은 칸이어도 뺀다 — 깊이와 무관하다(관계선 목록·설명 조각·
    // 진영도 같다). 통째로 고치면 원소 행의 교정과 소화 순서가 엇갈리고, 카드 삭제의 보호 장치를
    // 건너뛰며, 관계선의 상대 이름까지 바꿀 수 있다. 원소 하나하나는 그 원소 행에서 고친다.
    const notCardArray = (field: string) =>
      !hasElementRows(
        elementPaths,
        isTopLevel ? field : `${row.viewPath}.${field}`,
      )
    const hints = isTopLevel
      ? topLevelHints.filter((field) => field in value)
      : []
    return {
      ...row,
      editableFields: mergeFields(
        row.editableFields,
        hints,
        widenedFieldsOf(value, isTopLevel),
      ).filter(notCardArray),
    }
  })
}
