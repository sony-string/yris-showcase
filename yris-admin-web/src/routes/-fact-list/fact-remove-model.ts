import { describeBlockType } from '@/components/review/block-types'
import type { Fact, FactPage, FactRemovalUnit } from '@/schemas/fact-list'
import type { FactCommandRange } from './fact-command-overlap'

/**
 * 지우기의 순수 모델 — 단위별 막힘 사유, 필수 블록 비움 경고, 전투 번호 안내, 겹침 범위.
 */

export const REMOVAL_UNITS: readonly FactRemovalUnit[] = [
  'item',
  'fact',
  'subject',
]

const REMATCH_REASON = '다시 맞붙은 교전 키라 대상 전체를 지울 수 없습니다'
const SAME_KEY_REASON =
  '같은 대상 키 사실이 이 회차에 둘 이상이라 항목만 지울 수 없습니다'

export interface RemovalTarget {
  fact: Fact
  /** 항목 줄에서 열었으면 그 항목, 카드 머리에서 열었으면 null. */
  item: { path: string; title: string } | null
  /** 그 항목 배열의 이름표 — 하한 안내 문장에 쓴다. */
  arrayLabel: string | null
}

/** 단위마다 막힌 사유 — 막히지 않았으면 null. */
export function unitBlockers({
  fact,
  item,
  arrayLabel,
}: RemovalTarget): Record<FactRemovalUnit, string | null> {
  if (!fact.removable.subject) {
    return {
      item: REMATCH_REASON,
      fact: REMATCH_REASON,
      subject: REMATCH_REASON,
    }
  }
  const itemBlocker = (() => {
    if (item === null) return '항목 줄의 지우기에서 고릅니다'
    if (!fact.removable.item) return SAME_KEY_REASON
    if (fact.nonRemovableItemPaths.includes(item.path)) {
      return `이 항목을 지우면 ${arrayLabel ?? '항목 배열'}가 비어 사실이 껍데기가 됩니다 — 「이 회차 사실 전체」나 「이 대상 전체」로 지우세요`
    }
    return null
  })()
  return {
    item: itemBlocker,
    fact: fact.removable.fact
      ? null
      : '같은 대상 키 사실이 이 회차에 둘 이상이라 회차 사실만 지울 수 없습니다 — 「이 대상 전체」로 지우세요',
    subject: null,
  }
}

export function unitDescription(unit: FactRemovalUnit, episode: number) {
  if (unit === 'item') return '그 회차 사실에서 이 항목 하나만 뺍니다'
  if (unit === 'fact') {
    return `${episode}화의 이 대상 사실을 뺍니다. 뒤 회차 카드는 남은 사실로 다시 접히고, 첫 등장 사실이면 카드가 다음 사실 회차부터 시작합니다`
  }
  return '모든 회차에서 이 대상의 카드를 지웁니다(블록 뷰 카드 삭제와 같음)'
}

export const UNIT_LABELS: Record<FactRemovalUnit, string> = {
  item: '이 항목만',
  fact: '이 회차 사실 전체',
  subject: '이 대상 전체',
}

/** 이미 회차 사실·대상 전체 삭제가 대기 중인 사실 — 남는 수에서 이미 빠져 있다. */
function isPendingRemoval(fact: Fact) {
  return fact.pendingCommands.some(
    (command) => command.action === 'remove' && command.scope !== 'item',
  )
}

/**
 * 필수 블록 비움 경고 — 회차 사실·대상 전체 단위에서만. 남는 수 = 활성 − 삭제 대기 − 이 요청이
 * 지우는 사실 중 아직 삭제 대기가 아닌 수(대상 전체는 회차별로 합산). 0이면 경고한다(막지 않는다).
 */
export function requiredBlockWarnings(
  unit: FactRemovalUnit,
  block: string,
  facts: readonly Fact[],
  requiredBlockFacts: FactPage['requiredBlockFacts'],
): string[] {
  if (unit === 'item') return []
  const removedByEpisode = new Map<number, number>()
  for (const fact of facts) {
    if (isPendingRemoval(fact)) continue
    removedByEpisode.set(
      fact.episode,
      (removedByEpisode.get(fact.episode) ?? 0) + 1,
    )
  }
  const episodes = [...new Set(facts.map((fact) => fact.episode))].sort(
    (a, b) => a - b,
  )
  return episodes.flatMap((episode) => {
    const counts = requiredBlockFacts[`${episode}:${block}`]
    if (!counts) return []
    const remaining =
      counts.active -
      counts.pendingRemoval -
      (removedByEpisode.get(episode) ?? 0)
    return remaining <= 0
      ? [
          `이 삭제로 ${episode}화 ${describeBlockType(block)}의 원천 사실이 하나도 남지 않습니다 — 그 회차 가이드에서 이 블록이 비게 됩니다(막지는 않습니다)`,
        ]
      : []
  })
}

/** 전투 기록의 항목·회차 사실 삭제는 뒤 교전 번호를 당길 수 있다. */
export function battleRenumberNotice(block: string, unit: FactRemovalUnit) {
  return block === 'battle-record' && unit !== 'subject'
    ? '이 전투의 뒤 교전 번호가 당겨질 수 있습니다 — 블록 뷰의 교전 카드 번호가 바뀝니다'
    : null
}

/** 겹침을 볼 범위 — 대상 전체는 회차 없이 본다. */
export function removalRange(
  unit: FactRemovalUnit,
  fact: Fact,
  itemPath: string | null,
): FactCommandRange {
  return {
    scope: unit,
    action: 'remove',
    episode: unit === 'subject' ? null : fact.episode,
    foldKey: fact.foldKey,
    path: unit === 'item' ? (itemPath ?? '') : '',
  }
}
