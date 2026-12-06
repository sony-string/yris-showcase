import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import type { ZodError } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import type { NicknameAiAttemptLimit } from '@/schemas/nickname-ai-attempt-limit'
import {
  attemptLimitChangeText,
  attemptLimitChip,
  attemptLimitErrorText,
  changeText,
  classifySaveError,
  lastChangeText,
  stateChipText,
} from './messages'

/**
 * 닉네임 판정 설정 문구 — 칩 · 마지막 변경 줄 · 저장 실패 분류
 * (SPEC-FDH-327-admin-web 케이스 5·18, §3.4).
 */

function zodError(): ZodError {
  const result = z.strictObject({ a: z.string() }).safeParse({ a: 1 })
  if (result.success) throw new Error('검증이 통과해 버렸다')
  return result.error
}

function pad(value: number) {
  return String(value).padStart(2, '0')
}

/** 로컬 시각으로 만든 ISO — 시간대와 상관없이 같은 글자로 읽힌다. */
const LOCAL_AT = new Date(2026, 9, 21, 17, 5).toISOString()

describe('기준값 칩 · 바뀐 줄', () => {
  it('따로 정했으면 「설정됨」, 아니면 기본값을 둘째 자리까지 적는다', () => {
    expect(stateChipText(true, 0.7)).toBe('설정됨')
    expect(stateChipText(false, 0.7)).toBe('기본값 사용 중 (0.70)')
    expect(stateChipText(false, 0.6)).toBe('기본값 사용 중 (0.60)')
  })

  it('바뀐 질문 한 줄은 「이름 전 → 후」다', () => {
    expect(
      changeText({ question: 'inappropriate', before: 0.7, after: 0.5 }),
    ).toBe('부적절 0.70 → 0.50')
  })
})

describe('한도 칩 · 바뀐 줄 · 오류', () => {
  const LIMIT: NicknameAiAttemptLimit = {
    maxRejections: { value: 10, configured: true },
    windowMinutes: { value: 60, configured: true },
    defaultValue: { maxRejections: 15, windowMinutes: 90 },
    updatedAt: null,
    updatedBy: null,
  }

  it('둘 다 따로 정했으면 「설정됨」이다', () => {
    expect(attemptLimitChip(LIMIT)).toEqual({
      text: '설정됨',
      isConfigured: true,
    })
  })

  it('둘 다 기본값이면 기본 한도를 적는다', () => {
    expect(
      attemptLimitChip({
        ...LIMIT,
        maxRejections: { value: 15, configured: false },
        windowMinutes: { value: 90, configured: false },
      }),
    ).toEqual({
      text: '기본값 사용 중 · 1시간 30분 15번',
      isConfigured: false,
    })
  })

  it('하나만 따로 정했으면 「일부 기본값 사용 중」이다', () => {
    expect(
      attemptLimitChip({
        ...LIMIT,
        windowMinutes: { value: 90, configured: false },
      }),
    ).toEqual({ text: '일부 기본값 사용 중', isConfigured: false })
  })

  it('바뀐 한도 한 줄은 「전 → 후」다', () => {
    expect(
      attemptLimitChangeText({
        before: { maxRejections: 10, windowMinutes: 60 },
        after: { maxRejections: 5, windowMinutes: 30 },
      }),
    ).toBe('1시간 10번 → 30분 5번')
  })

  it('칸 오류는 정수 아님이 같고, 범위는 칸마다 다르다', () => {
    expect(attemptLimitErrorText('maxRejections', 'not-integer')).toBe(
      '정수를 넣어 주세요.',
    )
    expect(attemptLimitErrorText('windowMinutes', 'not-integer')).toBe(
      '정수를 넣어 주세요.',
    )
    expect(attemptLimitErrorText('maxRejections', 'out-of-range')).toBe(
      '1 이상 100 이하로 넣어 주세요.',
    )
    expect(attemptLimitErrorText('windowMinutes', 'out-of-range')).toBe(
      '1 이상 1440 이하로 넣어 주세요.',
    )
  })
})

describe('마지막 변경 줄', () => {
  it('브라우저 시각과 바꾼 어드민을 적고, 시간대 표기는 없다', () => {
    expect(lastChangeText(LOCAL_AT, 'admin-example2')).toBe(
      '마지막 변경 2026-10-21 17:05 · admin-example2',
    )
  })

  it('바꾼 사람이 비면 시각만이다', () => {
    expect(lastChangeText(LOCAL_AT, null)).toBe('마지막 변경 2026-10-21 17:05')
  })

  it('시각을 읽지 못하면 받은 글자 그대로다', () => {
    expect(lastChangeText('어제', 'admin-example2')).toBe(
      '마지막 변경 어제 · admin-example2',
    )
  })

  it('마이크로초 표기도 공용 서식으로 읽는다', () => {
    const at = new Date(2026, 9, 22, 0, 30)
    const iso = `${at.getUTCFullYear()}-${pad(at.getUTCMonth() + 1)}-${pad(at.getUTCDate())}T${pad(at.getUTCHours())}:${pad(at.getUTCMinutes())}:12.208415Z`
    expect(lastChangeText(iso, 'admin-example')).toBe(
      '마지막 변경 2026-10-22 00:30 · admin-example',
    )
  })

  it('바꾼 적이 없으면 「아직 바꾼 적 없음」이다', () => {
    expect(lastChangeText(null, null)).toBe('아직 바꾼 적 없음')
  })
})

describe('저장 실패', () => {
  const STORE = '설정 저장소에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.'
  const UNKNOWN = '저장 결과를 받지 못했어요. 지금 값을 다시 불러왔어요.'

  it('invalid-request면 카드마다 범위 안내를 보이고 다시 받지 않는다 — 서버 detail은 싣지 않는다', () => {
    const error = new ApiError(400, 'invalid-request', {
      type: 'invalid-request',
      detail:
        'inappropriate must be a number from 0 to 1 with at most 2 decimal places',
    })
    expect(classifySaveError(error, 'thresholds')).toEqual({
      message:
        '서버가 이 값을 받지 않았어요. 세 값이 0~1, 소수 둘째 자리까지인지 확인해 주세요.',
      reload: false,
    })
    expect(classifySaveError(error, 'attempt-limit')).toEqual({
      message:
        '서버가 이 값을 받지 않았어요. 횟수는 1~100, 시간 창은 1~1440분 정수인지 확인해 주세요.',
      reload: false,
    })
  })

  it('upstream-unavailable이면 저장소 연결 실패이고 다시 받지 않는다', () => {
    for (const card of ['thresholds', 'attempt-limit'] as const) {
      expect(
        classifySaveError(new ApiError(503, 'upstream-unavailable'), card),
      ).toEqual({ message: STORE, reload: false })
    }
  })

  it.each([
    ['슬러그 없는 500', new ApiError(500, null)],
    ['본문 없는 503', new ApiError(503, null)],
    ['슬러그 없는 400', new ApiError(400, null)],
    ['네트워크 오류', new TypeError('Failed to fetch')],
    ['성공 응답 검증 실패', zodError()],
  ])('%s면 결과를 모르니 다시 받는다', (_label, error) => {
    expect(classifySaveError(error, 'thresholds')).toEqual({
      message: UNKNOWN,
      reload: true,
    })
  })
})
