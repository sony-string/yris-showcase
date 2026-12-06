import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import type { ZodError } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import {
  MEMBER_MESSAGES,
  classifyLoadError,
  classifySaveError,
  confirmDescription,
  countText,
  openLabel,
  providerLabel,
  rangeText,
  reasonCountText,
} from './messages'

/** 회원 화면 문구 표와 오류 분류 (SPEC-FDH-294-admin-fe §3.4 · 케이스 57). */

function apiError(status: number, type: string | null) {
  return new ApiError(status, type)
}

function zodError(): ZodError {
  const result = z.strictObject({ a: z.string() }).safeParse({ a: 1 })
  if (result.success) throw new Error('검증이 통과해 버렸다')
  return result.error
}

describe('케이스 57 · 오류 분류 표 — 조회', () => {
  it.each([
    ['nickname-invalid-format', 400],
    ['member-nickname-changed', 409],
  ])('%s 는 조회에 해당 없음 — 「그 밖」 줄과 같다', (type, status) => {
    expect(classifyLoadError(apiError(status, type), 'list')).toEqual({
      kind: 'retry',
      message: '회원 목록을 불러오지 못했어요.',
    })
    expect(classifyLoadError(apiError(status, type), 'detail')).toEqual({
      kind: 'retry',
      message: '회원 정보를 불러오지 못했어요.',
    })
  })

  it('상세 member-withdrawn · member-not-found 는 영역 전체 안내(다시 시도 없음)', () => {
    expect(
      classifyLoadError(apiError(404, 'member-withdrawn'), 'detail'),
    ).toEqual({ kind: 'terminal', terminal: 'withdrawn' })
    expect(
      classifyLoadError(apiError(404, 'member-not-found'), 'detail'),
    ).toEqual({ kind: 'terminal', terminal: 'not-found' })
  })

  it('invalid-request 는 목록이면 되돌림, 상세면 「그 밖」 줄과 같다', () => {
    expect(classifyLoadError(apiError(400, 'invalid-request'), 'list')).toEqual(
      { kind: 'reset' },
    )
    expect(
      classifyLoadError(apiError(400, 'invalid-request'), 'detail'),
    ).toEqual({ kind: 'retry', message: '회원 정보를 불러오지 못했어요.' })
  })

  it('upstream-unavailable 는 503 문구 + 다시 시도', () => {
    for (const target of ['list', 'detail'] as const) {
      expect(
        classifyLoadError(apiError(503, 'upstream-unavailable'), target),
      ).toEqual({
        kind: 'retry',
        message: '일시 장애예요. 잠시 후 다시 시도하세요.',
      })
    }
  })

  it.each([
    ['그 밖 슬러그', apiError(500, 'internal-error')],
    ['슬러그 없음(null)', apiError(500, null)],
    ['네트워크(TypeError)', new TypeError('Failed to fetch')],
    ['검증 실패(ZodError)', zodError()],
  ])('%s → 일반 실패 + 다시 시도', (_, error) => {
    expect(classifyLoadError(error, 'list')).toEqual({
      kind: 'retry',
      message: '회원 목록을 불러오지 못했어요.',
    })
    expect(classifyLoadError(error, 'detail')).toEqual({
      kind: 'retry',
      message: '회원 정보를 불러오지 못했어요.',
    })
  })
})

describe('케이스 57 · 오류 분류 표 — 저장', () => {
  it('nickname-invalid-format → 닉네임 칸 아래 형식 문구', () => {
    expect(classifySaveError(apiError(400, 'nickname-invalid-format'))).toEqual(
      {
        place: 'field',
        message:
          '쓸 수 없는 닉네임이에요. 한글·영문·숫자로 20자까지, 글자를 하나 이상 넣어 주세요.',
      },
    )
  })

  it('member-nickname-changed → 폼 위, 다시 불러오기', () => {
    expect(classifySaveError(apiError(409, 'member-nickname-changed'))).toEqual(
      { place: 'form', message: '그사이 닉네임이 바뀌었어요', reload: true },
    )
  })

  it('member-withdrawn · member-not-found → 영역 전체 안내', () => {
    expect(classifySaveError(apiError(404, 'member-withdrawn'))).toEqual({
      place: 'terminal',
      terminal: 'withdrawn',
    })
    expect(classifySaveError(apiError(404, 'member-not-found'))).toEqual({
      place: 'terminal',
      terminal: 'not-found',
    })
  })

  it('invalid-request → 폼 위 입력 오류, 「저장」 그대로', () => {
    expect(classifySaveError(apiError(400, 'invalid-request'))).toEqual({
      place: 'form',
      message: '저장할 수 없는 입력이에요. 새 닉네임과 사유를 확인하세요.',
      reload: false,
    })
  })

  it('upstream-unavailable → 폼 위 저장 실패, 「저장」 그대로', () => {
    expect(classifySaveError(apiError(503, 'upstream-unavailable'))).toEqual({
      place: 'form',
      message: '일시 장애로 저장하지 못했어요. 잠시 후 다시 저장하세요.',
      reload: false,
    })
  })

  it.each([
    ['그 밖 슬러그', apiError(500, 'internal-error')],
    ['슬러그 없음(null)', apiError(502, null)],
    ['네트워크(TypeError)', new TypeError('Failed to fetch')],
    ['검증 실패(ZodError)', zodError()],
  ])('%s → 폼 위 결과 모름 + 다시 불러오기', (_, error) => {
    expect(classifySaveError(error)).toEqual({
      place: 'form',
      message:
        '저장 결과를 확인하지 못했어요. 다시 불러와 지금 닉네임을 확인하세요.',
      reload: true,
    })
  })
})

describe('문구 조립 (§3.4)', () => {
  it('건수·범위', () => {
    expect(countText(45, false)).toBe('45명')
    expect(countText(2, true)).toBe('검색 결과 2명')
    expect(rangeText(1, 20, 20, 45)).toBe('1–20 / 전체 45명')
    expect(rangeText(3, 20, 5, 45)).toBe('41–45 / 전체 45명')
  })

  it('행 「열기」 접근 이름', () => {
    expect(openLabel('아리스', '184233')).toBe('아리스 #184233 열기')
  })

  it('확인창 설명은 한 문단이다', () => {
    expect(confirmDescription('길동01012345678', '507311', '아리스')).toBe(
      '길동01012345678 #507311 → 아리스. 식별 코드는 새로 정해져요. 회원의 계정 이메일로 사유와 이의 신청 방법을 알려야 해요.',
    )
  })

  it('로그인 수단 — GOOGLE 은 「Google」, 모르는 값은 그대로', () => {
    expect(providerLabel('GOOGLE')).toBe('Google')
    expect(providerLabel('KAKAO')).toBe('KAKAO')
  })

  it('사유 글자 수 · 상한 문구', () => {
    expect(reasonCountText(0)).toBe('0/200')
    expect(MEMBER_MESSAGES.reasonTooLong).toBe('사유는 200자까지예요')
  })
})
