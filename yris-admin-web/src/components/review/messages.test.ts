import { describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import {
  REVIEW_MESSAGES,
  describeActiveVersionFailure,
  describeCancelApprovalFailure,
  describeCorrectionEnqueueFailure,
  describeHoldQuarantineFailure,
  describePromoteFailure,
} from './messages'

/** 409 실패 — 슬러그와 확장 속성(`reason`·`conflicts`)이 문구를 가른다. */
function conflict(slug: string, extra: Record<string, unknown> = {}) {
  return new ApiError(409, slug, { type: slug, status: 409, ...extra })
}

describe('describePromoteFailure', () => {
  it('원어 판이 승인 가능 상태가 아니면 원어 사유 문구를 낸다', () => {
    const error = conflict('transition-conflict', {
      conflicts: [
        { viewKey: '12:11:ko:clue-board', condition: 'source-not-approvable' },
      ],
    })

    expect(describePromoteFailure(error, false)).toBe(
      REVIEW_MESSAGES.approveBlockedBySource,
    )
  })

  it('그 밖의 단건 409는 공통 전이 문구, 일괄은 전량 무효 문구다', () => {
    const error = conflict('transition-conflict', {
      conflicts: [{ viewKey: '12:12:ko:timeline', condition: 'quarantine' }],
    })

    expect(describePromoteFailure(error, false)).toBe(
      REVIEW_MESSAGES.transitionChanged,
    )
    expect(describePromoteFailure(error, true)).toBe(
      REVIEW_MESSAGES.batchInvalidated,
    )
  })

  it('확장 속성이 없는 409도 공통 문구로 떨어진다', () => {
    expect(describePromoteFailure(conflict('transition-conflict'), false)).toBe(
      REVIEW_MESSAGES.transitionChanged,
    )
  })
})

describe('describeCancelApprovalFailure', () => {
  it('게시본이 나간 경우와 조건 정보가 없는 409는 내림 안내다', () => {
    expect(
      describeCancelApprovalFailure(
        conflict('transition-conflict', {
          conflicts: [
            { viewKey: '12:12:ko:music-releases', condition: 'published' },
          ],
        }),
      ),
    ).toBe(REVIEW_MESSAGES.cancelApprovalRejected)
    expect(describeCancelApprovalFailure(conflict('transition-conflict'))).toBe(
      REVIEW_MESSAGES.cancelApprovalRejected,
    )
  })

  it('게시본이 아닌 조건으로 걸리면 공통 전이 문구다', () => {
    expect(
      describeCancelApprovalFailure(
        conflict('transition-conflict', {
          conflicts: [{ viewKey: '12:12:ko:world-memo', condition: 'status' }],
        }),
      ),
    ).toBe(REVIEW_MESSAGES.transitionChanged)
  })
})

describe('describeActiveVersionFailure', () => {
  it('reason 3값을 각각의 문구로 옮긴다', () => {
    expect(
      describeActiveVersionFailure(
        conflict('version-select-conflict', { reason: 'published' }),
      ),
    ).toBe(REVIEW_MESSAGES.activeVersionLocked)
    expect(
      describeActiveVersionFailure(
        conflict('version-select-conflict', { reason: 'suppressed' }),
      ),
    ).toBe(REVIEW_MESSAGES.activeVersionSuppressed)
    expect(
      describeActiveVersionFailure(
        conflict('version-select-conflict', { reason: 'already-active' }),
      ),
    ).toBe(REVIEW_MESSAGES.activeVersionAlreadyActive)
  })

  it('reason이 없으면 게시 중 문구로 떨어진다', () => {
    expect(
      describeActiveVersionFailure(conflict('version-select-conflict')),
    ).toBe(REVIEW_MESSAGES.activeVersionLocked)
  })
})

describe('describeHoldQuarantineFailure', () => {
  it('검역이 없는(그사이 풀린) 409만 다른 문장을 쓴다', () => {
    expect(describeHoldQuarantineFailure(conflict('no-quarantine'))).toBe(
      REVIEW_MESSAGES.holdNoQuarantine,
    )
    expect(describeHoldQuarantineFailure(new Error('network'))).toBe(
      REVIEW_MESSAGES.holdQuarantineFailed,
    )
  })
})

describe('describeCorrectionEnqueueFailure', () => {
  it('사실이 바뀐 404와 같은 키 409는 사실 목록으로 잇는다', () => {
    expect(
      describeCorrectionEnqueueFailure(new ApiError(404, 'fact-not-found')),
    ).toStrictEqual({
      message: REVIEW_MESSAGES.correctionFactNotFound,
      linksFactList: true,
    })
    expect(
      describeCorrectionEnqueueFailure(new ApiError(409, 'fact-ambiguous')),
    ).toStrictEqual({
      message: REVIEW_MESSAGES.correctionFactAmbiguous,
      linksFactList: true,
    })
  })

  it('그 밖의 실패는 기존 적재 실패 문구이고 링크가 없다', () => {
    expect(
      describeCorrectionEnqueueFailure(new ApiError(400, 'invalid-request')),
    ).toStrictEqual({
      message: '명령 적재에 실패했습니다',
      linksFactList: false,
    })
    expect(
      describeCorrectionEnqueueFailure(new Error('boom')).linksFactList,
    ).toBe(false)
  })
})
