import { beforeEach, describe, expect, it } from 'vitest'
import { resetReviewMocks } from './review-handlers'
import { createMockSession, setMockSession } from './session-state'

/**
 * 검수 목이 작품 개요 탭의 명령 조회를 가리지 않는지 지킨다.
 *
 * 두 화면이 `pending-commands` 한 경로를 공유하는데 검수 목이 목록에서 앞에 선다 — MSW는
 * 첫 일치를 쓰므로, 검수 목이 축 없는 요청까지 받으면 개요의 명령 카드가 조용히 다른 목을
 * 그린다. 그 어긋남은 화면을 열어 보기 전에는 드러나지 않아 여기서 잡는다.
 */
describe('검수 목과 개요 목의 경로 공유', () => {
  it('축(viewKey) 없는 명령 조회는 개요 목이 답한다', async () => {
    const response = await fetch(
      'http://localhost/v1/anime/23/pending-commands',
    )
    const body = (await response.json()) as {
      items: { targetLabel: string }[]
      hasActiveJob: boolean
    }

    // 개요 목만 아는 값이다 — 검수 목이 답했다면 이 라벨도 hasActiveJob도 나오지 않는다.
    expect(body.hasActiveJob).toBe(true)
    expect(body.items.map((item) => item.targetLabel)).toContain(
      '12화 · KO · 인물 관계도',
    )
  })

  it('축이 실린 조회는 검수 목이 그 뷰의 명령만 답한다', async () => {
    const viewKey = encodeURIComponent('12:12:ko:episode-summary')
    const response = await fetch(
      `http://localhost/v1/anime/12/pending-commands?viewKey=${viewKey}`,
    )
    const body = (await response.json()) as { items: unknown[] }

    expect(response.status).toBe(200)
    expect(Array.isArray(body.items)).toBe(true)
  })
})

describe('대표 판 지정의 계약 예외', () => {
  it('억제 중인 뷰는 판이 있어도 억제 사유로 거절된다', async () => {
    const response = await fetch(
      'http://localhost/v1/views/12%3A11%3Ako%3Aability-table/active-version',
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ version: 2 }),
      },
    )

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({
      type: 'version-select-conflict',
      reason: 'suppressed',
    })
  })
})

describe('수집 블록의 값 교정', () => {
  it('삽입곡 정리의 값 교정 적재는 서버처럼 400이다', async () => {
    const response = await fetch('http://localhost/v1/commands', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        commandType: 'delta_correct',
        targetKey: { viewKey: '12:12:ko:music-releases' },
        reason: '곡명 오기',
        correction: { viewPath: 'music.0', correctedFields: { title: 'x' } },
      }),
    })

    expect(response.status).toBe(400)
    expect(await response.json()).toMatchObject({ type: 'invalid-request' })
  })
})

describe('원어 뷰의 재번역', () => {
  it('원어(en) 뷰의 재번역 적재는 서버처럼 400이다', async () => {
    const response = await fetch('http://localhost/v1/commands', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        commandType: 'retranslate',
        targetKey: { viewKey: '12:12:en:episode-summary' },
        reason: '어투',
        instruction: '서술체로',
      }),
    })

    expect(response.status).toBe(400)
  })
})

describe('근원 방식의 값 교정', () => {
  beforeEach(() => {
    resetReviewMocks()
  })

  async function enqueue(viewKey: string, correction: Record<string, unknown>) {
    return fetch('http://localhost/v1/commands', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        commandType: 'delta_correct',
        targetKey: { viewKey },
        reason: '원문 오기',
        correction,
      }),
    })
  }

  it('번역(ko) 뷰의 원천 사실 고치기는 영어 값이면 적재되고 한글 값이면 서버처럼 400이다', async () => {
    const korean = await enqueue('12:12:ko:episode-summary', {
      mode: 'source',
      viewPath: 'summaryBase.1',
      correctedFields: { title: '되찾은 좌표' },
      sourceIndex: 0,
    })
    expect(korean.status).toBe(400)

    const english = await enqueue('12:12:ko:episode-summary', {
      mode: 'source',
      viewPath: 'summaryBase.1',
      correctedFields: { title: 'Recovered chart' },
      sourceIndex: 0,
    })
    expect(english.status).toBe(200)
  })

  it('근원 교정 명령은 같은 사실을 실은 원어 뷰의 미소화 명령에도 선다', async () => {
    await enqueue('12:12:ko:episode-summary', {
      mode: 'source',
      viewPath: 'summaryBase.1',
      correctedFields: { title: 'Recovered chart' },
      sourceIndex: 0,
    })

    const commands = await fetch(
      'http://localhost/v1/anime/12/pending-commands?viewKey=12:12:en:episode-summary',
    )
    const body = (await commands.json()) as {
      items: { targetLabel: string }[]
    }
    expect(body.items[0].targetLabel).toBe(
      '12화 · EN · episode-summary · episode-summary-summaryBase-1 · 원천 사실 고치기',
    )
  })

  it('합쳐진 카드의 원천 사실 고치기는 회차 사실 순번이 없거나 그 회차 몫 밖 필드면 서버처럼 400이다', async () => {
    const withoutIndex = await enqueue('12:12:en:episode-summary', {
      mode: 'source',
      viewPath: 'summaryBase.1',
      correctedFields: { description: 'Fixed' },
    })
    expect(withoutIndex.status).toBe(400)

    const outsideFact = await enqueue('12:12:en:episode-summary', {
      mode: 'source',
      viewPath: 'summaryBase.1',
      correctedFields: { title: 'Fixed' },
      sourceIndex: 1,
    })
    expect(outsideFact.status).toBe(400)
  })

  it('카드 삭제에 고칠 필드를 실으면 서버처럼 400이다', async () => {
    const response = await enqueue('12:12:en:episode-summary', {
      mode: 'remove',
      viewPath: 'summaryBase.2',
      correctedFields: { title: 'x' },
    })

    expect(response.status).toBe(400)
  })

  it('원천 사실 고치기는 카드의 고칠 필드 밖이면 서버처럼 400이다', async () => {
    const response = await enqueue('12:12:en:episode-summary', {
      mode: 'source',
      viewPath: 'summaryBase.1',
      correctedFields: { color: 'red' },
      sourceIndex: 0,
    })

    expect(response.status).toBe(400)
  })

  it('원어(en) 뷰의 카드 삭제는 적재되고 미소화 명령 라벨이 방식을 가른다', async () => {
    const response = await enqueue('12:12:en:episode-summary', {
      mode: 'remove',
      viewPath: 'summaryBase.1',
    })
    expect(response.status).toBe(200)

    const commands = await fetch(
      'http://localhost/v1/anime/12/pending-commands?viewKey=12:12:en:episode-summary',
    )
    const body = (await commands.json()) as {
      items: { targetLabel: string }[]
    }
    expect(body.items[0].targetLabel).toBe(
      '12화 · EN · episode-summary · episode-summary-summaryBase-1 · 카드 삭제',
    )
  })
})

describe('원천 사실 목록과 맞물린 블록 뷰 목', () => {
  beforeEach(() => {
    resetReviewMocks()
    setMockSession(createMockSession('admin-example'))
  })

  async function enqueueSource(
    viewKey: string,
    viewPath: string,
    title: string,
  ) {
    return fetch('http://localhost/v1/commands', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        commandType: 'delta_correct',
        targetKey: { viewKey },
        reason: '원문 오기',
        correction: { mode: 'source', viewPath, correctedFields: { title } },
      }),
    })
  }

  it('원천 사실 고치기 명령 행에 행위자와 가리키는 사실을 싣는다', async () => {
    await enqueueSource('12:12:ko:clue-board', 'clue.0', 'Basement key')

    const response = await fetch(
      'http://localhost/v1/anime/12/pending-commands?viewKey=12:12:ko:clue-board',
    )
    const body = (await response.json()) as { items: unknown[] }

    expect(body.items[0]).toStrictEqual({
      commandId: 'cmd-new-1',
      commandType: 'delta_correct',
      targetLabel:
        '12화 · EN · clue-board · clue-board-clue-0 · 원천 사실 고치기',
      createdAt: '2026-08-14T06:00:00Z',
      actorName: 'admin-example',
      sourceFact: {
        blockType: 'clue-board',
        foldKey: 'clue-board-clue-0',
        episodeOrdinal: 1,
        factPath: 'clue.0',
        itemDigest: null,
        action: 'correct',
        scope: 'item',
      },
      digestFailure: null,
    })
  })

  it('카드 출처가 지금 원천 사실과 다르면 서버처럼 404 fact-not-found다', async () => {
    const response = await enqueueSource(
      '12:12:ko:clue-board',
      'clue.1',
      'Torn map',
    )

    expect(response.status).toBe(404)
    expect(await response.json()).toMatchObject({ type: 'fact-not-found' })
  })

  it('같은 회차에 같은 키 사실이 둘이면 서버처럼 409 fact-ambiguous다', async () => {
    const response = await enqueueSource(
      '12:12:ko:clue-board',
      'clue.2',
      'Footprint',
    )

    expect(response.status).toBe(409)
    expect(await response.json()).toMatchObject({ type: 'fact-ambiguous' })
  })

  it('다시 만들어질 뷰는 목록 행과 상세에 그 표시와 시각을 싣는다', async () => {
    const list = await fetch(
      'http://localhost/v1/anime/12/views?lang=ko&boundary=11',
    )
    const listBody = (await list.json()) as {
      items: { blockType: string; rebuildPending: boolean }[]
    }
    const detail = await fetch(
      'http://localhost/v1/views/12%3A11%3Ako%3Aepisode-summary',
    )

    expect(
      listBody.items.find((item) => item.blockType === 'episode-summary')
        ?.rebuildPending,
    ).toBe(true)
    expect(await detail.json()).toMatchObject({
      rebuildPending: true,
      rebuildPendingAt: '2026-10-19T08:00:00Z',
    })
  })
})
