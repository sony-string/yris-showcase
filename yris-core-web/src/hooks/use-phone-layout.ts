import { useMediaQuery } from '@astryxdesign/core/hooks'

/**
 * 휴대폰 배치 — 주 입력이 터치인 기기다(SPEC-FDH-344-chat-web). 폭이 아니라 입력 방식으로 가른다: 넓은
 * 태블릿도 터치면 휴대폰 배치이고, 좁은 PC 창은 PC 배치다.
 */
export const PHONE_LAYOUT_QUERY = '(pointer: coarse)'

export function usePhoneLayout(): boolean {
  return useMediaQuery(PHONE_LAYOUT_QUERY)
}
