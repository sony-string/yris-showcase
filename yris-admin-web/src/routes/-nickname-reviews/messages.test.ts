import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import type { ZodError } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import {
  LEGEND_TIER_TEXT,
  NICKNAME_REVIEW_MESSAGES,
  classifyConfirmError,
  listFailureMessage,
  maxScoreTooltip,
  scoreReadingSuffix,
  thresholdTooltip,
} from './messages'

/** 닉네임 검토 문구 — 점수 칸 툴팁·범례, 오류 분류(슬러그마다 문면과 다시 불러오기 여부). */

describe('점수 칸 툴팁 · 읽기 글자 · 범례', () => {
  it('질문 칸은 판정 당시 기준값, 최고 점수 칸은 어느 질문의 기준값인지 적는다', () => {
    expect(thresholdTooltip(0.2)).toBe('판정 당시 기준값 0.20')
    expect(maxScoreTooltip('inappropriate', 0.7)).toBe(
      '판정 당시 부적절 기준값 0.70',
    )
    expect(maxScoreTooltip('political', 0.65)).toBe(
      '판정 당시 정치 기준값 0.65',
    )
    expect(maxScoreTooltip('impersonation', 0.2)).toBe(
      '판정 당시 사칭 기준값 0.20',
    )
  })

  it('읽기 글자는 낮음이 아니면 단계 이름, 툴팁이 있으면 쉼표 뒤 툴팁이다', () => {
    expect(scoreReadingSuffix('high', '판정 당시 기준값 0.20')).toBe(
      ' 높음, 판정 당시 기준값 0.20',
    )
    expect(scoreReadingSuffix('low', '판정 당시 기준값 0.70')).toBe(
      ', 판정 당시 기준값 0.70',
    )
    expect(scoreReadingSuffix('caution', null)).toBe(' 주의')
    expect(scoreReadingSuffix('low', null)).toBe('')
  })

  it('범례는 숫자 기준값 대신 비율이다', () => {
    expect(NICKNAME_REVIEW_MESSAGES.legend).toBe(
      '색은 판정 당시 그 질문 기준값 대비예요',
    )
    expect(LEGEND_TIER_TEXT).toEqual({
      caution: '주의 50% 이상',
      high: '높음 80% 이상',
    })
  })
})

function zodError(): ZodError {
  const result = z.strictObject({ a: z.string() }).safeParse({ a: 1 })
  if (result.success) throw new Error('검증이 통과해 버렸다')
  return result.error
}

describe('오류 분류', () => {
  const STALE = '그 사이 닉네임이 바뀌었어요. 목록을 새로 불러왔어요.'
  const UNKNOWN = '확인 결과를 받지 못했어요. 목록을 새로 불러왔어요.'

  it.each([
    {
      label: '409 nickname-review-stale',
      error: new ApiError(409, 'nickname-review-stale'),
      message: STALE,
      reload: true,
    },
    {
      label: '404 nickname-review-not-found',
      error: new ApiError(404, 'nickname-review-not-found'),
      message: '이미 검토할 수 없는 항목이에요.',
      reload: true,
    },
    {
      label: '503 upstream-unavailable',
      error: new ApiError(503, 'upstream-unavailable'),
      message: '일시 장애로 확인하지 못했어요. 잠시 후 다시 시도하세요.',
      reload: false,
    },
    {
      label: '400 invalid-request',
      error: new ApiError(400, 'invalid-request'),
      message: '확인할 수 없는 요청이에요. 목록을 새로 불러왔어요.',
      reload: true,
    },
    {
      label: '슬러그 없는 500',
      error: new ApiError(500, null),
      message: UNKNOWN,
      reload: true,
    },
    {
      label: '네트워크 오류',
      error: new TypeError('Failed to fetch'),
      message: UNKNOWN,
      reload: true,
    },
    {
      label: '성공 응답 검증 실패',
      error: zodError(),
      message: UNKNOWN,
      reload: true,
    },
  ])(
    '확인 실패 $label → 「$message」 · 다시 불러오기 $reload',
    ({ error, message, reload }) => {
      expect(classifyConfirmError(error)).toEqual({ message, reload })
    },
  )

  it('목록 실패는 일시 장애만 따로 말한다', () => {
    expect(listFailureMessage(new ApiError(503, 'upstream-unavailable'))).toBe(
      '일시 장애예요. 잠시 후 다시 시도하세요.',
    )
    // 질의 위반(400 invalid-query)은 주소 값을 화면이 먼저 접어 두므로 나지 않는 것이 정상이다 —
    // 나면 일반 실패로 보인다.
    expect(listFailureMessage(new ApiError(400, 'invalid-query'))).toBe(
      '닉네임 검토 목록을 불러오지 못했어요.',
    )
    expect(listFailureMessage(zodError())).toBe(
      '닉네임 검토 목록을 불러오지 못했어요.',
    )
  })
})
