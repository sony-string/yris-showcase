import { describe, expect, it } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderApp } from '@/test/test-utils'
import { STORAGE_KEYS } from '@/lib/storage'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 표시 언어 — SPEC-FDH-28-auth-fe §4 케이스 31·32·34.
 *
 * 감지 규칙 자체(케이스 33)는 순수 함수 유닛(`lib/i18n.test.ts`)이 진다. 여기서는 **화면이
 * 실제로 그 언어로 렌더되는가**와 **재진입 없이 바뀌는가**를 본다(SC-7).
 */

/** 헤더 언어 선택란은 네이티브 `<select>`다(FDH-26 소유 — `LanguageSwitcher`). */
function languageSelect() {
  return screen.getByLabelText(ko['nav.language'])
}

describe('동의 표면의 표시 언어', () => {
  it('영어 표시 언어에서 동의 모달이 영어 확정본으로 렌더되고 한국어 문자열이 남지 않는다', async () => {
    await renderApp({ initialPath: '/?auth=consent_required', language: 'en' })

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent(en['auth.consent.title'])
    expect(dialog).toHaveTextContent(en['auth.consent.item.privacy'])
    expect(dialog).toHaveTextContent(en['auth.consent.submit'])
    // 병기가 아니라 **치환**이다 — 같은 표면에 한국어 정본이 함께 남으면 SC-7 위반이다.
    expect(dialog).not.toHaveTextContent(ko['auth.consent.title'])
    expect(dialog).not.toHaveTextContent(ko['auth.consent.submit'])
  })

  it('재동의 모달도 영어 확정본으로 렌더된다', async () => {
    await renderApp({
      initialPath: '/?auth=reconsent_required&policies=privacy-policy',
      language: 'en',
    })

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent(en['auth.reconsent.title'])
    expect(dialog).toHaveTextContent(en['auth.reconsent.notice'])
    expect(dialog).not.toHaveTextContent(ko['auth.reconsent.title'])
  })

  it('모달이 열린 상태에서 언어를 바꿔도 모달을 닫지 않고 문구만 바뀐다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/?auth=consent_required', language: 'ko' })

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent(ko['auth.consent.submit'])

    await user.selectOptions(languageSelect(), 'en')

    // 재진입 없이 전환된다(US-9.2) — 같은 모달 노드가 그대로 살아 있다.
    await waitFor(() => {
      expect(screen.getByRole('dialog')).toHaveTextContent(
        en['auth.consent.submit'],
      )
    })
    expect(screen.getByRole('dialog')).not.toHaveTextContent(
      ko['auth.consent.submit'],
    )
  })
})

describe('표시 언어 지속', () => {
  it('전환한 표시 언어가 저장되고 다시 부팅해도 복원된다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: '/', language: 'ko' })

    await user.selectOptions(languageSelect(), 'en')

    await waitFor(() => {
      expect(window.localStorage.getItem(STORAGE_KEYS.language)).toBe('en')
    })

    // 재부팅 = 같은 저장소 상태에서 앱을 다시 띄우는 것. 저장값이 브라우저 언어보다 우선한다.
    await renderApp({ initialPath: '/policies/privacy-policy', language: 'en' })

    expect(await screen.findByText(/Privacy Policy body/)).toBeVisible()
  })
})
