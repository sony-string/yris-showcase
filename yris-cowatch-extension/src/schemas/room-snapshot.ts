import { z } from 'zod'

/**
 * 방 스냅샷(계약 4-1)에서 골격이 읽는 세 칸과 편성 시작 시각.
 *
 * **여기만 `looseObject`다** — 계약은 필드 추가를 호환으로 보고, 방 화면 틀은 세 칸만 읽는다.
 * core-web 응답 스키마의 `strictObject` 관례와 다른 곳은 이 하나다(SPEC §3.4). 모르는 필드는
 * 지우지 않고 통과시켜 ext-room·FDH-233이 같은 값을 더 읽게 한다.
 */
export const roomSnapshotSchema = z.looseObject({
  roomId: z.string().min(1),
  title: z.string(),
  viewerCount: z.number().int().nonnegative(),
  /**
   * 편성 방이면 그 편성의 시작 시각(ISO UTC `Z`), 아니면 null(편성표 계약 「봇 방과 잇기」).
   * 싱크 바 시작 전 카드 문구만 바꾸는 값이다. 편성표 이전 cowatch-api는 이 칸을 싣지 않아 키가
   * 빠지면 null로 본다. 읽을 수 없는 값도 null이다 — 보이기용 칸 하나 때문에 방에 못 들어가면 안 된다.
   */
  scheduledStartsAt: z.iso.datetime({ offset: true }).nullable().catch(null),
})

export type RoomSnapshot = z.infer<typeof roomSnapshotSchema>
