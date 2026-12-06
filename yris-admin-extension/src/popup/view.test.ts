// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { createEnabledSwitch, ENABLED_KEY } from '@/enabled'
import { POPUP_TEXT, renderPopup } from './view'

/** 툴바 팝업 (SPEC-FDH-230-ext §3.5, 케이스 38 · SPEC-FDH-409-admin §3.10, X15 · cowatch-extension#66). */

function setup(
  initial: Record<string, unknown> = {},
  { failSet = false }: { failSet?: boolean } = {},
) {
  const stored = { ...initial }
  const badge = { text: '' }
  const enabledSwitch = createEnabledSwitch({
    storage: {
      get: (key) =>
        Promise.resolve(key in stored ? { [key]: stored[key] } : {}),
      set: (items) => {
        if (failSet) return Promise.reject(new Error('quota'))
        Object.assign(stored, items)
        return Promise.resolve()
      },
    },
    onChanged: { addListener: () => undefined },
    badge: {
      setBadgeText: ({ text }) => {
        badge.text = text
        return Promise.resolve()
      },
      setBadgeBackgroundColor: () => Promise.resolve(),
    },
  })
  const root = document.createElement('main')
  document.body.replaceChildren(root)
  return { root, stored, badge, enabledSwitch }
}

function parts(root: HTMLElement) {
  const toggle = root.querySelector<HTMLButtonElement>('[role="switch"]')
  if (toggle === null) throw new Error('스위치가 없다')
  return {
    toggle,
    status: root.querySelector('[role="status"]')?.textContent,
    foot: root.querySelector('footer')?.textContent,
    tag: root.querySelector('.tag')?.textContent,
  }
}

describe('팝업', () => {
  it('케이스 38·X15 — 값이 없으면 켜짐·aria-checked true·버전, ADMIN 표지와 세 OTT 문구가 보인다', async () => {
    const { root, enabledSwitch } = setup()

    await renderPopup(root, {
      enabledSwitch,
      version: '0.7.0',
      isDevelopment: false,
      iconSrc: 'icons/icon-48.png',
    })

    const { toggle, status, foot, tag } = parts(root)
    expect(toggle.getAttribute('aria-checked')).toBe('true')
    expect(toggle.textContent).toBe(POPUP_TEXT.on)
    expect(status).toBe(
      '어드민 화면에서 넷플릭스·TVING·쿠팡플레이를 읽을 수 있어요',
    )
    expect(root.querySelector('.subtitle')?.textContent).toBe(
      '넷플릭스·TVING·쿠팡플레이 수집',
    )
    expect(foot).toBe('버전 0.7.0')
    expect(tag).toBe('ADMIN')
  })

  it('케이스 38 — 스위치를 누르면 저장소 false·꺼짐·OFF 배지, 다시 누르면 true·빈 배지', async () => {
    const { root, stored, badge, enabledSwitch } = setup()
    await renderPopup(root, {
      enabledSwitch,
      version: '0.7.0',
      isDevelopment: false,
      iconSrc: 'icons/icon-48.png',
    })
    const { toggle } = parts(root)

    toggle.click()
    await expect.poll(() => stored[ENABLED_KEY]).toBe(false)
    await expect.poll(() => toggle.getAttribute('aria-checked')).toBe('false')
    expect(toggle.textContent).toBe(POPUP_TEXT.off)
    expect(parts(root).status).toBe(
      '꺼져 있어요. 넷플릭스·TVING·쿠팡플레이를 읽지 않아요',
    )
    expect(badge.text).toBe('OFF')

    toggle.click()
    await expect.poll(() => stored[ENABLED_KEY]).toBe(true)
    await expect.poll(() => toggle.getAttribute('aria-checked')).toBe('true')
    expect(badge.text).toBe('')
  })

  it('저장된 꺼짐을 그대로 보이고, 개발 빌드면 바닥에 「· 개발」', async () => {
    const { root, enabledSwitch } = setup({ [ENABLED_KEY]: false })

    await renderPopup(root, {
      enabledSwitch,
      version: '0.7.0',
      isDevelopment: true,
      iconSrc: 'icons/icon-48.png',
    })

    expect(parts(root).toggle.getAttribute('aria-checked')).toBe('false')
    expect(parts(root).foot).toBe('버전 0.7.0 · 개발')
  })

  it('저장에 실패하면 상태를 바꾸지 않고 다시 누르라고 알린다', async () => {
    const { root, enabledSwitch } = setup({}, { failSet: true })
    await renderPopup(root, {
      enabledSwitch,
      version: '0.7.0',
      isDevelopment: false,
      iconSrc: 'icons/icon-48.png',
    })
    const { toggle } = parts(root)

    toggle.click()

    await expect.poll(() => parts(root).status).toBe(POPUP_TEXT.saveFailed)
    expect(toggle.getAttribute('aria-checked')).toBe('true')
    expect(toggle.disabled).toBe(false)
  })
})
