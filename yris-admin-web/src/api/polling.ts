/**
 * 대시보드 요약·목록 조회가 함께 쓰는 폴링 주기(밀리초).
 *
 * 두 조회가 같은 상수를 참조해야 타일과 목록이 서로 다른 시점의 값을 말하지 않는다 —
 * 한쪽만 주기를 바꾸는 일이 생기지 않도록 값을 여기 하나만 둔다.
 * 탭이 비활성이면 폴링이 멈추고 재활성 시 재개되는 것은 TanStack Query 기본 동작이라
 * `refetchIntervalInBackground`를 켜지 않는 것으로 충족한다.
 */
export const DASHBOARD_POLL_INTERVAL_MS = 20_000
