import { beforeEach, describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { AccountMenu } from '@/components/AccountMenu'
import { i18n } from '@/lib/i18n'
import { renderWithProviders } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 헤더 계정 영역 — SPEC-FDH-128-fe §4 케이스 38·39·40.
 *
 * 표시 축이 닉네임 하나로 단일화되면서(ARCH §6 D-3 · SD-15) 아바타와 OAuth 이름이 빠졌다.
 *
 * 슬롯 **폭**은 여기서 단언하지 않는다 — jsdom은 레이아웃을 계산하지 않고 Tailwind 유틸리티도
 * 적용되지 않아 `≤ 88`을 관측할 수 없다. 그 몫은 E2E(`e2e/shell.spec.ts` — 최대 폭 불변·헤더
 * 높이 불변)가 진다(§3.7 마지막 행). 여기서 지는 것은 "잘려도 접근 가능 이름은 온전한가"다.
 */

const profile = {
  nickname: '아리스',
  nicknameCode: '184233',
  email: 'member01@example.com',
}

function renderMenu(nickname = profile.nickname) {
  return renderWithProviders(
    <AccountMenu
      profile={{ ...profile, nickname }}
      onProfile={() => {}}
      onSupport={() => {}}
      onLogout={() => {}}
    />,
  )
}

describe('<AccountMenu />', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('ko')
  })

  it('로그인 상태의 계정 트리거에는 닉네임만 있고 아바타도 OAuth 이름도 없다', () => {
    renderMenu()

    const trigger = screen.getByRole('button', { name: '아리스' })
    expect(trigger).toBeVisible()
    // 아바타는 이미지 노드였다 — 표시 계약에서 사진이 빠져 그릴 값 자체가 없다(NFR-4).
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(trigger).not.toHaveTextContent('member01@example.com')
  })

  it('닉네임이 길어도 한 줄 말줄임으로 자르고 접근 가능 이름은 전체를 유지한다', () => {
    const longNickname = '가'.repeat(20)
    renderMenu(longNickname)

    // 잘림은 CSS 말줄임이라 텍스트 내용이 줄지 않는다 — 그래서 접근 가능 이름이 온전하다(§3.7).
    const trigger = screen.getByRole('button', { name: longNickname })
    expect(trigger).toHaveTextContent(longNickname)
    expect(trigger.querySelector('.truncate')).not.toBeNull()
  })

  it('계정 메뉴를 열면 머리에 이메일이 오고 항목은 프로필·고객센터·로그아웃이다', async () => {
    const user = userEvent.setup()
    renderMenu()

    await user.click(screen.getByRole('button', { name: '아리스' }))

    expect(await screen.findByText(profile.email)).toBeVisible()
    expect(
      screen.getAllByRole('menuitem').map((item) => item.textContent),
    ).toEqual([
      ko['profile.title'],
      ko['account.support'],
      ko['account.logout'],
    ])
    // 탈퇴 진입점은 `/profile` 계정 관리 구역 하나다 — 계정 메뉴에는 없다.
    expect(
      screen.queryByRole('menuitem', { name: ko['account.withdraw'] }),
    ).not.toBeInTheDocument()
  })
})
