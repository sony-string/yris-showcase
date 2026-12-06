import { beforeEach, describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import { AccountInfoCard } from '@/components/AccountInfoCard'
import { i18n } from '@/lib/i18n'
import { renderWithProviders } from '@/test/test-utils'
import { PROVIDERS, type Account } from '@/schemas/user-profile'
import ko from '@/locales/ko.json'

/**
 * 계정 카드의 로그인 수단 문구 — SPEC-FDH-209-web §4 케이스 3 (→FR-1).
 *
 * 서버는 `provider` 값만 싣고 표시 문구는 화면 리소스가 그 값으로 찾는다(decisions.md D-43).
 * 1차 로그인은 Google뿐이라 라우트 테스트로는 나머지 두 값이 한 번도 그려지지 않는다 — 그래서
 * 카드를 단독으로 띄워 세 값을 모두 본다.
 */

const expectedLabels: Record<Account['provider'], string> = {
  GOOGLE: ko['profile.provider.google'],
  KAKAO: ko['profile.provider.kakao'],
  NAVER: ko['profile.provider.naver'],
}

function renderCard(provider: Account['provider']) {
  return renderWithProviders(
    <AccountInfoCard
      account={{ name: '의현', email: 'yris.user@gmail.com', provider }}
    />,
  )
}

describe('<AccountInfoCard />', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('ko')
  })

  it.each(PROVIDERS)('로그인 수단 %s는 해당 문구로 보인다', (provider) => {
    renderCard(provider)

    expect(screen.getByText(expectedLabels[provider])).toBeVisible()
    // 다른 수단의 문구는 없다 — 키를 잘못 찾으면 옆 값이 그려진다.
    for (const other of PROVIDERS.filter((value) => value !== provider)) {
      expect(screen.queryByText(expectedLabels[other])).not.toBeInTheDocument()
    }
  })
})
