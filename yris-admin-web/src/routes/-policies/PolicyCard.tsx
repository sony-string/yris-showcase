import { Link } from '@tanstack/react-router'
import type { PolicyListItem, PolicyListVersion } from '@/schemas/policies'
import { formatPolicyDate, formatPolicyDateTime } from './format'
import {
  POLICY_MESSAGES,
  POLICY_TABLE_COLUMNS,
  activeSummary,
  continueDraftLabel,
  policyName,
  savedCell,
} from './messages'
import { StatusPill } from './StatusPill'
import { BUTTON } from './ui'

interface PolicyCardProps {
  policy: PolicyListItem
  /** 방금 시행한 버전 — 그 행을 연한 초록으로 짚는다(시안 289.3B). */
  highlightVersion?: number
  /** 이 정책의 쓰기가 진행 중이면 「새 버전」을 잠근다. */
  isWriting: boolean
  onCreate: () => void
}

/**
 * 정책 카드 — 머리(이름·시행 중 요약·버튼)·버전 표·꼬리 안내(시안 289.1A·3B).
 *
 * 행은 서버가 준 순서 그대로 그린다. 같은 번호가 작성 중·시행 중 두 행으로 와도(잔해) 둘 다
 * 그린다 — 키가 번호와 상태라 겹치지 않는다(SPEC §2 목록).
 */
export function PolicyCard({
  policy,
  highlightVersion,
  isWriting,
  onCreate,
}: PolicyCardProps) {
  const name = policyName(policy.slug)
  const active = policy.versions.find((row) => row.status === 'ACTIVE')
  const draft = policy.versions.find((row) => row.status === 'DRAFT')

  return (
    <section
      aria-label={name}
      className="border-border bg-surface overflow-hidden rounded-[14px] border"
    >
      <div className="flex flex-wrap items-start justify-between gap-4 px-5 pt-5 pb-4">
        <div className="flex min-w-0 flex-col gap-1.5">
          <h2 className="text-primary text-[17px] font-bold">{name}</h2>
          <p className="text-primary flex items-center gap-2 text-[12px]">
            {active === undefined ? (
              <span className="text-secondary">{POLICY_MESSAGES.noActive}</span>
            ) : (
              <>
                <span
                  aria-hidden="true"
                  className="bg-green-vivid size-1.5 rounded-full"
                />
                {activeSummary(
                  active.version,
                  active.publishedAt === null
                    ? POLICY_MESSAGES.empty
                    : formatPolicyDate(active.publishedAt),
                )}
              </>
            )}
          </p>
        </div>
        {draft === undefined ? (
          <button
            type="button"
            className={BUTTON.dark}
            disabled={isWriting}
            onClick={onCreate}
          >
            {POLICY_MESSAGES.newVersion}
          </button>
        ) : (
          <Link
            to="/policies/$slug/$version"
            params={{ slug: policy.slug, version: String(draft.version) }}
            className={BUTTON.dark}
          >
            {continueDraftLabel(draft.version)}
          </Link>
        )}
      </div>

      {policy.versions.length === 0 ? (
        <p className="border-border text-secondary border-t px-5 py-10 text-center text-[12px]">
          {POLICY_MESSAGES.noVersions}
        </p>
      ) : (
        <VersionTable
          slug={policy.slug}
          rows={policy.versions}
          highlightVersion={highlightVersion}
        />
      )}

      <p className="border-border bg-muted/40 text-secondary/80 border-t px-5 py-3 text-[10px]">
        {POLICY_MESSAGES.cardFooter}
      </p>
    </section>
  )
}

function Empty() {
  return <span className="text-secondary/50">{POLICY_MESSAGES.empty}</span>
}

function VersionTable({
  slug,
  rows,
  highlightVersion,
}: {
  slug: PolicyListItem['slug']
  rows: PolicyListVersion[]
  highlightVersion?: number
}) {
  const [
    versionHead,
    statusHead,
    publishedAtHead,
    publishedByHead,
    savedHead,
    openHead,
  ] = POLICY_TABLE_COLUMNS
  return (
    <table className="w-full table-fixed text-left">
      <thead className="border-border bg-muted/40 text-secondary border-t text-[10px] font-bold">
        <tr>
          <th scope="col" className="w-[13%] px-5 py-2.5">
            {versionHead}
          </th>
          <th scope="col" className="w-[13%] px-3 py-2.5">
            {statusHead}
          </th>
          <th scope="col" className="w-[20%] px-3 py-2.5">
            {publishedAtHead}
          </th>
          <th scope="col" className="w-[15%] px-3 py-2.5">
            {publishedByHead}
          </th>
          <th scope="col" className="px-3 py-2.5">
            {savedHead}
          </th>
          <th scope="col" className="w-[90px] px-5 py-2.5">
            <span className="sr-only">{openHead}</span>
          </th>
        </tr>
      </thead>
      <tbody className="text-primary text-[11px]">
        {rows.map((row) => (
          <tr
            key={`${row.version}-${row.status}`}
            className={`border-border border-t ${
              row.version === highlightVersion && row.status !== 'DRAFT'
                ? 'bg-green-subtle/40'
                : ''
            }`}
          >
            <td className="px-5 py-3.5 text-[12px] font-bold">{`v${row.version}`}</td>
            <td className="px-3 py-3.5">
              <StatusPill status={row.status} />
            </td>
            <td className="px-3 py-3.5">
              {row.publishedAt === null ? (
                <Empty />
              ) : (
                formatPolicyDateTime(row.publishedAt)
              )}
            </td>
            <td className="px-3 py-3.5">{row.publishedBy ?? <Empty />}</td>
            <td className="px-3 py-3.5">
              {row.lastSavedBy === null || row.lastSavedAt === null ? (
                <Empty />
              ) : (
                savedCell(row.lastSavedBy, row.lastSavedAt)
              )}
            </td>
            <td className="px-5 py-3.5 text-right">
              <Link
                to="/policies/$slug/$version"
                params={{ slug, version: String(row.version) }}
                className={BUTTON.small}
              >
                {POLICY_MESSAGES.open}
              </Link>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
