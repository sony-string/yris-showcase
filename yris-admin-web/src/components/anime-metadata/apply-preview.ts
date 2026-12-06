import type { EpisodeMetadataRow } from '@/schemas/anime-metadata'
import { APPLY_STATE_APPLIED } from './messages'

/**
 * 반영 확인 단계의 재료 — **이미 받은 회차 목록에서 계산한다**.
 *
 * 미리보기 전용 조회를 두지 않는 이유가 여기 있다(ARCH §6 D-8): 목록이 이미 수집값·운영 DB 값
 * 두 축과 행별 반영 상태를 싣고 내려오므로, 덮이는 값은 「값이 갈림」 행의 두 값이고 반영할 수
 * 없는 행은 「회차가 없어 반영 불가」 행이다 — 필요한 재료가 화면에 다 와 있다.
 */

/** 서버가 판정해 내린 값 — 화면이 상태 문자열을 만들지 않는다. */
const STATE_MISSING_IN_SERVING = 'missing-in-serving'
const STATE_DIVERGED = 'diverged'
const STATE_EPISODE_ABSENT = 'episode-absent'

export interface ApplyPreview {
  /** 운영 DB가 비어 있어 새로 채울 행. */
  readonly fillRows: EpisodeMetadataRow[]
  /** 값이 갈려 덮어쓸 행 — 옛값과 새값을 함께 보여 준다. */
  readonly overwriteRows: EpisodeMetadataRow[]
  /** 회차 행 자체가 없어 반영할 수 없는 행 수. 반영이 아니라 메타 게시가 푸는 몫이다. */
  readonly blockedCount: number
}

export function summarizeApply(rows: EpisodeMetadataRow[]): ApplyPreview {
  return {
    fillRows: rows.filter((row) => row.applyState === STATE_MISSING_IN_SERVING),
    overwriteRows: rows.filter((row) => row.applyState === STATE_DIVERGED),
    blockedCount: rows.filter((row) => row.applyState === STATE_EPISODE_ABSENT)
      .length,
  }
}

/** 반영 실행 버튼이 세는 대상 — 눌러서 실제로 바뀌는 행 수다. */
export function applyTargetCount(preview: ApplyPreview): number {
  return preview.fillRows.length + preview.overwriteRows.length
}

/** 처리 대상인가 — 반영이 끝난 행만 접힌다. */
export function isPendingEpisode(row: EpisodeMetadataRow): boolean {
  return row.applyState !== APPLY_STATE_APPLIED
}
