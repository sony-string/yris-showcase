import { describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 셸 · 전역 네비게이션 (SPEC-FDH-131-shell §4 케이스 1~7).
 *
 * 활성 표시는 TanStack `Link`가 붙이는 `aria-current="page"`로 관측한다 — 클래스 문자열이
 * 아니라 접근성 트리를 보므로 조형이 바뀌어도 이 테스트는 그대로 성립한다.
 *
 * FDH-133이 root 라우트에 세션 가드를 얹어 **전제만 바뀌었다** — 셸은 인증 뒤에만 존재하므로
 * 렌더를 `renderAppWithSession`으로 옮긴다. 검증 의도(활성 표시·404·워드마크·그룹 순서)는
 * 그대로다(SPEC-FDH-133-auth-fe §3.7).
 */

/** 메뉴 22개 — 라벨과 그 라벨을 눌렀을 때 도달할 경로. */
const MENU = [
  { label: '작품 대시보드', path: '/anime' },
  { label: '작품 관리', path: '/anime/manage' },
  { label: '작품 가이드 생성', path: '/anime/generate' },
  { label: '메인화면 큐레이션 설정', path: '/curation' },
  // SPEC-FDH-391 §5 — 「편성」 묶음 큐레이션 아래, 누르면 배너 목록이고 h1이 「메인 배너」다.
  { label: '메인 배너', path: '/main-banners' },
  // 이벤트 목록(#179) — 「메인 배너」 바로 다음, 누르면 이벤트 목록 화면이고 h1이 「이벤트 목록」이다.
  { label: '이벤트 목록', path: '/event-list' },
  // 공지 스낵바(#237) — 「이벤트 목록」 바로 다음, 누르면 설정 화면이고 h1이 「공지 스낵바」다.
  { label: '공지 스낵바', path: '/notice-snackbar' },
  { label: '문의', path: '/inquiries' },
  { label: '가이드 요청', path: '/guide-requests' },
  // SPEC-FDH-289-admin-fe 케이스 1 — 「문의」 다음, 누르면 목록으로 가고 h1이 「약관·처리방침」이다.
  { label: '약관·처리방침', path: '/policies' },
  // SPEC-FDH-300 §3 admin-web — 「약관·처리방침」 다음, 누르면 새 화면으로 가고 h1이 메뉴 이름이다.
  { label: 'Slack 알림', path: '/slack-notify' },
  // SPEC-FDH-404 §3 admin-web — 「Slack 알림」 다음, 누르면 새 화면으로 가고 h1이 「디스코드」다.
  { label: '디스코드', path: '/discord' },
  // SPEC-FDH-294-admin-fe 케이스 1 — 「디스코드」 다음, 누르면 목록으로 가고 h1이 「회원」이다.
  { label: '회원', path: '/members' },
  // 닉네임 검토 — 「회원」 바로 아래, 누르면 검토 화면으로 가고 h1이 「닉네임 검토」다.
  { label: '닉네임 검토', path: '/nickname-reviews' },
  // 닉네임 판정 설정 — 「닉네임 검토」 바로 아래, 누르면 설정 화면으로 가고 h1이 「닉네임 판정 설정」이다.
  { label: '닉네임 판정 설정', path: '/nickname-ai-settings' },
  // SPEC-FDH-356-admin-web §2 — 「운영」 끝, 누르면 기간을 채운 턴 목록이고 h1이 「챗봇 기록」이다.
  { label: '챗봇 기록', path: '/chatbot' },
  // SPEC-FDH-230-web 케이스 1 — 누르면 목록으로 가고 h1이 「같이보기 작품」이다.
  { label: '같이보기 작품', path: '/cowatch/titles' },
  // SPEC-FDH-230-web 케이스 158 — 「같이보기 작품」 다음, 누르면 정기 갱신 화면이고 h1이 「정기 갱신」이다.
  { label: '정기 갱신', path: '/cowatch/refresh' },
  // SPEC-FDH-307-admin-fe 케이스 1 — 「정기 갱신」 다음, 누르면 봇 방 목록이고 h1이 「봇 방」이다.
  { label: '봇 방', path: '/cowatch/bots' },
  // SPEC-FDH-336-admin-fe 케이스 1 — 「봇 방」 다음, 누르면 봇 계정 목록이고 h1이 「봇 계정」이다.
  { label: '봇 계정', path: '/cowatch/bot-accounts' },
  // 편성표 — 「같이보기」 맨 앞, 누르면 이번 주 편성표이고 h1이 「편성표」다.
  { label: '편성표', path: '/cowatch/schedule' },
  // SPEC-FDH-392-admin-web 케이스 1 — 「콘텐츠 관리」 묶음, 누르면 작품 탭이고 h1이 「티어리스트 설정」이다.
  { label: '티어리스트 설정', path: '/contents/tier-list' },
]

function menuLink(label: string) {
  return screen.getByRole('link', { name: new RegExp(`^${label}`) })
}

describe('셸 · 전역 네비게이션', () => {
  it.each(MENU)(
    '$label 메뉴를 클릭하면 $path 로 이동하고 그 메뉴 이름 한 줄이 렌더된다',
    async ({ label, path }) => {
      const { router } = await renderAppWithSession()

      await userEvent.click(menuLink(label))

      expect(router.state.location.pathname).toBe(path)
      // `autoCodeSplitting`이 켜져 있어 라우트 컴포넌트는 청크로 따로 온다. 경로는 즉시
      // 바뀌지만 화면은 그 청크가 도착한 뒤에 그려지므로 동기 조회로 보면 간헐적으로 놓친다.
      expect(
        await screen.findByRole('heading', { level: 1, name: label }),
      ).toBeInTheDocument()
    },
  )

  it('접두사 경로 /anime/manage 로 직접 진입하면 작품 관리만 활성이고 작품 대시보드는 비활성이다', async () => {
    await renderAppWithSession({ initialPath: '/anime/manage' })

    expect(menuLink('작품 관리')).toHaveAttribute('aria-current', 'page')
    expect(menuLink('작품 대시보드')).not.toHaveAttribute('aria-current')
  })

  it('클릭 이력 없이 /anime/generate 에서 라우터를 새로 만들어 렌더해도 작품 가이드 생성이 활성이다', async () => {
    await renderAppWithSession({ initialPath: '/anime/generate' })

    expect(menuLink('작품 가이드 생성')).toHaveAttribute('aria-current', 'page')
  })

  it('/ 로 진입하면 /anime 로 이동하고 작품 대시보드가 활성이다', async () => {
    const { router } = await renderAppWithSession({ initialPath: '/' })

    expect(router.state.location.pathname).toBe('/anime')
    expect(menuLink('작품 대시보드')).toHaveAttribute('aria-current', 'page')
  })

  it('등록되지 않은 경로로 진입하면 404 문구와 복귀 링크가 렌더되고 사이드바가 그대로 있다', async () => {
    await renderAppWithSession({ initialPath: '/nope' })

    expect(
      screen.getByRole('heading', {
        level: 1,
        name: '페이지를 찾을 수 없습니다',
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '작품 대시보드로 이동' }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('navigation', { name: '어드민 전역 메뉴' }),
    ).toBeInTheDocument()
  })

  it('/curation 에서 워드마크를 클릭하면 /anime 로 이동한다', async () => {
    const { router } = await renderAppWithSession({ initialPath: '/curation' })

    await userEvent.click(screen.getByRole('link', { name: 'YRIS' }))

    expect(router.state.location.pathname).toBe('/anime')
  })

  // SPEC-FDH-230-web 케이스 2 — 「운영」 뒤 「같이보기」 묶음에 「같이보기 작품」·「정기 갱신」(SD-41).
  // 같이보기 설명 줄은 시안 값이다.
  // SPEC-FDH-289-admin-fe 케이스 1 — 「운영」에 「문의」 다음 「약관·처리방침」, 설명 줄 없음.
  // SPEC-FDH-300 §3 admin-web — 「운영」에 「약관·처리방침」 다음 「Slack 알림」, 설명 줄 없음.
  // SPEC-FDH-294-admin-fe 케이스 1 — 「Slack 알림」 다음 「회원」, 설명 줄 없음.
  // SPEC-FDH-404 §3 admin-web — 「Slack 알림」과 「회원」 사이에 「디스코드」, 설명 줄 없음.
  // SPEC-FDH-307-admin-fe 케이스 1 — 「같이보기」 끝에 「봇 방」.
  // SPEC-FDH-336-admin-fe 케이스 1 — 「봇 방」 다음 「봇 계정」.
  // 닉네임 검토 — 「회원」 바로 아래, 설명 줄 없음.
  // 닉네임 판정 설정 — 「닉네임 검토」 바로 아래, 설명 줄 없음.
  // SPEC-FDH-356-admin-web §2 — 「운영」 끝에 「챗봇 기록」, 설명 줄 없음.
  // 편성표 — 「같이보기」 맨 앞에 「편성표」.
  // SPEC-FDH-392-admin-web §2 — 「같이보기」 뒤 「콘텐츠 관리」 묶음에 「티어리스트 설정」, 설명 줄 없음.
  // 이벤트 목록(#179) — 「편성」 묶음 「메인 배너」 바로 다음, 설명 줄 없음.
  // 공지 스낵바(#237) — 「편성」 묶음 「이벤트 목록」 바로 다음, 설명 줄 없음. 메뉴 22개.
  it('사이드바가 파이프라인 3개·편성 4개·운영 9개·같이보기 5개·콘텐츠 관리 1개를 이 순서로 보여주고 부연 없는 메뉴는 제목 한 줄이다', async () => {
    await renderAppWithSession()

    const sidebar = screen.getByRole('navigation', { name: '어드민 전역 메뉴' })
    // 워드마크 링크가 첫 항목이라 메뉴만 남기고 잘라 낸다.
    const labels = within(sidebar)
      .getAllByRole('link')
      .slice(1)
      .map((link) => link.textContent)

    expect(labels).toEqual([
      '작품 대시보드파이프라인 모니터링',
      '작품 관리등록 / 설정 / 수정',
      '작품 가이드 생성파이프라인 실행',
      // 티켓에 괄호 부연이 없는 메뉴라 설명 줄을 만들지 않는다(FR-1).
      '메인화면 큐레이션 설정',
      '메인 배너',
      '이벤트 목록',
      '공지 스낵바',
      '문의접수 · 신고 처리',
      '가이드 요청준비 중 작품 수요',
      '약관·처리방침',
      'Slack 알림',
      '디스코드',
      '회원',
      '닉네임 검토',
      '닉네임 판정 설정',
      '챗봇 기록',
      '편성표이번 주 시간표 · 운영 편성',
      '같이보기 작품넷플릭스 링크 · 러닝타임',
      '정기 갱신방영 중 작품 일괄 업데이트',
      '봇 방로비 공개방 상시 운영',
      '봇 계정시계 봇 시스템 계정',
      '티어리스트 설정',
    ])
    expect(within(sidebar).getByText('파이프라인')).toBeInTheDocument()
    expect(within(sidebar).getByText('편성')).toBeInTheDocument()
    expect(within(sidebar).getByText('운영')).toBeInTheDocument()
    expect(within(sidebar).getByText('같이보기')).toBeInTheDocument()
    expect(within(sidebar).getByText('콘텐츠 관리')).toBeInTheDocument()
  })

  // SPEC-FDH-289-admin-fe 케이스 2 — 버전 화면에서도 「약관·처리방침」만 활성이다.
  it('/policies/privacy-policy/2 에서는 약관·처리방침 메뉴만 활성이다', async () => {
    await renderAppWithSession({ initialPath: '/policies/privacy-policy/2' })

    const sidebar = screen.getByRole('navigation', {
      name: '어드민 전역 메뉴',
    })
    const active = within(sidebar)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page')
    expect(active.map((link) => link.textContent)).toStrictEqual([
      '약관·처리방침',
    ])
  })

  // SPEC-FDH-294-admin-fe 케이스 2 — 상세(`/members/$uid`)에서도 「회원」만 활성이다.
  it.each(['/members', '/members/0199a3c7-5b2e-7f10-8d64-3e9f1a7c2b58'])(
    '%s 에서는 회원 메뉴만 활성이다',
    async (path) => {
      await renderAppWithSession({ initialPath: path })

      const sidebar = screen.getByRole('navigation', {
        name: '어드민 전역 메뉴',
      })
      const active = within(sidebar)
        .getAllByRole('link')
        .filter((link) => link.getAttribute('aria-current') === 'page')
      expect(active.map((link) => link.textContent)).toStrictEqual(['회원'])
    },
  )

  // 닉네임 검토는 `/members` 밖 경로라 거르기·쪽이 걸려 있어도 「닉네임 검토」만 활성이다.
  it.each(['/nickname-reviews', '/nickname-reviews?status=REVIEWED&page=2'])(
    '%s 에서는 닉네임 검토 메뉴만 활성이다',
    async (path) => {
      await renderAppWithSession({ initialPath: path })

      const sidebar = screen.getByRole('navigation', {
        name: '어드민 전역 메뉴',
      })
      const active = within(sidebar)
        .getAllByRole('link')
        .filter((link) => link.getAttribute('aria-current') === 'page')
      expect(active.map((link) => link.textContent)).toStrictEqual([
        '닉네임 검토',
      ])
    },
  )

  // SPEC-FDH-230-web 케이스 3 — 하위 경로에서도 「같이보기 작품」만 활성이다.
  it.each([
    '/cowatch/titles/new',
    '/cowatch/titles/12',
    '/cowatch/titles/history',
  ])('%s 에서는 같이보기 작품 메뉴만 활성이다', async (path) => {
    await renderAppWithSession({ initialPath: path })

    const sidebar = screen.getByRole('navigation', {
      name: '어드민 전역 메뉴',
    })
    const active = within(sidebar)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page')
    expect(active.map((link) => link.textContent)).toStrictEqual([
      '같이보기 작품넷플릭스 링크 · 러닝타임',
    ])
  })

  // SPEC-FDH-230-web 케이스 158 — 정기 갱신은 `/cowatch/titles` 밖이라 「정기 갱신」만 활성이다.
  it('/cowatch/refresh 에서는 정기 갱신 메뉴만 활성이다', async () => {
    await renderAppWithSession({ initialPath: '/cowatch/refresh' })

    const sidebar = screen.getByRole('navigation', {
      name: '어드민 전역 메뉴',
    })
    const active = within(sidebar)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('aria-current') === 'page')
    expect(active.map((link) => link.textContent)).toStrictEqual([
      '정기 갱신방영 중 작품 일괄 업데이트',
    ])
  })
})
