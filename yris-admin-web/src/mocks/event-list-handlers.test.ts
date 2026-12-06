import { beforeEach, describe, expect, it } from 'vitest'
import { eventListSchema } from '@/schemas/event-list'
import { resetEventListMocks } from './event-list-handlers'
import { resetMainBannerMocks } from './main-banner-handlers'

/**
 * 이벤트 목록 목 계약 (#179 레포 사이 계약 admin-api).
 *
 * 응답이 스키마를 통과하고, PUT이 배열 순서대로 1부터 매기며, 계약의 400 네 가지(중복 · 없는 배너 · 사진 배너
 * 아님 · 100개 초과)와 배너 삭제 CASCADE를 흉내 내는지 본다.
 */

const BASE = 'http://localhost:3000/v1'

beforeEach(() => {
  resetMainBannerMocks()
  resetEventListMocks()
})

async function get() {
  const response = await fetch(`${BASE}/event-list`)
  return eventListSchema.parse(await response.json())
}

function put(body: unknown) {
  return fetch(`${BASE}/event-list`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
}

describe('이벤트 목록 목', () => {
  it('처음 목록은 position 오름차순 세 줄이다', async () => {
    expect(await get()).toEqual([
      { bannerId: 2, position: 1, isNew: true },
      { bannerId: 5, position: 2, isNew: false },
      { bannerId: 6, position: 3, isNew: false },
    ])
  })

  it('PUT은 배열 순서대로 1부터 매겨 목록을 통째 바꾸고, 조회와 같은 모양을 돌려준다', async () => {
    const response = await put({
      items: [
        { bannerId: 3, isNew: true },
        { bannerId: 2, isNew: false },
      ],
    })
    const expected = [
      { bannerId: 3, position: 1, isNew: true },
      { bannerId: 2, position: 2, isNew: false },
    ]
    expect(response.status).toBe(200)
    expect(eventListSchema.parse(await response.json())).toEqual(expected)
    expect(await get()).toEqual(expected)

    expect((await put({ items: [] })).status).toBe(200)
    expect(await get()).toEqual([])
  })

  it.each([
    [
      'bannerId 중복',
      [
        { bannerId: 2, isNew: false },
        { bannerId: 2, isNew: true },
      ],
      // 두 번째 자리다.
      'items[1].bannerId',
    ],
    [
      '없는 배너',
      [
        { bannerId: 2, isNew: false },
        { bannerId: 999, isNew: false },
      ],
      'items[1].bannerId',
    ],
    [
      '사진 배너가 아닌 배너(1위 방)',
      [{ bannerId: 1, isNew: false }],
      'items[0].bannerId',
    ],
    ['isNew 빠짐', [{ bannerId: 2 }], 'items[0].isNew'],
    [
      '100개 초과',
      Array.from({ length: 101 }, () => ({ bannerId: 2, isNew: false })),
      'items',
    ],
  ])(
    '%s면 400 invalid-request이고 field가 그 자리를 가리키며, 목록은 그대로다',
    async (_, items, field) => {
      const response = await put({ items })

      expect(response.status).toBe(400)
      expect(await response.json()).toMatchObject({
        type: 'invalid-request',
        field,
      })
      expect(await get()).toHaveLength(3)
    },
  )

  it('items가 없으면 400이고 field는 items다', async () => {
    const response = await put({})

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({
      type: 'invalid-request',
      field: 'items',
    })
  })

  it('배너를 지우면 그 카드가 빠진다(CASCADE) — 남은 카드의 순서는 그대로다', async () => {
    await fetch(`${BASE}/main-banners/5`, { method: 'DELETE' })

    expect(await get()).toEqual([
      { bannerId: 2, position: 1, isNew: true },
      { bannerId: 6, position: 3, isNew: false },
    ])
  })
})
