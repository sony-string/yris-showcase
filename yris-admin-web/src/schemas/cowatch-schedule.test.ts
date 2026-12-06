import { describe, expect, it } from 'vitest'
import { cowatchScheduleWeekSchema } from './cowatch-schedule'

/**
 * 편성표 어드민 스키마 — 시험대 admin-api 응답 꼴 그대로(10-29 `GET /v1/cowatch-schedule`).
 *
 * 빈 주만 시험해 회원 편성의 `scheduledBy` 칸 이름(`userId`) 어긋남을 놓친 적이 있다 — 회원 편성 하나만
 * 어긋나도 주간 전체가 영역 오류로 떨어진다. 그래서 회원·운영 편성이 섞인 주를 실제 꼴로 파싱한다.
 */

function memberSlot(): Record<string, unknown> {
  return {
    slotId: '0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a',
    startsAt: '2026-10-29T03:00:00Z',
    endsAt: '2026-10-29T03:56:00Z',
    opensAt: '2026-10-29T02:00:00Z',
    anime: {
      cowatchTitleId: 1,
      title: '장송의 프리렌',
      coverAssetUrl: null,
    },
    episodeRange: {
      start: { cowatchEpisodeId: 10, season: 1, episode: 1 },
      end: { cowatchEpisodeId: 11, season: 1, episode: 2 },
    },
    provider: 'NETFLIX',
    scheduledBy: {
      userId: '01a1834b-5c2d-7e3f-8a4b-9c0d1e2f3a4b',
      nickname: '살가운개구리',
      nicknameCode: '892186',
    },
    status: 'ENDED',
    roomId: 'r_0193f7a26c1e7b3d9a401f2e3d4c5b6a',
    deletable: false,
  }
}

function operatorSlot(): Record<string, unknown> {
  return {
    ...memberSlot(),
    slotId: '0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b',
    startsAt: '2026-10-30T12:00:00Z',
    endsAt: '2026-10-30T12:28:00Z',
    opensAt: '2026-10-30T11:00:00Z',
    episodeRange: {
      start: { cowatchEpisodeId: 12, season: null, episode: null },
      end: { cowatchEpisodeId: 12, season: null, episode: null },
    },
    scheduledBy: null,
    status: 'SCHEDULED',
    roomId: null,
    deletable: true,
  }
}

function week(slots: unknown[]) {
  return {
    weekStart: '2026-10-25T15:00:00Z',
    weekEnd: '2026-11-01T15:00:00Z',
    slots,
  }
}

describe('편성표 스키마 — 시험대 응답 꼴', () => {
  it('회원 편성(`scheduledBy.userId`)과 운영 편성(null)이 섞인 주를 읽는다', () => {
    const parsed = cowatchScheduleWeekSchema.parse(
      week([memberSlot(), operatorSlot()]),
    )

    expect(parsed.slots[0]?.scheduledBy).toEqual({
      userId: '01a1834b-5c2d-7e3f-8a4b-9c0d1e2f3a4b',
      nickname: '살가운개구리',
      nicknameCode: '892186',
    })
    expect(parsed.slots[1]?.scheduledBy).toBeNull()
  })

  it('회원 편성에 `userId` 대신 옛 이름 `uid`가 오면 실패한다 — 칸 이름이 다시 어긋나면 여기서 잡는다', () => {
    const result = cowatchScheduleWeekSchema.safeParse(
      week([
        {
          ...memberSlot(),
          scheduledBy: {
            uid: '01a1834b-5c2d-7e3f-8a4b-9c0d1e2f3a4b',
            nickname: '살가운개구리',
            nicknameCode: '892186',
          },
        },
      ]),
    )

    expect(result.success).toBe(false)
  })

  it('닉네임을 못 읽은 회원(칸 안 값 null)과 모르는 상태 값도 읽는다', () => {
    const result = cowatchScheduleWeekSchema.safeParse(
      week([
        {
          ...memberSlot(),
          scheduledBy: { userId: 'u', nickname: null, nicknameCode: null },
          status: 'PAUSED',
        },
      ]),
    )

    expect(result.success).toBe(true)
  })

  it('W20 — 편성 OTT는 값 목록을 닫지 않는다(`TVING`·모르는 `WAVVE`도 읽고, 칸이 없으면 실패)', () => {
    const parsed = cowatchScheduleWeekSchema.parse(
      week([
        { ...memberSlot(), provider: 'TVING' },
        { ...operatorSlot(), provider: 'WAVVE' },
      ]),
    )
    expect(parsed.slots.map((slot) => slot.provider)).toEqual([
      'TVING',
      'WAVVE',
    ])
    const missing = memberSlot()
    delete missing.provider
    expect(cowatchScheduleWeekSchema.safeParse(week([missing])).success).toBe(
      false,
    )
  })
})
