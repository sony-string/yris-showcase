import { describe, expect, it } from 'vitest'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'

/** 방 스냅샷 편성 시작 시각(편성표 계약 「봇 방과 잇기」). */

const base = { roomId: 'r_1', title: '편성 방', viewerCount: 3 }

describe('roomSnapshotSchema scheduledStartsAt', () => {
  it('편성 방이면 시작 시각을 그대로 읽는다', () => {
    const parsed = roomSnapshotSchema.parse({
      ...base,
      scheduledStartsAt: '2026-10-28T12:00:00Z',
    })

    expect(parsed.scheduledStartsAt).toBe('2026-10-28T12:00:00Z')
  })

  it('키가 없는 응답(편성표 이전 cowatch-api)·null·읽을 수 없는 값은 방을 버리지 않고 null로 읽는다', () => {
    for (const extra of [
      {},
      { scheduledStartsAt: null },
      { scheduledStartsAt: 'not-a-time' },
      { scheduledStartsAt: 1_761_652_800_000 },
    ]) {
      const parsed = roomSnapshotSchema.safeParse({ ...base, ...extra })

      expect(parsed.success && parsed.data.scheduledStartsAt).toBeNull()
    }
  })
})
