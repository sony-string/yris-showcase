import type { ChatBasisKind } from '@/lib/chatbot/api'
import type { ChatEpisodeRef, ChatEvidenceItem } from '@/schemas/chatbot'
import type { PickedBasis } from '@/stores/chatbot-store'

/**
 * 가이드 챗봇 패널의 판정 규칙 — 화면과 떨어뜨려 둔 순수 함수다 (SPEC-FDH-12-fe-panel §2).
 */

/** 회차 비교 — 시즌 먼저, 같으면 회차(`decisions.md D-35`). 음수면 `a`가 앞이다. */
export function compareEpisodes(a: ChatEpisodeRef, b: ChatEpisodeRef): number {
  return a.season !== b.season ? a.season - b.season : a.episode - b.episode
}

export interface EffectiveBasis extends ChatEpisodeRef {
  kind: ChatBasisKind
}

/**
 * 실효 기준 = max(지금 보는 회차, 「회차 변경」으로 고른 회차, 그 대화의 `answerBasis`).
 *
 * `kind`는 실효 기준이 고른 회차와 같을 때만 그 출처(progress · manual)이고 그 밖에는 `view`다 —
 * 고른 회차가 지금 보는 회차나 답변 기준에 밀렸으면 그 선택은 이 전송의 기준이 아니다.
 */
export function resolveBasis(
  current: ChatEpisodeRef,
  picked: PickedBasis | undefined,
  answerBasis: ChatEpisodeRef | null,
): EffectiveBasis {
  let basis: ChatEpisodeRef = current
  if (picked && compareEpisodes(picked, basis) > 0) basis = picked
  if (answerBasis && compareEpisodes(answerBasis, basis) > 0)
    basis = answerBasis
  return {
    season: basis.season,
    episode: basis.episode,
    kind:
      picked && compareEpisodes(picked, basis) === 0 ? picked.source : 'view',
  }
}

/** 질문 길이 상한 — 서버와 같은 값이다(SPEC-FDH-12-chatbot-api §3.2). */
export const CHAT_QUESTION_MAX = 500

/** 서버와 같은 셈 — NFC 정규화 · 앞뒤 공백 제거 뒤의 코드포인트 수. */
export function countQuestionChars(text: string): number {
  return [...text.normalize('NFC').trim()].length
}

/**
 * 근거 칩이 될 블록 — 층 1이면서 지금 보는 회차의 항목만, 같은 블록은 하나로(SD-10).
 * 다른 회차의 층 1과 층 2는 칩이 없다(문장 안에서 회차 · 출처를 밝힌다).
 */
export function evidenceChipBlocks(
  items: readonly ChatEvidenceItem[],
  current: ChatEpisodeRef,
): string[] {
  const blocks = items
    .filter(
      (item) =>
        item.layer === 1 &&
        item.season === current.season &&
        item.episode === current.episode,
    )
    .flatMap((item) => (item.blockType ? [item.blockType] : []))
  return [...new Set(blocks)]
}

/**
 * 게이지 % — 내림한 정수(부풀리지 않는다), 0~100으로 가둔다. 아주 작은 값을 더하는 것은 부동소수
 * 오차 때문이다(`0.29 * 100`이 28.999…가 돼 28로 내려가지 않게).
 */
export function gaugePercent(remainingRatio: number): number {
  return Math.min(100, Math.max(0, Math.floor(remainingRatio * 100 + 1e-9)))
}

/**
 * 한글 입력기가 조합을 끝내려고 누른 Enter인가 — 그 Enter는 전송이 아니다(마지막 글자를 확정하려던
 * 키에 질문이 나간다). 브라우저에 따라 조합 중 표시(`isComposing`) 대신 키 코드 229만 오기도 해서
 * 둘 다 본다.
 */
export function isComposingEnter(event: {
  key: string
  nativeEvent: { isComposing: boolean; keyCode: number }
}): boolean {
  return (
    event.key === 'Enter' &&
    (event.nativeEvent.isComposing || event.nativeEvent.keyCode === 229)
  )
}
