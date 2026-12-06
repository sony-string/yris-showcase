import type { ChatEvidenceItem } from '@/schemas/chat'

/**
 * 챗봇 데모 근거 항목 — 데모 답은 늘 시즌 1 · 1화 기준이다(`DEMO_BASIS`와 같은 값. 데모 파일이 `landing-demo.ts`를
 * 값으로 읽으면 순환 import가 되어 여기 따로 둔다).
 */

/** 가이드 블록 근거(층 1 · 1화) — 근거 칩이 된다. */
export function guideBlock(blockType: string): ChatEvidenceItem {
  return { layer: 1, season: 1, episode: 1, blockType }
}

/** 블록을 가리지 않은 조각(층 2 · 자막) — 칩 없이 조각 수에만 든다. */
export const SOURCE_CHUNK: ChatEvidenceItem = {
  layer: 2,
  season: 1,
  episode: 1,
}
