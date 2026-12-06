import type { FactPendingCommand } from '@/schemas/fact-list'

/**
 * 원천 사실 명령(또는 새 요청)이 덮는 범위 — 같은 대상 안에서만 비교한다.
 *
 * 범위는 셋이다: 항목(`item` — 경로 `""`는 사실 자체 필드), 회차 사실(`fact`), 대상 전체
 * (`subject` — 회차 없음). 동작은 고치기(`correct`)와 삭제(`remove`).
 */
export interface FactCommandRange {
  scope: string
  action: string
  /** 대상 전체는 null. */
  episode: number | null
  foldKey: string
  /** 항목 경로 — 회차 사실·대상 전체에서는 쓰지 않는다. */
  path: string
}

/** `child`가 삭제 경로 `parent`의 하위인가. 루트(`""`)는 어떤 삭제 경로의 하위도 아니다. */
function isUnder(child: string, parent: string) {
  return parent !== '' && child.startsWith(`${parent}.`)
}

/**
 * 두 범위가 겹치는가 — 서버가 새 명령을 적재하며 대기 명령을 거둘 때 쓰는 규칙과 같다.
 *
 * 어느 쪽이든 대상 전체면 겹친다. 회차나 저장 키가 다르면 안 겹친다. 같은 회차 사실에서 한쪽이
 * 회차 사실이면 겹친다. 둘 다 항목이면 고치기끼리는 같은 원소일 때만, 삭제가 끼면 같은 원소이거나
 * 삭제 경로의 하위일 때 겹친다. 대기 행에 지문이 없어 원소는 경로로 가른다 — 그사이 원소가
 * 바뀐 낡은 명령만 서버와 갈릴 수 있고, 저장 뒤 응답의 `replaced`가 정답이다.
 */
export function rangesOverlap(a: FactCommandRange, b: FactCommandRange) {
  if (a.scope === 'subject' || b.scope === 'subject') return true
  if (a.foldKey !== b.foldKey || a.episode !== b.episode) return false
  if (a.scope === 'fact' || b.scope === 'fact') return true
  if (a.action !== 'remove' && b.action !== 'remove') return a.path === b.path
  if (a.path === b.path) return true
  if (a.action === 'remove' && isUnder(b.path, a.path)) return true
  return b.action === 'remove' && isUnder(a.path, b.path)
}

/** 사실에 실려 온 대기 명령의 범위. 대상 전체 명령은 회차 없이 본다. */
export function commandRangeOf(
  command: FactPendingCommand,
  fact: { episode: number; foldKey: string },
): FactCommandRange {
  return {
    scope: command.scope,
    action: command.action,
    episode: command.scope === 'subject' ? null : fact.episode,
    foldKey: fact.foldKey,
    path: command.factPath ?? '',
  }
}

export interface FactCommandEntry {
  command: FactPendingCommand
  fact: { episode: number; foldKey: string }
}

/**
 * 요청 범위들과 겹치는 대기 명령 — 명령 번호로 한 번씩, 적재 순(시각, 번호)으로.
 *
 * 저장하면 서버가 이 명령들을 거두고 새 명령으로 대신한다. 대상 전체 단위는 그 대상의 모든
 * 사실에 걸린 명령을 넘겨받는다.
 */
export function overlappingCommands(
  entries: readonly FactCommandEntry[],
  requests: readonly FactCommandRange[],
): FactPendingCommand[] {
  const matched = new Map<string, FactPendingCommand>()
  for (const { command, fact } of entries) {
    if (matched.has(command.commandId)) continue
    const range = commandRangeOf(command, fact)
    if (requests.some((request) => rangesOverlap(request, range))) {
      matched.set(command.commandId, command)
    }
  }
  return [...matched.values()].sort(
    (a, b) =>
      a.createdAt.localeCompare(b.createdAt) ||
      a.commandId.localeCompare(b.commandId),
  )
}
