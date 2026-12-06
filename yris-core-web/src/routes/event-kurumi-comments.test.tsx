import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, describe, expect, it } from 'vitest'
import { setMockSignedIn } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'

function givenSignedIn() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

function givenGuest() {
  useAuthStore.getState().clear()
}

/** 댓글 쓰기 요청만 기록한다 — 본문과 인증·방문자 헤더. */
function recordCommentPosts() {
  const posts: {
    body: unknown
    hasAuthorization: boolean
  }[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (
      request.method !== 'POST' ||
      url.pathname !== '/v1/events/kurumi/comments'
    ) {
      return
    }
    void request
      .clone()
      .json()
      .then((body: unknown) =>
        posts.push({
          body,
          hasAuthorization: request.headers.has('Authorization'),
        }),
      )
  })
  return posts
}

/** 목록 요청의 쪽 인자만 기록한다. */
function recordListRequests() {
  const requests: { cursor: string | null; limit: string | null }[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (
      request.method !== 'GET' ||
      url.pathname !== '/v1/events/kurumi/comments'
    ) {
      return
    }
    requests.push({
      cursor: url.searchParams.get('cursor'),
      limit: url.searchParams.get('limit'),
    })
  })
  return requests
}

/** 훈수 댓글은 결과 아래에 붙는다 — 결과가 곧바로 보이는 친구 결과 주소(게임 2)로 연다. */
const FRIEND_RESULT = '/event/kurumi/quiz?t=kurumi'

async function openComments(path = FRIEND_RESULT) {
  const user = userEvent.setup()
  await renderApp({ initialPath: path })
  const list = await screen.findByRole('list', { name: '훈수 목록' })
  return { user, list }
}

/** 목록의 줄들 — 최신이 맨 앞이다. */
function rows(list: HTMLElement) {
  return within(list).getAllByRole('listitem')
}

/** 본문은 붙여 넣는다 — 한 글자씩 치면 글자마다 폼이 다시 그려져 긴 글에서 시간 초과에 닿는다. */
async function writeComment(
  user: ReturnType<typeof userEvent.setup>,
  content: string,
) {
  await user.click(screen.getByLabelText('훈수 한마디'))
  await user.paste(content)
  await user.click(screen.getByRole('button', { name: '남기기' }))
}

describe('EventKurumiPage 결과 아래 훈수 댓글', () => {
  afterEach(() => {
    server.events.removeAllListeners()
  })

  it('훈수는 최신순으로 20개씩 묻고 쪽이 짧아도 다음 쪽이 있으면 더 보기로 나머지를 잇는다', async () => {
    givenGuest()
    const pageRequests = recordListRequests()
    const { user, list } = await openComments()

    // 첫 쪽 20개 중 탈퇴 회원 댓글 하나가 빠져 19개다 — 개수가 아니라 nextCursor로 끝을 가른다.
    expect(rows(list)).toHaveLength(19)
    expect(rows(list)[0]).toHaveTextContent('물타기 하다가 바다 됐어요')
    await user.click(screen.getByRole('button', { name: '더 보기' }))

    await waitFor(() => expect(rows(list)).toHaveLength(24))
    expect(pageRequests).toStrictEqual([
      { cursor: null, limit: '20' },
      { cursor: '6', limit: '20' },
    ])
    expect(
      screen.queryByRole('button', { name: '더 보기' }),
    ).not.toBeInTheDocument()
  })

  it('훈수가 하나도 없으면 빈 상태 안내를 보인다', async () => {
    givenGuest()
    server.use(
      http.get('*/v1/events/kurumi/comments', () =>
        HttpResponse.json({ items: [], nextCursor: null }),
      ),
    )
    await renderApp({ initialPath: FRIEND_RESULT })

    expect(await screen.findByText('아직 훈수가 없어요')).toBeInTheDocument()
  })

  it('게임 1 친구 결과 아래에도 같은 훈수 목록이 붙는다', async () => {
    givenGuest()
    const { list } = await openComments(
      '/event/kurumi/trade?r=r.1000.27.21345678.audGod',
    )

    expect(
      screen.getByRole('region', { name: '쿠루미에게 훈수하기' }),
    ).toContainElement(list)
    expect(rows(list)[0]).toHaveTextContent('물타기 하다가 바다 됐어요')
  })

  it('훈수마다 쓴 사람의 게임 결과를 어느 게임인지와 함께 보인다 — FX 게임은 결과·칭호·최고 잔고, 성향 테스트는 닮은 인물이고 결과 없이 쓴 훈수에는 결과 줄이 없다', async () => {
    givenGuest()
    const { list } = await openComments()

    const trade = within(rows(list)[0])
    expect(trade.getByText('청산이냐 개부자냐')).toBeInTheDocument()
    expect(
      trade.getByText('개부자 · 고용지표의 신 · 최고 21,040,000엔'),
    ).toBeInTheDocument()
    const quiz = within(rows(list)[1])
    expect(quiz.getByText('투자 성향')).toBeInTheDocument()
    expect(quiz.getByText('모치코 닮음')).toBeInTheDocument()
    // 세 번째 줄(23번, 목 회원 본인)은 결과 없이 쓴 훈수다.
    expect(rows(list)[2]).toHaveTextContent('오늘도 떡상 기원합니다')
    expect(rows(list)[2]).not.toHaveTextContent(/청산이냐 개부자냐|투자 성향/)
  })

  it('무한 모드 결과가 남은 훈수는 꼬리표에 무한이 붙고 개부자가 은퇴로 보인다', async () => {
    givenGuest()
    server.use(
      http.get('*/v1/events/kurumi/comments', () =>
        HttpResponse.json({
          items: [
            {
              id: 1,
              authorType: 'GUEST',
              authorName: '은퇴자',
              authorCode: null,
              content: '먼저 갑니다',
              createdAt: '2026-10-28T12:34:56Z',
              mine: false,
              result: {
                game: 'TRADE',
                code: 'er.25.5120.3400000000.towerMansion',
              },
            },
          ],
          nextCursor: null,
        }),
      ),
    )
    const { list } = await openComments(FRIEND_RESULT)

    expect(rows(list)[0]).toHaveTextContent('청산이냐 개부자냐 · 무한')
    expect(rows(list)[0]).toHaveTextContent(
      '은퇴 · 타워맨션 현금 구매자 · 최고 3,400,000,000엔',
    )
  })

  it('쿠루미 아닌 인물로 한 FX 게임 결과가 남은 훈수는 꼬리표에 인물 이름이 붙고(무한이면 「· 무한」까지) 칭호가 그 인물 문구로 보인다', async () => {
    givenGuest()
    const comment = {
      authorType: 'GUEST',
      authorCode: null,
      createdAt: '2026-11-16T12:34:56Z',
      mine: false,
    }
    server.use(
      http.get('*/v1/events/kurumi/comments', () =>
        HttpResponse.json({
          items: [
            {
              ...comment,
              id: 1,
              authorName: '메부키팬',
              content: '외침 반대로 탔어요',
              result: {
                game: 'TRADE',
                code: 'r.500.170.21000000.recovered.mebuki',
              },
            },
            {
              ...comment,
              id: 2,
              authorName: '모치코팬',
              content: '억만장자 은퇴',
              result: {
                game: 'TRADE',
                code: 'er.100.300.5000000000.towerMansion.mochiko',
              },
            },
          ],
          nextCursor: null,
        }),
      ),
    )
    const { list } = await openComments(FRIEND_RESULT)

    const mebuki = within(rows(list)[0])
    expect(mebuki.getByText('청산이냐 개부자냐 · 메부키')).toBeInTheDocument()
    expect(
      mebuki.getByText('개부자 · 부자 되기 시합 우승 · 최고 21,000,000엔'),
    ).toBeInTheDocument()
    const mochiko = within(rows(list)[1])
    expect(
      mochiko.getByText('청산이냐 개부자냐 · 모치코 · 무한'),
    ).toBeInTheDocument()
    expect(
      mochiko.getByText('은퇴 · 타워맨션 현금 구매자 · 최고 5,000,000,000엔'),
    ).toBeInTheDocument()
  })

  it('모르는 게임·읽을 수 없는 결과·결과 칸이 없는 훈수는 결과 줄 없이 본문만 보이고 목록은 그대로 그려진다', async () => {
    givenGuest()
    const guest = {
      authorType: 'GUEST',
      authorName: '손님',
      authorCode: null,
      createdAt: '2026-10-28T12:34:56Z',
      mine: false,
    }
    server.use(
      http.get('*/v1/events/kurumi/comments', () =>
        HttpResponse.json({
          items: [
            {
              ...guest,
              id: 5,
              content: '모르는 게임',
              result: { game: 'SLOT', code: '777' },
            },
            // 개부자인데 최고 잔고가 목표(2,000만 엔)에 못 미친다 — 공유 주소에서도 버리는 기록이다.
            {
              ...guest,
              id: 4,
              content: '어긋난 기록',
              result: { game: 'TRADE', code: 'r.1000.172.100.nfpGod' },
            },
            {
              ...guest,
              id: 3,
              content: '모르는 인물',
              result: { game: 'QUIZ', code: 'mother' },
            },
            { ...guest, id: 2, content: '모양이 다른 결과', result: 'TRADE' },
            { ...guest, id: 1, content: '결과 칸 없음' },
          ],
          nextCursor: null,
        }),
      ),
    )
    const { list } = await openComments()

    expect(rows(list)).toHaveLength(5)
    expect(list).toHaveTextContent('모르는 게임')
    expect(list).toHaveTextContent('결과 칸 없음')
    expect(list).not.toHaveTextContent(/청산이냐 개부자냐|투자 성향|닮음|최고/)
  })

  it('친구 결과 화면에는 결과가 같이 남는다는 안내가 없고 훈수는 결과 없이 남는다', async () => {
    givenGuest()
    const posts = recordCommentPosts()
    const { user, list } = await openComments()

    expect(
      screen.queryByText('이 결과가 훈수에 같이 남아요.'),
    ).not.toBeInTheDocument()
    await user.type(screen.getByLabelText('이름'), '구경꾼')
    await writeComment(user, '저도 해 보고 올게요')

    await waitFor(() =>
      expect(rows(list)[0]).toHaveTextContent('저도 해 보고 올게요'),
    )
    expect(rows(list)[0]).not.toHaveTextContent(/청산이냐 개부자냐|투자 성향/)
    expect(posts).toStrictEqual([
      {
        body: { content: '저도 해 보고 올게요', guestName: '구경꾼' },
        hasAuthorization: false,
      },
    ])
  })

  it('비회원은 이름을 적어 훈수를 남기고 「이름 · 비회원」으로 보인다', async () => {
    givenGuest()
    const posts = recordCommentPosts()
    const { user, list } = await openComments()

    await user.type(screen.getByLabelText('이름'), '  개미투자자 ')
    await writeComment(user, '손절 타이밍은 지금')

    await waitFor(() =>
      expect(rows(list)[0]).toHaveTextContent('손절 타이밍은 지금'),
    )
    const newest = within(rows(list)[0])
    expect(newest.getByText('개미투자자')).toBeInTheDocument()
    expect(newest.getByText('· 비회원')).toBeInTheDocument()
    expect(
      newest.queryByRole('button', { name: /삭제/ }),
    ).not.toBeInTheDocument()
    expect(screen.getByLabelText('훈수 한마디')).toHaveValue('')
    expect(posts).toStrictEqual([
      {
        body: { content: '손절 타이밍은 지금', guestName: '개미투자자' },
        hasAuthorization: false,
      },
    ])
  })

  it('비회원은 2~12자 이름 없이는 훈수를 남길 수 없다', async () => {
    givenGuest()
    const { user } = await openComments()
    const submit = screen.getByRole('button', { name: '남기기' })
    const name = screen.getByLabelText('이름')

    await user.type(screen.getByLabelText('훈수 한마디'), '존버는 승리한다')
    expect(submit).toBeDisabled()
    await user.type(name, '개')
    expect(submit).toBeDisabled()
    await user.type(name, '미왕국의주민입니다만요요')
    expect(submit).toBeDisabled()
    expect(screen.getByText('이름은 2~12자로 적어 주세요')).toBeInTheDocument()
    await user.clear(name)
    await user.type(name, '개미')
    expect(submit).toBeEnabled()
  })

  it('회원은 이름 칸 없이 지금 닉네임으로 남기고 자기 훈수에만 삭제 버튼이 보인다', async () => {
    givenSignedIn()
    const posts = recordCommentPosts()
    const { user, list } = await openComments()

    expect(screen.queryByLabelText('이름')).not.toBeInTheDocument()
    await writeComment(user, '분할 매수가 답')

    await waitFor(() =>
      expect(rows(list)[0]).toHaveTextContent('분할 매수가 답'),
    )
    const newest = within(rows(list)[0])
    expect(newest.getByText('meowing')).toBeInTheDocument()
    expect(newest.getByText('#184233')).toBeInTheDocument()
    expect(
      newest.getByRole('button', { name: 'meowing#184233 님의 훈수 삭제' }),
    ).toBeInTheDocument()
    expect(
      within(rows(list)[1]).queryByRole('button', { name: /삭제/ }),
    ).not.toBeInTheDocument()
    expect(posts).toStrictEqual([
      {
        body: { content: '분할 매수가 답' },
        hasAuthorization: true,
      },
    ])
  })

  it('30초 안에 다시 쓰면 「30초 뒤에 다시 쓸 수 있어요」를 보인다', async () => {
    givenGuest()
    const { user, list } = await openComments()
    await user.type(screen.getByLabelText('이름'), '단타왕')
    await writeComment(user, '첫 훈수')
    await waitFor(() => expect(rows(list)[0]).toHaveTextContent('첫 훈수'))

    await writeComment(user, '두 번째 훈수')

    expect(
      await screen.findByText('30초 뒤에 다시 쓸 수 있어요.'),
    ).toHaveAttribute('role', 'alert')
    expect(rows(list)[0]).toHaveTextContent('첫 훈수')
  })

  it('그 밖의 실패는 남기지 못했다는 안내를 보이고 쓴 글을 지우지 않는다', async () => {
    givenGuest()
    server.use(
      http.post('*/v1/events/kurumi/comments', () =>
        HttpResponse.json(
          { type: 'internal-error', title: 'error', status: 500 },
          { status: 500 },
        ),
      ),
    )
    const { user } = await openComments()
    await user.type(screen.getByLabelText('이름'), '개미')
    await writeComment(user, '실패할 훈수')

    expect(
      await screen.findByText(
        '훈수를 남기지 못했어요. 잠시 뒤 다시 시도해 주세요.',
      ),
    ).toHaveAttribute('role', 'alert')
    expect(screen.getByLabelText('훈수 한마디')).toHaveValue('실패할 훈수')
  })

  it('HTML처럼 생긴 글도 태그가 아니라 글자 그대로 보이고 줄바꿈이 살아 있다', async () => {
    givenGuest()
    const { user, list } = await openComments()
    await user.type(screen.getByLabelText('이름'), '해커')
    await writeComment(user, '<b>굵게</b>\n<img src=x onerror=alert(1)>')

    await waitFor(() => expect(rows(list)[0]).toHaveTextContent('<b>굵게</b>'))
    const newest = rows(list)[0]
    expect(newest.querySelector('b')).toBeNull()
    expect(newest.querySelector('img')).toBeNull()
    expect(
      within(newest).getByText(
        (_, element) =>
          element?.tagName === 'P' &&
          element.textContent === '<b>굵게</b>\n<img src=x onerror=alert(1)>',
      ),
    ).toBeInTheDocument()
  })

  it('신고는 확인 창을 거쳐 보내고 알림 막대로 알린다', async () => {
    givenGuest()
    const { user, list } = await openComments()

    await user.click(
      within(rows(list)[0]).getByRole('button', { name: /훈수 신고/ }),
    )
    const dialog = await screen.findByRole('alertdialog', {
      name: '이 훈수를 신고할까요?',
    })
    await user.click(within(dialog).getByRole('button', { name: '신고하기' }))

    expect(await screen.findByText('신고했어요.')).toBeInTheDocument()
    expect(rows(list)[0]).toHaveTextContent('물타기 하다가 바다 됐어요')
  })

  it('그새 가려진 훈수를 신고하면 가림 결과를 받아 목록에서 걷는다', async () => {
    givenGuest()
    const { user, list } = await openComments()
    server.use(
      http.post('*/v1/events/kurumi/comments/:id/reports', () =>
        HttpResponse.json({ hidden: true }),
      ),
      http.get('*/v1/events/kurumi/comments', () =>
        HttpResponse.json({ items: [], nextCursor: null }),
      ),
    )

    await user.click(
      within(rows(list)[0]).getByRole('button', { name: /훈수 신고/ }),
    )
    const dialog = await screen.findByRole('alertdialog')
    await user.click(within(dialog).getByRole('button', { name: '신고하기' }))

    expect(
      await screen.findByText('신고가 모여 이 훈수를 가렸어요.'),
    ).toBeInTheDocument()
    expect(await screen.findByText('아직 훈수가 없어요')).toBeInTheDocument()
  })

  it('회원은 자기 훈수를 확인 창을 거쳐 지운다', async () => {
    givenSignedIn()
    const { user, list } = await openComments()
    expect(within(list).getAllByText('meowing')).toHaveLength(1)

    await user.click(
      screen.getByRole('button', { name: 'meowing#184233 님의 훈수 삭제' }),
    )
    const dialog = await screen.findByRole('alertdialog', {
      name: '훈수를 지울까요?',
    })
    await user.click(within(dialog).getByRole('button', { name: '지우기' }))

    expect(await screen.findByText('훈수를 지웠어요.')).toBeInTheDocument()
    await waitFor(() =>
      expect(within(list).queryByText('meowing')).not.toBeInTheDocument(),
    )
  })

  it('비회원에게는 어떤 훈수에도 삭제 버튼이 없다', async () => {
    givenGuest()
    const { list } = await openComments()

    expect(within(list).getAllByText('meowing')).toHaveLength(1)
    expect(
      screen.queryByRole('button', { name: /훈수 삭제/ }),
    ).not.toBeInTheDocument()
  })
})
