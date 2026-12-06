/**
 * 신고 모달을 열면서 채울 맥락 — 어느 블록의 어느 문장이었는가.
 *
 * 본문 선택 칩이 만들고 모달이 소비한다. 둘 다 이 폴더에 있어 타입도 여기 둔다.
 */
export interface ReportIntent {
  blockType: string | null
  quote: string | null
}
