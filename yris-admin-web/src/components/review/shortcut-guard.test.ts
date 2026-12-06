import { describe, expect, it } from 'vitest'
import type { ShortcutEventLike } from './shortcut-guard'
import { resolveShortcut } from './shortcut-guard'

function eventOf(
  overrides: Partial<ShortcutEventLike> = {},
): ShortcutEventLike {
  return {
    code: 'KeyA',
    metaKey: false,
    ctrlKey: false,
    altKey: false,
    isComposing: false,
    target: null,
    ...overrides,
  }
}

describe('resolveShortcut', () => {
  it('물리 키 위치로 네 조작을 가른다', () => {
    const actions = ['KeyJ', 'KeyK', 'KeyA', 'KeyR'].map((code) =>
      resolveShortcut(eventOf({ code }), false),
    )

    expect(actions).toStrictEqual([
      'prevBlock',
      'nextBlock',
      'approve',
      'compose',
    ])
  })

  it('맡지 않은 키는 흘려보낸다', () => {
    expect(resolveShortcut(eventOf({ code: 'KeyB' }), false)).toBe(null)
  })

  it('조합 키가 눌린 입력은 처리하지 않는다', () => {
    expect(resolveShortcut(eventOf({ metaKey: true }), false)).toBe(null)
    expect(resolveShortcut(eventOf({ ctrlKey: true }), false)).toBe(null)
    expect(resolveShortcut(eventOf({ altKey: true }), false)).toBe(null)
  })

  it('IME 조합 중의 키는 글자를 만드는 중이라 무시한다', () => {
    expect(resolveShortcut(eventOf({ isComposing: true }), false)).toBe(null)
  })

  it('모달이 열려 있으면 판정 단축이 걸리지 않는다', () => {
    expect(resolveShortcut(eventOf(), true)).toBe(null)
  })

  it('텍스트 입력·여러 줄 입력에서는 타이핑이 우선이다', () => {
    const input = document.createElement('input')
    const textarea = document.createElement('textarea')

    expect(resolveShortcut(eventOf({ target: input }), false)).toBe(null)
    expect(resolveShortcut(eventOf({ target: textarea }), false)).toBe(null)
  })

  it('체크박스·라디오는 순차 검수의 일부라 차단하지 않는다', () => {
    const checkbox = document.createElement('input')
    checkbox.type = 'checkbox'
    const radio = document.createElement('input')
    radio.type = 'radio'

    expect(resolveShortcut(eventOf({ target: checkbox }), false)).toBe(
      'approve',
    )
    expect(resolveShortcut(eventOf({ target: radio }), false)).toBe('approve')
  })
})
