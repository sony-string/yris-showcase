import { z } from 'zod'
import { roomSnapshotSchema } from '@/schemas/room-snapshot'

/**
 * 패널 입장 응답(`POST /v1/rooms/{id}/join`, 계약 4-1 스냅샷)에서 ext-handoff가 읽는 칸
 * (SPEC-FDH-234-ext-handoff §3.3).
 *
 * 골격 방 스냅샷 세 칸에 `sync`를 더한다. `sync`는 아직 없으면 `null`이고, 그 안에서는 넷플릭스
 * 주소 `ott.url`만 읽는다 — 생성 직후 넘김(`needsTab`)에 패널이 탭을 여는 주소다(ARCH §5.1).
 * 스냅샷처럼 모르는 필드는 지우지 않는다(ext-room·FDH-233이 같은 값을 더 읽는다).
 */
export const roomEntrySchema = roomSnapshotSchema.extend({
  sync: z
    .looseObject({
      ott: z.looseObject({ url: z.string().nullable() }),
    })
    .nullable(),
})

export type RoomEntry = z.infer<typeof roomEntrySchema>

/** `GET /v1/participations` — 내가 참여 중인 LIVE 방(첫 입장 늦은 순). 방 ID만 읽는다. */
export const participationsSchema = z.looseObject({
  items: z.array(z.looseObject({ roomId: z.string().min(1) })),
})
