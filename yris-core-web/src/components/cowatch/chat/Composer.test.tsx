import { act, fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { input, mountChat } from '@/test/cowatch/chat-panel'
import type { FakeRealtime } from '@/test/cowatch/fake-realtime'

/** SPEC-FDH-238-flood-ui §4 C 케이스 7~15 — 도배 거부 안내·흔들림·되돌림. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/cowatch/api-fetch', () => ({ apiFetch }))

const FLOOD = '도배 방지 · 잠시 후 다시 보낼 수 있어요'

let animate: ReturnType<typeof vi.fn>

beforeEach(() => {
  // jsdom엔 Web Animations가 없다 — 흔들림 호출만 기록한다.
  animate = vi.fn()
  HTMLElement.prototype.animate =
    animate as unknown as typeof HTMLElement.prototype.animate
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  apiFetch.mockReset()
  delete (HTMLElement.prototype as Partial<HTMLElement>).animate
})

/** 입력창에 쓰고 보낸다 — 보낸 요청 ID를 돌려준다. */
function sendText(fake: FakeRealtime, text: string): string {
  fireEvent.change(input(), { target: { value: text } })
  fireEvent.submit(input().closest('form') as HTMLFormElement)
  const sent = fake.sent.at(-1)
  if (!sent) throw new Error('보내지 않았습니다')
  return sent.requestId
}

const rateLimit = (fake: FakeRealtime, requestId: string | null) =>
  act(() => fake.error('R', 'chat', { type: 'chat-rate-limited', requestId }))

/** 입력창 상자 — 테두리·흔들림 대상. */
const box = () => input().parentElement as HTMLElement
const notice = () => input().closest('form')?.querySelector('p') as HTMLElement

describe('도배 안내', () => {
  it('7 거부 — 안내 문구 · 코랄 테두리 · 입력창 활성 · 상자만 한 번 흔들림', async () => {
    const fake = await mountChat(apiFetch)
    rateLimit(fake, sendText(fake, 'ㅋㅋ'))

    expect(screen.getByText(FLOOD)).toBeInTheDocument()
    expect(box()).toHaveClass('border-brand-coral')
    expect(input()).toBeEnabled()
    expect(animate).toHaveBeenCalledOnce()
    expect(animate.mock.contexts[0]).toBe(box())
    const [keyframes, options] = animate.mock.calls[0] as [
      Keyframe[],
      KeyframeAnimationOptions,
    ]
    expect(keyframes.map((k) => [k.offset, k.transform])).toEqual([
      [0, 'translateX(0px)'],
      [0.15, 'translateX(-7px)'],
      [0.3, 'translateX(6px)'],
      [0.45, 'translateX(-5px)'],
      [0.6, 'translateX(4px)'],
      [0.75, 'translateX(-2px)'],
      [0.9, 'translateX(1px)'],
      [1, 'translateX(0px)'],
    ])
    expect(keyframes.every((k) => k.easing === 'ease-in-out')).toBe(true)
    expect(options).toEqual({ duration: 380 })
  })

  it('8 다시 거부 — 안내는 그대로 두고 흔들림·10초를 처음부터, 마지막 거부 10초 뒤 지움', async () => {
    const fake = await mountChat(apiFetch)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    rateLimit(fake, sendText(fake, 'a'))
    const line = notice().firstChild

    act(() => vi.advanceTimersByTime(6_000))
    rateLimit(fake, sendText(fake, 'b'))
    expect(notice().firstChild).toBe(line)
    expect(animate).toHaveBeenCalledTimes(2)

    act(() => vi.advanceTimersByTime(9_900))
    expect(screen.getByText(FLOOD)).toBeInTheDocument()
    expect(box()).toHaveClass('border-brand-coral')
    act(() => vi.advanceTimersByTime(100))
    expect(screen.queryByText(FLOOD)).not.toBeInTheDocument()
    expect(box()).not.toHaveClass('border-brand-coral')
  })

  it('9 잠그지 않는다 — 안내 중에도 입력하고 보낸다', async () => {
    const fake = await mountChat(apiFetch)
    rateLimit(fake, sendText(fake, 'a'))
    fireEvent.change(input(), { target: { value: '와 진짜' } })
    expect(input()).toHaveValue('와 진짜')
    fireEvent.submit(input().closest('form') as HTMLFormElement)
    expect(fake.sent).toHaveLength(2)
    expect(fake.sent[1]?.body).toEqual({ text: '와 진짜' })
  })

  it('10 되돌림 — 빈 입력창 · 새로 친 글 · 연달아 거부, 커서는 끝', async () => {
    const fake = await mountChat(apiFetch)
    rateLimit(fake, sendText(fake, 'ㅋㅋ'))
    expect(input()).toHaveValue('ㅋㅋ')
    expect(input().selectionStart).toBe(2)

    fireEvent.change(input(), { target: { value: '' } })
    const second = sendText(fake, 'ㅋㅋ')
    fireEvent.change(input(), { target: { value: '와' } })
    rateLimit(fake, second)
    expect(input()).toHaveValue('ㅋㅋ 와')
    expect(input().selectionStart).toBe(4)

    fireEvent.change(input(), { target: { value: '' } })
    const a = sendText(fake, 'A')
    const b = sendText(fake, 'B')
    rateLimit(fake, a)
    rateLimit(fake, b)
    expect(input()).toHaveValue('A B')
  })

  it('모르는 requestId면 목록·입력창 그대로, 안내·흔들림만(§2)', async () => {
    const fake = await mountChat(apiFetch)
    sendText(fake, '그대로')
    rateLimit(fake, null)
    expect(input()).toHaveValue('')
    expect(screen.getByText('그대로')).toBeInTheDocument()
    expect(screen.getByText(FLOOD)).toBeInTheDocument()
    expect(animate).toHaveBeenCalledOnce()
  })

  it('11 한글 조합 중이면 조합이 끝난 뒤 되돌린다', async () => {
    const fake = await mountChat(apiFetch)
    const requestId = sendText(fake, 'ㅋㅋ')
    fireEvent.compositionStart(input())
    fireEvent.change(input(), { target: { value: '안' } })
    rateLimit(fake, requestId)
    expect(input()).toHaveValue('안')
    fireEvent.compositionEnd(input())
    expect(input()).toHaveValue('ㅋㅋ 안')
  })

  it('12 동작 줄이기면 흔들지 않는다 — 안내·테두리는 그대로', async () => {
    const fake = await mountChat(apiFetch)
    const original = window.matchMedia
    window.matchMedia = ((query: string) => ({
      ...original(query),
      matches: query === '(prefers-reduced-motion: reduce)',
    })) as typeof window.matchMedia
    try {
      rateLimit(fake, sendText(fake, 'a'))
    } finally {
      window.matchMedia = original
    }
    expect(animate).not.toHaveBeenCalled()
    expect(screen.getByText(FLOOD)).toBeInTheDocument()
    expect(box()).toHaveClass('border-brand-coral')
  })

  it('13 다른 사유가 오면 바뀌고 도배 타이머가 끝나도 남는다', async () => {
    const fake = await mountChat(apiFetch)
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    rateLimit(fake, sendText(fake, 'a'))
    fireEvent.change(input(), { target: { value: '가'.repeat(201) } })
    fireEvent.submit(input().closest('form') as HTMLFormElement)
    expect(screen.getByText('200자까지만 보낼 수 있어요')).toBeInTheDocument()
    act(() => vi.advanceTimersByTime(10_000))
    expect(screen.getByText('200자까지만 보낼 수 있어요')).toBeInTheDocument()
  })

  it('14 방이 끝나면 도배 안내·테두리 없이 잠김', async () => {
    const fake = await mountChat(apiFetch)
    rateLimit(fake, sendText(fake, 'a'))
    act(() =>
      fake.message('R', 'room', {
        eventId: 'e9',
        type: 'room.ended',
        payload: { reason: null },
      }),
    )
    expect(screen.queryByText(FLOOD)).not.toBeInTheDocument()
    expect(box()).not.toHaveClass('border-brand-coral')
    expect(screen.getByRole('textbox')).toHaveAttribute(
      'placeholder',
      '종료된 방이에요',
    )
  })

  it('15 안내 줄은 aria-live="polite"', async () => {
    await mountChat(apiFetch)
    expect(notice()).toHaveAttribute('aria-live', 'polite')
  })
})
