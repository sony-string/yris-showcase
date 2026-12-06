import { describe, expect, it } from 'vitest'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderApp } from '@/test/test-utils'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import ko from '@/locales/ko.json'

/**
 * 로그인 창의 하단 안내·줄바꿈 — SPEC-FDH-28-auth-fe §4 케이스 52·53.
 *
 * 맥락별 제목·부제(케이스 51)는 창을 여는 화면의 테스트가 본다 — 가이드 스크롤(`guide-scroll-login`),
 * 같이보기 참여(`cowatch-guest-join`), 방 만들기(`cowatch-create`).
 */

/** 보이는 글자 — 가운뎃점 앞뒤의 단어 결합 문자(U+2060)는 줄바꿈만 막고 보이지 않는다. */
function visibleText(element: Element): string {
  return (element.textContent ?? '').replaceAll('\u2060', '')
}

function noticeOf(dialog: HTMLElement): HTMLElement {
  const firstLine = ko['auth.login.notice'].split('\n')[0]
  return within(dialog).getByText(
    (_, element) =>
      element?.tagName === 'P' && visibleText(element).startsWith(firstLine),
  )
}

describe('로그인 창 하단', () => {
  it('안내문은 두 줄이고 그 아래 개인정보처리방침·이용약관 링크가 새 탭으로 열린다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/' })
    await user.click(
      await screen.findByRole('button', { name: ko['auth.login.open'] }),
    )
    const dialog = await screen.findByRole('dialog')

    const lines = ko['auth.login.notice'].split('\n')
    expect(lines).toHaveLength(2)
    expect(
      [...noticeOf(dialog).children].map((line) => visibleText(line)),
    ).toEqual(lines)

    const privacy = within(dialog).getByRole('link', {
      name: ko['policy.privacy.name'],
    })
    const terms = within(dialog).getByRole('link', {
      name: ko['policy.terms.name'],
    })
    expect(privacy).toHaveAttribute('href', '/policies/privacy-policy')
    expect(terms).toHaveAttribute('href', '/policies/terms')
    for (const link of [privacy, terms]) {
      expect(link).toHaveAttribute('target', '_blank')
    }
  })
})

describe('줄바꿈 표시', () => {
  it('제목·안내문은 줄마다 따로 선 블록이고, 가운뎃점 앞뒤에 단어 결합 문자를 끼워도 보이는 글자는 문구와 같다', async () => {
    await renderApp({ initialPath: '/' })
    act(() => {
      useAuthModalStore.getState().open({ context: 'guide' })
    })
    const dialog = await screen.findByRole('dialog')

    const heading = within(dialog).getByRole('heading', { level: 2 })
    expect([...heading.children].map((line) => visibleText(line))).toEqual(
      ko['auth.login.guide.title'].split('\n'),
    )
    expect(heading.textContent).toBe(ko['auth.login.guide.title'])

    const notice = noticeOf(dialog)
    expect(notice.textContent).toContain('\u2060·\u2060')
    expect(visibleText(notice)).toBe(ko['auth.login.notice'])
  })
})
