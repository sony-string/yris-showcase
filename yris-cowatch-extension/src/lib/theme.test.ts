import { describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import {
  applyTheme,
  currentTheme,
  readInitialTheme,
  setTheme,
  startThemeSync,
} from '@/lib/theme'

/** OS가 다크라고 답하는 `matchMedia`로 잠깐 바꾼다. */
function withOsDark<T>(run: () => T): T {
  const original = window.matchMedia
  window.matchMedia = ((query: string) => ({
    ...original(query),
    matches: query === '(prefers-color-scheme: dark)',
  })) as typeof window.matchMedia
  try {
    return run()
  } finally {
    window.matchMedia = original
  }
}

describe('readInitialTheme', () => {
  it('저장값이 없으면 OS 설정을 따르고 저장하지 않는다', async () => {
    const set = vi.spyOn(fakeBrowser.storage.local, 'set')

    await expect(readInitialTheme()).resolves.toBe('light')
    await expect(withOsDark(() => readInitialTheme())).resolves.toBe('dark')
    expect(set).not.toHaveBeenCalled()
  })

  it('저장값이 있으면 OS 설정과 상관없이 그 값이다', async () => {
    await fakeBrowser.storage.local.set({ 'yris.theme': 'light' })

    await expect(withOsDark(() => readInitialTheme())).resolves.toBe('light')
  })

  it('저장값이 잘못되면 OS 설정으로 고른다', async () => {
    await fakeBrowser.storage.local.set({ 'yris.theme': 'sepia' })

    await expect(withOsDark(() => readInitialTheme())).resolves.toBe('dark')
  })
})

describe('setTheme', () => {
  it('<html data-theme>을 바꾸고 기기 저장소에 남긴다', async () => {
    expect(currentTheme()).toBe('light')

    await setTheme('dark')

    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(currentTheme()).toBe('dark')
    expect(await fakeBrowser.storage.local.get('yris.theme')).toEqual({
      'yris.theme': 'dark',
    })
  })
})

describe('startThemeSync', () => {
  it('다른 창 패널이 고른 테마를 따라가고, 걷으면 멈춘다', async () => {
    applyTheme('light')
    const stop = startThemeSync()

    await fakeBrowser.storage.local.set({ 'yris.theme': 'dark' })
    expect(currentTheme()).toBe('dark')

    stop()
    await fakeBrowser.storage.local.set({ 'yris.theme': 'light' })
    expect(currentTheme()).toBe('dark')
  })
})
