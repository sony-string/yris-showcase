import { BLOCK_TYPES } from '@/schemas/block-layout'
import type { BlockType } from '@/schemas/block-layout'

/**
 * 블록 이름 — `context/domain.md` §2 가이드 10블록의 한국어 표기 그대로다.
 *
 * 계약값(`clue-board`)을 화면에 그대로 내보내지 않는다. 어드민이 보는 것은 사람이 읽는 이름이고,
 * 반영 요청에 실리는 것은 계약값이다.
 *
 * `routes/-block-layout/`에서 승격했다 — 작품 게시 탭이 두 번째 사용처다
 * (`conventions.md` §2 승격 규칙). 값·동작은 그대로다.
 */
const BLOCK_LABELS: Record<BlockType, string> = {
  'episode-summary': '회차별 요약',
  'character-graph': '인물 관계도',
  'season-summary': '시즌별 요약',
  'clue-board': '단서 정리',
  timeline: '최근 타임라인',
  'music-releases': '삽입곡 정리',
  'world-memo': '세계관 메모',
  'battle-record': '전투 기록',
  'deduction-board': '증거/추론 보드',
  'ability-table': '능력 정리',
}

function isBlockType(value: string): value is BlockType {
  return (BLOCK_TYPES as readonly string[]).includes(value)
}

/** 어휘 밖 값은 계약값을 그대로 보여 준다 — 서버 오류 본문의 값을 그릴 때 쓴다. */
export function blockLabel(blockType: string): string {
  return isBlockType(blockType) ? BLOCK_LABELS[blockType] : blockType
}
