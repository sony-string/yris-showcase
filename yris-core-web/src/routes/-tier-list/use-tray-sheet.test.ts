import { describe, expect, it } from 'vitest'
import { nextTrayPosition } from './use-tray-sheet'

describe('미선정 칸 밀기 판정', () => {
  it('닫힌 칸은 충분히 올리거나 빠르게 튕겨 올려야 열린다', () => {
    expect(nextTrayPosition('closed', 40, 0)).toBe('closed')
    expect(nextTrayPosition('closed', 81, 0)).toBe('open')
    expect(nextTrayPosition('closed', 20, 0.6)).toBe('open')
    expect(nextTrayPosition('closed', -100, -1)).toBe('closed')
  })

  it('열린 칸은 올리면 펼쳐지고 내리면 닫힌다', () => {
    expect(nextTrayPosition('open', 40, 0)).toBe('open')
    expect(nextTrayPosition('open', -40, 0)).toBe('open')
    expect(nextTrayPosition('open', 81, 0)).toBe('full')
    expect(nextTrayPosition('open', 20, 0.6)).toBe('full')
    expect(nextTrayPosition('open', -81, 0)).toBe('closed')
    expect(nextTrayPosition('open', -20, -0.6)).toBe('closed')
  })

  it('펼친 칸은 충분히 내리거나 빠르게 튕겨 내려야 접힌다', () => {
    expect(nextTrayPosition('full', -40, 0)).toBe('full')
    expect(nextTrayPosition('full', -81, 0)).toBe('open')
    expect(nextTrayPosition('full', -20, -0.6)).toBe('open')
    expect(nextTrayPosition('full', 100, 1)).toBe('full')
  })

  it('한 번 밀어 한 칸만 옮기고, 멀리 밀었어도 놓기 직전 튕긴 쪽을 따른다', () => {
    expect(nextTrayPosition('full', -600, -2)).toBe('open')
    expect(nextTrayPosition('open', 100, -1)).toBe('closed')
  })
})
