import { describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { z } from 'zod'
import { server } from '@/mocks/server'
import { createMockSession } from '@/mocks/handlers'
import { apiRequest } from '@/lib/fetch-client'
import { renderApp, TEST_ACCOUNT_ID } from '@/test/test-utils'
import type { AdminSession } from '@/schemas/auth'

/**
 * 사이드바 세션 패널과 세션 종료 (SPEC-FDH-133-auth-fe §4 케이스 22~24·30·34~37).
 *
 * 세션이 끝나는 세 경로는 같은 함수 하나를 부른다 — 하나만 완전하면 나머지 둘에서 샌다.
 */

const LOGOUT_FAILURE_MESSAGE = '로그아웃하지 못했습니다. 다시 시도해 주세요'

function unauthenticated() {
  return HttpResponse.json(
    { type: 'unauthenticated', status: 401, detail: 'no valid session' },
    { status: 401 },
  )
}

/** 만료 시각이 이미 지난 세션 — 렌더 직후 훅이 0 도달 확인을 보낸다. */
function expiredSession(): AdminSession {
  return createMockSession(TEST_ACCOUNT_ID, -1_000)
}

/** 첫 조회는 통과시키고 그 다음부터 401을 내는 목 — 가드는 들여보내고 재확인만 끊는다. */
function expireAfterFirstLookup(session: AdminSession) {
  let lookupCount = 0
  server.use(
    http.get('*/auth/session', () => {
      lookupCount += 1
      return lookupCount === 1 ? HttpResponse.json(session) : unauthenticated()
    }),
  )
}

const SESSION_END_TRIGGERS = [
  {
    label: '로그아웃 200 수신',
    async run() {
      const rendered = await renderApp({
        initialPath: '/anime',
        session: createMockSession(TEST_ACCOUNT_ID),
      })
      const user = userEvent.setup()
      await user.click(screen.getByRole('button', { name: '로그아웃' }))
      return rendered
    },
  },
  {
    label: '보호 API 401 수신',
    async run() {
      const rendered = await renderApp({
        initialPath: '/anime',
        session: createMockSession(TEST_ACCOUNT_ID),
      })
      server.use(http.get('*/v1/anime', () => unauthenticated()))
      await expect(
        apiRequest('/v1/anime', { schema: z.unknown() }),
      ).rejects.toThrow()
      return rendered
    },
  },
  {
    label: '만료 확인 401 수신',
    async run() {
      const session = expiredSession()
      expireAfterFirstLookup(session)
      return renderApp({ initialPath: '/anime', session })
    },
  },
]

describe('사이드바 세션 패널', () => {
  it('로그인 상태로 어드민 페이지를 열면 하단에 계정 ID 가 보인다', async () => {
    await renderApp({
      initialPath: '/anime',
      session: createMockSession(TEST_ACCOUNT_ID),
    })

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    expect(within(sidebar).getByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
  })

  it('시안이 정한 계정 푸터 세 줄과 로그아웃 버튼을 그대로 렌더한다', async () => {
    await renderApp({
      initialPath: '/anime',
      // 30초를 얹어 둔다 — 렌더에 걸리는 시간만큼 흘러도 분 자리가 내려가지 않는다.
      session: createMockSession(
        TEST_ACCOUNT_ID,
        23 * 3_600_000 + 12 * 60_000 + 30_000,
      ),
    })

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    expect(within(sidebar).getByText('로그인 계정')).toBeInTheDocument()
    expect(within(sidebar).getByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
    expect(
      within(sidebar).getByText('세션 23시간 12분 남음'),
    ).toBeInTheDocument()
    expect(
      within(sidebar).getByRole('button', { name: '로그아웃' }),
    ).toBeInTheDocument()
  })

  it('다른 계정으로 로그인하면 그 계정 ID 가 보인다', async () => {
    await renderApp({
      initialPath: '/anime',
      session: createMockSession('admin-example2'),
    })

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    expect(within(sidebar).getByText('admin-example2')).toBeInTheDocument()
    expect(within(sidebar).queryByText(TEST_ACCOUNT_ID)).not.toBeInTheDocument()
  })

  it('패널을 더해도 사이드바 메뉴 22개와 그룹 5개는 그대로다', async () => {
    await renderApp({
      initialPath: '/anime',
      session: createMockSession(TEST_ACCOUNT_ID),
    })

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    // 워드마크 링크가 첫 항목이라 메뉴만 남기고 잘라 낸다. 패널은 링크를 두지 않으므로
    // 이 목록에 끼어들지 않는다.
    const labelList = within(sidebar)
      .getAllByRole('link')
      .slice(1)
      .map((link) => link.textContent)

    expect(labelList).toStrictEqual([
      '작품 대시보드파이프라인 모니터링',
      '작품 관리등록 / 설정 / 수정',
      '작품 가이드 생성파이프라인 실행',
      '메인화면 큐레이션 설정',
      // 메인 배너(SPEC-FDH-391 §5) — 「편성」 묶음 큐레이션 아래, 설명 줄 없는 메뉴 하나.
      '메인 배너',
      // 이벤트 목록(#179) — 「메인 배너」 바로 다음, 설명 줄 없는 메뉴 하나.
      '이벤트 목록',
      // 공지 스낵바(#237) — 「이벤트 목록」 바로 다음, 설명 줄 없는 메뉴 하나.
      '공지 스낵바',
      '문의접수 · 신고 처리',
      '가이드 요청준비 중 작품 수요',
      // 약관·처리방침(SPEC-FDH-289-admin-fe 케이스 1) — 「문의」 다음, 설명 줄 없는 메뉴 하나.
      '약관·처리방침',
      // Slack 알림(SPEC-FDH-300 §3 admin-web) — 「약관·처리방침」 다음, 설명 줄 없음.
      'Slack 알림',
      // 디스코드(SPEC-FDH-404 §3 admin-web) — 「Slack 알림」 다음, 설명 줄 없음.
      '디스코드',
      // 회원(SPEC-FDH-294-admin-fe 케이스 1) — 「디스코드」 다음, 설명 줄 없는 메뉴 하나.
      '회원',
      // 닉네임 검토 — 「회원」 바로 아래, 설명 줄 없는 메뉴 하나.
      '닉네임 검토',
      // 닉네임 판정 설정 — 「닉네임 검토」 바로 아래, 설명 줄 없는 메뉴 하나.
      '닉네임 판정 설정',
      // 챗봇 기록(SPEC-FDH-356-admin-web §2) — 「운영」 끝, 설명 줄 없는 메뉴 하나.
      '챗봇 기록',
      // 편성표 — 「같이보기」 묶음 맨 앞.
      '편성표이번 주 시간표 · 운영 편성',
      // 같이보기 묶음(SPEC-FDH-230-web §3.1) — 「같이보기 작품」·「정기 갱신」(SD-41).
      '같이보기 작품넷플릭스 링크 · 러닝타임',
      '정기 갱신방영 중 작품 일괄 업데이트',
      // 봇 방(SPEC-FDH-307-admin-fe 케이스 1) — 「정기 갱신」 다음.
      '봇 방로비 공개방 상시 운영',
      // 봇 계정(SPEC-FDH-336-admin-fe 케이스 1) — 「봇 방」 다음.
      '봇 계정시계 봇 시스템 계정',
      // 티어리스트 설정(SPEC-FDH-392-admin-web 케이스 1) — 「콘텐츠 관리」 묶음 하나.
      '티어리스트 설정',
    ])
    expect(within(sidebar).getByText('파이프라인')).toBeInTheDocument()
    expect(within(sidebar).getByText('편성')).toBeInTheDocument()
    expect(within(sidebar).getByText('운영')).toBeInTheDocument()
    expect(within(sidebar).getByText('같이보기')).toBeInTheDocument()
    expect(within(sidebar).getByText('콘텐츠 관리')).toBeInTheDocument()
  })

  it('로그아웃이 200 을 주면 로그인 화면으로 이동하고 패널이 사라진다', async () => {
    const { router } = await renderApp({
      initialPath: '/anime',
      session: createMockSession(TEST_ACCOUNT_ID),
    })
    const user = userEvent.setup()

    await user.click(screen.getByRole('button', { name: '로그아웃' }))

    // 라우터 상태만 기다리면 React가 아직 패널을 지우기 전에 통과한다 — 화면이 가라앉을
    // 때까지 기다린다.
    await waitFor(() => {
      expect(
        screen.queryByRole('button', { name: '로그아웃' }),
      ).not.toBeInTheDocument()
      expect(screen.queryByText(TEST_ACCOUNT_ID)).not.toBeInTheDocument()
    })
    expect(router.state.location.pathname).toBe('/login')
  })

  it('로그아웃 직후 뒤로 가기를 해도 어드민 내용이 보이지 않고 로그인 화면에 남는다', async () => {
    const { router } = await renderApp({
      initialPath: '/anime',
      session: createMockSession(TEST_ACCOUNT_ID),
    })
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: '로그아웃' }))
    await waitFor(() => {
      expect(screen.getByLabelText('아이디')).toBeInTheDocument()
    })

    await act(async () => {
      router.history.back()
      await router.load()
    })

    // 폼이 실제로 그려졌는지까지 본다 — 가드가 취소된 조회를 그대로 던지면 경로만 남고
    // 화면은 라우터 기본 에러 화면이 된다(실측).
    await waitFor(() => {
      expect(screen.getByLabelText('아이디')).toBeInTheDocument()
      expect(
        screen.queryByRole('heading', { level: 1, name: '작품 대시보드' }),
      ).not.toBeInTheDocument()
    })
    expect(router.state.location.pathname).toBe('/login')
  })

  it('로그아웃이 5xx 로 실패하면 로그인 상태를 그대로 두고 실패 문구만 표시하며 버튼은 계속 눌린다', async () => {
    server.use(
      http.post('*/auth/logout', () => new HttpResponse(null, { status: 500 })),
    )
    const { router } = await renderApp({
      initialPath: '/anime',
      session: createMockSession(TEST_ACCOUNT_ID),
    })
    const user = userEvent.setup()

    await user.click(screen.getByRole('button', { name: '로그아웃' }))

    expect(await screen.findByText(LOGOUT_FAILURE_MESSAGE)).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/anime')
    expect(screen.getByText(TEST_ACCOUNT_ID)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '로그아웃' })).toBeEnabled()
  })

  it('남은 시간이 0 에 닿고 확인 요청이 401 이면 세션을 끝내고 로그인 화면으로 보낸다', async () => {
    const session = expiredSession()
    expireAfterFirstLookup(session)

    const { router } = await renderApp({ initialPath: '/anime', session })

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/login')
    })
  })

  it.each(SESSION_END_TRIGGERS)(
    '$label 이면 캐시를 비우고 로그인 화면으로 보낸다',
    async ({ run }) => {
      const { router } = await run()

      await waitFor(() => {
        expect(router.state.location.pathname).toBe('/login')
        expect(
          screen.queryByRole('navigation', { name: '어드민 전역 메뉴' }),
        ).not.toBeInTheDocument()
      })
    },
  )
})
