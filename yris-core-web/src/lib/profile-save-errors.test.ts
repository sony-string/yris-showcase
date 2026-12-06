import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/lib/api-client'
import { i18n } from '@/lib/i18n'
import {
  isNicknameFieldErrorKey,
  profileSaveError,
  profileSaveErrorText,
} from '@/lib/profile-save-errors'
import { problemDetailSchema } from '@/schemas/problem-detail'
import ko from '@/locales/ko.json'

/**
 * 프로필 저장 실패 → 문구 (SPEC-FDH-128-fe §3.4 · SPEC-FDH-327-web §3.2·§3.3) — 닉네임 변경
 * 쿨다운(429)·거절 시도 한도(429)·검사 불가(503) 몫.
 *
 * 오류는 실제 경로처럼 **봉투 스키마를 거쳐** 만든다. 깨진 `nextChangeAt`을 버리는 것은 스키마이고,
 * 그걸 건너뛰면 "시각이 깨져도 사유는 남는다"를 확인할 수 없다.
 */

function savedError(status: number, body: Record<string, unknown>): ApiError {
  return new ApiError(problemDetailSchema.parse({ status, ...body }), status)
}

function cooldown(extra: Record<string, unknown> = {}): ApiError {
  return savedError(429, {
    type: 'nickname-change-cooldown',
    instance: '/v1/users/me/profile',
    ...extra,
  })
}

function attemptsExceeded(extra: Record<string, unknown> = {}): ApiError {
  return savedError(429, {
    type: 'nickname-attempts-exceeded',
    instance: '/v1/users/me/profile',
    ...extra,
  })
}

/** 기기 시간대의 시각 — 테스트가 도는 시간대와 상관없이 같은 표시가 나온다. */
function localIso(...args: [number, number, number, number, number, number?]) {
  return new Date(...args).toISOString()
}

/** 기기 날짜를 기기 시간대의 그 시각으로 고정한다 — 「오늘·내일」 판정이 이 값을 본다. */
function givenNow(...args: [number, number, number, number, number]) {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(...args))
}

/** 영어 시각의 공백은 ICU 판마다 다르다(`3:00 PM`의 좁은 공백 등) — 보통 공백으로 맞춰 비교한다. */
function plainSpaces(text: string): string {
  return text.replace(/\s/g, ' ')
}

afterEach(() => {
  vi.useRealTimers()
})

describe('profileSaveError', () => {
  it('쿨다운 429에 다시 바꿀 수 있는 시각이 실려 오면 시각 있는 문구와 그 시각을 돌려준다', () => {
    const nextChangeAt = '2026-10-18T03:00:00Z'

    expect(profileSaveError(cooldown({ nextChangeAt }))).toStrictEqual({
      key: 'funnel.nickname.cooldownUntil',
      nextChangeAtMs: Date.parse(nextChangeAt),
    })
  })

  it('쿨다운 429에 시각이 없으면 시각 없는 문구다', () => {
    expect(profileSaveError(cooldown())).toStrictEqual({
      key: 'funnel.nickname.cooldown',
    })
  })

  it('쿨다운 429의 시각 형식이 깨졌으면 사유는 그대로 두고 시각 없는 문구다', () => {
    for (const nextChangeAt of ['곧', '2026-10-18 03:00', 1760756400000]) {
      expect(profileSaveError(cooldown({ nextChangeAt }))).toStrictEqual({
        key: 'funnel.nickname.cooldown',
      })
    }
    // 봉투 스키마를 거치지 않고 만든 오류도 같은 결과다 — 분기가 문자열을 다시 읽는다.
    const direct = new ApiError(
      { type: 'nickname-change-cooldown', status: 429, nextChangeAt: '곧' },
      429,
    )
    expect(profileSaveError(direct)).toStrictEqual({
      key: 'funnel.nickname.cooldown',
    })
  })

  it('시도 한도 429에 다시 시도할 수 있는 시각이 실려 오면 시각 있는 문구와 그 시각을 돌려준다', () => {
    const nextAttemptAt = '2026-10-22T06:00:00Z'

    expect(profileSaveError(attemptsExceeded({ nextAttemptAt }))).toStrictEqual(
      {
        key: 'funnel.nickname.attemptsExceededUntil',
        nextAttemptAtMs: Date.parse(nextAttemptAt),
      },
    )
  })

  it('시도 한도 429의 시각이 없거나 깨졌으면 스키마가 값만 버리고 type은 남아 시각 없는 문구다', () => {
    expect(profileSaveError(attemptsExceeded())).toStrictEqual({
      key: 'funnel.nickname.attemptsExceeded',
    })
    for (const nextAttemptAt of [
      '곧',
      '2026-10-22T15:00:00+09:00',
      1761112800000,
    ]) {
      const error = attemptsExceeded({ nextAttemptAt })

      expect(error.problem.type).toBe('nickname-attempts-exceeded')
      expect(error.problem.nextAttemptAt).toBeUndefined()
      expect(profileSaveError(error)).toStrictEqual({
        key: 'funnel.nickname.attemptsExceeded',
      })
    }
  })

  it('닉네임 검사를 하지 못한 503은 검사 불가 문구다', () => {
    expect(
      profileSaveError(savedError(503, { type: 'nickname-check-unavailable' })),
    ).toStrictEqual({ key: 'funnel.nickname.checkUnavailable' })
  })

  it('400·422·429 두 종류·503 사유는 모두 닉네임 입력칸 밴드로 간다', () => {
    const keys = [
      profileSaveError(savedError(400, { type: 'invalid-request' })).key,
      profileSaveError(savedError(422, { type: 'nickname-rejected' })).key,
      profileSaveError(cooldown()).key,
      profileSaveError(cooldown({ nextChangeAt: '2026-10-18T03:00:00Z' })).key,
      profileSaveError(attemptsExceeded()).key,
      profileSaveError(
        attemptsExceeded({ nextAttemptAt: '2026-10-22T06:00:00Z' }),
      ).key,
      profileSaveError(savedError(503, { type: 'nickname-check-unavailable' }))
        .key,
    ]

    expect(keys).toStrictEqual([
      'funnel.nickname.invalidChars',
      'funnel.nickname.blocked',
      'funnel.nickname.cooldown',
      'funnel.nickname.cooldownUntil',
      'funnel.nickname.attemptsExceeded',
      'funnel.nickname.attemptsExceededUntil',
      'funnel.nickname.checkUnavailable',
    ])
    expect(keys.every(isNicknameFieldErrorKey)).toBe(true)
  })

  it('다른 503은 지금처럼 표면의 일시 오류다', () => {
    const error = profileSaveError(savedError(503, { type: 'about:blank' }))

    expect(error).toStrictEqual({ key: 'common.error.temporary' })
    expect(isNicknameFieldErrorKey(error.key)).toBe(false)
  })
})

describe('profileSaveErrorText', () => {
  const tKo = i18n.getFixedT('ko')
  const tEn = i18n.getFixedT('en')

  it('다시 바꿀 수 있는 시각을 표시 언어의 날짜·시각으로 문구에 넣는다', () => {
    const error = profileSaveError(
      cooldown({ nextChangeAt: localIso(2026, 9, 18, 12, 0) }),
    )

    expect(profileSaveErrorText(error, tKo, 'ko')).toBe(
      ko['funnel.nickname.cooldownUntil'].replace(
        '{{time}}',
        '10월 18일 오후 12:00',
      ),
    )
    // 영어 시각의 공백·연결어는 ICU 판마다 다르다(`12:00 PM`의 좁은 공백 등) — 값만 본다.
    expect(profileSaveErrorText(error, tEn, 'en')).toMatch(
      /^You can change your nickname again 12 hours after your last change\. Try again after October 18\b.*12:00\sPM\.$/,
    )
  })

  it('초가 남은 시각은 다음 분으로 올려 적는다', () => {
    const error = profileSaveError(
      cooldown({ nextChangeAt: localIso(2026, 9, 18, 11, 59, 30) }),
    )

    expect(profileSaveErrorText(error, tKo, 'ko')).toContain(
      '10월 18일 오후 12:00 이후에',
    )
  })

  it('시각이 없는 사유는 키의 문구 그대로다', () => {
    expect(
      profileSaveErrorText({ key: 'funnel.nickname.cooldown' }, tKo, 'ko'),
    ).toBe(ko['funnel.nickname.cooldown'])
    expect(
      profileSaveErrorText(
        { key: 'funnel.nickname.checkUnavailable' },
        tKo,
        'ko',
      ),
    ).toBe(ko['funnel.nickname.checkUnavailable'])
  })
})

describe('profileSaveErrorText — 시도 한도(3D)', () => {
  const tKo = i18n.getFixedT('ko')
  const tEn = i18n.getFixedT('en')

  function attemptsError(nextAttemptAt: string) {
    return profileSaveError(attemptsExceeded({ nextAttemptAt }))
  }

  it('다시 시도할 수 있는 시각이 기기 날짜로 오늘이면 시각만 적는다', () => {
    givenNow(2026, 9, 22, 14, 10)
    const error = attemptsError(localIso(2026, 9, 22, 15, 10))

    expect(profileSaveErrorText(error, tKo, 'ko')).toBe(
      '닉네임 저장이 여러 번 거절됐어요. 오후 3:10 이후에 다시 시도해 주세요.',
    )
  })

  it('시각이 내일이면 시각 앞에 내일을 적고 0시는 브라우저 기본 꼴 오전 12:40으로 적는다', () => {
    givenNow(2026, 9, 22, 23, 40)
    const error = attemptsError(localIso(2026, 9, 23, 0, 40))

    expect(profileSaveErrorText(error, tKo, 'ko')).toBe(
      '닉네임 저장이 여러 번 거절됐어요. 내일 오전 12:40 이후에 다시 시도해 주세요.',
    )
    expect(plainSpaces(profileSaveErrorText(error, tEn, 'en'))).toBe(
      'Your nickname was rejected several times. Try again after 12:40 AM tomorrow.',
    )
  })

  it('시각이 오늘도 내일도 아니면 월·일을 적는다', () => {
    givenNow(2026, 9, 22, 14, 10)
    const error = attemptsError(localIso(2026, 9, 24, 9, 0))

    expect(profileSaveErrorText(error, tKo, 'ko')).toBe(
      '닉네임 저장이 여러 번 거절됐어요. 10월 24일 오전 9:00 이후에 다시 시도해 주세요.',
    )
  })

  it('초가 남은 시각은 다음 분으로 올려 적는다', () => {
    givenNow(2026, 9, 22, 14, 10)
    const error = attemptsError(localIso(2026, 9, 22, 14, 59, 30))

    expect(profileSaveErrorText(error, tKo, 'ko')).toContain('오후 3:00 이후에')
  })

  it('표시 언어가 en이면 오늘 시각을 영어 문구에 넣는다', () => {
    givenNow(2026, 9, 22, 14, 10)
    const error = attemptsError(localIso(2026, 9, 22, 15, 0))

    expect(plainSpaces(profileSaveErrorText(error, tEn, 'en'))).toBe(
      'Your nickname was rejected several times. Try again after 3:00 PM.',
    )
  })

  it('시각이 없는 시도 한도 사유는 잠시 후 다시 시도하라는 문구다', () => {
    expect(
      profileSaveErrorText(
        { key: 'funnel.nickname.attemptsExceeded' },
        tKo,
        'ko',
      ),
    ).toBe('닉네임 저장이 여러 번 거절됐어요. 잠시 후 다시 시도해 주세요.')
  })
})
