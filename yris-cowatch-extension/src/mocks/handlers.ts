import { http, HttpResponse } from 'msw'

/**
 * MSW 핸들러 한 벌(conventions.md §5) — 이 슬라이스가 부르는 서버는 core `POST /auth/refresh`
 * 하나다(SPEC-FDH-234-ext-shell §6). 기본은 쿠키 거절(401 `refresh-rejected`)이고, 케이스마다
 * `server.use()`로 덮는다. 비회원 `POST /auth/guest`도 기본은 쿠키 무효(400 `age-confirmation-required`)다.
 */
export const handlers = [
  // ext-room(FDH-281) 내보내기 — 계약 4-2 「200 빈 바디」. 오류 케이스는 `server.use()`로 덮는다.
  http.post(
    '*/v1/rooms/:roomId/kick',
    () => new HttpResponse(null, { status: 200 }),
  ),
  http.post('*/auth/refresh', () =>
    HttpResponse.json(
      { type: 'refresh-rejected', title: 'Unauthorized', status: 401 },
      { status: 401 },
    ),
  ),
  http.post('*/auth/guest', () =>
    HttpResponse.json(
      { type: 'age-confirmation-required', title: 'Bad Request', status: 400 },
      { status: 400 },
    ),
  ),
  // 설문 공지(core-web #237) 공개 조회 — 기본은 꺼짐(204 본문 없음). 켠 공지는 `server.use()`로 덮는다.
  http.get(
    '*/v1/notice-snackbar',
    () => new HttpResponse(null, { status: 204 }),
  ),
  // ext-handoff(SPEC-FDH-234-ext-handoff §6) — 참여 중인 방 없음, 입장은 계약 4-1 스냅샷 예시.
  http.get('*/v1/participations', () => HttpResponse.json({ items: [] })),
  http.post('*/v1/rooms/:roomId/join', ({ params }) =>
    HttpResponse.json({
      roomId: String(params.roomId),
      title: '프리렌 3화 같이 봐요',
      viewerCount: 1,
      sync: null,
    }),
  ),
]
