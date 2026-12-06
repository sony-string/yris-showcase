import { z } from 'zod'

/**
 * 방 짝 기록(ARCH §4 · SPEC-FDH-234-ext-handoff §5). `chrome.storage.session`에 두고 백그라운드
 * ext-handoff만 쓴다. 패널은 자기 탭의 `rooms.handoffs` 변경 이벤트로 넘김을 알고(ARCH §5.5), 골격
 * `playerChannel`은 `rooms.byTab` 변경 이벤트로 짝 탭을 다시 찾는다.
 *
 * 크롬을 끄면 비워진다 — 짝이 없는 탭의 패널은 P00이다.
 */

export const ROOMS_BY_TAB_KEY = 'rooms.byTab'
export const ROOMS_HANDOFFS_KEY = 'rooms.handoffs'
export const ROOMS_REVERTS_KEY = 'rooms.reverts'

/** `{[tabId]: roomId}` OTT 탭과 방 짝. 방 하나에 탭 하나(ARCH §4 불변식). */
export const roomsByTabSchema = z.record(z.string(), z.string().min(1))

/**
 * 그 탭이 마지막으로 넘겨받은 방. `at`은 넘겨받은 시각(같은 방을 다시 받아도 바뀜), `needsTab`은
 * `ottUrl`이 없어 빈 탭으로 열었고 패널이 입장 응답의 주소로 그 탭을 옮겨야 함. `fromTabId`는 `open-room`을
 * 보낸 웹 탭 — 비회원 안내의 「로그인」으로 패널이 연 탭에서 온 넘김이면 패널이 들어간 뒤 그 탭을 닫는다.
 */
export const tabHandoffSchema = z.strictObject({
  roomId: z.string().min(1),
  at: z.number(),
  needsTab: z.boolean(),
  fromTabId: z.number().int().optional(),
})

/** `{[tabId]: {roomId, at, needsTab, fromTabId?}}`. */
export const roomsHandoffsSchema = z.record(z.string(), tabHandoffSchema)

/**
 * `{[tabId]: {videoId, at}}` 그 탭에 마지막으로 되돌린 회차 코드와 시각(LD-13). 옛 모양
 * (`netflixVideoId`) 기록은 읽기 실패로 빈 기록이 된다 — 60초 반복 막기를 한 번 잃는다
 * (SPEC-FDH-409-extension §3.4 표 2).
 */
export const roomsRevertsSchema = z.record(
  z.string(),
  z.strictObject({ videoId: z.string(), at: z.number() }),
)

export type RoomsByTab = z.infer<typeof roomsByTabSchema>
export type TabHandoff = z.infer<typeof tabHandoffSchema>
export type RoomsHandoffs = z.infer<typeof roomsHandoffsSchema>
export type RoomsReverts = z.infer<typeof roomsRevertsSchema>
