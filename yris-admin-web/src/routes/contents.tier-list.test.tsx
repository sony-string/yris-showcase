import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { setPosterCanvas } from '@/components/poster/poster-export'
import { server } from '@/mocks/server'
import { resetTierListMocks } from '@/mocks/tier-list-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 티어리스트 설정 (SPEC-FDH-392-admin-web §4 케이스 1·2·4·6·7·8·9·10·11·12·13).
 *
 * 목 처음 상태: 작품 풀 8(노출 6 · 보관 2, 순서 1~8) · 티어표 5 · 댓글 9 · 처리 대기 댓글 신고 3묶음 · 채팅 신고는
 * 처리 대기 2묶음과 처리 끝 1묶음. CI 시간 제한이 빠듯해 케이스마다 한 화면만 띄운다.
 */

interface Recorded {
  method: string
  path: string
  body?: unknown
  fileType?: string
}

const requests: Recorded[] = []
server.events.on('request:start', async ({ request }) => {
  const url = new URL(request.url)
  if (!url.pathname.startsWith('/v1/tier-list')) return
  const contentType = request.headers.get('content-type') ?? ''
  const text =
    request.method === 'GET'
      ? ''
      : await request
          .clone()
          .text()
          .catch(() => '')
  requests.push({
    method: request.method,
    path: url.pathname,
    body:
      contentType.includes('application/json') && text !== ''
        ? JSON.parse(text)
        : undefined,
    fileType: /name="file"[^\r\n]*\r\nContent-Type: ([^\r\n]+)/.exec(text)?.[1],
  })
})

function sent(path: string, method: string) {
  return requests.filter(
    (request) =>
      request.method === method && request.path === `/v1/tier-list${path}`,
  )
}

beforeEach(() => {
  requests.length = 0
  resetTierListMocks()
})

afterEach(() => setPosterCanvas(undefined))

async function renderPage(initialPath = '/contents/tier-list') {
  const rendered = await renderAppWithSession({ initialPath })
  await screen.findByRole('heading', { level: 1, name: '티어리스트 설정' })
  return { ...rendered, user: userEvent.setup() }
}

function itemRowNames() {
  const table = screen.getByRole('table', { name: '작품 풀' })
  return within(table)
    .getAllByRole('row')
    .slice(1)
    .map((row) => row.getAttribute('aria-label'))
}

describe('메뉴와 탭', () => {
  it('댓글 탭 주소에서 사이드바 「티어리스트 설정」과 「댓글」 탭만 활성이고 「신고」 옆에 댓글·채팅 처리 대기 합 5가 보인다', async () => {
    await renderPage('/contents/tier-list/comments')

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    expect(
      within(sidebar).getByRole('link', { name: '티어리스트 설정' }),
    ).toHaveAttribute('aria-current', 'page')
    const tabs = screen.getByRole('navigation', {
      name: '티어리스트 설정 메뉴',
    })
    expect(within(tabs).getByRole('link', { name: '댓글' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(
      within(tabs).getByRole('link', { name: '작품' }),
    ).not.toHaveAttribute('aria-current')
    expect(
      await within(tabs).findByRole('link', { name: '신고 처리 대기 5건' }),
    ).toBeInTheDocument()
  })
})

describe('작품 탭', () => {
  it('「보관」으로 거르고 제목을 검색하면 맞는 작품만 남는다', async () => {
    const { user } = await renderPage()
    await screen.findByRole('table', { name: '작품 풀' })
    expect(itemRowNames()).toHaveLength(8)

    await user.click(screen.getByRole('button', { name: '보관 2' }))
    expect(itemRowNames()).toStrictEqual([
      '진격의 거인 완결편',
      '체인소 맨 레제편',
    ])

    await user.type(
      screen.getByRole('searchbox', { name: '작품 검색' }),
      '거인',
    )
    await waitFor(() =>
      expect(itemRowNames()).toStrictEqual(['진격의 거인 완결편']),
    )
  })

  it('손잡이에서 아래 화살표를 누르면 전체 순서를 저장하고 다시 받은 순서로 그린다', async () => {
    const { user } = await renderPage()
    await screen.findByRole('table', { name: '작품 풀' })

    screen.getByRole('button', { name: '장송의 프리렌 순서 바꾸기' }).focus()
    await user.keyboard('{ArrowDown}')

    await waitFor(() => expect(sent('/items/order', 'PUT')).toHaveLength(1))
    expect(sent('/items/order', 'PUT')[0].body).toStrictEqual({
      itemIds: [2, 1, 3, 4, 5, 6, 7, 8],
    })
    await waitFor(() =>
      expect(itemRowNames().slice(0, 2)).toStrictEqual([
        '약사의 혼잣말 2기',
        '장송의 프리렌',
      ]),
    )
  })

  it('「보관」은 확인 없이 상태를 바꾸고 「삭제」는 확인 창을 거쳐 행을 뺀다', async () => {
    const { user } = await renderPage()
    const row = within(await screen.findByRole('row', { name: '던전밥' }))

    await user.click(row.getByRole('button', { name: '보관' }))
    expect(
      await row.findByRole('button', { name: '다시 노출' }),
    ).toBeInTheDocument()
    expect(sent('/items/3', 'PATCH')[0].body).toStrictEqual({
      status: 'ARCHIVED',
    })

    await user.click(row.getByRole('button', { name: '삭제' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '던전밥을 삭제할까요?' }),
    )
    await user.click(dialog.getByRole('button', { name: '삭제' }))

    await waitFor(() =>
      expect(
        screen.queryByRole('row', { name: '던전밥' }),
      ).not.toBeInTheDocument(),
    )
    expect(sent('/items/3', 'DELETE')).toHaveLength(1)
  })
})

describe('작품 추가 창', () => {
  it('가이드 작품을 가져와 추가하면 제목과 참조를 보내고 표 끝에 새 행이 선다', async () => {
    const { user } = await renderPage()
    await screen.findByRole('table', { name: '작품 풀' })

    await user.click(screen.getByRole('button', { name: '작품 추가' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '작품 추가' }),
    )
    await user.type(
      dialog.getByRole('searchbox', { name: '가이드 작품 검색' }),
      '체인소',
    )
    await user.click(
      await dialog.findByRole('button', { name: '체인소 맨 가져오기' }),
    )
    expect(dialog.getByLabelText('제목')).toHaveValue('체인소 맨')
    await user.click(dialog.getByRole('button', { name: '추가' }))

    await waitFor(() => expect(itemRowNames().at(-1)).toBe('체인소 맨'))
    expect(sent('/items', 'POST')[0].body).toStrictEqual({
      title: '체인소 맨',
      animeId: 41,
    })
    expect(
      screen.queryByRole('dialog', { name: '작품 추가' }),
    ).not.toBeInTheDocument()
  })

  it('TMDB 포스터를 골라 자르면 작품을 만든 뒤 그 작품에 WebP 포스터를 올린다 — 응답 `posterUrl`이 null이어도 성공이다', async () => {
    // 자산 주소가 비어 있는 서버는 올리기에 성공해도 `{"posterUrl": null}`을 낸다.
    server.use(
      http.put('*/v1/tier-list/items/:id/poster', () =>
        HttpResponse.json({ posterUrl: null }),
      ),
    )
    setPosterCanvas({
      measure: () => Promise.resolve({ width: 1000, height: 1500 }),
      encode: () =>
        Promise.resolve(
          new Blob([new Uint8Array(2048)], { type: 'image/webp' }),
        ),
    })
    const { user } = await renderPage()
    await screen.findByRole('table', { name: '작품 풀' })

    await user.click(screen.getByRole('button', { name: '작품 추가' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '작품 추가' }),
    )
    await user.type(dialog.getByLabelText('제목'), '던전밥 2기')
    await user.type(
      dialog.getByRole('searchbox', { name: 'TMDB 검색' }),
      '던전밥',
    )
    await user.click(
      await dialog.findByRole('button', { name: '던전밥 포스터 1' }),
    )
    const crop = within(
      await screen.findByRole('dialog', { name: '포스터 자르기' }),
    )
    await user.click(crop.getByRole('button', { name: '적용' }))
    expect(
      await dialog.findByRole('img', { name: '올릴 포스터' }),
    ).toBeInTheDocument()
    await user.click(dialog.getByRole('button', { name: '추가' }))

    await waitFor(() =>
      expect(sent('/items/100/poster', 'PUT')).toHaveLength(1),
    )
    expect(sent('/items/100/poster', 'PUT')[0].fileType).toBe('image/webp')
    expect(requests.map((request) => request.method)).toContain('POST')
    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: '작품 추가' }),
      ).not.toBeInTheDocument(),
    )
    expect(
      screen.queryByText(/포스터를 올리지 못했어요/),
    ).not.toBeInTheDocument()
  })
})

describe('티어표 탭', () => {
  it('「멋진 티어표로 바꾸기」를 확인하면 서버가 정한 제목으로 바뀌고 배너가 바뀐 제목을 알린다', async () => {
    const { user } = await renderPage('/contents/tier-list/boards')
    const tabs = screen.getByRole('navigation', {
      name: '티어리스트 설정 메뉴',
    })
    expect(within(tabs).getByRole('link', { name: '티어표' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    const table = within(await screen.findByRole('table', { name: '티어표' }))
    const row = within(
      table.getByRole('row', { name: '작화 원툴 티어 (스토리 무시)' }),
    )

    await user.click(row.getByRole('button', { name: '멋진 티어표로 바꾸기' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '이 티어표 제목을 바꿀까요?' }),
    )
    await user.click(dialog.getByRole('button', { name: '바꾸기' }))

    expect(
      await table.findByRole('row', { name: '멋진 티어표1' }),
    ).toBeInTheDocument()
    expect(
      sent('/boards/t_0192f1a0c3b47d2e8f10a9b8c7d6e5f5/default-title', 'POST'),
    ).toHaveLength(1)
    expect(screen.getByRole('status')).toHaveTextContent(
      '「작화 원툴 티어 (스토리 무시)」 티어표를 「멋진 티어표1」 제목으로 바꿨어요.',
    )
  })

  it('「직접 입력」은 지금 제목을 채워 열고, 1~40자일 때만 앞뒤 공백을 뺀 제목을 보낸다', async () => {
    const { user } = await renderPage('/contents/tier-list/boards')
    const table = within(await screen.findByRole('table', { name: '티어표' }))
    await user.click(
      within(table.getByRole('row', { name: '오프닝 곡 기준 티어' })).getByRole(
        'button',
        { name: '직접 입력' },
      ),
    )
    const dialog = within(
      await screen.findByRole('dialog', { name: '제목 직접 입력' }),
    )
    const input = dialog.getByRole('textbox', { name: '제목' })
    expect(input).toHaveValue('오프닝 곡 기준 티어')

    await user.clear(input)
    expect(dialog.getByRole('button', { name: '저장' })).toBeDisabled()
    await user.paste('가'.repeat(41))
    expect(dialog.getByText('41/40')).toBeInTheDocument()
    expect(dialog.getByRole('button', { name: '저장' })).toBeDisabled()

    await user.clear(input)
    await user.paste('  오프닝 명곡 티어  ')
    await user.click(dialog.getByRole('button', { name: '저장' }))

    expect(
      await table.findByRole('row', { name: '오프닝 명곡 티어' }),
    ).toBeInTheDocument()
    expect(
      sent('/boards/t_0192f1a0c3b47d2e8f10a9b8c7d6e5f6', 'PATCH')[0].body,
    ).toStrictEqual({ title: '오프닝 명곡 티어' })
    expect(
      screen.queryByRole('dialog', { name: '제목 직접 입력' }),
    ).not.toBeInTheDocument()
  })
})

describe('티어표 삭제', () => {
  it('「삭제」를 확인하면 행이 빠지고 배너가 지운 제목을 알린다', async () => {
    const { user } = await renderPage('/contents/tier-list/boards')
    const table = within(await screen.findByRole('table', { name: '티어표' }))

    await user.click(
      within(table.getByRole('row', { name: '오프닝 곡 기준 티어' })).getByRole(
        'button',
        { name: '삭제' },
      ),
    )
    const dialog = within(
      await screen.findByRole('dialog', { name: '이 티어표를 삭제할까요?' }),
    )
    await user.click(dialog.getByRole('button', { name: '삭제' }))

    await waitFor(() =>
      expect(
        table.queryByRole('row', { name: '오프닝 곡 기준 티어' }),
      ).not.toBeInTheDocument(),
    )
    expect(
      sent('/boards/t_0192f1a0c3b47d2e8f10a9b8c7d6e5f6', 'DELETE'),
    ).toHaveLength(1)
    expect(screen.getByRole('status')).toHaveTextContent(
      '「오프닝 곡 기준 티어」 티어표를 삭제했어요.',
    )
  })
})

describe('댓글·신고 탭', () => {
  it('댓글을 삭제하면 그 행은 「삭제된 댓글입니다」와 「삭제됨」만 남는다', async () => {
    const { user } = await renderPage('/contents/tier-list/comments')
    const table = within(
      await screen.findByRole('table', { name: '티어표 댓글' }),
    )
    const row = within(table.getByRole('row', { name: '그래서 내가 B로 올림' }))

    await user.click(row.getByRole('button', { name: '삭제' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '이 댓글을 삭제할까요?' }),
    )
    await user.click(dialog.getByRole('button', { name: '삭제' }))

    await waitFor(() =>
      expect(
        table.queryByRole('row', { name: '그래서 내가 B로 올림' }),
      ).not.toBeInTheDocument(),
    )
    expect(sent('/comments/905/deletion', 'POST')).toHaveLength(1)
    const deletedRows = table.getAllByRole('row', { name: '삭제된 댓글입니다' })
    expect(deletedRows).toHaveLength(3)
    for (const deletedRow of deletedRows) {
      expect(within(deletedRow).getByText('삭제됨')).toBeInTheDocument()
      expect(
        within(deletedRow).queryByRole('button', { name: '삭제' }),
      ).not.toBeInTheDocument()
    }
  })

  it('「문제 없음」과 「댓글 삭제」로 처리하면 카드가 처리 대기에서 빠지고 숫자가 준다', async () => {
    const { user } = await renderPage('/contents/tier-list/reports')
    const ad = within(
      await screen.findByRole('article', { name: '무료시청의 댓글 신고' }),
    )
    expect(ad.getByText('광고 2')).toBeInTheDocument()

    await user.click(ad.getByRole('button', { name: '문제 없음' }))
    await waitFor(() =>
      expect(
        screen.queryByRole('article', { name: '무료시청의 댓글 신고' }),
      ).not.toBeInTheDocument(),
    )
    expect(sent('/reports/resolve', 'POST')[0].body).toStrictEqual({
      commentId: 906,
      action: 'DISMISS',
    })
    expect(
      await screen.findByRole('button', { name: '처리 대기 2' }),
    ).toBeInTheDocument()

    const spoiler = within(
      screen.getByRole('article', { name: '애니고인물의 댓글 신고' }),
    )
    await user.click(spoiler.getByRole('button', { name: '댓글 삭제' }))
    const dialog = within(
      await screen.findByRole('dialog', { name: '이 댓글을 삭제할까요?' }),
    )
    await user.click(dialog.getByRole('button', { name: '댓글 삭제' }))

    expect(
      await screen.findByRole('button', { name: '처리 대기 1' }),
    ).toBeInTheDocument()
    expect(sent('/reports/resolve', 'POST')[1].body).toStrictEqual({
      commentId: 901,
      action: 'DELETE_COMMENT',
    })
  })
})

describe('채팅 신고', () => {
  const CHAT_REPORTS = '/contents/tier-list/reports?kind=CHAT'

  it('메시지별 카드에 복사본·티어표 제목·사유가 보이고 지우기 동작과 키 값은 없다', async () => {
    await renderPage(CHAT_REPORTS)
    const card = within(
      await screen.findByRole('article', { name: '졸린 펭귄의 채팅 신고' }),
    )

    expect(
      card.getByText('이 티어표 만든 사람 제정신이냐?'),
    ).toBeInTheDocument()
    expect(card.getByText('2026 가을 신작 내 맘대로 티어')).toBeInTheDocument()
    expect(card.getByText('신고 3건')).toBeInTheDocument()
    expect(card.getByText('욕설·분쟁 2')).toBeInTheDocument()
    expect(card.getByText('기타 사유: 시비를 걸어요')).toBeInTheDocument()
    expect(card.queryByText('회원')).not.toBeInTheDocument()
    expect(card.queryByText('비회원')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '댓글 삭제' }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('article', { name: '이름 없음의 채팅 신고' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('main').textContent).not.toMatch(/visitor:|member:/)
  })

  it('「문제 없음」·「위반 확인」은 메시지 단위로 보내고 카드가 빠지며 숫자가 준다', async () => {
    const { user } = await renderPage(CHAT_REPORTS)
    const abuse = within(
      await screen.findByRole('article', { name: '졸린 펭귄의 채팅 신고' }),
    )
    await user.click(abuse.getByRole('button', { name: '위반 확인' }))

    await waitFor(() =>
      expect(
        screen.queryByRole('article', { name: '졸린 펭귄의 채팅 신고' }),
      ).not.toBeInTheDocument(),
    )
    expect(sent('/chat-reports/resolve', 'POST')[0].body).toStrictEqual({
      messageId: '0192f3a0-0000-7000-8000-000000000001',
      action: 'CONFIRM',
    })
    expect(
      await screen.findByRole('button', { name: '처리 대기 1' }),
    ).toBeInTheDocument()
    expect(
      await screen.findByRole('button', { name: '채팅 신고 1' }),
    ).toBeInTheDocument()

    const unnamed = within(
      screen.getByRole('article', { name: '이름 없음의 채팅 신고' }),
    )
    await user.click(unnamed.getByRole('button', { name: '문제 없음' }))

    expect(await screen.findByRole('status')).toHaveTextContent(
      '처리할 신고가 없어요.',
    )
    expect(sent('/chat-reports/resolve', 'POST')[1].body).toStrictEqual({
      messageId: '0192f3a0-0000-7000-8000-000000000002',
      action: 'DISMISS',
    })
    expect(sent('/reports/resolve', 'POST')).toHaveLength(0)
  })

  it('구분을 바꿔도 처리 상태를 유지하고, 처리 끝 카드는 결과만 보이고 단추가 없다', async () => {
    const { user } = await renderPage('/contents/tier-list/reports')
    await screen.findByRole('article', { name: '무료시청의 댓글 신고' })

    await user.click(await screen.findByRole('button', { name: '채팅 신고 2' }))
    await screen.findByRole('article', { name: '졸린 펭귄의 채팅 신고' })

    await user.click(screen.getByRole('button', { name: '처리 끝' }))
    const done = within(
      await screen.findByRole('article', { name: '익명 고양이의 채팅 신고' }),
    )
    expect(done.getByText('위반 확인')).toBeInTheDocument()
    expect(done.queryByRole('button')).not.toBeInTheDocument()
    expect(
      screen.queryByRole('article', { name: '졸린 펭귄의 채팅 신고' }),
    ).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '댓글 신고 3' }))
    expect(
      await screen.findByRole('button', { name: '처리 끝', pressed: true }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('article', { name: '익명 고양이의 채팅 신고' }),
    ).not.toBeInTheDocument()
  })

  it('처리에 실패하면 카드가 남고 배너가 뜬다', async () => {
    server.use(
      http.post('*/v1/tier-list/chat-reports/resolve', () =>
        HttpResponse.json({ type: 'upstream-unavailable' }, { status: 502 }),
      ),
    )
    const { user } = await renderPage(CHAT_REPORTS)
    const card = within(
      await screen.findByRole('article', { name: '졸린 펭귄의 채팅 신고' }),
    )

    await user.click(card.getByRole('button', { name: '문제 없음' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '처리하지 못했어요.',
    )
    expect(
      screen.getByRole('article', { name: '졸린 펭귄의 채팅 신고' }),
    ).toBeInTheDocument()
  })
})
