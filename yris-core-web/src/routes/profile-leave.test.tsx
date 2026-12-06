import { describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 프로필 이탈 확인 — SPEC-FDH-209-web §4 케이스 21~26 (→FR-8 · US-5.1 · SC-4).
 *
 * 막는 조건은 **draft가 서버 값과 다를 때만**이다(§3.6). 그래서 "고쳤다"만이 아니라 "안 고쳤다"·
 * "되돌렸다"·"저장했다"도 함께 본다 — 조건이 draft의 존재로 새면 그 셋에서 확인이 잘못 뜬다.
 *
 * 이동은 헤더 네비의 링크로 일으킨다 — 사용자가 페이지를 떠나는 실제 경로다. 창 닫기·새로고침
 * (`beforeunload`)은 브라우저 히스토리에만 붙어 메모리 히스토리를 쓰는 이 층에서는 볼 수 없다.
 */

async function renderLoadedProfilePage() {
  setMockSignedIn(true)
  const rendered = await renderApp({ initialPath: '/profile' })
  await screen.findByRole('textbox', { name: /^닉네임/ })
  return { ...rendered, user: userEvent.setup() }
}

async function editNickname(
  user: ReturnType<typeof userEvent.setup>,
  value: string,
) {
  const nickname = screen.getByRole('textbox', { name: /^닉네임/ })
  await user.clear(nickname)
  await user.type(nickname, value)
}

/** 헤더 네비의 「같이보기 목록」 — 요청 없이 그려지는 단순한 목적지다. */
async function leaveToCowatch(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('link', { name: ko['nav.cowatch'] }))
}

function leaveDialog() {
  return screen.queryByRole('alertdialog', { name: ko['profile.leave.title'] })
}

describe('이탈 확인', () => {
  it('값을 고친 뒤 다른 경로로 이동하면 확인을 받는다', async () => {
    const { router, user } = await renderLoadedProfilePage()
    await editNickname(user, 'yeongpyo')

    await leaveToCowatch(user)

    const dialog = await screen.findByRole('alertdialog', {
      name: ko['profile.leave.title'],
    })
    expect(dialog).toHaveTextContent(ko['profile.leave.body'])
    expect(router.state.location.pathname).toBe('/profile')
  })

  it('확인에서 머무르기를 고르면 경로가 그대로이고 고친 값이 유지된다', async () => {
    const { router, user } = await renderLoadedProfilePage()
    await editNickname(user, 'yeongpyo')
    await leaveToCowatch(user)
    await screen.findByRole('alertdialog', { name: ko['profile.leave.title'] })

    await user.click(
      screen.getByRole('button', { name: ko['profile.leave.stay'] }),
    )

    await waitFor(() => expect(leaveDialog()).not.toBeInTheDocument())
    expect(router.state.location.pathname).toBe('/profile')
    expect(screen.getByRole('textbox', { name: /^닉네임/ })).toHaveValue(
      'yeongpyo',
    )
  })

  it('확인에서 나가기를 고르면 이동한다', async () => {
    const { router, user } = await renderLoadedProfilePage()
    await editNickname(user, 'yeongpyo')
    await leaveToCowatch(user)
    await screen.findByRole('alertdialog', { name: ko['profile.leave.title'] })

    await user.click(
      screen.getByRole('button', { name: ko['profile.leave.leave'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(leaveDialog()).not.toBeInTheDocument()
  })

  it('값을 안 고치고 이동하면 확인 없이 이동한다', async () => {
    const { router, user } = await renderLoadedProfilePage()

    await leaveToCowatch(user)

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(leaveDialog()).not.toBeInTheDocument()
  })

  it('고쳤다가 원래 값으로 되돌리고 이동하면 확인 없이 이동한다', async () => {
    const { router, user } = await renderLoadedProfilePage()
    await editNickname(user, 'yeongpyo')
    // 편집 흔적(draft)은 남아 있지만 값은 서버와 같다 — 잃을 것이 없다.
    await editNickname(user, 'meowing')

    await leaveToCowatch(user)

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(leaveDialog()).not.toBeInTheDocument()
  })

  it('저장이 성공한 뒤 이동하면 확인 없이 이동한다', async () => {
    const { router, user } = await renderLoadedProfilePage()
    await editNickname(user, 'yeongpyo')
    await user.click(screen.getByRole('button', { name: ko['profile.save'] }))
    await screen.findByText(ko['profile.saved'])

    await leaveToCowatch(user)

    await waitFor(() => expect(router.state.location.pathname).toBe('/cowatch'))
    expect(leaveDialog()).not.toBeInTheDocument()
  })

  it('고친 값이 있어도 탈퇴를 확정하면 이탈 확인과 겹치지 않고 메인으로 간다', async () => {
    // 계정이 이미 없으니 「저장하지 않고 나갈까요?」는 물을 것이 없다(§9 — 탈퇴 모달과 이탈 확인은
    // 겹치지 않는다). 겹치면 탈퇴 모달 위에 확인 창이 한 겹 더 뜬다.
    const { router, user } = await renderLoadedProfilePage()
    await editNickname(user, 'yeongpyo')

    await user.click(
      screen.getByRole('button', { name: ko['account.withdraw'] }),
    )
    await screen.findByRole('alertdialog', {
      name: ko['account.withdraw.title'],
    })
    await user.click(
      screen.getByRole('button', { name: ko['account.withdraw.confirm'] }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(leaveDialog()).not.toBeInTheDocument()
  })
})
