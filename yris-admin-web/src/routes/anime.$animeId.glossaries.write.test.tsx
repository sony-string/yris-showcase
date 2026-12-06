import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { resetGlossaryMocks } from '@/mocks/glossary-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 글로서리 탭 — 조작 다섯과 실패 갈래 (SPEC-FDH-140-web 케이스 15~26).
 *
 * 공용 목을 그대로 쓴다. 목이 쓰기로 자기 값을 실제로 고치므로 **재조회가 낙관적 업데이트를
 * 대신하는 구조**가 여기서 함께 검증된다 — 목이 값을 안 고치면 이 파일이 먼저 깨진다.
 *
 * 대상 행은 표기 검색으로 좁혀 짚는다. 등재가 132건이라 쪽 나누기에 가려지는데, 그 좁히기는
 * 이미 케이스 8~14가 검증한 수단이다.
 */

const TAB_PATH = '/anime/23/glossaries'

async function openTab() {
  const user = userEvent.setup()
  await renderAppWithSession({ initialPath: TAB_PATH })
  return user
}

/** 표기 검색으로 한 행만 남긴다 — 그 뒤의 조작은 그 행의 것이 유일하다. */
async function searchFor(user: ReturnType<typeof userEvent.setup>, q: string) {
  await user.type(
    screen.getByRole('searchbox', { name: '표면 · 표기 검색' }),
    q,
  )
}

const entryTable = () => screen.getByRole('table', { name: '표기 등재 목록' })
const manualTable = () => screen.getByRole('table', { name: '수기 사전 목록' })
const onlyRow = () => within(entryTable()).getAllByRole('row')[1]

/** 교정 패널은 등재 표 안에 산다 — 수기 사전 폼에도 같은 이름의 입력칸이 있어 좁혀 짚는다. */
const panel = () => within(entryTable())

/** 등재 목록 조회 횟수 — 「이 조작이 목록을 다시 읽었는가」의 유일한 증거다. */
function countListRequests() {
  let count = 0
  server.events.on('request:start', ({ request }) => {
    if (request.method === 'GET' && request.url.includes('/glossaries')) {
      count += 1
    }
  })
  return () => count
}

describe('글로서리 탭 — 표기 교정', () => {
  beforeEach(() => {
    resetGlossaryMocks()
    server.events.removeAllListeners()
  })

  it('교정 패널이 현재 표기·매칭 단계·이전 표기를 함께 보인다', async () => {
    const user = await openTab()
    await searchFor(user, 'Marines')
    const listRequests = countListRequests()

    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))

    const materials = panel().getByText(/현재 표기/)
    expect(materials).toHaveTextContent('현재 표기 「마린즈」')
    expect(materials).toHaveTextContent('매칭 단계 음차')
    expect(materials).toHaveTextContent('이전 표기 없음')
    // 재료 셋이 목록 응답에 이미 실려 있어 패널을 열 때 네트워크가 돌지 않는다(FR-6).
    expect(listRequests()).toBe(0)
  })

  it('교정값이 공백뿐이면 저장 버튼이 잠긴다', async () => {
    const user = await openTab()
    await searchFor(user, 'Marines')
    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))

    await user.clear(panel().getByRole('textbox', { name: '한국어 표기' }))
    await user.type(
      panel().getByRole('textbox', { name: '한국어 표기' }),
      '   ',
    )

    expect(panel().getByRole('button', { name: '저장' })).toBeDisabled()
  })

  it('교정을 저장하면 즉시 반영이 아님과 반영 실행 자리를 안내하고 목록을 다시 읽는다', async () => {
    const user = await openTab()
    await searchFor(user, 'Marines')
    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))

    await user.clear(panel().getByRole('textbox', { name: '한국어 표기' }))
    await user.type(
      panel().getByRole('textbox', { name: '한국어 표기' }),
      '해군',
    )
    await user.click(panel().getByRole('button', { name: '저장' }))

    expect(await panel().findByRole('status')).toHaveTextContent(
      '즉시 반영이 아니며 반영 실행은 작품 개요 탭에서 합니다',
    )
    // 재조회가 낙관적 업데이트를 대신한다 — 화면에 뜬 값은 서버가 마지막으로 준 값이다.
    await waitFor(() =>
      expect(onlyRow()).toHaveTextContent('적재한 후 값 「해군」'),
    )
  })

  it('소화 대기 행은 적재한 후 값을 보이고 교정 입력을 잠근다', async () => {
    const user = await openTab()
    await searchFor(user, 'Straw Hat')

    const row = onlyRow()
    expect(row).toHaveTextContent('소화 대기')
    expect(row).toHaveTextContent('적재한 후 값 「밀짚모자 해적단」')
    expect(within(row).getByRole('button', { name: '교정' })).toBeDisabled()
  })

  it('회수하면 대기가 풀리고 그 행이 교정 전 상태로 돌아간다', async () => {
    const user = await openTab()
    await searchFor(user, 'Straw Hat')

    await user.click(
      within(onlyRow()).getByRole('button', { name: '명령 회수' }),
    )

    await waitFor(() => expect(onlyRow()).not.toHaveTextContent('소화 대기'))
    expect(
      within(onlyRow()).getByRole('button', { name: '교정' }),
    ).toBeEnabled()
  })

  it('이미 소화된 명령의 회수는 안내만 하고 재시도 수단을 내지 않는다', async () => {
    server.use(
      http.delete('*/v1/anime/:animeId/glossaries/:entityId/corrections', () =>
        HttpResponse.json(
          {
            type: 'command-consumed',
            title: 'command-consumed',
            status: 409,
            detail: 'consumed',
          },
          { status: 409 },
        ),
      ),
    )
    const user = await openTab()
    await searchFor(user, 'Straw Hat')
    const listRequests = countListRequests()

    await user.click(
      within(onlyRow()).getByRole('button', { name: '명령 회수' }),
    )

    expect(await panel().findByRole('alert')).toHaveTextContent(
      '이미 소화된 명령입니다',
    )
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
    // 화면이 사실과 어긋난 갈래라 목록을 다시 읽는다.
    await waitFor(() => expect(listRequests()).toBeGreaterThan(0))
  })
})

describe('글로서리 탭 — 등재 철회', () => {
  beforeEach(() => {
    resetGlossaryMocks()
    server.events.removeAllListeners()
  })

  it('사유와 함께 철회하면 행이 남고 철회자·시각·사유와 되살리는 수단이 붙는다', async () => {
    const user = await openTab()
    await searchFor(user, 'Shells Town')
    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))

    await user.type(
      panel().getByRole('textbox', { name: '철회 사유' }),
      '이름이 아닌 서술구',
    )
    await user.click(panel().getByRole('button', { name: '등재 철회' }))
    await user.click(await screen.findByRole('button', { name: '확인' }))

    await waitFor(() => expect(onlyRow()).toHaveTextContent('철회됨'))
    const row = onlyRow()
    expect(row).toHaveTextContent('김민우')
    expect(row).toHaveTextContent('이름이 아닌 서술구')
    expect(row).toHaveTextContent('되살리는 수단은 재등재(표기 교정)뿐입니다')
  })

  it('철회 사유가 비어 있으면 보내지 않고 사유를 요구한다', async () => {
    const user = await openTab()
    await searchFor(user, 'Shells Town')
    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))

    expect(panel().getByRole('button', { name: '등재 철회' })).toBeDisabled()
    expect(panel().getByText('철회 사유를 입력하세요')).toBeInTheDocument()
    expect(onlyRow()).not.toHaveTextContent('철회됨')
  })
})

describe('글로서리 탭 — 수기 사전', () => {
  beforeEach(() => {
    resetGlossaryMocks()
    server.events.removeAllListeners()
  })

  it('표면과 표기를 넣어 등재하면 즉시 반영을 알리고 목록에 실린다', async () => {
    const user = await openTab()

    const form = screen.getByRole('region', { name: '비인물 수기 사전' })
    await user.type(
      within(form).getByRole('textbox', { name: '영어 표기' }),
      'Poneglyph',
    )
    await user.type(
      within(form).getByRole('textbox', { name: '한국어 표기' }),
      '역사의 본문',
    )
    await user.click(within(form).getByRole('button', { name: '등재 · 교정' }))

    expect(await within(form).findByRole('status')).toHaveTextContent(
      '수기 사전에 즉시 반영했습니다',
    )
    await waitFor(() => expect(manualTable()).toHaveTextContent('역사의 본문'))
  })

  it('수기 사전 행을 철회하면 행이 남고 철회 표시가 붙는다', async () => {
    const user = await openTab()

    await user.click(screen.getByRole('button', { name: 'Grand Line 철회' }))
    await user.click(await screen.findByRole('button', { name: '확인' }))

    await waitFor(() => {
      const row = within(manualTable()).getByRole('row', { name: /Grand Line/ })
      expect(row).toHaveTextContent('철회됨')
    })
    expect(manualTable()).toHaveTextContent('Grand Line')
  })
})

describe('글로서리 탭 — 실패 갈래', () => {
  beforeEach(() => {
    resetGlossaryMocks()
    server.events.removeAllListeners()
  })

  it('계약이 거부한 실패에는 재시도 수단을 내지 않는다', async () => {
    server.use(
      http.post('*/v1/anime/:animeId/glossaries/:entityId/corrections', () =>
        HttpResponse.json(
          {
            type: 'contract-rejected',
            title: 'contract-rejected',
            status: 409,
            detail: 'rejected',
          },
          { status: 409 },
        ),
      ),
    )
    const user = await openTab()
    await searchFor(user, 'Marines')
    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))
    await user.click(panel().getByRole('button', { name: '저장' }))

    expect(await panel().findByRole('alert')).toHaveTextContent(
      '계약이 이 값을 받지 않았습니다',
    )
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
  })

  it('일시 장애로 실패하면 재시도 수단을 낸다', async () => {
    server.use(
      http.post('*/v1/anime/:animeId/glossaries/:entityId/corrections', () =>
        HttpResponse.json(
          {
            type: 'upstream-unavailable',
            title: 'upstream-unavailable',
            status: 503,
            detail: 'unavailable',
          },
          { status: 503 },
        ),
      ),
    )
    const user = await openTab()
    await searchFor(user, 'Marines')
    await user.click(within(onlyRow()).getByRole('button', { name: '교정' }))
    await user.click(panel().getByRole('button', { name: '저장' }))

    expect(await panel().findByRole('alert')).toHaveTextContent(
      '잠시 후 다시 시도해 주세요',
    )
    expect(
      panel().getByRole('button', { name: '다시 시도' }),
    ).toBeInTheDocument()
  })

  it('등재 조회만 실패해도 수기 사전 영역은 살아 있다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/glossaries',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderAppWithSession({ initialPath: TAB_PATH })

    expect(
      await screen.findByRole('button', { name: '표기 등재 다시 시도' }),
    ).toBeInTheDocument()
    expect(screen.queryByRole('table', { name: '표기 등재 목록' })).toBeNull()
    expect(manualTable()).toHaveTextContent('Grand Line')
  })
})
