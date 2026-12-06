import { describe, expect, it } from 'vitest'
import {
  isMyScheduleSlot,
  myScheduleSlotState,
} from '@/lib/cowatch-schedule-mine'

/** 내 편성 판별과 취소 버튼 조건(편성표 계약 v2). */

const MY_UID = '0192aaaa-0000-7000-8000-000000000003'

function by(userId: string) {
  return { userId, nickname: '의현', nicknameCode: '007781' }
}

describe('isMyScheduleSlot', () => {
  it('편성한 회원의 uid가 로그인한 uid와 같으면 내 편성이다(대소문자 무시)', () => {
    expect(isMyScheduleSlot({ scheduledBy: by(MY_UID) }, MY_UID)).toBe(true)
    expect(
      isMyScheduleSlot({ scheduledBy: by(MY_UID.toUpperCase()) }, MY_UID),
    ).toBe(true)
  })

  it('남의 편성·운영 편성·비로그인은 내 편성이 아니다', () => {
    expect(isMyScheduleSlot({ scheduledBy: by('someone-else') }, MY_UID)).toBe(
      false,
    )
    expect(isMyScheduleSlot({ scheduledBy: null }, MY_UID)).toBe(false)
    expect(isMyScheduleSlot({ scheduledBy: by(MY_UID) }, null)).toBe(false)
  })

  it('닉네임을 못 읽은 편성도 uid로 가린다', () => {
    expect(
      isMyScheduleSlot(
        {
          scheduledBy: { userId: MY_UID, nickname: null, nicknameCode: null },
        },
        MY_UID,
      ),
    ).toBe(true)
  })
})

describe('myScheduleSlotState', () => {
  /** 금 21:00 KST 시작 — 취소 마감은 20:00이다. */
  const startsAt = '2026-10-30T12:00:00Z'
  const closesAt = Date.parse('2026-10-30T11:00:00Z')

  it('예정이고 시작 1시간 전보다 앞이면 취소할 수 있다', () => {
    expect(
      myScheduleSlotState({ status: 'SCHEDULED', startsAt }, closesAt - 1),
    ).toBe('cancellable')
  })

  it('시작 1시간 전부터는 예정이어도 취소할 수 없다', () => {
    expect(
      myScheduleSlotState({ status: 'SCHEDULED', startsAt }, closesAt),
    ).toBe('closed')
  })

  it('방이 열린 편성(입장 가능·LIVE)과 모르는 상태는 취소할 수 없다', () => {
    for (const status of ['OPEN', 'LIVE', 'PAUSED']) {
      expect(myScheduleSlotState({ status, startsAt }, closesAt - 1)).toBe(
        'closed',
      )
    }
  })

  it('끝난 편성은 정보만 보인다', () => {
    expect(
      myScheduleSlotState({ status: 'ENDED', startsAt }, closesAt - 1),
    ).toBe('ended')
  })
})
