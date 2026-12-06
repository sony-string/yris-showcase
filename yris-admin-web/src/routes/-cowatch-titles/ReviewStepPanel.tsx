import { useId } from 'react'
import { Link } from '@tanstack/react-router'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { StepLink } from './StepLink'
import {
  STEP_MARKS,
  attachedProviders,
  isMovie,
  isPlayableOnAny,
  publishConfirmDescription,
  reviewCards,
  reviewItems,
  titleName,
} from './display'
import type { ReviewItem, StepNumber } from './display'
import { COWATCH_MESSAGES } from './messages'
import { BUTTON, Banner, Pill, StepActions, StepCard } from './ui'
import type { PillTone } from './ui'
import type { TitleWrites } from './use-title-writes'

/** 「③으로 돌아가기」 — 동그라미 숫자의 읽기(일·이·삼·사)에 맞춘 조사. */
const BACK_LABELS: Record<StepNumber, string> = {
  1: `${STEP_MARKS[1]}로 돌아가기`,
  2: `${STEP_MARKS[2]}로 돌아가기`,
  3: `${STEP_MARKS[3]}으로 돌아가기`,
  4: `${STEP_MARKS[4]}로 돌아가기`,
}

/**
 * 볼 것 줄의 알약. 시안은 참고 줄(미연결 — 회색 「참고」)만 그렸다. 고를 수 없는 회차·빈
 * 러닝타임은 「빠짐」, 마지막 수집 실패는 「실패」로 둔다.
 */
const ITEM_PILLS: Record<string, { tone: PillTone; label: string }> = {
  'no-link': { tone: 'orange', label: '빠짐' },
  gone: { tone: 'orange', label: '사라짐' },
  runtime: { tone: 'orange', label: '빠짐' },
  anime: { tone: 'gray', label: '참고' },
  'last-error': { tone: 'red', label: '실패' },
}

/** 줄 아래 설명 — 시안 230.4 원문은 참고 줄 것만 있다. */
const ITEM_DETAILS: Record<string, string> = {
  anime:
    '공개·같이보기 조회에는 필요 없다. 이으면 조회에 우리 작품·회차 ID가 함께 나간다',
}

/** 시안 publish-option 원문. */
const PUBLISH_DETAIL =
  '조건 없이 공개할 수 있다. 링크 없는 회차는 같이보기에서 고를 수 없다. 새 회차는 ①「TMDB 다시 받기」·②「넷플릭스 다시 수집」·「TVING 다시 수집」·「쿠팡플레이 다시 수집」으로 더한다'

interface ReviewStepPanelProps {
  title: CowatchTitle
  writes: TitleWrites
}

/**
 * ④ 검토·공개·삭제(US-5.2~5.4, 시안 230.4 「검토하고 저장」). 공개에 조건이 없다(SD-10) — 「볼 것」은
 * 안내일 뿐 켜기를 막지 않는다.
 *
 * 시안은 공개 체크를 바닥 「저장하고 목록으로」에서 한꺼번에 저장하지만, 공개 API는 켜기·끄기를
 * 따로 받고 확인창을 거친다(web §3.5 ④). 그래서 체크를 누르는 순간 확인창을 띄워 보내고, 바닥
 * 「목록으로」는 아무것도 저장하지 않는다.
 */
export function ReviewStepPanel({ title, writes }: ReviewStepPanelProps) {
  const confirm = useConfirm()
  const publishTitleId = useId()
  const publishDetailId = useId()
  const cards = reviewCards(title)
  const items = reviewItems(title)
  const total = title.episodes.length
  const feedback =
    writes.feedback?.kind === 'publication' ||
    writes.feedback?.kind === 'delete'
      ? writes.feedback
      : null

  async function handlePublish(published: boolean) {
    const confirmed = await confirm(
      published
        ? {
            title: '같이보기에 공개할까요?',
            description: publishConfirmDescription(
              title.episodes,
              attachedProviders(title),
            ),
          }
        : {
            title: '공개를 끌까요?',
            description: '같이보기 조회와 방 만들기 목록에서 바로 빠진다',
          },
    )
    if (confirmed) writes.publication.mutate(published)
  }

  async function handleDelete() {
    const confirmed = await confirm({
      title: '이 같이보기 작품을 지울까요?',
      description:
        '회차·링크·러닝타임·연결·포스터·붙은 넷플릭스 작품이 함께 지워진다. 변경 이력은 남는다',
      destructive: true,
    })
    if (confirmed) writes.deleteTitle.mutate(titleName(title))
  }

  return (
    <>
      <StepCard
        title="④ 검토하고 저장"
        description={`저장하면 같이보기가 이 작품의 회차 링크와 러닝타임을 쓴다. 빠진 것을 확인하고 공개를 정한다. 기준 회차는 ${total}화다`}
      >
        <div className="flex flex-col gap-3 pt-1">
          <SummaryCards title={title} cards={cards} />
          <ReviewList title={title} items={items} />

          <div className="bg-muted/50 flex items-center gap-2.5 rounded-[10px] px-4 py-[14px]">
            <span className="relative flex h-4 w-4 shrink-0">
              <input
                type="checkbox"
                checked={title.published}
                disabled={writes.isWriting}
                aria-labelledby={publishTitleId}
                aria-describedby={publishDetailId}
                aria-busy={writes.publication.isPending || undefined}
                onChange={(event) => void handlePublish(event.target.checked)}
                className="peer border-border bg-surface checked:border-accent checked:bg-accent h-4 w-4 cursor-pointer appearance-none rounded-[4px] border disabled:cursor-not-allowed disabled:opacity-50"
              />
              <span
                aria-hidden
                className="text-on-accent pointer-events-none absolute inset-0 hidden items-center justify-center text-[10px] leading-none font-bold peer-checked:flex"
              >
                ✓
              </span>
            </span>
            <div className="flex flex-col gap-0.5">
              <p
                id={publishTitleId}
                className="text-primary text-[11px] font-bold"
              >
                같이보기 지원 작품으로 공개한다
              </p>
              <p id={publishDetailId} className="text-secondary text-[10px]">
                {PUBLISH_DETAIL}
              </p>
            </div>
          </div>

          {feedback !== null && (
            <Banner
              tone={feedback.tone === 'error' ? 'error' : 'info'}
              role={feedback.tone === 'error' ? 'alert' : 'status'}
              title={feedback.text}
            />
          )}
        </div>
      </StepCard>
      <StepActions
        note={title.published ? COWATCH_MESSAGES.deleteBlocked : undefined}
      >
        <button
          type="button"
          aria-busy={writes.deleteTitle.isPending || undefined}
          disabled={title.published || writes.isWriting}
          onClick={() => void handleDelete()}
          className={BUTTON.outline}
        >
          작품 지우기
        </button>
        <StepLink title={title} step={3} label="이전" />
        <Link to="/cowatch/titles" search={{ page: 1 }} className={BUTTON.dark}>
          목록으로
        </Link>
      </StepActions>
    </>
  )
}

/** 요약 카드 셋(시안 summary-row) — 링크·러닝타임의 분모는 회차 수다(직접 추가한 회차 포함, SD-37). */
function SummaryCards({
  title,
  cards,
}: {
  title: CowatchTitle
  cards: ReturnType<typeof reviewCards>
}) {
  const episodes = title.episodes
  const total = episodes.length
  // 붙은 OTT 어느 쪽에도 볼 수 있는 링크가 없는 회차(§3.3 ④와 같은 기준).
  const providers = attachedProviders(title)
  const unlinked = episodes.filter(
    (episode) => !isPlayableOnAny(episode, providers),
  ).length
  const runtimeFilled = episodes.filter(
    (episode) => episode.runtimeSec !== null,
  ).length
  const connected = episodes.filter(
    (episode) => episode.episodeId !== null,
  ).length

  return (
    <dl className="grid grid-cols-1 gap-3 md:grid-cols-3">
      <SummaryCard
        term={
          providers.some((provider) => provider !== 'NETFLIX')
            ? 'OTT 회차 링크'
            : '넷플릭스 회차 링크'
        }
        value={cards.links}
        pill={
          unlinked === 0
            ? { tone: 'green', label: '이상 없음' }
            : { tone: 'orange', label: `빈 ${unlinked}화` }
        }
        note={`기준 회차 ${total}화`}
      />
      <SummaryCard
        term="러닝타임"
        value={`${runtimeFilled} / ${total}`}
        pill={{
          tone: runtimeFilled === total ? 'green' : 'orange',
          label: cards.runtime,
        }}
        note={`TMDB 분 + 2분 · 손으로 고친 값 ${cards.manualRuntime}`}
      />
      {isMovie(title) ? (
        <SummaryCard
          term="우리 회차 연결"
          value="—"
          pill={{ tone: 'gray', label: cards.connection }}
          note={COWATCH_MESSAGES.movieNoAnimeLink}
        />
      ) : (
        <SummaryCard
          term="우리 회차 연결"
          value={title.anime === null ? '—' : cards.connection}
          pill={
            title.anime === null
              ? { tone: 'gray', label: '미연결' }
              : connected === total
                ? { tone: 'green', label: '이상 없음' }
                : { tone: 'gray', label: `빈 ${total - connected}화` }
          }
          note={
            title.anime === null
              ? '공개·조회 조건 아님 · 조회에 우리 ID만 빠진다'
              : '공개·조회 조건 아님 · 조회에 우리 작품·회차 ID가 함께 나간다'
          }
        />
      )}
    </dl>
  )
}

function SummaryCard({
  term,
  value,
  pill,
  note,
}: {
  term: string
  value: string
  pill: { tone: PillTone; label: string }
  note: string
}) {
  return (
    <div className="border-border flex flex-col gap-1.5 rounded-[12px] border px-[18px] py-4">
      <dt className="text-secondary text-[11px] font-bold">{term}</dt>
      <dd className="flex items-center gap-2">
        <span className="text-primary text-[22px] leading-[33px] font-bold">
          {value}
        </span>
        <Pill tone={pill.tone}>{pill.label}</Pill>
      </dd>
      <dd className="text-secondary/70 text-[10px]">{note}</dd>
    </div>
  )
}

/** 「저장 전에 볼 것 N건」 — 줄마다 고칠 단계로 가는 작은 버튼을 단다. */
function ReviewList({
  title,
  items,
}: {
  title: CowatchTitle
  items: ReviewItem[]
}) {
  return (
    <div className="border-border overflow-hidden rounded-[12px] border">
      <p className="bg-muted/50 text-primary px-4 py-3 text-[12px] font-bold">
        {`저장 전에 볼 것 ${items.length}건`}
      </p>
      {items.length === 0 ? (
        <p className="border-border text-secondary border-t px-4 py-[13px] text-[11px]">
          {COWATCH_MESSAGES.noReviewItems}
        </p>
      ) : (
        <ul aria-label="볼 것">
          {items.map((item) => {
            const pill =
              ITEM_PILLS[item.key] ??
              (item.key.startsWith('ott-error')
                ? ITEM_PILLS['last-error']
                : ITEM_PILLS.anime)
            const detail = ITEM_DETAILS[item.key]
            return (
              <li
                key={item.key}
                className="border-border flex items-center gap-3 border-t px-4 py-[13px]"
              >
                <Pill tone={pill.tone}>{pill.label}</Pill>
                <div className="flex min-w-0 flex-col gap-0.5">
                  <p className="text-primary text-[11px] font-bold">
                    {item.text}
                  </p>
                  {detail !== undefined && (
                    <p className="text-secondary text-[10px]">{detail}</p>
                  )}
                </div>
                <Link
                  to="/cowatch/titles/$cowatchTitleId"
                  params={{ cowatchTitleId: String(title.cowatchTitleId) }}
                  search={
                    item.ott === undefined
                      ? { step: item.step }
                      : { step: item.step, ott: item.ott }
                  }
                  className={`${BUTTON.small} ml-auto shrink-0`}
                >
                  {BACK_LABELS[item.step]}
                </Link>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
