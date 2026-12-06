import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import {
  ENRICHMENT_ANIME_ID,
  resetEnrichmentMocks,
} from '@/mocks/enrichment-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 보강 후보 — 판정 적재·회수와 실패 갈래 (SPEC-FDH-143-web §4 케이스 14~27·37·40).
 *
 * 공용 목을 그대로 쓴다. 목이 쓰기로 자기 값을 실제로 고치므로 **재조회가 낙관적 업데이트를
 * 대신하는 구조**가 여기서 함께 검증된다 — 목이 값을 안 고치면 이 파일이 먼저 깨진다.
 */

const TAB_PATH = `/anime/${ENRICHMENT_ANIME_ID}/enrichments`
const LIST_URL = '*/v1/anime/:animeId/enrichment-candidates'
const DECISION_URL =
  '*/v1/anime/:animeId/enrichment-candidates/:candidateId/decisions'
const WITHDRAW_URL =
  '*/v1/anime/:animeId/enrichment-candidates/:candidateId/decision'

const FULL_CARD = '1화 · 능력 정리 후보'
const PROMOTE_PENDING_CARD = '2화 · 전투 기록 후보'
const CONSUMED_CARD = '3화 · 회차별 요약 후보'
const CONTRACT_REJECTED_CARD = '3화 · 인물 관계도 후보'
const UPSTREAM_CARD = '3화 · 시즌별 요약 후보'

async function card(name: string) {
  return within(await screen.findByRole('article', { name }))
}

const dialog = () => within(screen.getByRole('dialog'))

/** 목록 조회 횟수 — 「이 조작이 목록을 다시 읽었는가」의 유일한 증거다. */
function countListRequests() {
  let count = 0
  server.events.on('request:start', ({ request }) => {
    if (
      request.method === 'GET' &&
      request.url.includes('/enrichment-candidates')
    ) {
      count += 1
    }
  })
  return () => count
}

interface SeenRequest {
  method: string
  url: string
  body: Record<string, unknown>
}

/** 쓰기 요청의 본문을 그대로 모은다 — 응답은 기본 목이 낸다(통과). */
function captureWrites() {
  const seen: SeenRequest[] = []
  const record = async ({ request }: { request: Request }) => {
    const clone = request.clone()
    const text = await clone.text()
    seen.push({
      method: request.method,
      url: request.url,
      body: text === '' ? {} : (JSON.parse(text) as Record<string, unknown>),
    })
    return undefined
  }
  server.use(http.post(DECISION_URL, record), http.delete(WITHDRAW_URL, record))
  return seen
}

function failDecisionWith(status: number, type: string) {
  server.use(
    http.post(DECISION_URL, () =>
      HttpResponse.json(
        { type, title: type, status, detail: 'diagnostic' },
        { status },
      ),
    ),
  )
}

beforeEach(() => {
  resetEnrichmentMocks()
  server.events.removeAllListeners()
})

afterEach(() => {
  server.events.removeAllListeners()
})

describe('보강 후보 — 승격 적재', () => {
  it('사유를 비운 채 승격하면 요청에 사유가 실리지 않고 카드가 반영 대기로 선다 (케이스 14)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    await waitFor(() => expect(writes).toHaveLength(1))
    expect(writes[0].body).toStrictEqual({ decision: 'promote' })
    expect(
      (await card(FULL_CARD)).getByText('승격 요청함 · 반영 대기'),
    ).toBeInTheDocument()
  })

  it('사유를 적어 승격하면 같은 요청에 그 사유가 실린다 (케이스 15)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    await userEvent.type(
      dialog().getByRole('textbox', { name: /승격 사유/ }),
      '  오타 하나뿐이라 채택  ',
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    await waitFor(() => expect(writes).toHaveLength(1))
    // 앞뒤 공백을 걷어 보낸다 — 화면이 먼저 접어야 「공백만 넣고 반려」가 400을 왕복하지 않는다.
    expect(writes[0].body).toStrictEqual({
      decision: 'promote',
      reason: '오타 하나뿐이라 채택',
    })
  })
})

describe('보강 후보 — 반려 적재', () => {
  it('사유가 비었거나 공백뿐이면 제출이 막히고 요청이 나가지 않는다 (케이스 16)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '반려' }),
    )
    await userEvent.click(dialog().getByRole('button', { name: '반려 요청' }))

    expect(dialog().getByText('반려 사유를 입력하세요')).toBeInTheDocument()
    expect(writes).toHaveLength(0)

    await userEvent.type(
      dialog().getByRole('textbox', { name: /반려 사유/ }),
      '   ',
    )
    await userEvent.click(dialog().getByRole('button', { name: '반려 요청' }))

    expect(dialog().getByText('반려 사유를 입력하세요')).toBeInTheDocument()
    expect(writes).toHaveLength(0)
  })

  it('사유를 적어 반려하면 요청에 사유가 실리고 카드가 반영 대기로 선다 (케이스 17)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '반려' }),
    )
    await userEvent.type(
      dialog().getByRole('textbox', { name: /반려 사유/ }),
      '근거 줄이 본문과 어긋남',
    )
    await userEvent.click(dialog().getByRole('button', { name: '반려 요청' }))

    await waitFor(() => expect(writes).toHaveLength(1))
    expect(writes[0].body).toStrictEqual({
      decision: 'reject',
      reason: '근거 줄이 본문과 어긋남',
    })
    expect(
      (await card(FULL_CARD)).getByText('반려 요청함 · 반영 대기'),
    ).toBeInTheDocument()
  })

  it('사유 칸이 승격에서는 선택, 반려에서는 관문임이 화면에서 갈린다 (케이스 18)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    expect(
      dialog().getByRole('textbox', { name: /승격 사유 \(선택\)/ }),
    ).toBeInTheDocument()
    expect(
      dialog().getByText('사유는 선택 입력입니다 — 비워도 요청이 나갑니다'),
    ).toBeInTheDocument()

    await userEvent.click(dialog().getByRole('button', { name: '닫기' }))
    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '반려' }),
    )

    expect(
      dialog().getByRole('textbox', { name: /반려 사유 \(필수\)/ }),
    ).toBeInTheDocument()
    expect(
      dialog().getByText('사유를 적어야 반려 요청이 나갑니다'),
    ).toBeInTheDocument()
  })
})

describe('보강 후보 — 요청 본문의 경계', () => {
  it('쓰기 3종 어디에도 교정값·수리 지침·행위자 칸이 없다 (케이스 19·24)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))
    await waitFor(() => expect(writes).toHaveLength(1))

    const pending = await card(PROMOTE_PENDING_CARD)
    await userEvent.click(pending.getByRole('button', { name: '취소' }))
    await userEvent.click(dialog().getByRole('button', { name: '취소 요청' }))
    await waitFor(() => expect(writes).toHaveLength(2))

    const rejected = await card('1화 · 단서 정리 후보')
    await userEvent.click(rejected.getByRole('button', { name: '반려' }))
    await userEvent.type(
      dialog().getByRole('textbox', { name: /반려 사유/ }),
      '구조가 파손됨',
    )
    await userEvent.click(dialog().getByRole('button', { name: '반려 요청' }))
    await waitFor(() => expect(writes).toHaveLength(3))

    for (const write of writes) {
      const keys = Object.keys(write.body)
      expect(keys).not.toContain('correction')
      expect(keys).not.toContain('instruction')
      expect(keys).not.toContain('actor')
      expect(keys).not.toContain('actorName')
      const allowed =
        write.method === 'DELETE' ? ['reason'] : ['decision', 'reason']
      expect(keys.every((key) => allowed.includes(key))).toBe(true)
    }
  })
})

describe('보강 후보 — 판정 회수', () => {
  it('취소가 그 후보를 지목하고 성공하면 대기 후보로 돌아와 판정 버튼이 부활한다 (케이스 20)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    const pending = await card(PROMOTE_PENDING_CARD)
    expect(pending.getByRole('button', { name: '승격' })).toBeDisabled()
    await userEvent.click(pending.getByRole('button', { name: '취소' }))
    await userEvent.click(dialog().getByRole('button', { name: '취소 요청' }))

    await waitFor(() => expect(writes).toHaveLength(1))
    // 지목 축이 후보다 — 경로가 후보를 짚고 본문에 명령 번호가 없다(SD-6).
    expect(writes[0].url).toMatch(
      /\/enrichment-candidates\/e0000000-[0-9a-f-]+\/decision$/,
    )
    expect(writes[0].body).toStrictEqual({})

    const restored = await card(PROMOTE_PENDING_CARD)
    await waitFor(() =>
      expect(restored.getByRole('button', { name: '승격' })).toBeEnabled(),
    )
    expect(
      restored.queryByText('승격 요청함 · 반영 대기'),
    ).not.toBeInTheDocument()
    expect(
      restored.queryByRole('button', { name: '취소' }),
    ).not.toBeInTheDocument()
  })

  it('취소 사유는 적으면 실리고 생략해도 제출된다 (케이스 21)', async () => {
    const writes = captureWrites()
    await renderAppWithSession({ initialPath: TAB_PATH })

    const pending = await card(PROMOTE_PENDING_CARD)
    await userEvent.click(pending.getByRole('button', { name: '취소' }))
    await userEvent.type(
      dialog().getByRole('textbox', { name: /취소 사유/ }),
      '잘못 눌렀음',
    )
    await userEvent.click(dialog().getByRole('button', { name: '취소 요청' }))
    await waitFor(() => expect(writes).toHaveLength(1))
    expect(writes[0].body).toStrictEqual({ reason: '잘못 눌렀음' })

    // 사유를 생략한 회수도 막히지 않는다 — 반려와 달리 관문이 아니다(FR-7).
    const other = await card('2화 · 세계관 메모 후보')
    await userEvent.click(other.getByRole('button', { name: '취소' }))
    await userEvent.click(dialog().getByRole('button', { name: '취소 요청' }))
    await waitFor(() => expect(writes).toHaveLength(2))
    expect(writes[1].body).toStrictEqual({})
  })

  it('이미 소화된 판정이면 재시도 없이 알리고 목록을 다시 읽는다 (케이스 22)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const consumed = await card(CONSUMED_CARD)
    const listRequests = countListRequests()

    await userEvent.click(consumed.getByRole('button', { name: '취소' }))
    await userEvent.click(dialog().getByRole('button', { name: '취소 요청' }))

    expect(
      await (await card(CONSUMED_CARD)).findByRole('alert'),
    ).toHaveTextContent('이미 반영된 판정이라 거둘 수 없습니다')
    await waitFor(() => expect(listRequests()).toBeGreaterThan(0))
    expect(
      screen.queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
  })

  it('이미 취소된 판정이면 오류 표시 없이 목록만 다시 읽는다 (케이스 23)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const pending = await card(PROMOTE_PENDING_CARD)
    const listRequests = countListRequests()
    // 서버가 멱등 갈래로 200 빈 바디를 낸다 — 목 상태는 그대로다.
    server.use(
      http.delete(WITHDRAW_URL, () => new HttpResponse(null, { status: 200 })),
    )

    await userEvent.click(pending.getByRole('button', { name: '취소' }))
    await userEvent.click(dialog().getByRole('button', { name: '취소 요청' }))

    await waitFor(() => expect(listRequests()).toBeGreaterThan(0))
    // 실패 문면은 카드 안에 붙는다 — 그 카드에 아무 것도 붙지 않은 것이 「오류 없음」이다.
    expect(
      (await card(PROMOTE_PENDING_CARD)).queryByRole('alert'),
    ).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('보강 후보 — 적재 실패 갈래', () => {
  it('이미 판정이 걸린 후보면 재시도 없이 알리고 목록을 다시 읽는다 (케이스 25)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await card(FULL_CARD)
    const listRequests = countListRequests()
    failDecisionWith(409, 'decision-pending')

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    expect(await (await card(FULL_CARD)).findByRole('alert')).toHaveTextContent(
      '이미 판정이 걸린 후보입니다',
    )
    await waitFor(() => expect(listRequests()).toBeGreaterThan(0))
    expect(
      screen.queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
  })

  it('대기 목록에 없는 후보면 그 사실을 알리고 목록을 다시 읽는다 (케이스 26)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await card(FULL_CARD)
    const listRequests = countListRequests()
    failDecisionWith(404, 'not-found')

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    expect(await (await card(FULL_CARD)).findByRole('alert')).toHaveTextContent(
      '그 후보가 더 이상 대기 목록에 없습니다',
    )
    await waitFor(() => expect(listRequests()).toBeGreaterThan(0))
  })

  it('계약 거부에는 재시도 수단이 없고 후보는 다시 판정할 수 있는 상태로 남는다 (케이스 27)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const rejected = await card(CONTRACT_REJECTED_CARD)

    await userEvent.click(rejected.getByRole('button', { name: '승격' }))
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    expect(await rejected.findByRole('alert')).toHaveTextContent(
      '계약이 이 요청을 받지 않았습니다 — 다시 시도해도 같습니다',
    )
    expect(
      rejected.queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
    expect(rejected.getByRole('button', { name: '승격' })).toBeEnabled()
    expect(rejected.getByRole('button', { name: '반려' })).toBeEnabled()
  })

  it('일시 장애에는 재시도 수단이 서고 눌렀던 사유가 남아 있다 (케이스 27)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const upstream = await card(UPSTREAM_CARD)

    await userEvent.click(upstream.getByRole('button', { name: '승격' }))
    await userEvent.type(
      dialog().getByRole('textbox', { name: /승격 사유/ }),
      '재시도 대상',
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    expect(await upstream.findByRole('alert')).toHaveTextContent(
      '잠시 후 다시 시도해 주세요',
    )
    const retry = upstream.getByRole('button', { name: '다시 시도' })

    await userEvent.click(retry)

    // 거부가 입력을 지우지 않는다 — 같은 조작이 같은 사유로 다시 열린다.
    expect(dialog().getByRole('textbox', { name: /승격 사유/ })).toHaveValue(
      '재시도 대상',
    )
  })

  it('본문 검증이 거부하면 다이얼로그가 열린 채 입력칸 옆에 사유가 붙고 목록을 읽지 않는다 (케이스 40)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await card(FULL_CARD)
    const listRequests = countListRequests()
    failDecisionWith(400, 'invalid-request')

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '반려' }),
    )
    await userEvent.type(
      dialog().getByRole('textbox', { name: /반려 사유/ }),
      '사유는 적었다',
    )
    await userEvent.click(dialog().getByRole('button', { name: '반려 요청' }))

    await waitFor(() =>
      expect(dialog().getByText('반려 사유를 입력하세요')).toBeInTheDocument(),
    )
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(listRequests()).toBe(0)
    expect(
      screen.queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
  })
})

describe('보강 후보 — 쓰기 뒤 재조회', () => {
  it('승격 성공 직후 목록이 비고 「불러오는 중」이 뜬 뒤 새 축으로 그려진다 (케이스 37)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    await card(FULL_CARD)

    let openGate: () => void = () => {}
    const gate = new Promise<void>((resolve) => {
      openGate = resolve
    })
    server.use(
      http.get(LIST_URL, async () => {
        await gate
        return undefined
      }),
    )

    await userEvent.click(
      (await card(FULL_CARD)).getByRole('button', { name: '승격' }),
    )
    await userEvent.click(dialog().getByRole('button', { name: '승격 요청' }))

    // 낡은 판정 축이 남지 않는다 — 목록을 비우고 다시 읽는다(`resetQueries`).
    await waitFor(() =>
      expect(screen.queryAllByRole('article')).toHaveLength(0),
    )
    expect(screen.getByText('불러오는 중…')).toBeInTheDocument()

    openGate()

    expect(
      (await card(FULL_CARD)).getByText('승격 요청함 · 반영 대기'),
    ).toBeInTheDocument()
  })
})
