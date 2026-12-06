import { beforeEach, describe, expect, it } from 'vitest'
import {
  revealActivityPageSchema,
  revealGroupSchema,
  revealPageSchema,
  revealResultSchema,
  type RevealGroup,
  type RevealPage,
} from '@/schemas/name-reveals'
import {
  addMockRevealRow,
  changeMockRevealRow,
  encodeGroupRef,
  removeMockRevealRow,
  resetRevealMocks,
} from './reveal-handlers'
import { createMockSession, setMockSession } from './session-state'

/**
 * 공개 회차 목이 서버 검사 순서·응답 모양을 따르는지 지킨다 — 목이 서버보다 너그러우면 화면
 * 검증이 실서버에서 처음 깨진다.
 */

const BASE = 'http://localhost/v1/anime/12/name-reveals'
const ZORO = encodeGroupRef('character:zoro')
const NAMI = encodeGroupRef('character:nami')
const USOPP = encodeGroupRef('character:usopp')

async function page(query = ''): Promise<RevealPage> {
  const response = await fetch(`${BASE}${query}`)
  return revealPageSchema.parse(await response.json())
}

async function group(groupRef: string): Promise<RevealGroup> {
  const response = await fetch(`${BASE}/${groupRef}`)
  return revealGroupSchema.parse(await response.json())
}

function send(method: string, path: string, body: unknown) {
  return fetch(`${BASE}/${path}`, {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
}

/** 상세를 읽어 줄 전부를 싣고, 고른 줄만 새 값으로 바꾸는 저장 본문. */
async function saveBody(
  groupRef: string,
  changes: Record<string, number | null>,
  reason = '자막 확인',
) {
  const detail = await group(groupRef)
  return {
    reason,
    rows: detail.rows.map((row) => ({
      nameKey: row.nameKey,
      seenRevealStart: row.revealStart,
      seenBasis: row.basis,
      change: row.nameKey in changes,
      revealStart:
        row.nameKey in changes ? changes[row.nameKey] : row.revealStart,
    })),
  }
}

beforeEach(() => {
  resetRevealMocks()
  setMockSession(createMockSession('admin-example'))
})

describe('GET name-reveals', () => {
  it('가린 곳 많은 순 → 첫 등장보다 늦음 → 가나다순으로 20개씩 주고 종류별 수를 함께 준다', async () => {
    const first = await page()
    const second = await page('?page=2')

    expect(first.page.items).toHaveLength(20)
    expect(first.page.totalCount).toBe(26)
    expect(second.page.items).toHaveLength(6)
    expect(
      first.page.items.slice(0, 3).map((item) => item.nameKo),
    ).toStrictEqual(['롤로노아 조로', '코비', '나미'])
    expect(first.kindCounts).toStrictEqual({ person: 26, abilityBattle: 3 })
  })

  it('값이 다른 묶음의 대표값은 상세 첫 줄의 값이고 표기 수는 한국어 표기를 함께 센다', async () => {
    const zoro = (await page()).page.items[0]

    expect(zoro).toMatchObject({
      revealStart: 3,
      revealUniform: false,
      surfaceCount: 4,
      maskedCount: 12,
      laterThanFirst: true,
    })
  })

  it('검색어는 표기·한국어 표기 어디든 대소문자 없이 맞으면 남기고 종류별 수도 그 검색을 따른다', async () => {
    const body = await page('?q=ZORO')

    expect(body.page.items.map((item) => item.groupKey)).toStrictEqual([
      'character:zoro',
    ])
    expect(body.kindCounts).toStrictEqual({ person: 1, abilityBattle: 1 })
  })

  it('범위 밖 쪽은 빈 목록에 전체 수를 준다', async () => {
    const body = await page('?page=9')

    expect(body.page.items).toStrictEqual([])
    expect(body.page.totalCount).toBe(26)
  })

  it.each([['kind=x'], ['page=0'], [`q=${'가'.repeat(101)}`]])(
    '형식이 틀린 조회 %s는 400 invalid-query다',
    async (query) => {
      const response = await fetch(`${BASE}?${query}`)

      expect(response.status).toBe(400)
      expect(await response.json()).toMatchObject({ type: 'invalid-query' })
    },
  )

  it('고정물 밖 작품은 200 빈 쪽이다', async () => {
    const response = await fetch('http://localhost/v1/anime/77/name-reveals')
    const body = revealPageSchema.parse(await response.json())

    expect(body.page.totalCount).toBe(0)
    expect(body.kindCounts).toStrictEqual({ person: 0, abilityBattle: 0 })
  })
})

describe('GET name-reveals/{groupRef}', () => {
  it('줄을 역할 순으로 주고 묶음 키에 / 공백이 든 참조도 왕복한다', async () => {
    const luffy = await group(
      encodeGroupRef('character:monkey d. luffy/captain'),
    )
    const zoro = await group(ZORO)

    expect(luffy.nameKo).toBe('몽키 D. 루피')
    expect(zoro.rows.map((row) => row.role)).toStrictEqual([
      'registry',
      'roster',
      'alias',
    ])
    expect(zoro.lastBoundary).toBe(12)
  })

  it('풀 수 없는 참조는 400 invalid-query, 없는 묶음은 404 not-found다', async () => {
    const broken = await fetch(`${BASE}/%25%25`)
    const missing = await fetch(`${BASE}/${encodeGroupRef('character:x')}`)

    expect(broken.status).toBe(400)
    expect(missing.status).toBe(404)
  })
})

describe('POST preview', () => {
  it('앞당김 구간과 상태별 뷰 수를 주고 아무것도 쓰지 않는다', async () => {
    const body = await saveBody(NAMI, { 'registry:nami': 3, 'roster:나미': 3 })
    const response = await send('POST', `${NAMI}/preview`, { rows: body.rows })
    const result = revealResultSchema.parse(await response.json())

    expect(result.rows[0]).toStrictEqual({
      nameKey: 'registry:nami',
      before: 5,
      after: 3,
      direction: 'unmask',
      rangeFrom: 3,
      rangeTo: 4,
    })
    expect(result.views).toMatchObject({
      total: 12,
      adminEdited: 0,
      mask: 0,
      unmask: 12,
    })
    expect((await group(NAMI)).rows[0].revealStart).toBe(5)
  })
})

describe('POST preview 충돌', () => {
  it('읽은 뒤 다른 저장이 끼면 미리보기도 409 reveal-conflict에 지금 줄을 싣는다', async () => {
    const body = await saveBody(NAMI, { 'registry:nami': 3, 'roster:나미': 3 })
    changeMockRevealRow('character:nami', 'roster:나미', {
      revealStart: 4,
      basis: 'manual',
      pinned: true,
    })
    const response = await send('POST', `${NAMI}/preview`, { rows: body.rows })
    const problem = (await response.json()) as { type: string; rows: unknown }

    expect(response.status).toBe(409)
    expect(problem.type).toBe('reveal-conflict')
    expect(revealGroupSchema.shape.rows.parse(problem.rows)[1]).toMatchObject({
      nameKey: 'roster:나미',
      revealStart: 4,
    })
  })
})

describe('PUT name-reveals/{groupRef}', () => {
  it('바뀐 줄만 고정하고 변경 번호와 활동 기록을 남긴다', async () => {
    const body = await saveBody(NAMI, { 'registry:nami': 3 })
    const response = await send('PUT', NAMI, body)
    const result = revealResultSchema.parse(await response.json())
    const after = await group(NAMI)
    const activity = revealActivityPageSchema.parse(
      await (
        await fetch('http://localhost/v1/anime/12/activities/reveals')
      ).json(),
    )

    expect(result.changeIds).toHaveLength(1)
    expect(after.rows[0]).toMatchObject({
      revealStart: 3,
      basis: 'manual',
      pinned: true,
      lastHumanActor: 'admin-example',
    })
    expect(after.rows[1]).toMatchObject({ revealStart: 5, pinned: false })
    expect(activity.page.items[0]).toMatchObject({
      changeKind: 'save',
      before: 5,
      after: 3,
      actor: 'admin-example',
      reason: '자막 확인',
    })
  })

  it.each([
    ['사유 없음', { reason: '  ' }],
    ['사유 1,001자', { reason: '가'.repeat(1001) }],
    ['줄 없음', { rows: [] }],
  ])(
    '본문 형식이 틀리면 — %s — 400 invalid-request이고 쓰지 않는다',
    async (_, patch) => {
      const body = {
        ...(await saveBody(NAMI, { 'registry:nami': 3 })),
        ...patch,
      }
      const response = await send('PUT', NAMI, body)

      expect(response.status).toBe(400)
      expect(await response.json()).toMatchObject({ type: 'invalid-request' })
      expect((await group(NAMI)).rows[0].revealStart).toBe(5)
    },
  )

  it('바뀌는 줄이 없거나 회차가 0이면 400 invalid-request다', async () => {
    const noChange = await saveBody(NAMI, {})
    const zero = await saveBody(NAMI, { 'registry:nami': 0 })

    expect((await send('PUT', NAMI, noChange)).status).toBe(400)
    expect((await send('PUT', NAMI, zero)).status).toBe(400)
  })

  it('읽은 뒤 다른 어드민이 바꾸면 409 reveal-conflict에 지금 줄을 싣고 쓰지 않는다', async () => {
    const body = await saveBody(ZORO, { 'registry:zoro': 1 })
    changeMockRevealRow('character:zoro', 'alias:해적 사냥꾼', {
      revealStart: 4,
      basis: 'manual',
      pinned: true,
    })
    const response = await send('PUT', ZORO, body)
    const problem = (await response.json()) as { type: string; rows: unknown }

    expect(response.status).toBe(409)
    expect(problem.type).toBe('reveal-conflict')
    expect(revealGroupSchema.shape.rows.parse(problem.rows)[2]).toMatchObject({
      nameKey: 'alias:해적 사냥꾼',
      revealStart: 4,
    })
    expect((await group(ZORO)).rows[0].revealStart).toBe(3)
  })

  it('줄 집합이 달라져도 409 reveal-conflict다', async () => {
    const body = await saveBody(NAMI, { 'registry:nami': 3 })
    addMockRevealRow('character:nami', {
      ...(await group(NAMI)).rows[1],
      nameKey: 'alias:고양이 도둑',
      role: 'alias',
      surfaces: ['고양이 도둑'],
    })

    expect((await send('PUT', NAMI, body)).status).toBe(409)
  })

  it('바꾸려던 줄이 지워졌으면 고칠 수 없는 이름이 아니라 409 reveal-conflict다', async () => {
    const body = await saveBody(NAMI, { 'roster:나미': 3 })
    removeMockRevealRow('character:nami', 'roster:나미')
    const response = await send('PUT', NAMI, body)
    const problem = (await response.json()) as { type: string; rows: unknown }

    expect(response.status).toBe(409)
    expect(revealGroupSchema.shape.rows.parse(problem.rows)).toHaveLength(1)
  })

  it('묶음 안의 대상 아닌 줄을 바꾸려 하면 충돌보다 먼저 400 reveal-not-editable이다', async () => {
    const body = await saveBody(NAMI, { 'registry:nami': 3 })
    body.rows.push({
      nameKey: 'clue:나미의 해도',
      seenRevealStart: null,
      seenBasis: null,
      change: true,
      revealStart: 1,
    })
    const response = await send('PUT', NAMI, body)

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ type: 'reveal-not-editable' })
  })

  it('상세는 대상 줄만 싣고 줄마다 종류를 준다', async () => {
    const nami = await group(NAMI)

    expect(nami.rows.map((row) => [row.nameKey, row.kind])).toStrictEqual([
      ['registry:nami', 'person'],
      ['roster:나미', 'person'],
    ])
  })

  it('없는 묶음은 404 not-found다', async () => {
    const response = await send('PUT', encodeGroupRef('character:x'), {
      reason: '확인',
      rows: [
        {
          nameKey: 'registry:x',
          seenRevealStart: null,
          seenBasis: null,
          change: true,
          revealStart: 1,
        },
      ],
    })

    expect(response.status).toBe(404)
  })
})

describe('POST revert', () => {
  it('고정 줄의 근거를 비우고 값은 그대로 두며 뷰 수는 0이다', async () => {
    const detail = await group(USOPP)
    const response = await send('POST', `${USOPP}/revert`, {
      reason: '자동값이 맞음',
      rows: detail.rows.map((row) => ({
        nameKey: row.nameKey,
        seenRevealStart: row.revealStart,
        seenBasis: row.basis,
        revert: row.pinned,
      })),
    })
    const result = revealResultSchema.parse(await response.json())
    const after = await group(USOPP)

    expect(result.views.total).toBe(0)
    expect(result.changeIds).toHaveLength(2)
    expect(
      after.rows.map((row) => [row.revealStart, row.basis, row.pinned]),
    ).toStrictEqual([
      [9, null, false],
      [9, null, false],
    ])
  })

  it('고정이 아닌 줄을 되돌리면 409 reveal-not-pinned다', async () => {
    const detail = await group(NAMI)
    const response = await send('POST', `${NAMI}/revert`, {
      reason: '확인',
      rows: detail.rows.map((row) => ({
        nameKey: row.nameKey,
        seenRevealStart: row.revealStart,
        seenBasis: row.basis,
        revert: true,
      })),
    })

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({ type: 'reveal-not-pinned' })
  })
})

describe('GET activities/reveals', () => {
  it('시각 내림으로 20개씩 주고 다른 작품은 빈 쪽이다', async () => {
    const first = revealActivityPageSchema.parse(
      await (
        await fetch('http://localhost/v1/anime/12/activities/reveals?page=1')
      ).json(),
    )
    const other = revealActivityPageSchema.parse(
      await (
        await fetch('http://localhost/v1/anime/21/activities/reveals')
      ).json(),
    )

    expect(first.page.items).toHaveLength(20)
    expect(first.page.totalCount).toBe(23)
    expect(first.page.items[0].changeId).toBe(23)
    expect(other.page.totalCount).toBe(0)
  })

  it('쪽이 양의 정수가 아니면 400 invalid-request다', async () => {
    const response = await fetch(
      'http://localhost/v1/anime/12/activities/reveals?page=0',
    )

    expect(response.status).toBe(400)
  })
})
