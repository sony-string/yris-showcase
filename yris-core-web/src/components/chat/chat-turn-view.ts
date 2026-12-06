import type { LiveTurn } from '@/components/chat/use-chat-turn'
import type { ChatEpisodeRef, ChatEvidenceItem, ChatTurn } from '@/schemas/chat'

/**
 * 턴 하나의 표시 모양 — 로딩한 턴과 진행 중인 턴을 같은 모양으로 그린다(끊긴 답변은 실시간
 * `error`와 이력 로딩이 같은 표시다 — US-3.3).
 */
export interface TurnView {
  key: string
  question: string
  text: string
  /** 도착 중인 문장이 시작하는 자리 — 진행 중일 때만 있다(그 뒤를 흐리게 그린다). */
  tailStart: number | null
  evidence: ChatEvidenceItem[]
  /** 답변 위 안내 줄의 기준 — 그 턴의 `answerBasis`다. */
  basis: ChatEpisodeRef | null
  /** `queued` = 서버에서 순서를 기다리는 중(US-3.4) — `waiting`과 문구만 다르다. */
  state:
    | 'queued'
    | 'waiting'
    | 'streaming'
    | 'done'
    | 'refused'
    | 'aborted'
    | 'unsent'
}

/** 가이드와 관계없는 질문이라 답하지 않은 턴의 `result`. */
export const REFUSED_SCOPE = 'refused_scope'

export function loadedTurnView(turn: ChatTurn): TurnView {
  let state: TurnView['state'] = 'done'
  if (turn.status === 'streaming') {
    state = turn.answer === '' ? 'waiting' : 'streaming'
  } else if (turn.status === 'aborted' || turn.result === 'aborted') {
    state = 'aborted'
  } else if (turn.result === REFUSED_SCOPE) {
    state = 'refused'
  }
  return {
    key: `turn-${turn.turnId}`,
    question: turn.question,
    text: turn.answer,
    tailStart: null,
    evidence: turn.evidence,
    basis: turn.answerBasis,
    state,
  }
}

export function liveTurnView(turn: LiveTurn): TurnView {
  let state: TurnView['state']
  if (turn.phase === 'unsent' || turn.phase === 'aborted') {
    state = turn.phase
  } else if (turn.phase === 'done') {
    state = turn.result === REFUSED_SCOPE ? 'refused' : 'done'
  } else if (turn.text !== '') {
    state = 'streaming'
  } else {
    state = turn.queued ? 'queued' : 'waiting'
  }
  return {
    // 저장된 턴으로 바뀔 때 같은 자리를 지키게 키를 맞춘다.
    key: turn.turnId === null ? 'turn-live' : `turn-${turn.turnId}`,
    question: turn.question,
    text: turn.text,
    tailStart: state === 'streaming' ? turn.tailStart : null,
    evidence: turn.evidence,
    basis: turn.answerBasis,
    state,
  }
}

/**
 * 로딩한 턴과 진행 중인 턴을 한 목록으로 — 같은 턴이 양쪽에 있으면 한 번만 그린다.
 *
 * 로딩한 쪽이 아직 `streaming`이면(스트림이 더 새롭다) 진행 중인 턴이 그 자리를 대신하고, 로딩한
 * 쪽이 끝난 턴이면(저장본이 더 새롭다) 진행 중인 턴을 걷는다.
 */
export function mergeTurnViews(
  loaded: readonly ChatTurn[],
  live: LiveTurn | null,
): TurnView[] {
  if (live === null) return loaded.map(loadedTurnView)
  const twin = loaded.find((turn) => turn.turnId === live.turnId)
  if (twin !== undefined && twin.status !== 'streaming') {
    return loaded.map(loadedTurnView)
  }
  return [
    ...loaded.filter((turn) => turn !== twin).map(loadedTurnView),
    liveTurnView(live),
  ]
}
