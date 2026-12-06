import { API_BASE_URL } from '@/lib/api-client'
import {
  COWATCH_API_BASE_URL,
  COWATCH_SHARE_BASE_URL,
} from '@/lib/cowatch-launch'

/**
 * 확장 `lib/env.ts`와 같은 모양의 주소 셋 — 웹은 빌드 상수와 같은 오리진에서 읽는다
 * (SPEC-FDH-344-chat-web §3.1).
 *
 * cowatch 주소가 비어 있으면(목 dev) 같은 오리진이다. 「프로필」 메뉴는 웹 채팅에 없다.
 */
export const env = {
  coreApiBaseUrl: API_BASE_URL,
  cowatchApiBaseUrl: COWATCH_API_BASE_URL,
  get webBaseUrl(): string {
    return window.location.origin
  },
  /** 「방 링크 복사」 링크의 앞부분(`lib/cowatch/share-link.ts`) — 읽기 함수라 시험이 운영값으로 바꿔 볼 수 있다. */
  get shareBaseUrl(): string {
    return COWATCH_SHARE_BASE_URL
  },
  profileMenuEnabled: false,
} as const
