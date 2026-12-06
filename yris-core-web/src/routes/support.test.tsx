import { afterEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { inquiryCategories, setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 고객센터 페이지 — 창구 목록·폼 조립·접수·로그인 유도.
 *
 * 회원과 비회원이 **서로 다른 엔드포인트**를 쓰므로 어느 경로로 나갔는지가 거의 모든 케이스의
 * 단언에 들어간다. 그래서 요청을 경로별로 모아 두고 개수까지 본다 — "화면은 맞는데 비회원
 * 경로로 물었다"가 화면만 봐서는 드러나지 않는다.
 */

interface RecordedRequest {
  method: string
  url: string
  body?: Record<string, unknown>
}

const requests: RecordedRequest[] = []

server.events.on('request:start', async ({ request }) => {
  if (!request.url.includes('inquir')) return
  requests.push({
    method: request.method,
    url: request.url,
    body:
      request.method === 'POST'
        ? ((await request.clone().json()) as Record<string, unknown>)
        : undefined,
  })
})

afterEach(() => {
  requests.length = 0
})

function categoryRequests(scope: 'member' | 'visitor') {
  return requests.filter(
    (request) =>
      request.url.includes('/inquiry-categories') &&
      !request.url.includes('/form') &&
      request.url.includes('/visitors/') === (scope === 'visitor'),
  )
}

function formRequests() {
  return requests.filter((request) => request.url.includes('/form'))
}

function submissions() {
  return requests.filter((request) => request.method === 'POST')
}

async function renderSupport(
  options: { signedIn?: boolean; path?: string } = {},
) {
  if (options.signedIn === true) setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: options.path ?? '/support' })
  await screen.findByRole('heading', { name: ko['support.page.title'] })
  return rendered
}

function chips() {
  return within(
    screen.getByRole('list', { name: ko['support.page.categoryLabel'] }),
  ).getAllByRole('button')
}

function chip(label: string) {
  return screen.getByRole('button', { name: label })
}

const KO_LABELS = inquiryCategories.map((category) => category.label.ko)

describe('창구 목록', () => {
  it('로그인 사용자는 회원 목록을 한 번 받고 시드 순서로 본다', async () => {
    await renderSupport({ signedIn: true })

    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))
    expect(chips().map((button) => button.textContent)).toEqual(KO_LABELS)
    expect(categoryRequests('member')).toHaveLength(1)
    expect(categoryRequests('visitor')).toHaveLength(0)
    expect(
      screen.getByText(ko['support.page.subtitle.member']),
    ).toBeInTheDocument()
  })

  // 창구는 전부 비회원에게 열려 있다 — 두 경로가 같은 목록을 같은 순서로 본다.
  it('비로그인 사용자는 비회원 목록을 받고 회원과 같은 창구를 본다', async () => {
    await renderSupport()

    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))
    expect(chips().map((button) => button.textContent)).toEqual(KO_LABELS)
    expect(categoryRequests('visitor')).toHaveLength(1)
    expect(categoryRequests('member')).toHaveLength(0)
    expect(
      screen.getByText(ko['support.page.subtitle.visitor']),
    ).toBeInTheDocument()
  })

  it('창구를 고르기 전에는 입력 항목이 하나도 없다', async () => {
    await renderSupport({ signedIn: true })

    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))
    expect(screen.queryAllByRole('textbox')).toHaveLength(0)
    expect(
      screen.getByText(ko['support.page.pickCategory']),
    ).toBeInTheDocument()
  })

  // 부팅 refresh 가 끝나기 전에 목록을 부르면 로그인 사용자가 비회원 목록을 받고, refresh 가
  // 끝난 뒤 한 번 더 부르게 된다. 라우트가 세션 확정을 기다리는 이유가 이것이다.
  it('부팅 세션이 늦게 확정돼도 회원 경로로 한 번만 나간다', async () => {
    setMockSignedIn(true)
    server.use(
      http.post('*/auth/refresh', async () => {
        await delay(50)
        return HttpResponse.json({ accessToken: 'mock-access-token' })
      }),
    )

    await renderApp({ initialPath: '/support' })
    await screen.findByRole('heading', { name: ko['support.page.title'] })

    await waitFor(() => expect(categoryRequests('member')).toHaveLength(1))
    expect(categoryRequests('visitor')).toHaveLength(0)
  })

  it('목록 조회가 실패하면 그 자리에 오류와 다시 시도를 둔다', async () => {
    server.use(
      http.get('*/v1/visitors/inquiry-categories', () =>
        HttpResponse.json({}, { status: 500 }),
      ),
    )
    const user = userEvent.setup()
    await renderSupport()

    expect(
      await screen.findByText(ko['common.error.temporary']),
    ).toBeInTheDocument()

    server.resetHandlers()
    await user.click(screen.getByRole('button', { name: ko['common.retry'] }))

    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))
  })
})

describe('창구 선택', () => {
  it('창구를 고르면 그 폼 정의를 한 번 받아 필드와 제출 문구를 그린다', async () => {
    const user = userEvent.setup()
    await renderSupport({ signedIn: true })
    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))

    await user.click(chip('버그 리포트'))

    expect(
      await screen.findByRole('textbox', { name: /^내용/ }),
    ).toBeInTheDocument()
    expect(
      screen.getByPlaceholderText(ko['support.placeholder.bug-report.content']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['support.submit.bug-report'] }),
    ).toBeInTheDocument()
    expect(formRequests()).toHaveLength(1)
  })

  // 같은 `content` 칸이라도 창구마다 이름이 다르고, 선택 사항이면 그 사실이 라벨에 붙는다.
  it('창구별 라벨과 선택 표시를 붙이고, 입력 안내가 없는 칸은 비워 둔다', async () => {
    await renderSupport({
      signedIn: true,
      path: '/support?category=anime-request',
    })

    const title = await screen.findByRole('textbox', {
      name: ko['support.field.requestedAnimeTitle'],
    })
    // 작품명에는 입력 안내 키가 없다 — 속성 자체를 두지 않는다.
    expect(title).not.toHaveAttribute('placeholder')
    expect(
      screen.getByRole('textbox', {
        name: `${ko['support.field.anime-request.content']} ${ko['support.field.optional']}`,
      }),
    ).toBeInTheDocument()
  })

  // 예전에 회원 전용이던 창구다 — 비로그인으로 눌러도 로그인 안내 없이 폼이 바로 열린다.
  it('비로그인으로 버그 리포트를 눌러도 폼이 바로 열린다', async () => {
    const user = userEvent.setup()
    const { router } = await renderSupport()
    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))

    await user.click(chip('버그 리포트'))

    expect(
      await screen.findByRole('textbox', { name: /^내용/ }),
    ).toBeInTheDocument()
    expect(router.state.location.search).toEqual({ category: 'bug-report' })
  })

  // 목록에 없는 슬러그와 비회원에게 막힌 슬러그를 같게 다룬다 — 둘 다 "고르지 않음"이다.
  it('주소의 창구가 목록에 없으면 선택 없이 연다', async () => {
    await renderSupport({ path: '/support?category=made-up-slug' })

    await waitFor(() => expect(chips()).toHaveLength(KO_LABELS.length))
    expect(
      screen.getByText(ko['support.page.pickCategory']),
    ).toBeInTheDocument()
    expect(formRequests()).toHaveLength(0)
  })

  // 예전에는 비회원에게 막힌 창구였다 — 이제는 주소로 바로 들어와도 폼이 선다.
  it('비로그인으로 주소에 버그 리포트를 담고 들어오면 폼이 선다', async () => {
    await renderSupport({ path: '/support?category=bug-report' })

    expect(
      await screen.findByRole('textbox', { name: /^내용/ }),
    ).toBeInTheDocument()
    expect(formRequests()).toHaveLength(1)
  })

  it('창구를 바꾸면 이전 입력을 버린다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })

    const content = await screen.findByRole('textbox', { name: /^내용/ })
    await user.type(content, '쓰다 만 내용')
    await user.click(chip('제휴 문의'))
    await screen.findByRole('textbox', { name: /^제목/ })
    await user.click(chip('기타'))

    await waitFor(() => {
      expect(screen.getByRole('textbox', { name: /^내용/ })).toHaveValue('')
    })
  })

  // 언어는 문구를 갈 뿐 사용자가 쓴 내용을 무효로 만들지 않는다.
  it('표시 언어를 바꾸면 목록과 폼을 다시 받되 입력은 남는다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })
    const content = await screen.findByRole('textbox', { name: /^내용/ })
    await user.type(content, '남아 있어야 한다')

    await user.selectOptions(
      screen.getByRole('combobox', { name: ko['nav.language'] }),
      'en',
    )

    expect(
      await screen.findByRole('textbox', { name: /^Details/ }),
    ).toHaveValue('남아 있어야 한다')
    await waitFor(() => {
      expect(
        categoryRequests('visitor').some((request) =>
          request.url.includes('lang=en'),
        ),
      ).toBe(true)
    })
    expect(
      formRequests().some((request) => request.url.includes('lang=en')),
    ).toBe(true)
    expect(screen.getByText(en['support.page.title'])).toBeInTheDocument()
  })

  it('폼 정의가 404 면 이용할 수 없다고 알리고 목록을 다시 받는다', async () => {
    server.use(
      http.get('*/v1/visitors/inquiry-categories/:slug/form', () =>
        HttpResponse.json(
          {
            type: 'inquiry-category-not-found',
            title: 'not found',
            status: 404,
            instance: '/mock',
          },
          { status: 404 },
        ),
      ),
    )
    await renderSupport({ path: '/support?category=other' })

    expect(
      await screen.findByText(ko['support.error.unavailable']),
    ).toBeInTheDocument()
    await waitFor(() => expect(categoryRequests('visitor')).toHaveLength(2))
  })

  it('폼 정의에 모르는 입력 종류가 있으면 폼 대신 업데이트 안내를 보인다', async () => {
    server.use(
      http.get('*/v1/visitors/inquiry-categories/:slug/form', () =>
        HttpResponse.json({
          slug: 'other',
          fields: [
            {
              name: 'score',
              kind: 'rating',
              required: true,
              maxLength: null,
              options: null,
            },
          ],
        }),
      ),
    )
    await renderSupport({ path: '/support?category=other' })

    expect(
      await screen.findByText(ko['support.error.needsUpdate']),
    ).toBeInTheDocument()
    expect(chips()).toHaveLength(KO_LABELS.length)
  })
})

describe('회원 폼', () => {
  it('회신 이메일을 계정 이메일로 보여 주되 입력란은 두지 않는다', async () => {
    await renderSupport({ signedIn: true, path: '/support?category=other' })

    const replyEmail = await screen.findByLabelText(
      ko['support.field.replyEmail'],
    )
    // 읽기 전용 input 이 아니라 아예 입력 요소가 아니다 — 누를 수도 초점을 줄 수도 없어야 한다.
    expect(replyEmail.tagName).toBe('P')
    expect(replyEmail).toHaveTextContent('member01@example.com')
    expect(
      screen.queryByRole('textbox', { name: ko['support.field.replyEmail'] }),
    ).not.toBeInTheDocument()
    expect(
      screen.getByText(ko['support.memberEmail.helper']),
    ).toBeInTheDocument()
  })

  it('계정 이메일 칸은 탭 순서에도 들어오지 않는다', async () => {
    const user = userEvent.setup()
    await renderSupport({ signedIn: true, path: '/support?category=other' })
    await screen.findByLabelText(ko['support.field.replyEmail'])

    // 내용 칸에서 탭을 누르면 이메일을 건너뛰고 제출 버튼으로 간다.
    const content = screen.getByRole('textbox', {
      name: ko['support.field.content'],
    })
    content.focus()
    await user.tab()

    expect(document.activeElement).toBe(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )
  })

  it('회원 접수 본문에는 회신 이메일이 실리지 않는다', async () => {
    const user = userEvent.setup()
    await renderSupport({ signedIn: true, path: '/support?category=other' })

    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '문의합니다',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    await screen.findByText(ko['support.done.title'])
    expect(submissions()).toHaveLength(1)
    expect(submissions()[0].url).toContain('/v1/inquiries/other')
    expect(submissions()[0].body).toEqual({ content: '문의합니다', extra: '' })
  })
})

describe('비회원 폼', () => {
  it('회신 이메일 아래 보관 고지와 방침 링크를 둔다 — 동의 체크박스는 없다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=partnership' })

    await screen.findByRole('textbox', { name: /^제목/ })
    expect(
      screen.getByText(ko['support.visitorEmail.notice.required']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', {
        name: ko['support.visitorEmail.privacyLink'],
      }),
    ).toHaveAttribute('href', '/policies/privacy-policy')
    expect(screen.queryAllByRole('checkbox')).toHaveLength(0)

    await user.click(chip('기타'))
    expect(
      await screen.findByText(ko['support.visitorEmail.notice.optional']),
    ).toBeInTheDocument()
  })

  it('제휴 문의를 접수하면 완료 안내로 바뀌고 접수 번호는 보이지 않는다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=partnership' })

    await user.type(
      await screen.findByRole('textbox', { name: /^제목/ }),
      '광고 제휴 제안',
    )
    await user.type(
      screen.getByRole('textbox', { name: /^내용/ }),
      '자세한 내용입니다',
    )
    await user.type(
      screen.getByRole('textbox', { name: /^회신 이메일/ }),
      'partner@a.co',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    expect(
      await screen.findByText(ko['support.done.title']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: ko['support.done.toMain'] }),
    ).toHaveAttribute('href', '/')
    expect(submissions()[0].url).toContain('/v1/visitors/inquiries/partnership')
    expect(submissions()[0].body).toEqual({
      title: '광고 제휴 제안',
      content: '자세한 내용입니다',
      replyEmail: 'partner@a.co',
      extra: '',
    })
    // 접수 번호를 주면 그 번호로 조회할 수 있다고 읽히는데 조회 창구가 없다 — 완료 안내에
    // 숫자 자체가 없다.
    expect(
      screen
        .getAllByRole('status')
        .map((region) => region.textContent)
        .join(''),
    ).not.toMatch(/\d/)
  })

  it('비운 선택 이메일은 본문에서 키째 빠진다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })

    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '이메일 없이 보냅니다',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    await screen.findByText(ko['support.done.title'])
    expect(submissions()[0].body).toEqual({
      content: '이메일 없이 보냅니다',
      extra: '',
    })
  })
})

describe('검증', () => {
  it('필수 칸을 비우면 요청을 보내지 않고 그 칸에 안내와 초점을 준다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=partnership' })

    await user.click(
      await screen.findByRole('button', {
        name: ko['support.submit.default'],
      }),
    )

    expect(
      await screen.findAllByText(ko['support.validation.required']),
    ).not.toHaveLength(0)
    expect(screen.getByRole('textbox', { name: /^제목/ })).toHaveFocus()
    expect(submissions()).toHaveLength(0)
  })

  it('형식이 아닌 이메일은 형식 안내로 막는다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=partnership' })

    await user.type(
      await screen.findByRole('textbox', { name: /^제목/ }),
      '제안',
    )
    await user.type(screen.getByRole('textbox', { name: /^내용/ }), '내용')
    await user.type(
      screen.getByRole('textbox', { name: /^회신 이메일/ }),
      'partner@',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    expect(
      await screen.findByText(ko['support.validation.email']),
    ).toBeInTheDocument()
    expect(submissions()).toHaveLength(0)
  })
})

describe('허니팟', () => {
  it('사람이 보낸 접수에는 빈 허니팟이 실리고 그 입력은 접근성 트리에 없다', async () => {
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })

    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '정상 문의',
    )
    // 화면 밖 입력이 접근 가능한 이름으로 잡히지 않는다.
    expect(screen.getAllByRole('textbox')).toHaveLength(2)
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    await screen.findByText(ko['support.done.title'])
    expect(submissions()[0].body?.extra).toBe('')
  })

  // 값은 그대로 보낸다(판정은 서버 몫이다). 서버가 접수된 것처럼 답하므로 화면도 완료로 끝난다 —
  // 거절이 보이면 그 화면이 곧 「어느 칸이 함정인가」를 가리킨다.
  it('허니팟이 채워지면 값 그대로 보내고 접수 완료 화면으로 끝낸다', async () => {
    const user = userEvent.setup()
    const { container } = await renderSupport({
      path: '/support?category=other',
    })

    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '봇 시나리오',
    )
    const honeypot = container.querySelector<HTMLInputElement>(
      'input[name="extra"]',
    )
    expect(honeypot).not.toBeNull()
    await user.type(honeypot as HTMLInputElement, '봇이 채움')
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    expect(
      await screen.findByText(ko['support.done.title']),
    ).toBeInTheDocument()
    expect(submissions()[0].body?.extra).toBe('봇이 채움')
  })
})

describe('접수 실패', () => {
  async function submitOther(status: number, type: string) {
    server.use(
      http.post('*/v1/visitors/inquiries/:slug', () =>
        HttpResponse.json(
          { type, title: type, status, instance: '/mock' },
          { status },
        ),
      ),
    )
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })
    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '실패 시나리오',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )
    return user
  }

  // 한도에 걸린 접수는 여기 오지 않는다 — 서버가 통과한 요청과 같은 빈 200 을 돌려주므로 화면은
  // 그것을 접수로 읽는다. 그 동일함을 지키는 것은 서버 쪽 케이스다.

  it('400 이면 입력을 다시 확인하라고 알린다', async () => {
    await submitOther(400, 'invalid-request')

    expect(
      await screen.findByText(ko['support.error.invalid']),
    ).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: /^내용/ })).toHaveValue(
      '실패 시나리오',
    )
  })

  // refresh 까지 실패한 401 이다 — 공용 래퍼가 한 번 복구를 시도한 뒤에야 여기 닿는다.
  it('회원 접수가 401 이면 다시 로그인하라고 알린다', async () => {
    server.use(
      http.post('*/v1/inquiries/:slug', () =>
        HttpResponse.json(
          {
            type: 'unauthenticated',
            title: 'unauthenticated',
            status: 401,
            instance: '/mock',
          },
          { status: 401 },
        ),
      ),
    )
    const user = userEvent.setup()
    await renderSupport({ signedIn: true, path: '/support?category=other' })
    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '만료 시나리오',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    expect(
      await screen.findByText(ko['support.error.sessionExpired']),
    ).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: /^내용/ })).toHaveValue(
      '만료 시나리오',
    )
  })

  it('연결이 끊기면 일시 오류로 알린다', async () => {
    server.use(
      http.post('*/v1/visitors/inquiries/:slug', () => HttpResponse.error()),
    )
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })
    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '네트워크 시나리오',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )

    expect(
      await screen.findByText(ko['common.error.temporary']),
    ).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: /^내용/ })).toHaveValue(
      '네트워크 시나리오',
    )
  })

  // 접수는 멱등이 아니다 — 연타가 중복 접수가 되면 사용자가 지울 방법이 없다.
  it('제출을 연타해도 요청은 한 번만 나간다', async () => {
    server.use(
      http.post('*/v1/visitors/inquiries/:slug', async () => {
        await delay(50)
        return HttpResponse.json({ id: 1 })
      }),
    )
    const user = userEvent.setup()
    await renderSupport({ path: '/support?category=other' })
    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '연타 시나리오',
    )

    const submit = screen.getByRole('button', {
      name: ko['support.submit.default'],
    })
    await user.click(submit)
    await user.click(submit)

    await screen.findByText(ko['support.done.title'])
    expect(submissions()).toHaveLength(1)
  })
})

describe('완료', () => {
  it('완료 화면의 메인 가기로 메인에 닿는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderSupport({ path: '/support?category=other' })
    await user.type(
      await screen.findByRole('textbox', { name: /^내용/ }),
      '완료 시나리오',
    )
    await user.click(
      screen.getByRole('button', { name: ko['support.submit.default'] }),
    )
    await screen.findByText(ko['support.done.title'])

    await user.click(
      screen.getByRole('link', { name: ko['support.done.toMain'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})

describe('회차 선택', () => {
  // 0건과 「아직 찾는 중」이 같은 모양이면 오타를 쳐 놓고도 기다리게 된다.
  it('맞는 작품이 없으면 빈 목록 대신 그 사실을 알린다', async () => {
    server.use(http.get('*/v1/anime', () => HttpResponse.json({ items: [] })))
    const user = userEvent.setup()
    await renderSupport({
      signedIn: true,
      path: '/support?category=guide-error-report',
    })

    await user.type(
      await screen.findByRole('searchbox', {
        name: ko['support.episode.animeSearch'],
      }),
      '없는작품',
    )

    expect(
      await screen.findByText('‘없는작품’에 맞는 작품이 없어요'),
    ).toBeInTheDocument()
    // 창구 칩도 목록이라 후보가 사라졌는지는 고를 수 있는 작품으로 본다.
    expect(
      screen.queryByRole('button', { name: '진격의 거인' }),
    ).not.toBeInTheDocument()
  })

  it('작품을 찾아 고르면 시즌·회차를 세 키로 보낸다', async () => {
    const user = userEvent.setup()
    await renderSupport({
      signedIn: true,
      path: '/support?category=guide-error-report',
    })

    await user.type(
      await screen.findByRole('searchbox', {
        name: ko['support.episode.animeSearch'],
      }),
      '진격',
    )
    await user.click(await screen.findByRole('button', { name: '진격의 거인' }))
    await user.selectOptions(
      await screen.findByLabelText(ko['episodeDialog.seasonLabel']),
      '1',
    )
    const episodeSelect = screen.getByLabelText(
      ko['episodeDialog.episodeLabel'],
    )
    // 회차 제목은 그 자체로 전개를 흘린다 — 목에 제목이 있는 4화도 번호만 보인다.
    expect(
      within(episodeSelect)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).not.toContain('마차 여정과 휴식')
    await user.selectOptions(episodeSelect, '5')
    await user.selectOptions(
      screen.getByLabelText(new RegExp(`^${ko['support.field.reportType']}`)),
      'spoiler',
    )
    await user.type(
      screen.getByRole('textbox', { name: /^내용/ }),
      '5화 이후 사건이 보여요',
    )
    await user.click(
      screen.getByRole('button', {
        name: ko['support.submit.guide-error-report'],
      }),
    )

    await screen.findByText(ko['support.done.title'])
    expect(submissions()[0].body).toEqual({
      animeId: 2,
      seasonNumber: 1,
      episodeNumber: 5,
      reportType: 'spoiler',
      blockType: null,
      lang: 'ko',
      content: '5화 이후 사건이 보여요',
      extra: '',
    })
  })

  it('작품만 고르고 제출하면 회차를 고르라고 알린다', async () => {
    const user = userEvent.setup()
    await renderSupport({
      signedIn: true,
      path: '/support?category=guide-error-report',
    })

    await user.type(
      await screen.findByRole('searchbox', {
        name: ko['support.episode.animeSearch'],
      }),
      '진격',
    )
    await user.click(await screen.findByRole('button', { name: '진격의 거인' }))
    await user.click(
      screen.getByRole('button', {
        name: ko['support.submit.guide-error-report'],
      }),
    )

    expect(
      await screen.findByText(ko['support.validation.episode']),
    ).toBeInTheDocument()
    expect(submissions()).toHaveLength(0)
  })

  // 목차는 선택 사항이고 「모르겠음」이 정상 답이다 — 고르지 않은 상태가 null 로 실린다.
  it('목차를 모르겠음으로 두면 null 로 실린다', async () => {
    await renderSupport({
      signedIn: true,
      path: '/support?category=guide-error-report',
    })

    const blockType = await screen.findByLabelText(
      new RegExp(`^${ko['support.field.blockType']}`),
    )
    expect(
      within(blockType).getByRole('option', { selected: true }),
    ).toHaveTextContent(ko['support.option.unknown'])
  })
})
