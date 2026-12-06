import { Link } from '@tanstack/react-router'
import { Badge, Button } from '@astryxdesign/core'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { NicknameReviewRow } from '@/schemas/nickname-reviews'
import { codeText, nicknameWithCode } from '../-members/messages'
import {
  NICKNAME_REVIEW_COLUMNS,
  NICKNAME_REVIEW_MESSAGES,
  VIA_LABELS,
  confirmLabel,
  maxScoreTooltip,
  scoreReadingSuffix,
  thresholdTooltip,
} from './messages'
import {
  REVIEW_QUESTIONS,
  TIER_CLASSES,
  maxScoreQuestion,
  scoreText,
  scoreTier,
} from './score'

interface NicknameReviewTableProps {
  rows: NicknameReviewRow[]
  /** 확인 요청이 나가 있는 행 — 그 행 버튼만 돌고, 나머지 버튼은 끝날 때까지 쉰다. */
  pendingUid: string | null
  onConfirm: (row: NicknameReviewRow) => void
}

/**
 * 닉네임 검토 표 — 닉네임 · 점수 넷 · 판정 시각 · 상태 · 「문제없음 확인」.
 *
 * 행은 서버가 준 순서 그대로 그린다(최고 점수 내림차순 → 판정 시각 내림차순). 상세로 가는 길은
 * 닉네임 글자 하나다 — 행 전체를 누르는 자리로 만들지 않는다. 상세 GET 한 번이 열람 기록 한 행이라
 * (회원 화면 SD-5) 버튼을 누르려다 상세로 새는 넓은 자리를 두지 않는다.
 */
export function NicknameReviewTable({
  rows,
  pendingUid,
  onConfirm,
}: NicknameReviewTableProps) {
  const [
    nicknameHead,
    inappropriateHead,
    politicalHead,
    impersonationHead,
    maxHead,
    judgedAtHead,
    statusHead,
    actionHead,
  ] = NICKNAME_REVIEW_COLUMNS
  return (
    <table
      aria-label={NICKNAME_REVIEW_MESSAGES.tableLabel}
      className="w-full table-fixed text-left"
    >
      <thead className="border-border bg-muted/40 text-secondary border-b text-[10px] font-bold">
        <tr>
          <th scope="col" className="px-5 py-2.5">
            {nicknameHead}
          </th>
          <th scope="col" className="w-[68px] px-2 py-2.5 text-right">
            {inappropriateHead}
          </th>
          <th scope="col" className="w-[68px] px-2 py-2.5 text-right">
            {politicalHead}
          </th>
          <th scope="col" className="w-[68px] px-2 py-2.5 text-right">
            {impersonationHead}
          </th>
          {/* 정렬 기준 칸 — 화살표는 눈으로만 보고, 읽어 주는 쪽은 `aria-sort`가 맡는다. */}
          <th
            scope="col"
            aria-sort="descending"
            className="text-primary w-[92px] px-3 py-2.5 text-right"
          >
            {maxHead}
            <span aria-hidden="true" className="ml-1">
              {NICKNAME_REVIEW_MESSAGES.sortMark}
            </span>
          </th>
          <th scope="col" className="w-[128px] px-3 py-2.5">
            {judgedAtHead}
          </th>
          <th scope="col" className="w-[224px] px-3 py-2.5">
            {statusHead}
          </th>
          <th scope="col" className="w-[132px] px-5 py-2.5">
            <span className="sr-only">{actionHead}</span>
          </th>
        </tr>
      </thead>
      <tbody className="text-primary text-[11px]">
        {rows.map((row) => (
          <tr
            key={row.uid}
            className="border-border border-t align-top first:border-t-0"
          >
            <td className="px-5 py-[9px]">
              <Link
                to="/members/$uid"
                params={{ uid: row.uid }}
                className="text-[12px] font-bold break-all hover:underline hover:underline-offset-4"
              >
                {row.nickname}{' '}
                <span className="text-secondary/70 font-medium">
                  {codeText(row.nicknameCode)}
                </span>
              </Link>
              {row.judgedNickname !== row.nickname && (
                <p className="text-secondary mt-0.5 text-[10px] break-all">
                  {NICKNAME_REVIEW_MESSAGES.judgedAs}
                  {row.judgedNickname}
                </p>
              )}
            </td>
            {/* 질문 칸은 그 행의 같은 질문 기준값 대비로 칠한다(LD-4). */}
            {REVIEW_QUESTIONS.map((question) => (
              <ScoreCell
                key={question}
                score={row[question]}
                threshold={row.thresholds[question]}
                tooltip={thresholdTooltip(row.thresholds[question])}
              />
            ))}
            <MaxScoreCell row={row} />
            <td className="px-3 py-[9px] whitespace-nowrap tabular-nums">
              {formatTimestamp(row.judgedAt)}
            </td>
            <td className="px-3 py-[7px]">
              <StatusCell row={row} />
            </td>
            <td className="px-5 py-[6px] text-right">
              {row.status === 'UNREVIEWED' && (
                <Button
                  variant="secondary"
                  size="sm"
                  // 보이는 글자는 「문제없음 확인」이고, 읽어 주는 이름에는 어느 행인지를 붙인다.
                  label={confirmLabel(
                    nicknameWithCode(row.nickname, row.nicknameCode),
                  )}
                  isLoading={pendingUid === row.uid}
                  isDisabled={pendingUid !== null && pendingUid !== row.uid}
                  onClick={() => onConfirm(row)}
                >
                  {NICKNAME_REVIEW_MESSAGES.confirm}
                </Button>
              )}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

/**
 * 최고 점수 칸 — 최고 점수를 낸 질문의 기준값으로 칠한다. 그 질문을 찾지 못하면(계약 위반) 칠하지 않고
 * 툴팁도 없다.
 */
function MaxScoreCell({ row }: { row: NicknameReviewRow }) {
  const question = maxScoreQuestion(row)
  const threshold = question === null ? null : row.thresholds[question]
  return (
    <ScoreCell
      score={row.maxScore}
      threshold={threshold}
      tooltip={
        question === null || threshold === null
          ? null
          : maxScoreTooltip(question, threshold)
      }
      isEmphasized
    />
  )
}

/**
 * 점수 한 칸 — 소수 둘째 자리, 단계 색. 최고 점수 칸은 한 단계 크게 그린다. 판정 당시 기준값은 마우스를
 * 올리면 툴팁(`title`)으로, 읽어 주는 쪽은 점수 뒤에 이어 읽힌다(「0.18 높음, 판정 당시 기준값 0.20」).
 */
function ScoreCell({
  score,
  threshold,
  tooltip,
  isEmphasized = false,
}: {
  score: number
  /** 칠할 기준값. `null`이면 칠하지 않는다. */
  threshold: number | null
  tooltip: string | null
  isEmphasized?: boolean
}) {
  const tier = threshold === null ? 'low' : scoreTier(score, threshold)
  const suffix = scoreReadingSuffix(tier, tooltip)
  return (
    <td className={`${isEmphasized ? 'px-3' : 'px-2'} py-[7px] text-right`}>
      <span
        data-tier={tier}
        title={tooltip ?? undefined}
        className={`inline-flex items-center rounded-[6px] px-1.5 py-[3px] leading-none tabular-nums ${
          isEmphasized ? 'text-[13px]' : 'text-[11px]'
        } ${TIER_CLASSES[tier]}`}
      >
        {scoreText(score)}
        {suffix !== '' && <span className="sr-only">{suffix}</span>}
      </span>
    </td>
  )
}

/** 상태 칸 — 미확인 / 확인됨. 확인됨이면 둘째 줄에 누가 · 언제 · 어떻게. */
function StatusCell({ row }: { row: NicknameReviewRow }) {
  if (row.status === 'UNREVIEWED') {
    return (
      <Badge variant="neutral" label={NICKNAME_REVIEW_MESSAGES.unreviewed} />
    )
  }
  // 확인됨인데 칸이 비어 오면 빈 칸만 건너뛴다 — 행을 버리지 않는다.
  const detail = [
    row.reviewedBy,
    row.reviewedAt === null ? null : formatTimestamp(row.reviewedAt),
    row.reviewedVia === null ? null : VIA_LABELS[row.reviewedVia],
  ].filter((part): part is string => part !== null)
  return (
    <div className="flex flex-col items-start gap-1">
      <Badge variant="success" label={NICKNAME_REVIEW_MESSAGES.reviewed} />
      {detail.length > 0 && (
        // 낱말 안에서 끊지 않는다(「닉네임 변경」이 「닉네/임 변경」으로 갈리지 않게) — 넘칠 때만 끊는다.
        <p className="text-secondary text-[10px] wrap-anywhere break-keep">
          {detail.join(' · ')}
        </p>
      )}
    </div>
  )
}
