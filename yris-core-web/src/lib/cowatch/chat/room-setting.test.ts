import { describe, expect, it, vi } from 'vitest'
import { createJoinNoticeSetting } from '@/lib/cowatch/chat/room-setting'

/** SPEC-FDH-237-join-ui §4 케이스 9~11 · §8 다시 연 조회. */

type ApiFetch = Parameters<typeof createJoinNoticeSetting>[0]
const PATH = '/v1/rooms/R1/chat-settings'

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })

function deferred() {
  let resolve!: (response: Response) => void
  const promise = new Promise<Response>((r) => {
    resolve = r
  })
  return { promise, resolve }
}

describe('JoinNoticeSetting', () => {
  it('9 열기 — 응답 전 비활성, 뒤 서버 값', async () => {
    const res = deferred()
    const request = vi.fn<ApiFetch>(() => res.promise)
    const setting = createJoinNoticeSetting(request, 'R1')

    const loading = setting.load()
    expect(setting.busy()).toBe(true)
    res.resolve(json({ joinNotice: false }))
    await loading

    expect(request).toHaveBeenCalledWith(
      'cowatch',
      PATH,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(setting.busy()).toBe(false)
    expect(setting.value()).toBe(false)
    expect(setting.failed()).toBe(false)
  })

  it('10 끄기 — 바로 꺼지고 응답 전 비활성, PUT {joinNotice:false}', async () => {
    const put = deferred()
    const request = vi
      .fn<ApiFetch>()
      .mockResolvedValueOnce(json({ joinNotice: true }))
      .mockReturnValueOnce(put.promise)
    const setting = createJoinNoticeSetting(request, 'R1')
    await setting.load()

    const saving = setting.toggle()
    expect(setting.value()).toBe(false)
    expect(setting.busy()).toBe(true)
    put.resolve(json({ joinNotice: false }))
    await saving

    expect(request).toHaveBeenLastCalledWith(
      'cowatch',
      PATH,
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({ joinNotice: false }),
      }),
    )
    expect(setting.value()).toBe(false)
    expect(setting.busy()).toBe(false)
  })

  it('11 저장 실패 — 서버가 확인한 값으로 되돌리고 실패 표시', async () => {
    const request = vi
      .fn<ApiFetch>()
      .mockResolvedValueOnce(json({ joinNotice: true }))
      .mockResolvedValueOnce(json({ type: 'internal' }, 500))
    const setting = createJoinNoticeSetting(request, 'R1')
    await setting.load()
    await setting.toggle()

    expect(setting.value()).toBe(true)
    expect(setting.failed()).toBe(true)
    setting.dismissFailure()
    expect(setting.failed()).toBe(false)
  })

  it('조회 실패 — 켬으로 두고 실패 표시', async () => {
    const setting = createJoinNoticeSetting(
      () => Promise.reject(new TypeError('offline')),
      'R1',
    )
    await setting.load()
    expect(setting.value()).toBe(true)
    expect(setting.failed()).toBe(true)
  })

  it('다시 열면 앞 조회 응답은 버린다', async () => {
    const first = deferred()
    const request = vi
      .fn<ApiFetch>()
      .mockReturnValueOnce(first.promise)
      .mockResolvedValueOnce(json({ joinNotice: true }))
    const setting = createJoinNoticeSetting(request, 'R1')

    const stale = setting.load()
    await setting.load()
    first.resolve(json({ joinNotice: false }))
    await stale

    expect(setting.value()).toBe(true)
    expect(setting.busy()).toBe(false)
  })
})
