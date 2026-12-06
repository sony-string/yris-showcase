import { VISITOR_ID_HEADER, readVisitorId } from '@/lib/visitor-id'

/**
 * 확장 `lib/visitor-id.ts`와 같은 이름 — 웹은 core-api 쿠키의 사본(`lib/visitor-id.ts`)을 그대로 읽는다
 * (SPEC-FDH-344-chat-web §3.1). 헤더 이름은 같은 값 `X-Yris-Visitor-Id`다.
 */
export const VISITOR_HEADER = VISITOR_ID_HEADER

/** 방문자 번호 — 없으면 `null`. reject하지 않는다. */
export function getVisitorId(): Promise<string | null> {
  return Promise.resolve(readVisitorId())
}
