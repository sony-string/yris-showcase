import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'
import ko from '@/locales/ko.json'
import { COWATCH_API_BASE_URL } from '@/lib/cowatch-launch'
import { setMockSignedIn } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { emitMockTierEvent, MOCK_TIER_BOARD_ID } from '@/mocks/tier-list'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'

/** 목 시드 댓글 id(`mocks/tier-list.ts` `seedComments`) — 지운 최상위(답글 5)·「D줄」·회원 최상위. */
const DELETED_ID = 1023
const D_ROW_ID = 1029
const MEMBER_TOP_ID = 1030

interface Recorded {
  method: string
  path: string
  search: URLSearchParams
  body: unknown
}

function recordRequests(): Recorded[] {
  const requests: Recorded[] = []
  server.events.on('request:start', async ({ request }) => {
    const url = new URL(request.url)
    const body =
      request.method === 'GET'
        ? undefined
        : await request
            .clone()
            .json()
            .catch(() => undefined)
    requests.push({
      method: request.method,
      path: url.pathname,
      search: url.searchParams,
      body,
    })
  })
  return requests
}

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

async function openComments() {
  await renderApp({ initialPath: `/event/tierlists/${MOCK_TIER_BOARD_ID}` })
  await screen.findByText('프리렌 S는 인정인데 던전밥이 S는 좀...')
  // 실시간 대역이 붙은 뒤에 보낸 이벤트만 화면에 닿는다(목 보는 사람 수 14 + 나).
  await screen.findByText('지금 15명이 보고 있어요')
}

function article(text: string) {
  const found = screen.getByText(text).closest('article')
  if (found === null) throw new Error(`댓글을 찾지 못했다: ${text}`)
  return within(found)
}

function articles() {
  const section = screen.getByRole('region', { name: /^댓글/ })
  return within(section).getAllByRole('article')
}

/** 다른 사람이 쓴 댓글 — 목 서버에 바로 보내 저장과 실시간 이벤트를 함께 일으킨다. */
async function postAsSomeoneElse(body: string, parentId?: number) {
  await fetch(
    `${COWATCH_API_BASE_URL}/v1/tier-boards/${MOCK_TIER_BOARD_ID}/comments`,
    {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        parentId,
        body,
        guestName: 'ㅇㅇ',
        password: '1234',
      }),
    },
  )
}

describe('좋아요', () => {
  it('liked: false에서 누르면 바로 aria-pressed=true·수 +1이고 PUT을 보낸다', async () => {
    const user = userEvent.setup()
    const requests = recordRequests()
    await openComments()

    await user.click(screen.getByRole('button', { name: '좋아요 128' }))

    const like = screen.getByRole('button', { name: '좋아요 129' })
    expect(like).toHaveAttribute('aria-pressed', 'true')
    await waitFor(() =>
      expect(
        requests.some((r) => r.method === 'PUT' && r.path.endsWith('/like')),
      ).toBe(true),
    )
  })

  it('PUT이 500이면 원래 값으로 돌아간다', async () => {
    const user = userEvent.setup()
    server.use(
      http.put('*/v1/tier-boards/:boardId/like', () =>
        HttpResponse.json({ type: 'internal', status: 500 }, { status: 500 }),
      ),
    )
    await openComments()

    await user.click(screen.getByRole('button', { name: '좋아요 128' }))

    await waitFor(() =>
      expect(
        screen.getByRole('button', { name: '좋아요 128' }),
      ).toHaveAttribute('aria-pressed', 'false'),
    )
  })
})

describe('댓글 보기', () => {
  it('첫 쪽은 최신순이고 회원 표시와 「삭제된 댓글입니다」를 그린다', async () => {
    await openComments()

    const [first, second, third] = articles()
    expect(first).toHaveTextContent('프리렌 S는 인정인데 던전밥이 S는 좀...')
    expect(
      within(first as HTMLElement).getByRole('img', { name: '회원' }),
    ).toBeInTheDocument()
    expect(second).toHaveTextContent('D줄 비어 있는 거 실화냐 누가 좀 채워 봐')
    expect(third).toHaveTextContent('삭제된 댓글입니다')
    expect(
      screen.getByRole('button', { name: ko['tierList.comment.more'] }),
    ).toBeInTheDocument()
  })

  it('replyCount 5 · 보인 3이면 「답글 2개 더 보기」로 나머지를 붙인다', async () => {
    const user = userEvent.setup()
    await openComments()

    await user.click(
      article('삭제된 댓글입니다').getByRole('button', {
        name: '답글 2개 더 보기',
      }),
    )

    expect(await screen.findByText('B 맞음')).toBeInTheDocument()
    expect(
      article('삭제된 댓글입니다').queryByRole('button', {
        name: /^답글 \d+개 더 보기$/,
      }),
    ).not.toBeInTheDocument()
  })

  it('휴대폰 시트 윗단을 30px 끌고 놓으면 열린 채 제자리이고, 200px 끌고 놓으면 시트가 닫힌다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    // 튕겨 닫기는 놓기 직전 속도로 가른다 — 동작 사이를 100ms씩 띄워 30px 끌기가 튕김으로 읽히지 않게 한다.
    const user = userEvent.setup({ delay: 100 })
    await renderApp({ initialPath: `/event/tierlists/${MOCK_TIER_BOARD_ID}` })
    await screen.findByText('지금 15명이 보고 있어요')
    await user.click(screen.getByRole('button', { name: /^댓글 \d+$/ }))
    const sheet = await screen.findByRole('dialog', { name: /^댓글/ })
    const heading = within(sheet).getByRole('heading', { name: /^댓글/ })
    const swipeDown = (distance: number) =>
      user.pointer([
        { keys: '[TouchA>]', target: heading, coords: { clientY: 40 } },
        {
          pointerName: 'TouchA',
          target: heading,
          coords: { clientY: 40 + distance },
        },
        { keys: '[/TouchA]', target: heading },
      ])

    await swipeDown(30)
    expect(sheet).toBeInTheDocument()
    expect(sheet.style.transform).toBe('')

    await swipeDown(200)
    await waitFor(() =>
      expect(
        screen.queryByRole('dialog', { name: /^댓글/ }),
      ).not.toBeInTheDocument(),
    )
  })
})

describe('새 댓글', () => {
  it('최상위 이벤트 2 · 답글 이벤트 1이면 「새 댓글 2개 불러오기」이고 부모 답글 수가 하나 오른다', async () => {
    await openComments()

    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'comment',
      id: 5001,
      parentId: null,
    })
    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'comment',
      id: 5002,
      parentId: null,
    })
    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'comment',
      id: 5003,
      parentId: DELETED_ID,
    })

    expect(
      await screen.findByRole('button', { name: '새 댓글 2개 불러오기' }),
    ).toBeInTheDocument()
    expect(
      article('삭제된 댓글입니다').getByRole('button', {
        name: '답글 3개 더 보기',
      }),
    ).toBeInTheDocument()
  })

  it('「새 댓글 N개 불러오기」를 누르면 ?after= 결과가 맨 위에 붙고 버튼이 사라진다', async () => {
    const user = userEvent.setup()
    const requests = recordRequests()
    await openComments()

    await postAsSomeoneElse('방금 온 댓글')
    await user.click(
      await screen.findByRole('button', { name: '새 댓글 1개 불러오기' }),
    )

    await waitFor(() => expect(articles()[0]).toHaveTextContent('방금 온 댓글'))
    expect(
      screen.queryByRole('button', { name: /^새 댓글/ }),
    ).not.toBeInTheDocument()
    const after = requests.find(
      (r) => r.method === 'GET' && r.search.has('after'),
    )
    expect(after?.search.get('after')).toBe('1030')
  })

  it('?after= 응답이 hasMore면 첫 쪽부터 다시 받는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.get('*/v1/tier-boards/:boardId/comments', ({ request }) =>
        new URL(request.url).searchParams.has('after')
          ? HttpResponse.json({ comments: [], hasMore: true })
          : undefined,
      ),
    )
    await openComments()
    const requests = recordRequests()
    emitMockTierEvent(MOCK_TIER_BOARD_ID, {
      t: 'comment',
      id: 5001,
      parentId: null,
    })

    await user.click(
      await screen.findByRole('button', { name: '새 댓글 1개 불러오기' }),
    )

    await waitFor(() =>
      expect(
        requests.filter(
          (r) =>
            r.method === 'GET' &&
            r.path.endsWith('/comments') &&
            [...r.search].length === 0,
        ),
      ).toHaveLength(1),
    )
  })
})

describe('쓰기', () => {
  it('비회원은 기본 이름이 채워진 채 비밀번호·본문을 보내고, 받은 댓글이 맨 위에 붙는다', async () => {
    const user = userEvent.setup()
    const requests = recordRequests()
    await openComments()

    expect(
      screen.getByRole('textbox', { name: ko['tierList.comment.name'] }),
    ).toHaveValue('졸린펭귄')
    await user.type(
      screen.getByLabelText(ko['tierList.comment.password']),
      '1234',
    )
    await user.type(
      screen.getByRole('textbox', { name: ko['tierList.comment.body'] }),
      '  첫 댓글  ',
    )
    await user.click(
      screen.getByRole('button', { name: ko['tierList.comment.submit'] }),
    )

    await waitFor(() => expect(articles()[0]).toHaveTextContent('첫 댓글'))
    const post = requests.find(
      (r) => r.method === 'POST' && r.path.endsWith('/comments'),
    )
    expect(post?.body).toMatchObject({
      body: '첫 댓글',
      guestName: '졸린펭귄',
      password: '1234',
    })
    expect(
      screen.getByRole('textbox', { name: ko['tierList.comment.body'] }),
    ).toHaveValue('')
  })

  it('쓴 뒤 같은 id 이벤트가 와도 새 댓글 수에 세지 않는다', async () => {
    const user = userEvent.setup()
    await openComments()

    await user.type(
      screen.getByLabelText(ko['tierList.comment.password']),
      '1234',
    )
    await user.type(
      screen.getByRole('textbox', { name: ko['tierList.comment.body'] }),
      '내 댓글',
    )
    await user.click(
      screen.getByRole('button', { name: ko['tierList.comment.submit'] }),
    )
    await waitFor(() => expect(articles()[0]).toHaveTextContent('내 댓글'))

    await screen.findByRole('heading', { name: /^댓글 31$/ })
    expect(
      screen.queryByRole('button', { name: /^새 댓글/ }),
    ).not.toBeInTheDocument()
  })

  it('로그인했으면 이름 칸 없이 「…로 남겨요」와 본문 칸만 보인다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: `/event/tierlists/${MOCK_TIER_BOARD_ID}` })

    expect(
      await screen.findByRole('textbox', { name: 'meowing로 남겨요' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('textbox', { name: ko['tierList.comment.name'] }),
    ).not.toBeInTheDocument()
    expect(
      screen.queryByLabelText(ko['tierList.comment.password']),
    ).not.toBeInTheDocument()
  })

  it('최상위 댓글의 「답글 달기」를 누르면 그 댓글 바로 아래에 쓰기 칸이 열리고 초점이 가며, 등록하면 parentId를 싣고 그 부모 답글 끝에 붙은 뒤 칸이 닫힌다', async () => {
    const user = userEvent.setup()
    const requests = recordRequests()
    await openComments()
    const parent = article('프리렌 S는 인정인데 던전밥이 S는 좀...')

    await user.click(
      parent.getByRole('button', { name: ko['tierList.comment.reply'] }),
    )

    const replyBody = parent.getByRole('textbox', {
      name: ko['tierList.comment.body'],
    })
    expect(replyBody).toHaveFocus()
    // 답글 목록보다 앞 — 그 댓글 바로 아래다.
    expect(
      replyBody.compareDocumentPosition(
        parent.getByText('던전밥 S 맞음 반박 안 받음'),
      ) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    // 맨 위 쓰기 칸은 최상위 댓글용으로 그대로 있다.
    expect(
      screen.getAllByRole('textbox', { name: ko['tierList.comment.body'] }),
    ).toHaveLength(2)

    await user.type(
      parent.getByLabelText(ko['tierList.comment.password']),
      '1234',
    )
    await user.type(replyBody, '답글이에요')
    await user.click(
      parent.getByRole('button', { name: ko['tierList.comment.submit'] }),
    )

    await waitFor(() =>
      expect(parent.getByText('답글이에요')).toBeInTheDocument(),
    )
    const post = requests.find(
      (r) => r.method === 'POST' && r.path.endsWith('/comments'),
    )
    expect(post?.body).toMatchObject({
      parentId: MEMBER_TOP_ID,
      body: '답글이에요',
    })
    expect(
      parent.queryByRole('textbox', { name: ko['tierList.comment.body'] }),
    ).not.toBeInTheDocument()
  })

  it('휴대폰 시트에서 「답글 달기」를 누르면 아래 칸이 「{이름}님에게 답글」 칸으로 바뀌고 그 댓글이 강조되며, 취소하면 쓰던 본문 그대로 최상위 쓰기 칸이 다시 보인다', async () => {
    setMatchingMediaQueries(['(pointer: coarse)'])
    const user = userEvent.setup()
    await renderApp({ initialPath: `/event/tierlists/${MOCK_TIER_BOARD_ID}` })
    await screen.findByText('지금 15명이 보고 있어요')
    await user.click(screen.getByRole('button', { name: /^댓글 \d+$/ }))
    await screen.findByText('프리렌 S는 인정인데 던전밥이 S는 좀...')
    await user.type(
      screen.getByRole('textbox', { name: ko['tierList.comment.body'] }),
      '쓰던 댓글',
    )
    const parent = article('프리렌 S는 인정인데 던전밥이 S는 좀...')

    await user.click(
      parent.getByRole('button', { name: ko['tierList.comment.reply'] }),
    )

    // 보이는 본문 칸은 아래 칸 자리의 답글 쓰기 칸 하나뿐이다 — 목록 안(댓글 아래)에는 열지 않는다.
    const replyBody = screen.getByRole('textbox', {
      name: ko['tierList.comment.body'],
    })
    expect(replyBody).toHaveFocus()
    expect(replyBody).toHaveValue('')
    expect(replyBody.closest('article')).toBeNull()
    expect(replyBody.closest('form')).toHaveTextContent('애니고인물님에게 답글')
    expect(
      screen
        .getByText('프리렌 S는 인정인데 던전밥이 S는 좀...')
        .closest('article'),
    ).toHaveAttribute('aria-current', 'true')

    await user.click(screen.getByRole('button', { name: ko['common.cancel'] }))

    expect(
      screen.getByRole('textbox', { name: ko['tierList.comment.body'] }),
    ).toHaveValue('쓰던 댓글')
    expect(
      screen
        .getByText('프리렌 S는 인정인데 던전밥이 S는 좀...')
        .closest('article'),
    ).not.toHaveAttribute('aria-current')
  })
})

describe('삭제', () => {
  it('비밀번호가 틀리면(403 wrong-password) 창을 닫지 않고 「비밀번호가 맞지 않아요」다', async () => {
    const user = userEvent.setup()
    await openComments()

    await user.click(
      article('D줄 비어 있는 거 실화냐 누가 좀 채워 봐').getByRole('button', {
        name: 'ㅇㅇ님의 댓글 삭제',
      }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(
      dialog.getByLabelText(ko['tierList.comment.password']),
      '0000',
    )
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.delete.confirm'] }),
    )

    expect(await dialog.findByRole('alert')).toHaveTextContent(
      '비밀번호가 맞지 않아요',
    )
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('비밀번호가 4~32자가 아니면 보내지 않고 「비밀번호가 맞지 않아요」다', async () => {
    const user = userEvent.setup()
    await openComments()
    const requests = recordRequests()

    await user.click(
      article('D줄 비어 있는 거 실화냐 누가 좀 채워 봐').getByRole('button', {
        name: 'ㅇㅇ님의 댓글 삭제',
      }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(
      dialog.getByLabelText(ko['tierList.comment.password']),
      '12',
    )
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.delete.confirm'] }),
    )

    expect(await dialog.findByRole('alert')).toHaveTextContent(
      '비밀번호가 맞지 않아요',
    )
    expect(requests.some((r) => r.path.endsWith('/deletion'))).toBe(false)
  })

  it('답글 있는 최상위 댓글을 지우면 「삭제된 댓글입니다」로 남고 댓글 수가 하나 준다', async () => {
    const user = userEvent.setup()
    await openComments()
    await postAsSomeoneElse('답글 하나', D_ROW_ID)
    const dRow = article('D줄 비어 있는 거 실화냐 누가 좀 채워 봐')
    await dRow.findByRole('button', { name: '답글 1개 더 보기' })
    const before =
      screen.getByRole('heading', { name: /^댓글 \d+$/ }).textContent ?? ''

    await user.click(dRow.getByRole('button', { name: 'ㅇㅇ님의 댓글 삭제' }))
    const dialog = within(await screen.findByRole('dialog'))
    await user.type(
      dialog.getByLabelText(ko['tierList.comment.password']),
      '1234',
    )
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.delete.confirm'] }),
    )

    await waitFor(() =>
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument(),
    )
    expect(articles()[1]).toHaveTextContent('삭제된 댓글입니다')
    const count = (text: string) => Number(text.replace(/\D/g, ''))
    expect(
      count(
        screen.getByRole('heading', { name: /^댓글 \d+$/ }).textContent ?? '',
      ),
    ).toBe(count(before) - 1)
  })
})

describe('신고', () => {
  it('기타를 골랐는데 직접 입력이 비었으면 보내지 않고 안내한다', async () => {
    const user = userEvent.setup()
    const requests = recordRequests()
    await openComments()

    await user.click(
      article('D줄 비어 있는 거 실화냐 누가 좀 채워 봐').getByRole('button', {
        name: 'ㅇㅇ님의 댓글 신고',
      }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    await user.click(
      dialog.getByRole('radio', { name: ko['tierList.report.other'] }),
    )
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.report.submit'] }),
    )

    expect(
      await dialog.findByText('기타를 고르면 내용을 적어 주세요'),
    ).toBeInTheDocument()
    expect(requests.some((r) => r.path.endsWith('/reports'))).toBe(false)
  })

  it('200이면 결과와 관계없이 중립 확인 문구와 닫기만 보인다', async () => {
    const user = userEvent.setup()
    const requests = recordRequests()
    await openComments()

    await user.click(
      article('D줄 비어 있는 거 실화냐 누가 좀 채워 봐').getByRole('button', {
        name: 'ㅇㅇ님의 댓글 신고',
      }),
    )
    const dialog = within(await screen.findByRole('dialog'))
    await user.click(
      dialog.getByRole('button', { name: ko['tierList.report.submit'] }),
    )

    expect(
      await dialog.findByText('신고를 받았어요. 확인한 뒤 처리할게요'),
    ).toBeInTheDocument()
    expect(
      dialog.getByRole('button', { name: ko['tierList.report.close'] }),
    ).toBeInTheDocument()
    const report = requests.find((r) => r.path.endsWith('/reports'))
    expect(report?.body).toMatchObject({ reason: 'ABUSE' })
  })
})
