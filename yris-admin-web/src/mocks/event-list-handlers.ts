import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type { EventListItem } from '@/schemas/event-list'
import { mockBannerKindOf } from './main-banner-handlers'

/**
 * 이벤트 목록 목 — #179 레포 사이 계약 admin-api(`GET`·`PUT /v1/event-list`)를 흉내 낸다.
 *
 * 배너는 메인 배너 목(`main-banner-handlers.ts`)의 것을 그대로 쓴다. 처음 목록은 엣지러너(게시 중·NEW 켬) ·
 * 프리렌(게시 중) · 스파이 패밀리(종료됨 — 게시 기간이 끝나도 카드는 남는다) 셋이다. 핼러윈(영어 문구만)·
 * 편성표(시작 예정)는 넣을 수 있는 채로 남고, 1위 방은 사진 배너가 아니라 넣을 수 없다.
 */

const MAX_ITEMS = 100

function initialItems(): EventListItem[] {
  return [
    { bannerId: 2, position: 1, isNew: true },
    { bannerId: 5, position: 2, isNew: false },
    { bannerId: 6, position: 3, isNew: false },
  ]
}

let items = initialItems()

export function resetEventListMocks() {
  items = initialItems()
}

/** 배너를 지우면 카드도 빠진다(DB CASCADE) — 목은 읽을 때 걸러 같은 결과를 낸다. 순서는 그대로다. */
function view(): EventListItem[] {
  return items
    .filter((item) => mockBannerKindOf(item.bannerId) !== undefined)
    .sort((a, b) => a.position - b.position)
}

interface Invalid {
  field: string
  detail: string
}

/** admin-api 400 형식 — 새 슬러그 없이 `invalid-request`, 어긋난 자리는 맨 위 `field`다. */
function invalid({ field, detail }: Invalid) {
  return HttpResponse.json(
    {
      type: 'invalid-request',
      title: 'invalid-request',
      status: 400,
      detail,
      field,
    },
    { status: 400 },
  )
}

/**
 * 계약의 400 네 가지와 모양 어긋남을 가른다. 맞으면 `null`. `field`는 admin-api와 같다 — 중복·없는 배너·
 * 사진 배너 아님은 `items[i].bannerId`(중복은 두 번째 자리), 100개 초과·items 없음은 `items`, isNew 빠짐은
 * `items[i].isNew`.
 */
function invalidOf(body: unknown): Invalid | null {
  const list = (body as { items?: unknown } | null)?.items
  if (!Array.isArray(list))
    return { field: 'items', detail: 'items is required' }
  if (list.length > MAX_ITEMS)
    return { field: 'items', detail: `items exceeds ${MAX_ITEMS}` }
  const seen = new Set<number>()
  for (const [i, entry] of (
    list as ({ bannerId?: unknown; isNew?: unknown } | null)[]
  ).entries()) {
    const at = (name: string, detail: string) => ({
      field: `items[${i}].${name}`,
      detail,
    })
    if (!Number.isInteger(entry?.bannerId))
      return at('bannerId', 'bannerId is required')
    if (typeof entry?.isNew !== 'boolean')
      return at('isNew', 'isNew is required')
    const id = entry.bannerId as number
    if (seen.has(id)) return at('bannerId', `bannerId ${id} is duplicated`)
    seen.add(id)
    const kind = mockBannerKindOf(id)
    if (kind === undefined) return at('bannerId', `banner ${id} not found`)
    if (kind !== 'IMAGE')
      return at('bannerId', `banner ${id} is not an image banner`)
  }
  return null
}

export const eventListHandlers: RequestHandler[] = [
  http.get('*/v1/event-list', () => HttpResponse.json(view())),

  http.put('*/v1/event-list', async ({ request }) => {
    const body: unknown = await request.json().catch(() => null)
    const failure = invalidOf(body)
    if (failure) return invalid(failure)
    const entries = (body as { items: { bannerId: number; isNew: boolean }[] })
      .items
    items = entries.map(({ bannerId, isNew }, index) => ({
      bannerId,
      position: index + 1,
      isNew,
    }))
    return HttpResponse.json(view())
  }),
]
