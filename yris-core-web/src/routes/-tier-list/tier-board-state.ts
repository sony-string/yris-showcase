import { generateKeyBetween } from 'fractional-indexing'
import {
  TIERS,
  type Lane,
  type TierBoardSnapshot,
  type TierItem,
  type TierMoveEvent,
} from '@/schemas/tier-list'

/**
 * 티어표 배치 계산 — 화면 상태 없이 값만 다룬다(SPEC-FDH-392-board-web §5 「배치 상태」).
 *
 * 서버가 확인한 배치는 작품마다 `{줄, 정렬 키, seq}`다. 스냅샷에서 줄에 없는 작품은 미선정이고 seq를 스냅샷
 * seq로 둔다 — 그래서 다시 받은 스냅샷과 이벤트를 작품마다 seq 큰 쪽으로 합치면 순서가 어긋나 와도 옛 값이
 * 새 값을 덮지 않는다(LD-2 · LD-4).
 */

/** 서버가 받는 정렬 키 길이 상한(LD-2) — 넘으면 보내지 않는다. */
export const MAX_SORT_KEY_LENGTH = 60

export interface Position {
  lane: Lane
  /** 미선정이면 null. */
  key: string | null
  seq: number
}

export type Positions = ReadonlyMap<number, Position>

/** 내가 보내고 응답을 기다리는 이동. */
export interface PendingMove {
  lane: Lane
  key: string | null
  sentAt: number
}

export interface LaneEntry {
  item: TierItem
  key: string | null
}

export type Lanes = Record<Lane, LaneEntry[]>

export function positionsFromSnapshot(
  snapshot: TierBoardSnapshot,
): Map<number, Position> {
  const placed = new Map(snapshot.placements.map((p) => [p.itemId, p]))
  const positions = new Map<number, Position>()
  for (const item of snapshot.items) {
    const placement = placed.get(item.id)
    positions.set(
      item.id,
      placement
        ? { lane: placement.tier, key: placement.key, seq: placement.seq }
        : { lane: 'U', key: null, seq: snapshot.seq },
    )
  }
  return positions
}

/**
 * 스냅샷을 지금 배치에 합친다 — epoch가 같으면 작품마다 seq 큰 쪽(같으면 스냅샷), 다르면 스냅샷 그대로다.
 * 스냅샷에 없는 작품(삭제)은 빠진다.
 */
export function mergePositions(
  current: Positions,
  currentEpoch: string,
  snapshot: TierBoardSnapshot,
): Map<number, Position> {
  const next = positionsFromSnapshot(snapshot)
  if (snapshot.epoch !== currentEpoch) return next
  for (const [itemId, position] of next) {
    const known = current.get(itemId)
    if (known !== undefined && known.seq > position.seq) {
      next.set(itemId, known)
    }
  }
  return next
}

/** `move` 이벤트 반영 — 그 작품의 seq보다 클 때만 바꾼다. 바뀌지 않으면 같은 값을 돌려준다. */
export function applyMove(
  positions: Positions,
  event: TierMoveEvent,
): Positions {
  const known = positions.get(event.itemId)
  if (known === undefined || event.seq <= known.seq) return positions
  const next = new Map(positions)
  next.set(event.itemId, {
    lane: event.tier,
    key: event.tier === 'U' ? null : event.key,
    seq: event.seq,
  })
  return next
}

/**
 * 이 이벤트가 내가 보낸 이동인가 — 같은 줄이고, 키가 보낸 키로 시작한다(동점이면 서버가 꼬리를 붙인다).
 */
export function isOwnMove(pending: PendingMove, event: TierMoveEvent): boolean {
  if (pending.lane !== event.tier) return false
  if (event.tier === 'U') return true
  return (
    event.key !== null &&
    pending.key !== null &&
    event.key.startsWith(pending.key)
  )
}

/** 정렬 키 비교 — 서버(`COLLATE "C"`)와 같은 문자 코드 순이다. `localeCompare`를 쓰지 않는다. */
export function compareKeys(a: string, b: string): number {
  if (a === b) return 0
  return a < b ? -1 : 1
}

/**
 * 그리는 줄 — 확인한 배치 위에 대기 배치를 덮는다. 줄 안은 정렬 키 순(같으면 작품 ID 순), 미선정은 작품 풀
 * 순서에서 보관 작품을 뺀다(LD-5).
 */
export function buildLanes(
  items: readonly TierItem[],
  positions: Positions,
  pending: ReadonlyMap<number, PendingMove>,
): Lanes {
  const lanes: Lanes = { S: [], A: [], B: [], C: [], D: [], U: [] }
  for (const item of items) {
    const at = pending.get(item.id) ?? positions.get(item.id)
    if (at === undefined || at.lane === 'U') {
      if (!item.archived) lanes.U.push({ item, key: null })
      continue
    }
    lanes[at.lane].push({ item, key: at.key })
  }
  for (const tier of TIERS) {
    lanes[tier].sort(
      (a, b) => compareKeys(a.key ?? '', b.key ?? '') || a.item.id - b.item.id,
    )
  }
  return lanes
}

/** 작품이 지금 놓인 줄과 그 줄 안 자리. */
export function locate(
  lanes: Lanes,
  itemId: number,
): { lane: Lane; index: number } | null {
  for (const lane of Object.keys(lanes) as Lane[]) {
    const index = lanes[lane].findIndex((entry) => entry.item.id === itemId)
    if (index >= 0) return { lane, index }
  }
  return null
}

/**
 * 드래그 중의 모습 — 끄는 작품을 지금 놓일 자리로 옮긴다. 미선정은 순서를 바꿀 수 없어 풀 순서 자리에 둔다.
 */
export function moveEntry(
  lanes: Lanes,
  itemId: number,
  toLane: Lane,
  toIndex: number,
  poolOrder: ReadonlyMap<number, number>,
): Lanes {
  const from = locate(lanes, itemId)
  if (from === null) return lanes
  const entry = lanes[from.lane][from.index]
  if (entry === undefined) return lanes
  const next: Lanes = { ...lanes }
  next[from.lane] = lanes[from.lane].filter((e) => e.item.id !== itemId)
  const target = [...next[toLane]]
  if (toLane === 'U') {
    const order = poolOrder.get(itemId) ?? Number.MAX_SAFE_INTEGER
    const at = target.findIndex(
      (e) => (poolOrder.get(e.item.id) ?? Number.MAX_SAFE_INTEGER) > order,
    )
    target.splice(at < 0 ? target.length : at, 0, {
      item: entry.item,
      key: null,
    })
  } else {
    const at = Math.max(0, Math.min(toIndex, target.length))
    target.splice(at, 0, entry)
  }
  next[toLane] = target
  return next
}

/** 두 키 사이의 새 키. 만들 수 없거나(같은 키 둘 등) 60자를 넘으면 null이다. */
export function keyBetween(
  before: string | null,
  after: string | null,
): string | null {
  try {
    const key = generateKeyBetween(before, after)
    return key.length > MAX_SORT_KEY_LENGTH ? null : key
  } catch {
    return null
  }
}

/**
 * 놓인 작품의 키 — `entries`는 놓은 뒤 그려진 줄(놓은 작품 포함)이고, 그 작품의 앞뒤 키 사이로 만든다.
 */
export function keyForDrop(
  entries: readonly LaneEntry[],
  itemId: number,
): string | null {
  const index = entries.findIndex((entry) => entry.item.id === itemId)
  if (index < 0) return null
  return keyBetween(
    entries[index - 1]?.key ?? null,
    entries[index + 1]?.key ?? null,
  )
}
