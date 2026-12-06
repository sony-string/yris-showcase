import { beforeEach, describe, expect, it } from 'vitest'
import { factPageSchema, type FactPage } from '@/schemas/fact-list'
import { countOpenSourceFactCommands, resetFactMocks } from './fact-handlers'
import { resetOverviewMocks } from './handlers'
import { createMockSession, setMockSession } from './session-state'

/**
 * 사실 목록 목이 서버 검사 순서·응답 모양을 따르는지 지킨다 — 목이 서버보다 너그러우면 화면
 * 검증이 실서버에서 처음 깨진다.
 */

const BASE = 'http://localhost/v1/anime/12/facts'
const EREN = 'character-graph-characters-1'

async function page(query = ''): Promise<FactPage> {
  const response = await fetch(`${BASE}${query}`)
  return factPageSchema.parse(await response.json())
}

async function post(path: string, body: unknown) {
  return fetch(`${BASE}/${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
}

async function erenFact(episode: number) {
  const body = await page(`?subject=${EREN}`)
  const found = body.subjects[0].facts.find((fact) => fact.episode === episode)
  if (!found) throw new Error(`no Eren fact for episode ${episode}`)
  return found
}

beforeEach(() => {
  resetFactMocks()
  resetOverviewMocks()
  setMockSession(createMockSession('admin-example'))
})

describe('GET facts', () => {
  it('위험 있는 대상을 먼저 30개씩 끊어 주고 마지막 쪽은 다음 커서가 없다', async () => {
    const first = await page()
    const second = await page(`?cursor=${first.nextCursor}`)

    expect(first.subjects).toHaveLength(30)
    expect(first.subjects.slice(0, 3).every((subject) => subject.hasRisk)).toBe(
      true,
    )
    expect(first.subjects[3].hasRisk).toBe(false)
    expect(second.nextCursor).toBe(null)
    expect(second.subjects.length).toBeGreaterThan(0)
  })

  it.each([
    ['episode=0'],
    ['episode=x'],
    ['block=%20'],
    ['risk=x'],
    ['size=51'],
    ['cursor=%%%'],
    [Array.from({ length: 51 }, (_, index) => `subject=k${index}`).join('&')],
  ])('형식이 틀린 조회 %s는 400 invalid-query다', async (query) => {
    const response = await fetch(`${BASE}?${query}`)

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ type: 'invalid-query' })
  })

  it('고정물 밖 작품은 200 빈 목록이다', async () => {
    const response = await fetch('http://localhost/v1/anime/999/facts')

    expect(factPageSchema.parse(await response.json())).toStrictEqual({
      subjects: [],
      entityNames: {},
      requiredBlockFacts: {},
      summary: {
        pendingSourceCommandCount: 0,
        failedSourceCommandCount: 0,
        readOnlyHiddenCount: 0,
      },
      nextCursor: null,
    })
  })

  it('수집 삽입곡 사실은 빼고 그 수를 알린다', async () => {
    const body = await page('?block=music-releases')

    expect(body.summary.readOnlyHiddenCount).toBe(2)
    expect(body.subjects.map((subject) => subject.facts.length)).toStrictEqual([
      1,
    ])
  })

  it('대상은 저장 키로도 대표 키로도 통째로 고른다', async () => {
    const byStoredKey = await page('?subject=episode-summary-summaryBase-1-alt')
    const byCanonicalKey = await page('?subject=episode-summary-summaryBase-1')

    expect(byStoredKey.subjects[0].foldKeys).toStrictEqual([
      'episode-summary-summaryBase-1',
      'episode-summary-summaryBase-1-alt',
    ])
    expect(byCanonicalKey.subjects).toStrictEqual(byStoredKey.subjects)
  })

  it('대기·소화 실패 수는 발주 검사가 세는 수와 같다', async () => {
    const body = await page()

    expect(body.summary.pendingSourceCommandCount).toBe(
      countOpenSourceFactCommands(12),
    )
    expect(body.summary.failedSourceCommandCount).toBe(1)
  })

  it('필수 블록의 회차별 활성 사실 수와 삭제 대기 수를 싣는다', async () => {
    const body = await page(
      `?subject=${EREN}&subject=character-graph-characters-2`,
    )

    expect(body.requiredBlockFacts['7:character-graph']).toStrictEqual({
      active: 1,
      pendingRemoval: 0,
    })
    expect(body.requiredBlockFacts['3:character-graph']).toStrictEqual({
      active: 2,
      pendingRemoval: 1,
    })
  })

  it('하한 규칙 배열의 마지막 원소는 지울 수 없는 항목으로 싣는다', async () => {
    const fact = await erenFact(7)

    expect(fact.nonRemovableItemPaths).toStrictEqual(['characters.0'])
    expect(
      fact.pendingCommands.map((command) => command.commandId),
    ).toStrictEqual(['fact-cmd-1', 'fact-cmd-2'])
  })
})

describe('POST facts/corrections', () => {
  async function correctRelations(
    fields: [Record<string, unknown>, Record<string, unknown>],
  ) {
    const fact = await erenFact(7)
    return post('corrections', {
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      items: [0, 1].map((index) => {
        const path = `characters.0.relations.${index}`
        return { path, digest: fact.itemDigests[path], fields: fields[index] }
      }),
    })
  }

  it('두 항목을 고치면 명령 두 건을 적재하고 겹친 남의 명령을 대신한다', async () => {
    const response = await correctRelations([
      { lineTag: 'Hostility' },
      { lineTag: 'Affinity' },
    ])
    const body = (await response.json()) as {
      commandIds: string[]
      replaced: { commandId: string; mine: boolean }[]
    }

    expect(response.status).toBe(200)
    expect(body.commandIds).toHaveLength(2)
    expect(body.replaced).toMatchObject([
      { commandId: 'fact-cmd-1', mine: false },
    ])
  })

  it('둘째 항목이 규칙을 어기면 아무것도 남기지 않는다', async () => {
    const response = await correctRelations([
      { lineTag: 'Hostility' },
      { lineTag: 'Furious' },
    ])

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ type: 'field-not-editable' })
    expect(countOpenSourceFactCommands(12)).toBe(4)
  })

  it('지금 값으로 되돌리면 적재 없이 겹친 대기 명령만 거둔다', async () => {
    const fact = await erenFact(7)
    const path = 'characters.0.relations.1'
    const response = await post('corrections', {
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      items: [
        {
          path,
          digest: fact.itemDigests[path],
          fields: { lineTag: 'Neutral' },
        },
      ],
    })

    expect(await response.json()).toMatchObject({
      commandIds: [],
      replaced: [{ commandId: 'fact-cmd-1' }],
    })
    expect(countOpenSourceFactCommands(12)).toBe(3)
  })

  it('지문이 지금 원소와 다르면 404 fact-not-found다', async () => {
    const response = await post('corrections', {
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      items: [
        {
          path: 'characters.0.relations.0',
          digest: '0'.repeat(64),
          fields: { lineTag: 'Hostility' },
        },
      ],
    })

    expect(response.status).toBe(404)
  })

  it('같은 회차에 같은 키 사실이 둘이면 409 fact-ambiguous다', async () => {
    const response = await post('corrections', {
      fact: {
        episode: 3,
        block: 'clue-board',
        foldKey: 'clue-board-clue-2',
        ordinal: 1,
      },
      items: [{ path: '', fields: { note: 'x' } }],
    })

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({ type: 'fact-ambiguous' })
  })

  it('한글 값은 400 invalid-request다', async () => {
    const fact = await erenFact(7)
    const response = await post('corrections', {
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      items: [
        {
          path: 'characters.0',
          digest: fact.itemDigests['characters.0'],
          fields: { description: '거인이 된다' },
        },
      ],
    })

    expect(await response.json()).toMatchObject({ type: 'invalid-request' })
  })

  it('참조 칸은 400 field-not-editable이다', async () => {
    const fact = await erenFact(7)
    const path = 'characters.0.relations.0'
    const response = await post('corrections', {
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      items: [
        {
          path,
          digest: fact.itemDigests[path],
          fields: { characterEntityId: 'x' },
        },
      ],
    })

    expect(await response.json()).toMatchObject({ type: 'field-not-editable' })
  })
})

describe('POST facts/removals', () => {
  it('하한 배열의 마지막 항목 삭제는 409 item-removal-below-bound다', async () => {
    const fact = await erenFact(7)
    const response = await post('removals', {
      unit: 'item',
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      itemPath: 'characters.0',
      itemDigest: fact.itemDigests['characters.0'],
      reason: '중복',
    })

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({
      type: 'item-removal-below-bound',
    })
  })

  it('수집 곡이 든 대상 전체 삭제는 400 field-not-editable이다', async () => {
    const response = await post('removals', {
      unit: 'subject',
      fact: {
        episode: 1,
        block: 'music-releases',
        foldKey: 'music-releases-music-0',
        ordinal: 1,
      },
      reason: '잘못 추출',
    })

    expect(await response.json()).toMatchObject({ type: 'field-not-editable' })
  })

  it('다시 맞붙은 교전 키 삭제와 사유 없는 삭제는 400 invalid-request다', async () => {
    const rematch = await post('removals', {
      unit: 'subject',
      fact: {
        episode: 8,
        block: 'battle-record',
        foldKey: 'battle-record-battle-0#2',
        ordinal: 1,
      },
      reason: '중복',
    })
    const noReason = await post('removals', {
      unit: 'fact',
      fact: { episode: 3, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      reason: '  ',
    })

    expect(rematch.status).toBe(400)
    expect(noReason.status).toBe(400)
  })

  it('회차 사실 삭제는 그 사실의 항목 고치기 대기를 대신한다', async () => {
    const response = await post('removals', {
      unit: 'fact',
      fact: { episode: 7, block: 'character-graph', foldKey: EREN, ordinal: 1 },
      reason: '잘못 추출',
    })

    expect(await response.json()).toMatchObject({
      replaced: [{ commandId: 'fact-cmd-2' }, { commandId: 'fact-cmd-1' }],
    })
    expect(countOpenSourceFactCommands(12)).toBe(3)
  })
})

describe('POST commands/:commandId/cancel', () => {
  it('사실 목록의 대기 명령은 사유를 받아 거둔다', async () => {
    const response = await fetch(
      'http://localhost/v1/commands/fact-cmd-1/cancel',
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ reason: '잘못 적재' }),
      },
    )

    expect(response.status).toBe(200)
    expect(countOpenSourceFactCommands(12)).toBe(3)
  })

  it('모르는 명령은 뒤의 목으로 넘긴다', async () => {
    const response = await fetch(
      'http://localhost/v1/commands/cmd-zzz/cancel',
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ reason: '잘못 적재' }),
      },
    )

    expect(await response.json()).toMatchObject({ type: 'command-consumed' })
  })
})

describe('GET facts/evidence·usage', () => {
  it('없는 사실의 근거는 404 fact-not-found, 쓰인 뷰는 빈 목록이다', async () => {
    const evidence = await fetch(
      `${BASE}/evidence?episode=99&block=clue-board&foldKey=x&ordinal=1`,
    )
    const usage = await fetch(
      `${BASE}/usage?episode=99&block=clue-board&foldKey=x`,
    )

    expect(evidence.status).toBe(404)
    expect(await usage.json()).toStrictEqual({ items: [], unknownViews: [] })
  })
})

describe('POST anime/:animeId/jobs — fact_apply', () => {
  async function launch(animeId: number, body: unknown) {
    return fetch(`http://localhost/v1/anime/${animeId}/jobs`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
    })
  }

  it('대기 원천 사실 명령이 있으면 접수하고 다음 발주는 활성 잡으로 막는다', async () => {
    const first = await launch(12, { jobType: 'fact_apply' })
    const second = await launch(12, { jobType: 'fact_apply' })
    const jobs = await fetch('http://localhost/v1/anime/12/jobs')

    expect(first.status).toBe(200)
    expect(await second.json()).toMatchObject({ type: 'active-job-exists' })
    const body = (await jobs.json()) as { items: unknown[] }
    expect(body.items[0]).toMatchObject({
      jobType: 'fact_apply',
      status: 'queued',
    })
  })

  it('대기 원천 사실 명령이 없으면 409 no-pending-fact-commands다', async () => {
    const response = await launch(41, { jobType: 'fact_apply' })

    expect(await response.json()).toMatchObject({
      type: 'no-pending-fact-commands',
    })
  })

  it('범위가 붙으면 400 invalid-request다', async () => {
    const response = await launch(12, {
      jobType: 'fact_apply',
      episodeRange: { start: 1, end: 2 },
    })

    expect(await response.json()).toMatchObject({ type: 'invalid-request' })
  })
})
