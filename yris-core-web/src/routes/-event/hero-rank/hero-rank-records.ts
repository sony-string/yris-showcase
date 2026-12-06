import { strengthsOf, totalPoints } from './hero-rank-data'
import type { ExamScores, Strengths } from './hero-rank-data'
import type { ExamRecords } from './HeroRankResult'

/** 방문 기록에 담아 두는 내 결과 — 뒤로가기·새로고침 때 결과 화면을 되살린다(`HistoryState.heroRankResult`). */
export interface HeroRankSaved {
  records: ExamRecords
  /** 회원증에 적은 이름 — 이름 칸에서 손을 뗄 때마다 갱신한다. */
  name: string
}

export interface ExamOutcome {
  total: number
  /** 특기·보완 과제 — 넷이 고르면 `null`. */
  strengths: Strengths | null
  scores: ExamScores
}

/** 시험 다섯 가지 기록에서 총점·시험별 점수·특기와 보완 과제를 낸다. */
export function outcomeOf(records: ExamRecords): ExamOutcome {
  const scores: ExamScores = {
    punch: records.punch.points,
    reaction: records.reaction.points,
    jump: records.jump.points,
    side: records.side.points,
    written: records.written.points,
  }
  return { total: totalPoints(scores), scores, strengths: strengthsOf(scores) }
}
