/**
 * 선택한 본문을 신고 내용의 인용문으로 만든다.
 *
 * 화면에서 긁은 글에는 줄바꿈과 들여쓰기가 섞여 들어온다. 그대로 실으면 신고 본문 절반이
 * 공백이 되고, 어드민 목록의 제목 미리보기도 그 공백으로 채워진다 — 이어 붙여 한 줄로 만든다.
 *
 * 길이를 자르는 것은 저장 상한 때문이 아니라 **인용이 본문을 대신하지 않게** 하기 위해서다.
 * 무엇에 대한 신고인지 짚을 만큼이면 충분하고, 나머지는 사용자가 쓰는 설명이 진짜 내용이다.
 */

/** 인용문 상한. 넘으면 자르고 말줄임을 붙인다. */
const QUOTE_MAX_LENGTH = 300

export function buildQuote(selection: string): string {
  const collapsed = selection.replace(/\s+/g, ' ').trim()
  return collapsed.length <= QUOTE_MAX_LENGTH
    ? collapsed
    : `${collapsed.slice(0, QUOTE_MAX_LENGTH)}…`
}
