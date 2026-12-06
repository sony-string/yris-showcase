import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { resetInquiryMocks } from '@/mocks/inquiry-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 문의 상세 — 카드 셋·제출자 표시·상태 전환.
 *
 * 전환 케이스가 보는 것은 **무엇을 보냈고 화면이 무엇으로 바뀌었는가** 둘이다. 상태 전이의 판정은
 * 서버가 하므로 화면이 지는 책임은 「무엇을 보낼지 고르는 것」과 「응답대로 다시 그리는 것」까지다.
 */

interface Recorded {
  url: string
  method: string
  body?: Record<string, unknown>
}

/** 남이 잡아 간 뒤의 1042 — 상세 응답의 모든 키를 채운다(스키마가 strict 다). */
function takenByOther() {
  return {
    id: 1042,
    category: 'guide-error-report',
    categoryLabel: '가이드 오류 신고',
    status: 'in-progress',
    displayTitle: '5화 이후 사건이 타임라인에 보여요',
    submitter: {
      type: 'member',
      uid: '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
      name: '김민우',
      email: 'minwoo@example.com',
      emailVerified: false,
      emailStatus: null,
    },
    assigneeAdminId: 'admin-b',
    report: {
      animeId: 501,
      seasonNumber: 1,
      episodeNumber: 5,
      animeTitle: '진격의 거인',
      blockType: 'timeline',
      reportType: 'spoiler',
      lang: 'ko',
    },
    createdAt: '2026-09-14T05:12:00Z',
    closedAt: null,
    title: null,
    content: '본문입니다.',
    requestedAnimeTitle: null,
    inProgressAt: '2026-09-15T01:00:00Z',
    closingNote: null,
    updatedAt: '2026-09-15T01:00:00Z',
  }
}

/** 라우터 전역 404 화면의 문면 — 형식이 틀린 주소가 닿는 자리다. */
const NOT_FOUND_TEXT = '페이지를 찾을 수 없습니다'

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  if (!request.url.includes('/v1/inquiries')) return
  requests.push({
    url: request.url,
    method: request.method,
    body:
      request.method === 'POST'
        ? ((await request.clone().json()) as Record<string, unknown>)
        : undefined,
  })
})

beforeEach(() => {
  requests.length = 0
  resetInquiryMocks()
})

afterEach(() => {
  vi.unstubAllEnvs()
})

function transitions() {
  return requests.filter((request) => request.method === 'POST')
}

async function renderDetail(inquiryId: number) {
  const rendered = await renderAppWithSession({
    initialPath: `/inquiries/${inquiryId}`,
  })
  await screen.findByRole('heading', { level: 1 })
  return rendered
}

function panel() {
  return screen.getByRole('region', { name: '처리' })
}

function submitterCard() {
  return screen.getByRole('region', { name: '제출자' })
}

describe('상세 조회', () => {
  it('접수 상태의 신고 문의는 카드 셋과 전환 버튼 하나를 보인다', async () => {
    await renderDetail(1042)

    expect(
      screen.getByRole('heading', {
        level: 1,
        name: '5화 이후 사건이 타임라인에 보여요',
      }),
    ).toBeInTheDocument()
    expect(screen.getByRole('region', { name: '내용' })).toBeInTheDocument()
    expect(
      screen.getByRole('region', { name: '신고 맥락' }),
    ).toBeInTheDocument()
    expect(submitterCard()).toBeInTheDocument()
    expect(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    ).toBeInTheDocument()
    expect(
      within(panel()).queryByRole('button', { name: '완료로 종결' }),
    ).not.toBeInTheDocument()
  })

  it('신고가 아닌 문의에는 신고 맥락 카드가 없다', async () => {
    await renderDetail(1041)

    expect(
      screen.queryByRole('region', { name: '신고 맥락' }),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('region', { name: '내용' })).toBeInTheDocument()
  })

  it('사용자 웹 주소가 설정돼 있으면 그 회차의 가이드를 새 탭으로 연다', async () => {
    vi.stubEnv('VITE_WEB_BASE_URL', 'https://yris.live')
    await renderDetail(1042)

    const link = screen.getByRole('link', { name: '가이드 페이지 열기 ↗' })
    expect(link).toHaveAttribute(
      'href',
      'https://yris.live/anime/501/guide/1/5',
    )
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', 'noopener noreferrer')
  })

  // 주소가 비어 있으면 링크만 사라진다 — 신고 맥락 값 자체는 그대로 보여야 한다.
  //
  // 비움을 스텁으로 못 박는다. 바깥 환경이 비어 있기를 기대하면 배포 잡처럼 이 변수를 깔아 둔
  // 자리에서만 빨개지는데, 그 실패는 코드가 아니라 실행 환경의 차이다.
  it('주소가 비어 있으면 링크만 없고 나머지는 그대로다', async () => {
    vi.stubEnv('VITE_WEB_BASE_URL', '')
    await renderDetail(1042)

    expect(
      screen.queryByRole('link', { name: '가이드 페이지 열기 ↗' }),
    ).not.toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: '신고 맥락' })).getByText(
        '진격의 거인 (animeId 501)',
      ),
    ).toBeInTheDocument()
  })

  it('없는 문의로 들어오면 목록으로 되돌리고 그 사실을 알린다', async () => {
    const { router } = await renderAppWithSession({
      initialPath: '/inquiries/999999',
    })

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/inquiries'),
    )
    expect(
      await screen.findByText('문의를 찾을 수 없습니다.'),
    ).toBeInTheDocument()
    // 교체 이동이라 없는 상세가 이력에 남지 않는다 — 뒤로 가기가 같은 404를 되풀이하지 않는다.
    expect(router.history.canGoBack()).toBe(false)
  })

  // 형식이 틀린 주소는 존재하지 않는 페이지다 — 서버에 묻지 않는다.
  it('식별자가 숫자가 아니면 조회 없이 404 화면이다', async () => {
    await renderAppWithSession({ initialPath: '/inquiries/abc' })

    expect(await screen.findByText(NOT_FOUND_TEXT)).toBeInTheDocument()
    // 문의 축 요청이 아예 나가지 않는다 — 형식 위반은 서버에 물을 일이 아니다.
    expect(requests).toHaveLength(0)
    expect(
      screen.queryByRole('region', { name: '처리' }),
    ).not.toBeInTheDocument()
  })
})

describe('제출자 표시', () => {
  it('회원은 uid·인증 여부·보관 규칙과 회신 링크를 함께 보인다', async () => {
    await renderDetail(1042)

    const card = within(submitterCard())
    expect(
      card.getByText(
        '회원 · 김민우 · uid 3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
      ),
    ).toBeInTheDocument()
    expect(card.getByText(/미인증/)).toBeInTheDocument()
    expect(
      card.getByText('탈퇴 후 계정이 파기되면 이메일도 함께 파기'),
    ).toBeInTheDocument()
    expect(
      card.getByRole('link', { name: '메일 클라이언트로 회신' }),
    ).toHaveAttribute(
      'href',
      `mailto:minwoo@example.com?subject=${encodeURIComponent('[YRIS] 5화 이후 사건이 타임라인에 보여요')}`,
    )
  })

  it('파기된 비회원은 파기 사실만 남고 회신 링크가 없다', async () => {
    await renderDetail(1038)

    const card = within(submitterCard())
    expect(card.getByText('파기됨')).toBeInTheDocument()
    expect(card.getByText('접수일로부터 3년이 지나 파기됨')).toBeInTheDocument()
    expect(
      card.queryByRole('link', { name: '메일 클라이언트로 회신' }),
    ).not.toBeInTheDocument()
  })

  it('이메일을 남기지 않은 비회원에게는 회신할 주소가 없다', async () => {
    await renderDetail(1040)

    const card = within(submitterCard())
    expect(card.getByText('미입력')).toBeInTheDocument()
    expect(
      card.queryByRole('link', { name: '메일 클라이언트로 회신' }),
    ).not.toBeInTheDocument()
  })

  it('탈퇴한 회원은 이력 링크도 회신 링크도 없다', async () => {
    await renderDetail(1037)

    const card = within(submitterCard())
    expect(card.getByText('탈퇴한 회원')).toBeInTheDocument()
    expect(card.queryByRole('link')).not.toBeInTheDocument()
  })

  it('회원의 문의 건수를 세어 제출자 필터가 걸린 목록으로 잇는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderDetail(1042)

    const link = await within(submitterCard()).findByRole('link', {
      name: '이 사용자의 문의 3건',
    })
    await user.click(link)

    await waitFor(() =>
      expect(router.state.location.search).toEqual({
        submitterUid: '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234',
        page: 1,
      }),
    )
  })

  // 숫자를 못 셌다고 이력으로 가는 길까지 막지 않는다.
  it('건수 조회가 실패하면 링크만 남는다', async () => {
    server.use(
      http.get('*/v1/inquiries', ({ request }) => {
        if (new URL(request.url).searchParams.get('submitterUid') !== null) {
          return HttpResponse.json({}, { status: 500 })
        }
        return undefined
      }),
    )
    await renderDetail(1042)

    expect(
      await within(submitterCard()).findByRole('link', {
        name: '이 사용자의 문의 보기',
      }),
    ).toBeInTheDocument()
  })
})

describe('상태 전환', () => {
  it('처리중으로 전환하면 내가 담당자로 기록되고 종결 조작이 열린다', async () => {
    const user = userEvent.setup()
    await renderDetail(1042)

    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )

    expect(
      await within(panel()).findByRole('button', { name: '완료로 종결' }),
    ).toBeInTheDocument()
    expect(within(panel()).getByText('admin-example (나)')).toBeInTheDocument()
    expect(transitions()).toHaveLength(1)
    expect(transitions()[0].body).toEqual({
      status: 'in-progress',
      note: null,
    })
  })

  it('메모를 적어 완료로 종결하면 앞뒤 공백을 걷어 보낸다', async () => {
    const user = userEvent.setup()
    await renderDetail(1042)
    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )
    await within(panel()).findByRole('button', { name: '완료로 종결' })

    await user.type(
      screen.getByLabelText('종결 메모 (선택)'),
      '  메일로 회신함  ',
    )
    await user.click(
      within(panel()).getByRole('button', { name: '완료로 종결' }),
    )

    await waitFor(() => expect(transitions()).toHaveLength(2))
    expect(transitions()[1].body).toEqual({
      status: 'completed',
      note: '메일로 회신함',
    })
    expect(
      await within(panel()).findByText('종결됨 — 상태를 더 바꿀 수 없습니다.'),
    ).toBeInTheDocument()
    // 종결 줄에 시각과 상태 이름이 함께 찍히고, 남긴 메모가 그 자리에 보인다.
    expect(
      within(panel()).getByText(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2} · 완료$/),
    ).toBeInTheDocument()
    expect(within(panel()).getByText('메일로 회신함')).toBeInTheDocument()
    expect(
      within(panel()).queryByRole('button', { name: '완료로 종결' }),
    ).not.toBeInTheDocument()
  })

  // 빈 메모는 「메모 없음」이지 빈 문자열이 아니다.
  it('메모를 비운 채 답변 불필요로 종결하면 메모를 싣지 않는다', async () => {
    const user = userEvent.setup()
    await renderDetail(1042)
    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )
    await within(panel()).findByRole('button', { name: '답변 불필요' })

    await user.type(screen.getByLabelText('종결 메모 (선택)'), '   ')
    await user.click(
      within(panel()).getByRole('button', { name: '답변 불필요' }),
    )

    await waitFor(() => expect(transitions()).toHaveLength(2))
    expect(transitions()[1].body).toEqual({
      status: 'no-reply-needed',
      note: null,
    })
    // 메모가 없으면 상자도 없다 — 빈 상자는 「적었는데 안 보인다」로 읽힌다.
    expect(
      await within(panel()).findByText('종결됨 — 상태를 더 바꿀 수 없습니다.'),
    ).toBeInTheDocument()
    expect(screen.queryByLabelText('종결 메모 (선택)')).not.toBeInTheDocument()
  })

  it('담당자가 아니면 종결 조작이 비활성이고 그 이유를 말한다', async () => {
    await renderDetail(1040)

    expect(screen.getByLabelText('종결 메모 (선택)')).toBeDisabled()
    expect(
      within(panel()).getByRole('button', { name: '완료로 종결' }),
    ).toBeDisabled()
    expect(
      within(panel()).getByRole('button', { name: '답변 불필요' }),
    ).toBeDisabled()
    expect(
      within(panel()).getByText('종결은 담당자 admin-b만 할 수 있습니다.'),
    ).toBeInTheDocument()
  })

  // 남이 먼저 잡은 상황 — 배너만으로는 무엇이 달라졌는지 알 수 없어, 다시 받은 상세가 그 답이다.
  it('409 면 충돌을 알리고 다시 받은 상세로 최신 상태·담당자를 보인다', async () => {
    let taken = false
    server.use(
      http.post('*/v1/inquiries/:inquiryId/status', () => {
        taken = true
        return HttpResponse.json(
          {
            type: 'inquiry-status-conflict',
            title: 'inquiry-status-conflict',
            status: 409,
            detail: 'mock',
          },
          { status: 409 },
        )
      }),
      // 그 사이 다른 어드민이 잡아 간 상태를 돌려준다. 목 응답을 다시 부르지 않고 직접 세운다
      // — 핸들러 안에서 같은 경로를 fetch 하면 자기 자신을 다시 태운다.
      http.get('*/v1/inquiries/:inquiryId', () =>
        taken ? HttpResponse.json(takenByOther()) : undefined,
      ),
    )
    const user = userEvent.setup()
    await renderDetail(1042)

    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )

    expect(
      await screen.findByText(
        '다른 어드민이 먼저 처리했습니다. 최신 상태를 불러왔습니다.',
      ),
    ).toBeInTheDocument()
    expect(
      await within(panel()).findByText(
        '종결은 담당자 admin-b만 할 수 있습니다.',
      ),
    ).toBeInTheDocument()
    expect(within(panel()).getByText('admin-b')).toBeInTheDocument()
  })

  // 500자를 넘긴 메모는 서버가 거절한다 — 보내기 전에 막아 화면 정상 경로에서 400이 나지 않게 한다.
  it('메모가 상한을 넘으면 종결 버튼을 닫고 글자 수를 오류로 보인다', async () => {
    const user = userEvent.setup()
    await renderDetail(1042)
    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )
    await within(panel()).findByRole('button', { name: '완료로 종결' })
    const before = transitions().length

    await user.click(screen.getByLabelText('종결 메모 (선택)'))
    await user.paste('가'.repeat(501))

    expect(
      within(panel()).getByRole('button', { name: '완료로 종결' }),
    ).toBeDisabled()
    // 세는 값이 상한을 넘었다는 것은 색으로만 드러난다 — 숫자만으로는 눈에 띄지 않는다.
    expect(within(panel()).getByText('501 / 500')).toHaveClass('text-error')
    expect(transitions()).toHaveLength(before)
  })

  it('전환을 연타해도 요청은 한 번만 나간다', async () => {
    server.use(
      http.post('*/v1/inquiries/:inquiryId/status', async () => {
        await delay(50)
        return undefined
      }),
    )
    const user = userEvent.setup()
    await renderDetail(1042)

    const button = within(panel()).getByRole('button', {
      name: '처리중으로 전환',
    })
    await user.click(button)
    await user.click(button)

    await within(panel()).findByRole('button', { name: '완료로 종결' })
    expect(transitions()).toHaveLength(1)
  })

  it('연결이 끊기면 일시 장애를 알리고 메모를 남긴다', async () => {
    const user = userEvent.setup()
    await renderDetail(1042)
    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )
    await within(panel()).findByRole('button', { name: '완료로 종결' })
    await user.type(screen.getByLabelText('종결 메모 (선택)'), '메일로 회신함')

    server.use(
      http.post('*/v1/inquiries/:inquiryId/status', () => HttpResponse.error()),
    )
    await user.click(
      within(panel()).getByRole('button', { name: '완료로 종결' }),
    )

    expect(
      await screen.findByText('일시 장애입니다 — 잠시 후 다시 시도하세요'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('종결 메모 (선택)')).toHaveValue(
      '메일로 회신함',
    )
  })

  it('전환이 끝나면 목록의 그 행도 새 상태로 보인다', async () => {
    const user = userEvent.setup()
    const { router } = await renderDetail(1042)
    await user.click(
      within(panel()).getByRole('button', { name: '처리중으로 전환' }),
    )
    await within(panel()).findByRole('button', { name: '완료로 종결' })

    await router.navigate({ to: '/inquiries', search: { page: 1 } })

    const row = await screen.findByRole('row', {
      name: /5화 이후 사건이 타임라인에 보여요/,
    })
    expect(within(row).getByText('처리중')).toBeInTheDocument()
    expect(within(row).getByText('admin-example')).toBeInTheDocument()
  })
})
