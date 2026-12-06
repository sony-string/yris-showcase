import { describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import { classifyAddRunFailure, classifyDialogRunFailure } from './run-errors'

/**
 * 실행 실패 분류 (SPEC-FDH-336-admin-fe §4 케이스 50 · §3.6 거절 표, SPEC-FDH-307-admin-fe §4 케이스 43 ·
 * §3.7 실행 실패 표).
 *
 * 거절 표 각 행을 봇 추가 ②·실행 창 두 자리에서 보고, 표에 없는 슬러그는 SPEC-FDH-307-admin-fe §3.7 분류로
 * 떨어지는지 본다. 돌려준 처리(바닥 배너·① 복귀·알약·창 안 배너·창 닫음·다시 받기)와 글이 표와 같아야 한다.
 */

function problem(
  status: number,
  type: string | null,
  extra: Record<string, unknown> = {},
) {
  return new ApiError(
    status,
    type,
    type === null ? null : { type, status, ...extra },
  )
}

const DELETED_ADD = {
  title: '계정이 지워졌어요',
  body: '고른 계정이 「봇 계정」에서 지워져 봇을 만들지 않았어요. 「이전」으로 돌아가 다른 계정을 골라 주세요.',
}
const DELETED_DIALOG = {
  title: '계정이 지워졌어요',
  body: '이 봇의 계정이 「봇 계정」에서 지워져 실행하지 않았어요. 이 봇을 지우고 다른 계정으로 봇 추가를 해 주세요.',
}
const UNKNOWN_ADD = {
  title: '실행 결과를 확인하지 못했어요',
  body: '목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 다시 실행해 주세요.',
}
const UNKNOWN_DIALOG = {
  title: '실행 결과를 확인하지 못했어요',
  body: '봇이 실행됐는지 상세에서 확인하고, 꺼져 있으면 다시 실행해 주세요.',
}

describe('케이스 50 — 거절 표 × 봇 추가 ②', () => {
  it.each([
    ['422 cowatch-bot-account-deleted', 422, 'cowatch-bot-account-deleted'],
    ['404 cowatch-bot-account-not-found', 404, 'cowatch-bot-account-not-found'],
  ])('%s — 바닥 배너 + 알약 「지워진 계정」', (_label, status, type) => {
    expect(classifyAddRunFailure(problem(status, type))).toStrictEqual({
      kind: 'bottom',
      notice: DELETED_ADD,
      accountDeleted: true,
      refetchBots: false,
    })
  })

  it('409 cowatch-bot-account-in-use — ①로 돌아가 다시 고른다', () => {
    expect(
      classifyAddRunFailure(problem(409, 'cowatch-bot-account-in-use')),
    ).toStrictEqual({ kind: 'account-step' })
  })

  it('503 upstream-unavailable — 「만들지 않았어요」, 함께 하는 일 없음', () => {
    expect(
      classifyAddRunFailure(problem(503, 'upstream-unavailable')),
    ).toStrictEqual({
      kind: 'bottom',
      notice: {
        title: '지금 처리할 수 없어요',
        body: '계정·작품 정보나 토큰을 받지 못해 봇을 만들지 않았어요. 설정은 그대로예요. 잠시 뒤 「실행」을 다시 눌러 주세요. 자동으로 다시 시도하지 않아요.',
      },
      accountDeleted: false,
      refetchBots: false,
    })
  })

  it('503 bot-server-unavailable — 「만들지 않았어요」 없음, 봇 목록 무효', () => {
    const failure = classifyAddRunFailure(
      problem(503, 'bot-server-unavailable'),
    )
    expect(failure).toStrictEqual({
      kind: 'bottom',
      notice: {
        title: '봇 서버에 연결할 수 없어요',
        body: '봇이 만들어졌는지 알 수 없어요. 목록에 이 봇이 생겼는지 먼저 확인하고, 없으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
      },
      accountDeleted: false,
      refetchBots: true,
    })
    expect(JSON.stringify(failure)).not.toContain('만들지 않았어요')
  })

  it('표에 없는 슬러그 — 422 설정 오류는 칸 오류, 모르는 칸은 폼 위 배너', () => {
    expect(
      classifyAddRunFailure(
        problem(422, 'cowatch-bot-settings-invalid', {
          field: 'roomTitle',
          reason: 'ROOM_TITLE_REJECTED',
        }),
      ),
    ).toStrictEqual({
      kind: 'field',
      field: 'roomTitle',
      text: '쓸 수 없는 표현이 있어요.',
    })
    expect(
      classifyAddRunFailure(
        problem(422, 'cowatch-bot-settings-invalid', {
          field: 'endTrimSec',
          reason: 'NEW_REASON',
        }),
      ),
    ).toStrictEqual({
      kind: 'field',
      field: 'endTrimSec',
      text: '이 값은 쓸 수 없어요.',
    })
    expect(
      classifyAddRunFailure(
        problem(422, 'cowatch-bot-settings-invalid', { reason: 'X' }),
      ),
    ).toStrictEqual({ kind: 'form-banner', text: '입력값을 확인해 주세요.' })
  })

  it('표에 없는 슬러그 — 400은 「입력값을 확인해 주세요」 바닥 배너', () => {
    expect(
      classifyAddRunFailure(problem(400, 'invalid-request')),
    ).toStrictEqual({
      kind: 'bottom',
      notice: { title: '입력값을 확인해 주세요' },
      accountDeleted: false,
      refetchBots: false,
    })
  })

  it.each([
    ['409 cowatch-bot-running(오지 않음)', problem(409, 'cowatch-bot-running')],
    [
      '404 cowatch-bot-not-found(오지 않음)',
      problem(404, 'cowatch-bot-not-found'),
    ],
    ['슬러그 없음', problem(500, null)],
    ['모르는 슬러그', problem(409, 'brand-new-slug')],
    ['네트워크 오류', new TypeError('Failed to fetch')],
  ])('표에 없는 슬러그 — %s는 결과 모름 바닥 배너', (_label, error) => {
    expect(classifyAddRunFailure(error)).toStrictEqual({
      kind: 'bottom',
      notice: UNKNOWN_ADD,
      accountDeleted: false,
      refetchBots: false,
    })
  })
})

describe('케이스 50 — 거절 표 × 실행 창', () => {
  it.each([
    ['422 cowatch-bot-account-deleted', 422, 'cowatch-bot-account-deleted'],
    ['404 cowatch-bot-account-not-found', 404, 'cowatch-bot-account-not-found'],
  ])('%s — 창 안 배너, 다시 받기 없음', (_label, status, type) => {
    expect(classifyDialogRunFailure(problem(status, type))).toStrictEqual({
      kind: 'inline',
      refetch: false,
      notice: DELETED_DIALOG,
    })
  })

  it('503 upstream-unavailable — 「실행하지 않았어요」, 다시 받기 없음', () => {
    expect(
      classifyDialogRunFailure(problem(503, 'upstream-unavailable')),
    ).toStrictEqual({
      kind: 'inline',
      refetch: false,
      notice: {
        title: '지금 처리할 수 없어요',
        body: '계정 정보나 토큰을 받지 못해 실행하지 않았어요. 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
      },
    })
  })

  it('503 bot-server-unavailable — 「실행하지 않았어요」 없음, 그 봇 조회 다시 받음', () => {
    const failure = classifyDialogRunFailure(
      problem(503, 'bot-server-unavailable'),
    )
    expect(failure).toStrictEqual({
      kind: 'inline',
      refetch: true,
      notice: {
        title: '봇 서버에 연결할 수 없어요',
        body: '봇이 실행됐는지 알 수 없어요. 상세에서 확인하고, 꺼져 있으면 잠시 뒤 다시 실행해 주세요. 자동으로 다시 시도하지 않아요.',
      },
    })
    expect(JSON.stringify(failure)).not.toContain('실행하지 않았어요')
  })

  it('409 cowatch-bot-account-in-use — 실행에는 오지 않아 결과 모름 행', () => {
    expect(
      classifyDialogRunFailure(problem(409, 'cowatch-bot-account-in-use')),
    ).toStrictEqual({ kind: 'inline', refetch: true, notice: UNKNOWN_DIALOG })
  })

  it('표에 없는 슬러그 — 409 running은 창 닫고 「이미 실행 중이에요」', () => {
    expect(
      classifyDialogRunFailure(problem(409, 'cowatch-bot-running')),
    ).toStrictEqual({ kind: 'close', notice: { title: '이미 실행 중이에요' } })
  })

  it('표에 없는 슬러그 — 404 봇 없음은 창 닫고 「봇을 찾을 수 없어요」', () => {
    expect(
      classifyDialogRunFailure(problem(404, 'cowatch-bot-not-found')),
    ).toStrictEqual({
      kind: 'close',
      notice: {
        title: '봇을 찾을 수 없어요',
        body: '지웠거나 봇 서버가 다시 시작됐어요.',
      },
    })
  })

  it('표에 없는 슬러그 — 400은 창 안 「입력값을 확인해 주세요」, 다시 받기 없음', () => {
    expect(
      classifyDialogRunFailure(problem(400, 'invalid-request')),
    ).toStrictEqual({
      kind: 'inline',
      refetch: false,
      notice: { title: '입력값을 확인해 주세요' },
    })
  })

  it.each([
    ['슬러그 없음', problem(500, null)],
    [
      '422 settings-invalid(오지 않음)',
      problem(422, 'cowatch-bot-settings-invalid'),
    ],
    ['네트워크 오류', new TypeError('Failed to fetch')],
  ])(
    '표에 없는 슬러그 — %s는 결과 모름, 그 봇 조회 다시 받음',
    (_label, error) => {
      expect(classifyDialogRunFailure(error)).toStrictEqual({
        kind: 'inline',
        refetch: true,
        notice: UNKNOWN_DIALOG,
      })
    },
  )
})
