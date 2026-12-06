import { z } from 'zod'

/** 1만 받는 표시 칸 — 주소 직접 진입(숫자)과 이동(문자열) 모두. 틀린 값은 조용히 없는 것으로 친다. */
const flagSchema = z.coerce
  .number()
  .pipe(z.literal(1))
  .optional()
  .catch(undefined)

/**
 * 채팅으로만 참여하는 길(`chatOnly`) — 확장을 쓸 수 있는 PC 크롬에서 설치 안내의 「채팅방만 이용하기」로 고른다.
 * 방 모달과 채팅 화면 주소에 실려 새로고침해도 남는다. 방 모달은 채팅 참여로 열리고, 채팅 화면은 PC 크롬이라도
 * 방 모달로 돌려보내지 않는다.
 */
export const chatOnlySearchSchema = z.object({ chatOnly: flagSchema })

/**
 * 방 모달 주소 — 채팅으로만 참여(`chatOnly`), 로그인 창 열기(`login`). `login=1`은 확장의 비회원 안내 띠
 * 「로그인」이 보던 방으로 여는 주소다 — 방 모달 위에 로그인 창을 띄우고, 창을 닫거나 로그인하면 걷는다.
 */
export const roomSearchSchema = chatOnlySearchSchema.extend({
  login: flagSchema,
})

export type RoomSearch = z.infer<typeof roomSearchSchema>
