import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { RemoteMove } from './tier-live'
import { useMoveNotice } from './use-move-notice'

function remote(seq: number): RemoteMove {
  return { itemId: seq, lane: 'C', by: '구름', seq }
}

function advance(ms: number) {
  act(() => {
    vi.advanceTimersByTime(ms)
  })
}

function renderNotice() {
  return renderHook(({ move }) => useMoveNotice(move), {
    initialProps: { move: null as RemoteMove | null },
  })
}

describe('이동 알림 표시 시간', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('이동이 오면 바로 뜨고 4초 뒤 닫힌다', () => {
    const { result, rerender } = renderNotice()

    rerender({ move: remote(1) })
    advance(0)
    expect(result.current).toEqual({ move: remote(1), isOpen: true })

    advance(3999)
    expect(result.current.isOpen).toBe(true)
    advance(1)
    expect(result.current.isOpen).toBe(false)
  })

  it('0.5초 안에 온 이동은 앞 글을 0.5초 채운 뒤 바꾼다', () => {
    const { result, rerender } = renderNotice()
    rerender({ move: remote(1) })
    advance(0)

    advance(200)
    rerender({ move: remote(2) })
    advance(299)
    expect(result.current.move?.seq).toBe(1)

    advance(1)
    expect(result.current.move?.seq).toBe(2)
  })

  it('밀린 이동은 줄 세우지 않고 가장 최근 것만 보여 준다', () => {
    const { result, rerender } = renderNotice()
    rerender({ move: remote(1) })
    advance(0)

    rerender({ move: remote(2) })
    advance(100)
    rerender({ move: remote(3) })
    advance(400)

    expect(result.current.move?.seq).toBe(3)
  })

  it('글이 바뀌면 닫히는 시간을 그 글부터 다시 센다', () => {
    const { result, rerender } = renderNotice()
    rerender({ move: remote(1) })
    advance(0)

    advance(3000)
    rerender({ move: remote(2) })
    advance(0)
    advance(3999)
    expect(result.current.isOpen).toBe(true)

    advance(1)
    expect(result.current.isOpen).toBe(false)
  })

  it('닫힌 뒤 온 이동은 기다리지 않고 바로 뜬다', () => {
    const { result, rerender } = renderNotice()
    rerender({ move: remote(1) })
    advance(5000)

    rerender({ move: remote(2) })
    advance(0)

    expect(result.current).toEqual({ move: remote(2), isOpen: true })
  })
})
