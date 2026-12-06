import { describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { readInitialLanguage } from '@/lib/i18n'
import { setUiLanguage } from '@/test/fake-chrome'

describe('readInitialLanguage', () => {
  it('저장값이 없고 크롬이 ko-KR이면 ko이고 저장하지 않는다 — #51', async () => {
    setUiLanguage('ko-KR')
    const set = vi.spyOn(fakeBrowser.storage.local, 'set')

    await expect(readInitialLanguage()).resolves.toBe('ko')
    expect(set).not.toHaveBeenCalled()
    expect(await fakeBrowser.storage.local.get('yris.language')).toEqual({
      'yris.language': undefined,
    })
  })

  it('저장값이 없고 크롬이 ja면 en이다 — #52', async () => {
    setUiLanguage('ja')

    await expect(readInitialLanguage()).resolves.toBe('en')
  })

  it('저장값이 fr처럼 잘못되면 크롬 언어로 고른다 — #53', async () => {
    await fakeBrowser.storage.local.set({ 'yris.language': 'fr' })
    setUiLanguage('ko')

    await expect(readInitialLanguage()).resolves.toBe('ko')
  })

  it('저장값이 en이면 크롬 언어와 상관없이 en이다', async () => {
    await fakeBrowser.storage.local.set({ 'yris.language': 'en' })
    setUiLanguage('ko-KR')

    await expect(readInitialLanguage()).resolves.toBe('en')
  })
})
