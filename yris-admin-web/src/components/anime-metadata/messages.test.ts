import { describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import {
  METADATA_MESSAGES,
  applyStateTone,
  describeApplyFailure,
  describeApplyState,
  describeConfirmFailure,
  describeCorrectionFailure,
  describeMarker,
  describeProvenance,
  formatApplyOutcome,
  formatCollapseLabel,
  formatEpisodeCounts,
  formatPendingBar,
  formatPendingConfirm,
  formatSourceMappingCounts,
} from './messages'

/**
 * 화면 문구 표 (SPEC-FDH-139-web §3 세 표 · 케이스 1·2·8·9·20·21).
 *
 * 표에 없는 값이 문자열 그대로 나오는지까지 본다 — 계약에 갈래가 늘어도 목록이 죽지 않는 것이
 * 이 폴백의 목적이다.
 */

describe('formatPendingBar', () => {
  it('잔량 3종을 한 줄로 적는다', () => {
    expect(
      formatPendingBar({
        titleKoMissing: 3,
        notApplied: 4,
        sourceMappingUnresolved: 2,
      }),
    ).toBe(
      '손댈 것 — KO 제목 미확보 3건 · 운영 DB 미반영 4건 · 소스 매핑 확정 필요 2건',
    )
  })

  it('셋 다 0이면 손댈 것이 없다고 적는다', () => {
    expect(
      formatPendingBar({
        titleKoMissing: 0,
        notApplied: 0,
        sourceMappingUnresolved: 0,
      }),
    ).toBe('손댈 것이 없습니다')
  })
})

describe('describeApplyState', () => {
  it('반영 상태 5종을 표기 표대로 옮긴다', () => {
    expect(describeApplyState('applied')).toBe('반영됨')
    expect(describeApplyState('missing-in-serving')).toBe('운영 DB에 없음')
    expect(describeApplyState('diverged')).toBe('값이 갈림')
    expect(describeApplyState('episode-absent')).toBe('회차가 없어 반영 불가')
    expect(describeApplyState('source-mapping-unresolved')).toBe(
      '소스 매핑 미확정',
    )
  })

  it('표에 없는 상태는 받은 문자열 그대로 그린다', () => {
    expect(describeApplyState('half-applied')).toBe('half-applied')
    expect(applyStateTone('half-applied')).toBe('neutral')
  })
})

describe('describeProvenance', () => {
  it('수집 방식 2종을 옮기고 값이 없으면 배지를 만들지 않는다', () => {
    expect(describeProvenance('collected')).toBe('자동 수집')
    expect(describeProvenance('manual')).toBe('수기 교정')
    expect(describeProvenance(null)).toBeNull()
  })
})

describe('describeMarker', () => {
  it('실패 갈래 3종을 사람 말로 옮긴다', () => {
    expect(describeMarker('tmdb_mapping_unresolved')).toBe('회차 후보 없음')
    expect(describeMarker('tmdb_mapping_air_date_ambiguous')).toBe(
      '같은 방영일에 후보가 여럿',
    )
    expect(describeMarker('tmdb_mapping_ordinal_taken')).toBe(
      '그 회차에 이미 다른 항목이 붙어 있음',
    )
  })

  it('표에 없는 코드는 받은 문자열 그대로 그린다', () => {
    expect(describeMarker('tmdb_mapping_future_case')).toBe(
      'tmdb_mapping_future_case',
    )
  })
})

describe('describeCorrectionFailure', () => {
  it('계약 거부는 재시도를 권하지 않는 문구로 적는다', () => {
    expect(
      describeCorrectionFailure(new ApiError(409, 'contract-rejected')),
    ).toBe(METADATA_MESSAGES.contractRejected)
  })

  it('절반 실패는 같은 값으로 다시 저장하라고 적는다', () => {
    expect(
      describeCorrectionFailure(new ApiError(503, 'upstream-unavailable')),
    ).toBe(METADATA_MESSAGES.halfWritten)
  })

  it('슬러그를 얻지 못한 실패는 폴백 문구로 떨어진다', () => {
    expect(describeCorrectionFailure(new ApiError(500, null))).toBe(
      '저장에 실패했습니다',
    )
  })
})

describe('describeApplyFailure', () => {
  it('게시 전 거절만 다른 조치를 안내한다', () => {
    expect(
      describeApplyFailure(new ApiError(409, 'metadata-not-published')),
    ).toBe(METADATA_MESSAGES.applyNotPublished)
    expect(describeApplyFailure(new ApiError(500, null))).toBe(
      '반영에 실패했습니다',
    )
  })
})

describe('describeConfirmFailure', () => {
  it('계약 거부는 고른 회차가 축 밖이라는 뜻이다', () => {
    expect(describeConfirmFailure(new ApiError(409, 'contract-rejected'))).toBe(
      METADATA_MESSAGES.contractRejected,
    )
  })
})

describe('formatApplyOutcome', () => {
  it('행별 결과에서 반영된 건수와 못 한 건수를 가른다', () => {
    expect(
      formatApplyOutcome([
        { outcome: 'applied' },
        { outcome: 'applied' },
        { outcome: 'skipped' },
      ]),
    ).toBe('2건을 반영하고 1건은 반영하지 못했습니다')
    expect(formatApplyOutcome([{ outcome: 'applied' }])).toBe(
      '1건을 반영했습니다',
    )
  })
})

describe('formatEpisodeCounts', () => {
  it('처리 대상·반영 완료·전체를 한 줄로 적는다', () => {
    expect(formatEpisodeCounts({ totalCount: 26, pendingCount: 5 })).toBe(
      '처리 대상 5건 · 반영 완료 21건 / 전체 26건',
    )
  })
})

describe('formatSourceMappingCounts', () => {
  it('확정 필요·소화 대기·전체를 한 줄로 적는다', () => {
    expect(
      formatSourceMappingCounts({
        totalCount: 12,
        reviewRequired: 2,
        pendingConfirm: 1,
      }),
    ).toBe('확정 필요 2건 · 소화 대기 1건 / 전체 12건')
  })
})

describe('formatPendingConfirm', () => {
  it('몇 화로 확정해 뒀는지까지 적는다', () => {
    expect(formatPendingConfirm(15)).toBe('15화로 확정함 · 다음 증분 잡이 소화')
    expect(formatPendingConfirm(null)).toBe('확정함 · 다음 증분 잡이 소화')
  })
})

describe('formatCollapseLabel', () => {
  it('접힌 동안에는 건수를 달고, 펼치면 접기로 바뀐다', () => {
    expect(formatCollapseLabel('반영 완료', 8, false)).toBe(
      '반영 완료 8건 보기',
    )
    expect(formatCollapseLabel('반영 완료', 8, true)).toBe('반영 완료 접기')
  })
})
