/** 게시본에 남는 마스킹 토큰. 상세의 마스킹 개수와 짝이 되는 실측 자리다. */
export const MASK_TOKEN = '[???]'

export interface TextPart {
  text: string
  isMask: boolean
}

/**
 * 본문을 마스킹 토큰 자리에서 끊는다 — 화면이 새로 가리는 것이 아니라, 계약이 이미 가린
 * 자리를 검수자가 눈으로 찾을 수 있게 표시하는 것이 목적이다.
 */
export function splitMaskTokens(text: string): TextPart[] {
  if (!text.includes(MASK_TOKEN)) {
    return [{ text, isMask: false }]
  }

  return text
    .split(MASK_TOKEN)
    .flatMap((chunk, index) =>
      index === 0
        ? [{ text: chunk, isMask: false }]
        : [
            { text: MASK_TOKEN, isMask: true },
            { text: chunk, isMask: false },
          ],
    )
    .filter((part) => part.text.length > 0)
}
