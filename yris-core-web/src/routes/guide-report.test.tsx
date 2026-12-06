import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { blockViewFixtures } from '@/mocks/block-views'
import { guideAnime, setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 오류 신고 — 히어로 버튼과 본문 선택 칩 두 진입.
 *
 * 선택 칩 케이스는 jsdom 에 레이아웃이 없어 **선택 사각형을 손으로 세운다**. 세우는 값은
 * 위치 계산의 입력일 뿐이고, 계산 자체는 순수 함수 테스트가 따로 고정한다 — 여기서 보는 것은
 * "언제 뜨고 언제 사라지며 무엇을 물고 오는가"다.
 */

const GUIDE = `/anime/${guideAnime.animeId}/guide/1/3`
const SYNOPSIS = blockViewFixtures['episode-summary'].synopsisText
const requests: { url: string; body?: Record<string, unknown> }[] = []

beforeEach(() => {
  server.events.on('request:start', async ({ request }) => {
    if (!request.url.includes('inquir')) return
    requests.push({
      url: request.url,
      body:
        request.method === 'POST'
          ? ((await request.clone().json()) as Record<string, unknown>)
          : undefined,
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  requests.length = 0
  vi.restoreAllMocks()
})

function givenSignedIn() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

function formRequests() {
  return requests.filter((request) => request.url.includes('/form'))
}

/** 비회원 경로로 나갔는가 — 경로를 보지 않으면 회원 경로를 부르고 401 로 끝나도 건수는 같다. */
function visitorFormRequests() {
  return formRequests().filter((request) =>
    request.url.includes('/v1/visitors/'),
  )
}

function categoryListRequests() {
  return requests.filter(
    (request) =>
      request.url.includes('/inquiry-categories') &&
      !request.url.includes('/form'),
  )
}

/** 선택 사각형 — jsdom 이 재지 못하는 값이라 테스트가 세운다. */
const RECT = { top: 200, bottom: 220, right: 600 }

function stubRects(rect = RECT) {
  vi.spyOn(Range.prototype, 'getClientRects').mockReturnValue([
    rect,
  ] as unknown as DOMRectList)
}

/** 노드 하나를 통째로 선택하고 포인터를 뗀다. */
function selectNode(node: Node) {
  stubRects()
  const range = document.createRange()
  range.selectNodeContents(node)
  applySelection(range)
}

/** 두 노드에 걸쳐 선택한다 — 시작이 어느 블록인지가 판정 기준이다. */
function selectAcross(start: Node, end: Node) {
  stubRects()
  const range = document.createRange()
  range.setStart(start, 0)
  range.setEnd(end, end.textContent?.length ?? 0)
  applySelection(range)
}

function applySelection(range: Range) {
  const selection = window.getSelection()
  selection?.removeAllRanges()
  selection?.addRange(range)
  act(() => {
    document.dispatchEvent(new MouseEvent('mouseup', { bubbles: true }))
  })
}

function clearSelection() {
  act(() => {
    window.getSelection()?.removeAllRanges()
    document.dispatchEvent(new Event('selectionchange'))
  })
}

async function openReportModal(user: ReturnType<typeof userEvent.setup>) {
  await user.click(
    screen.getByRole('button', { name: ko['guide.report.open'] }),
  )
  return screen.findByRole('heading', { name: ko['guide.report.title'] })
}

describe('히어로 신고 버튼', () => {
  it('신고 폼 정의만 받아 회차를 잠근 모달을 연다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    await renderApp({ initialPath: GUIDE })
    await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })

    await openReportModal(user)

    // 창구를 고르는 화면이 아니다 — 목록은 부르지 않는다.
    expect(categoryListRequests()).toHaveLength(0)
    await waitFor(() => expect(formRequests()).toHaveLength(1))

    const anime = await screen.findByLabelText(ko['support.field.anime'])
    expect(anime).toHaveAttribute('readonly')
    expect(anime).toHaveValue('장송의 프리렌')
    expect(
      screen.getByLabelText(ko['episodeDialog.seasonLabel']),
    ).toHaveAttribute('readonly')
    expect(screen.getByLabelText(ko['episodeDialog.episodeLabel'])).toHaveValue(
      ko['episodeDialog.episode'].replace('{{n}}', '3'),
    )
  })

  // 서버는 블록 어휘 전량을 선택지로 주지만, 사용자가 방금 본 화면에 없던 블록은 고를 일이 없다.
  it('목차 선택지를 그 페이지의 블록과의 교집합으로 좁힌다', async () => {
    givenSignedIn()
    const pageBlocks = ['episode-summary', 'character-graph', 'clue-board']
    server.use(
      http.get('*/v1/anime/:animeId/guide', () =>
        HttpResponse.json(guideResponse(pageBlocks)),
      ),
    )
    const user = userEvent.setup()
    await renderApp({ initialPath: GUIDE })
    await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })

    await openReportModal(user)

    const blockType = await screen.findByLabelText(
      new RegExp(`^${ko['support.field.blockType']}`),
    )
    const options = within(blockType).getAllByRole('option')
    expect(options).toHaveLength(pageBlocks.length + 1)
    expect(options[0]).toHaveTextContent(ko['support.option.unknown'])
    expect(options[0]).toHaveProperty('selected', true)
  })

  it('목차를 모르겠음으로 둔 채 접수하면 null 로 보내고 완료 안내만 남는다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    await renderApp({ initialPath: GUIDE })
    await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
    await openReportModal(user)

    await user.selectOptions(
      await screen.findByLabelText(
        new RegExp(`^${ko['support.field.reportType']}`),
      ),
      'spoiler',
    )
    await user.type(
      screen.getByRole('textbox', { name: /^내용/ }),
      '3화 이후 사건이 보여요',
    )
    await user.click(
      screen.getByRole('button', {
        name: ko['support.submit.guide-error-report'],
      }),
    )

    expect(
      await screen.findByText(ko['support.done.title']),
    ).toBeInTheDocument()
    const done = screen
      .getByText(ko['support.done.title'])
      .closest('[role="status"]')
    expect(
      within(done as HTMLElement).getByRole('button', {
        name: ko['common.close'],
      }),
    ).toBeInTheDocument()
    const submitted = requests.find((request) => request.body !== undefined)
    expect(submitted?.body).toEqual({
      animeId: guideAnime.animeId,
      seasonNumber: 1,
      episodeNumber: 3,
      reportType: 'spoiler',
      blockType: null,
      lang: 'ko',
      content: '3화 이후 사건이 보여요',
      extra: '',
    })
  })

  // 가이드는 공개 문서다 — 오류를 발견하는 것도 대개 로그인하지 않은 독자라 그 자리에서 바로 연다.
  it('비로그인도 히어로 버튼으로 신고 폼을 연다', async () => {
    useAuthStore.getState().clear()
    const user = userEvent.setup()
    await renderApp({ initialPath: GUIDE })
    await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })

    await user.click(
      screen.getByRole('button', { name: ko['guide.report.open'] }),
    )

    await screen.findByRole('heading', { name: ko['guide.report.title'] })
    // 제목만 보면 모자란다 — 조회가 401 로 끝나도 제목 아래가 오류 상자로 바뀔 뿐 제목은 그대로다.
    await screen.findByRole('textbox', { name: ko['support.field.content'] })
    expect(visitorFormRequests()).toHaveLength(1)
  })
})

describe('본문 선택 칩', () => {
  async function renderGuide() {
    givenSignedIn()
    await renderApp({ initialPath: GUIDE })
    await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })
    return userEvent.setup()
  }

  it('블록 본문을 긁으면 선택 끝점 아래에 칩이 뜬다', async () => {
    await renderGuide()

    selectNode(screen.getByText(SYNOPSIS))

    // 히어로 버튼과 칩이 같은 문구라, 절대 배치된 쪽이 칩이다.
    const chip = positionedChip()
    expect(chip).toBeDefined()
    expect(chip?.style.left).toBe(`${RECT.right - 12}px`)
    expect(chip?.style.top).toBe(`${RECT.bottom + 6}px`)
  })

  it('칩을 누르면 시작 블록과 인용문을 채운 신고 모달이 열린다', async () => {
    const user = await renderGuide()
    selectNode(screen.getByText(SYNOPSIS))

    await user.click(positionedChip() as HTMLElement)

    await screen.findByRole('heading', { name: ko['guide.report.title'] })
    const blockType = await screen.findByLabelText(
      new RegExp(`^${ko['support.field.blockType']}`),
    )
    expect(blockType).toHaveValue('episode-summary')
    // 칩이 짚은 블록이 사용자가 말하려던 블록이 아닐 수 있다 — 고칠 수 있어야 한다.
    expect(blockType).toBeEnabled()
    expect(screen.getByRole('textbox', { name: /^내용/ })).toHaveValue(
      `${ko['support.report.quotePrefix'].replace('{{quote}}', SYNOPSIS)}\n`,
    )
  })

  // 두 블록에 걸친 선택은 **시작한 블록**을 잡는다 — 사용자가 짚기 시작한 자리다.
  it('선택이 두 블록에 걸치면 시작 블록을 목차로 잡는다', async () => {
    const user = await renderGuide()
    const summary = screen.getByText(SYNOPSIS).firstChild
    const seasonSummary = document
      .getElementById('season-summary')
      ?.querySelector('p')?.firstChild

    selectAcross(summary as Node, seasonSummary as Node)
    await user.click(positionedChip() as HTMLElement)

    expect(
      await screen.findByLabelText(
        new RegExp(`^${ko['support.field.blockType']}`),
      ),
    ).toHaveValue('episode-summary')
  })

  it('한 글자 선택과 블록 밖 선택에는 칩이 뜨지 않는다', async () => {
    await renderGuide()

    const summaryText = screen.getByText(SYNOPSIS).firstChild as Node
    stubRects()
    const short = document.createRange()
    short.setStart(summaryText, 0)
    short.setEnd(summaryText, 1)
    applySelection(short)
    expect(positionedChip()).toBeUndefined()

    selectNode(screen.getByRole('heading', { level: 1, name: '장송의 프리렌' }))
    expect(positionedChip()).toBeUndefined()
  })

  it('선택이 풀리거나 스크롤하거나 Esc 를 누르면 칩이 사라진다', async () => {
    const user = await renderGuide()

    selectNode(screen.getByText(SYNOPSIS))
    expect(positionedChip()).toBeDefined()
    clearSelection()
    expect(positionedChip()).toBeUndefined()

    selectNode(screen.getByText(SYNOPSIS))
    act(() => {
      window.dispatchEvent(new Event('scroll'))
    })
    expect(positionedChip()).toBeUndefined()

    selectNode(screen.getByText(SYNOPSIS))
    await user.keyboard('{Escape}')
    expect(positionedChip()).toBeUndefined()

    selectNode(screen.getByText(SYNOPSIS))
    act(() => {
      // 바깥을 누르는 순간 새 선택이 시작된다 — 칩은 그 자리에서 걷힌다.
      document.body.dispatchEvent(
        new MouseEvent('mousedown', { bubbles: true }),
      )
    })
    expect(positionedChip()).toBeUndefined()
  })

  // 드래그하는 내내 `selectionchange`가 나온다 — 거기에 표시 경로를 걸면 칩이 손끝을 따라다닌다.
  it('드래그가 끝나기 전에는 칩이 뜨지 않는다', async () => {
    await renderGuide()

    stubRects()
    const range = document.createRange()
    range.selectNodeContents(screen.getByText(SYNOPSIS))
    const selection = window.getSelection()
    selection?.removeAllRanges()
    selection?.addRange(range)
    act(() => {
      document.dispatchEvent(new Event('selectionchange'))
    })

    expect(positionedChip()).toBeUndefined()
  })
})

describe('비로그인 신고', () => {
  // 칩도 히어로 버튼과 같은 자리로 간다 — 두 진입이 다른 말을 하면 사용자는 하나가 고장 난 것으로
  // 읽는다.
  it('비로그인이 칩을 눌러도 같은 신고 폼이 열린다', async () => {
    useAuthStore.getState().clear()
    const user = userEvent.setup()
    await renderApp({ initialPath: GUIDE })
    await screen.findByRole('heading', { level: 1, name: '장송의 프리렌' })

    selectNode(screen.getByText(SYNOPSIS))
    await user.click(positionedChip() as HTMLElement)

    await screen.findByRole('heading', { name: ko['guide.report.title'] })
    await screen.findByRole('textbox', { name: ko['support.field.content'] })
    expect(visitorFormRequests()).toHaveLength(1)
  })
})

function positionedChip() {
  return screen
    .queryAllByRole('button', { name: ko['guide.report.open'] })
    .find((button) => button.style.left !== '')
}

/** 블록 구성만 바꾼 가이드 응답 — 교집합 케이스가 페이지의 블록 수를 정해야 한다. */
function guideResponse(blockTypes: string[]) {
  return {
    anime: {
      animeId: guideAnime.animeId,
      title: guideAnime.title.ko,
      coverAssetUrl: 'https://cdn.mock.example/covers/frieren.jpg',
      totalEpisodes: 24,
      genreCode: 'fantasy',
    },
    episode: {
      seasonNumber: 1,
      episodeNumber: 3,
      title: '검의 마을',
      prev: null,
      next: null,
    },
    publishedCeiling: { seasonNumber: 1, episodeNumber: 12 },
    blocks: blockTypes.map((type) => ({
      type,
      view: blockViewFixtures[type as keyof typeof blockViewFixtures],
      fillerOverlay: null,
    })),
  }
}
