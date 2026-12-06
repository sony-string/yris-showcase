import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderApp } from '@/test/test-utils'
import {
  COUPANG_PLAY_TRADEMARK_OWNER,
  TVING_TRADEMARK_OWNER,
} from '@/lib/cowatch-ott'
import { currentLanguage } from '@/lib/i18n'
import { STORAGE_KEYS } from '@/lib/storage'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 언어 전환 — SPEC-FDH-26-shell §4 케이스 12·13.
 *
 * **문구 자체는 검증하지 않는다**(사용자 지시 2026-07-25) — 단언은 번들 값을 참조한다.
 * 검증 대상은 전환이 chrome 전체에 즉시 반영되는가와 그 값이 지속되는가다.
 *
 * 서버 데이터 텍스트의 언어 전환은 셸에 서버 조회가 없어 여기서 검증하지 않는다
 * — `?lang=` 전송·queryKey 캐시 분리·refetch의 검증 소유자는 FDH-99·FDH-100이다.
 */
describe('<LanguageSwitcher />', () => {
  it('언어를 영어로 전환하면 네비 라벨과 푸터 고지가 영어 번들 값으로 바뀐다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/', language: 'ko' })

    await user.selectOptions(
      screen.getByRole('combobox', { name: ko['nav.language'] }),
      'en',
    )

    const navigation = within(screen.getByRole('banner')).getByRole(
      'navigation',
    )

    await waitFor(() => {
      expect(
        within(navigation).getByRole('link', { name: en['nav.main'] }),
      ).toBeInTheDocument()
    })
    expect(
      within(navigation).getByRole('link', { name: en['nav.animeGuide'] }),
    ).toBeInTheDocument()
    expect(
      within(navigation).getByRole('link', { name: en['nav.cowatch'] }),
    ).toBeInTheDocument()
    expect(screen.getByRole('contentinfo')).toHaveTextContent(
      en['footer.ottNotice']
        .replace('{{tvingOwner}}', TVING_TRADEMARK_OWNER.en)
        .replace('{{coupangPlayOwner}}', COUPANG_PLAY_TRADEMARK_OWNER.en),
    )
  })

  it('언어를 영어로 전환하면 404 화면 문구도 영어 번들 값으로 바뀐다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/존재하지-않는-경로', language: 'ko' })

    await user.selectOptions(
      screen.getByRole('combobox', { name: ko['nav.language'] }),
      'en',
    )

    expect(
      await screen.findByRole('heading', { name: en['error.notFound.title'] }),
    ).toBeVisible()
  })

  it('전환한 표시 언어가 로컬 저장소에 지속되고 조회 언어 값으로 노출된다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/', language: 'ko' })

    await user.selectOptions(
      screen.getByRole('combobox', { name: ko['nav.language'] }),
      'en',
    )

    await waitFor(() => {
      expect(currentLanguage()).toBe('en')
    })
    expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBe('en')
  })

  it('현재 표시 언어가 컨트롤에 선택된 값으로 표시된다', async () => {
    await renderApp({ initialPath: '/', language: 'ko' })

    expect(
      screen.getByRole('combobox', { name: ko['nav.language'] }),
    ).toHaveValue('ko')
  })
})
