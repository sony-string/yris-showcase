/**
 * 같이보기 공개 스위치와 cowatch 주소 — 빌드 상수를 읽는 유일한 자리다.
 *
 * 스위치가 꺼진 배포에서는 로비·메인 블록 대신 준비중 페이지·배너가 보이고 cowatch로 요청이
 * 나가지 않는다. 테스트는 꺼진 쪽을 이 모듈을 목으로 바꿔 검증한다 — 네트워크와 무관한 모듈이라
 * 목 대상으로 허용된다.
 */

/** 로비·메인 블록을 그릴지. 꺼져 있으면 준비중 페이지·배너를 그린다. */
export function isCowatchEnabled(): boolean {
  return __YRIS_COWATCH_ENABLED__
}

/** cowatch-api 베이스 URL. 비어 있으면 같은 오리진 상대 경로로 요청한다(목 dev). */
export const COWATCH_API_BASE_URL: string = __YRIS_COWATCH_API_BASE_URL__

/** 같이보기 크롬 확장 ID — 확장 확인·넘김이 이 값으로 메시지를 보낸다. */
export const COWATCH_EXTENSION_ID: string = __YRIS_COWATCH_EXTENSION_ID__

/** 「방 링크 복사」 주소의 앞부분 — 배포는 공유용 `https://yris.moe`, 그 밖은 로컬 웹이다. */
export const COWATCH_SHARE_BASE_URL: string = __YRIS_SHARE_BASE_URL__
