import type { HostDisplay, RoomState } from '@/lib/cowatch/room/room-state'
import type { RoomConnection } from '@/lib/cowatch/realtime/types'
import {
  closingAtOf,
  type HostChangedPayload,
  type Member,
  type RoomStateSnapshot,
  type ViewerCountPayload,
} from '@/schemas/room-events'
import type { RoomRecord } from '@/stores/room-state-store'

/**
 * 방 상태 적용 규칙(SPEC-FDH-234-ext-room §2 「방장」·「참여자 목록」 · §3.3 방장 접속 칸 · §5.1) — 순수 함수.
 *
 * 칸이 하나도 바뀌지 않으면 받은 객체를 그대로 돌려준다. 구독자는 객체가 바뀔 때만 부른다.
 */

/** `amHost` — 로그인한 내 uid가 방장일 때만 참(SD-23). */
export function isHost(hostUserId: string | null, myUid: string | null) {
  return myUid !== null && hostUserId !== null && hostUserId === myUid
}

function sameDisplay(a: HostDisplay | null, b: HostDisplay | null): boolean {
  if (a === null || b === null) return a === b
  return a.nickname === b.nickname && a.nicknameCode === b.nicknameCode
}

/** 칸이 하나라도 바뀌면 새 객체, 아니면 같은 객체. */
export function patchState(
  state: RoomState,
  patch: Partial<RoomState>,
): RoomState {
  const changed = (Object.keys(patch) as (keyof RoomState)[]).some((key) =>
    key === 'hostDisplay'
      ? !sameDisplay(state.hostDisplay, patch.hostDisplay ?? null)
      : !Object.is(state[key], patch[key]),
  )
  return changed ? { ...state, ...patch } : state
}

function withState(record: RoomRecord, state: RoomState): RoomRecord {
  return state === record.state ? record : { ...record, state }
}

/** 스냅샷 전 상태 — 방 ID와 연결 값만 안다(§2 「강퇴」 스냅샷 전 닫기). */
export function emptyRecord(
  roomId: string,
  connection: RoomConnection | null,
): RoomRecord {
  return {
    state: {
      roomId,
      hostUserId: null,
      hostVersion: 0,
      hostDisplay: null,
      amHost: false,
      ended: false,
      kicked: false,
      startEpisodeId: null,
      connection,
      hostOnline: true,
      hostAwaySince: null,
      closingAt: null,
      endReason: null,
    },
    members: null,
    memberVersion: null,
  }
}

/**
 * 방장 접속 칸(§3.3 표, FDH-233 SD-31) — 스냅샷·변화분·`room.host-changed`를 적용한 뒤 다시 센다.
 * 위에서부터 첫 맞는 줄이다. `previous`는 이번 적용 전 상태, `hostUserId`·`members`는 적용 뒤 값,
 * `left`는 이번 변화분이 뺀 사람(스냅샷·방장 변경은 빈 목록)이다.
 */
function hostPresence(
  previous: RoomState,
  hostUserId: string | null,
  members: readonly Member[] | null,
  left: readonly string[],
  now: number,
): Pick<RoomState, 'hostOnline' | 'hostAwaySince'> {
  if (hostUserId !== null && left.includes(hostUserId)) {
    return { hostOnline: false, hostAwaySince: now }
  }
  // 처음 채운 방장은 「바뀜」이 아니다.
  const hostChanged =
    previous.hostUserId !== null && hostUserId !== previous.hostUserId
  if (hostChanged || members === null) {
    return { hostOnline: true, hostAwaySince: null }
  }
  if (members.some((member) => member.userId === hostUserId)) {
    return { hostOnline: true, hostAwaySince: null }
  }
  return {
    hostOnline: false,
    hostAwaySince: previous.hostOnline ? null : previous.hostAwaySince,
  }
}

/** 적용을 마친 기록에 방장 접속 칸을 다시 센다. 두 칸이 그대로면 같은 기록이다. */
function withPresence(
  before: RoomState,
  record: RoomRecord,
  left: readonly string[],
  now: number,
): RoomRecord {
  return withState(
    record,
    patchState(
      record.state,
      hostPresence(before, record.state.hostUserId, record.members, left, now),
    ),
  )
}

function displayOf(person: {
  nickname: string | null
  nicknameCode: string | null
}): HostDisplay {
  return { nickname: person.nickname, nicknameCode: person.nicknameCode }
}

/**
 * §5.1 스냅샷 규칙. `record`가 없으면 처음이다. `ENDED`면 닫기는 부르는 쪽이 한다(§5.2).
 * 스냅샷 `hostVersion`이 null이면(비참여자 모양) 처음일 때만 방장을 채우고 순번은 0으로 둔다.
 */
export function applySnapshot(
  record: RoomRecord | null,
  snapshot: RoomStateSnapshot,
  ctx: {
    myUid: string | null
    connection: RoomConnection | null
    /** 부르는 쪽의 `performance.now()` — 방장 접속 칸(§3.3). */
    now: number
  },
): RoomRecord {
  const first = record === null
  const base = record ?? emptyRecord(snapshot.roomId, ctx.connection)
  const patch: Partial<RoomState> = {}

  const hostVersion = snapshot.hostVersion
  const takeHost =
    hostVersion === null
      ? first
      : first || hostVersion >= base.state.hostVersion
  if (takeHost) {
    patch.hostUserId = snapshot.host.userId
    patch.hostVersion = hostVersion ?? 0
    patch.hostDisplay = displayOf(snapshot.host)
    patch.amHost = isHost(snapshot.host.userId, ctx.myUid)
  }
  if (first) {
    patch.startEpisodeId = snapshot.episodeRange.start.cowatchEpisodeId
  }
  const takeMembers =
    snapshot.members !== null &&
    snapshot.memberVersion !== null &&
    (base.memberVersion === null ||
      snapshot.memberVersion >= base.memberVersion)
  // 마감 시각은 참여자 변화와 함께 바뀐다 — 처음이거나 참여자 목록을 받는 스냅샷일 때만 따른다.
  if (first || takeMembers) patch.closingAt = closingAtOf(snapshot) ?? null

  let next = withState(base, patchState(base.state, patch))
  if (takeMembers) {
    next = {
      ...next,
      members: snapshot.members,
      memberVersion: snapshot.memberVersion,
    }
  }
  return withPresence(base.state, next, [], ctx.now)
}

export type DeltaResult =
  { kind: 'applied'; record: RoomRecord } | { kind: 'stale' } | { kind: 'gap' }

/** §2 「참여자 목록」 변화분 규칙 — 가진 값 + 1만 적용, 이하는 버림, 틈이면 다시 받기. */
export function applyViewerCount(
  record: RoomRecord,
  payload: ViewerCountPayload,
  myUid: string | null,
  now: number,
): DeltaResult {
  const have = record.memberVersion
  if (have === null || record.members === null) return { kind: 'gap' }
  if (payload.memberVersion <= have) return { kind: 'stale' }
  if (payload.memberVersion >= have + 2) return { kind: 'gap' }

  const joinedIds = new Set(payload.joined.map((member) => member.userId))
  const leftIds = new Set(payload.left)
  const members = [
    ...record.members.filter((member) => !joinedIds.has(member.userId)),
    ...payload.joined,
  ].filter((member) => !leftIds.has(member.userId))

  let state = record.state
  // 칸이 없으면(모름) 그대로 둔다.
  const closingAt = closingAtOf(payload)
  if (closingAt !== undefined) state = patchState(state, { closingAt })
  if (payload.hostVersion > state.hostVersion) {
    const row = members.find((member) => member.userId === payload.hostUserId)
    state = patchState(state, {
      hostUserId: payload.hostUserId,
      hostVersion: payload.hostVersion,
      hostDisplay: row ? displayOf(row) : null,
      amHost: isHost(payload.hostUserId, myUid),
    })
  }
  return {
    kind: 'applied',
    record: withPresence(
      record.state,
      { state, members, memberVersion: payload.memberVersion },
      payload.left,
      now,
    ),
  }
}

/** `room.host-changed` — `hostVersion`이 가진 값보다 클 때만. 적용 못 하면 같은 객체. */
export function applyHostChanged(
  record: RoomRecord,
  payload: HostChangedPayload,
  myUid: string | null,
): RoomRecord {
  if (payload.hostVersion <= record.state.hostVersion) return record
  const next = withState(
    record,
    patchState(record.state, {
      hostUserId: payload.host.userId,
      hostVersion: payload.hostVersion,
      hostDisplay: displayOf(payload.host),
      amHost: isHost(payload.host.userId, myUid),
    }),
  )
  // 변화분이 없으니 시각을 쓰는 첫 줄(`left`)에 걸리지 않는다.
  return withPresence(record.state, next, [], 0)
}

/** 다른 사람 `room.member-kicked` — 그 줄을 빼고 버전은 그대로 둔다. 두 번 받아도 같다. */
export function removeMember(record: RoomRecord, userId: string): RoomRecord {
  if (!record.members?.some((member) => member.userId === userId)) {
    return record
  }
  return {
    ...record,
    members: record.members.filter((member) => member.userId !== userId),
  }
}

/** 계정이 바뀌면 `amHost`만 다시 계산한다. */
export function withMyUid(record: RoomRecord, myUid: string | null) {
  return withState(
    record,
    patchState(record.state, {
      amHost: isHost(record.state.hostUserId, myUid),
    }),
  )
}

const collator = new Intl.Collator('ko')

function compareText(a: string | null, b: string | null): number {
  if (a === b) return 0
  if (a === null) return 1
  if (b === null) return -1
  return a < b ? -1 : 1
}

/**
 * §3.4 줄 순서 — 방장 → 나 → 나머지는 닉네임 `Intl.Collator('ko')` 오름차순, 같으면 코드 오름차순.
 * 닉네임 null은 맨 뒤, 그 안은 `userId` 순.
 */
export function sortMembers(
  members: readonly Member[],
  hostUserId: string | null,
  myUid: string | null,
): Member[] {
  const rank = (member: Member) => {
    if (member.userId === hostUserId) return 0
    if (member.userId === myUid) return 1
    return member.nickname === null ? 3 : 2
  }
  return [...members].sort((a, b) => {
    const byRank = rank(a) - rank(b)
    if (byRank !== 0) return byRank
    if (a.nickname !== null && b.nickname !== null) {
      const byName = collator.compare(a.nickname, b.nickname)
      if (byName !== 0) return byName
      return compareText(a.nicknameCode, b.nicknameCode)
    }
    return compareText(a.userId, b.userId)
  })
}

/** §3.4 줄 글자 — `{nickname}#{nicknameCode}`, 닉네임이 null이면 「알 수 없음」만. */
export function memberLabel(
  person: { nickname: string | null; nicknameCode: string | null },
  unknownLabel: string,
): string {
  if (person.nickname === null) return unknownLabel
  if (person.nicknameCode === null) return person.nickname
  return `${person.nickname}#${person.nicknameCode}`
}
