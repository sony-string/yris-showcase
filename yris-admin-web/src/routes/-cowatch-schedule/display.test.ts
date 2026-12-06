import { describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import {
  episodesText,
  rangeCodeText,
  scheduledByText,
  slotTitle,
  statusPill,
} from './display'
import { createFailureText, deleteFailureText } from './messages'

/**
 * 편성표 표기 — 회차·편성한 사람·상태 글과 서버 거절 문구.
 */

const ref = (
  cowatchEpisodeId: number,
  season: number | null,
  episode: number | null,
) => ({ cowatchEpisodeId, season, episode })

describe('회차', () => {
  it('같은 시즌은 화 번호만, 시즌을 걸치면 시즌을 적는다', () => {
    expect(episodesText({ start: ref(1, 1, 1), end: ref(2, 1, 2) })).toBe(
      '1~2화',
    )
    expect(episodesText({ start: ref(1, 1, 3), end: ref(1, 1, 3) })).toBe('3화')
    expect(episodesText({ start: ref(1, 1, 12), end: ref(2, 2, 1) })).toBe(
      'S1 12화~S2 1화',
    )
    expect(
      episodesText({ start: ref(1, 1, null), end: ref(2, 1, 2) }),
    ).toBeNull()
  })

  it('상세 창은 회차 코드다 — 번호를 모르는 끝은 「—」', () => {
    expect(rangeCodeText({ start: ref(1, 1, 1), end: ref(2, 1, 2) })).toBe(
      'S1E1 ~ S1E2',
    )
    expect(rangeCodeText({ start: ref(3, 1, 3), end: ref(3, 1, 3) })).toBe(
      'S1E3',
    )
    expect(rangeCodeText({ start: ref(1, null, 1), end: ref(2, 1, 2) })).toBe(
      '— ~ S1E2',
    )
  })
})

describe('편성한 사람·작품', () => {
  it.each([
    [null, '운영 편성'],
    [{ userId: 'u', nickname: null, nicknameCode: null }, '알 수 없는 회원'],
    [{ userId: 'u', nickname: '이리스', nicknameCode: '1234' }, '이리스#1234'],
    [{ userId: 'u', nickname: '이리스', nicknameCode: null }, '이리스'],
  ])('%o → %s', (by, text) => {
    expect(scheduledByText(by)).toBe(text)
  })

  it('작품 이름을 못 읽으면 「작품 {번호}」', () => {
    expect(
      slotTitle({
        anime: { cowatchTitleId: 3, title: null, coverAssetUrl: null },
      }),
    ).toBe('작품 3')
  })
})

describe('상태', () => {
  it.each([
    ['SCHEDULED', '예정'],
    ['OPEN', '방 열림'],
    ['LIVE', '방송 중'],
    ['ENDED', '끝남'],
    ['CANCELLED', 'CANCELLED'],
  ])('%s → %s', (status, label) => {
    expect(statusPill(status).label).toBe(label)
  })
})

describe('서버 거절 문구', () => {
  const fail = (status: number, type: string | null) =>
    new ApiError(status, type)

  it('넣기 — 슬러그마다 문구가 있고 모르는 실패는 확인 안내다', () => {
    expect(
      createFailureText(fail(409, 'cowatch-schedule-slot-overlap'), 'NETFLIX'),
    ).toBe('다른 편성과 겹쳐요. 다시 받은 편성표에서 빈 시각을 골라 주세요.')
    expect(
      createFailureText(fail(422, 'cowatch-schedule-start-invalid'), 'NETFLIX'),
    ).toContain('5분 넘게 남은')
    expect(
      createFailureText(
        fail(422, 'cowatch-schedule-anime-unavailable'),
        'NETFLIX',
      ),
    ).toContain('공개되지 않은')
    expect(
      createFailureText(
        fail(422, 'cowatch-schedule-episode-invalid'),
        'NETFLIX',
      ),
    ).toContain('3시간')
    expect(
      createFailureText(fail(503, 'upstream-unavailable'), 'NETFLIX'),
    ).toContain('잠시 뒤')
    expect(createFailureText(fail(500, null), 'NETFLIX')).toBe(
      '넣기 결과를 확인하지 못했어요. 편성표에 생겼는지 먼저 확인해 주세요.',
    )
  })

  it('지우기 — 슬러그마다 문구가 있고 모르는 실패는 확인 안내다', () => {
    expect(
      deleteFailureText(fail(409, 'cowatch-schedule-slot-opened')),
    ).toContain('방이 이미 열려')
    expect(
      deleteFailureText(fail(409, 'cowatch-schedule-slot-not-operator')),
    ).toBe('회원 편성은 지울 수 없어요.')
    expect(
      deleteFailureText(fail(404, 'cowatch-schedule-slot-not-found')),
    ).toBe('이미 지워졌거나 없는 편성이에요.')
    expect(deleteFailureText(fail(503, 'upstream-unavailable'))).toContain(
      '잠시 뒤',
    )
    expect(deleteFailureText(new Error('network'))).toBe(
      '지우지 못했어요. 다시 받은 편성표를 확인해 주세요.',
    )
  })
})
