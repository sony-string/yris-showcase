import { useSyncExternalStore } from 'react'
import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { BookIcon } from '@/components/chat/ChatIcons'
import { evidenceChipBlocks } from '@/components/chat/chat-rules'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import { i18n } from '@/lib/i18n'
import type { ChatEpisodeRef, ChatEvidenceItem } from '@/schemas/chat'

/**
 * 근거 칩을 링크로 그린다 — 가이드 밖(랜딩 데모)에는 스크롤할 블록이 없어, 칩이 그 작품 · 그 회차 가이드의
 * 블록(`#<blockType>`)으로 간다. 없으면 이 페이지의 블록으로 스크롤한다.
 */
export interface EvidenceLink {
  animeId: number
  onClick?: () => void
}

/**
 * 근거 칩 줄 (Figma `FDH12/EvidenceChip` 2461:54660 · SD-10) — 지금 보는 회차의 층 1 근거만 칩이
 * 되고, 가이드에서 다른 회차로 가면 이미 그린 답변의 칩도 그 회차 기준으로 다시 가려진다.
 * 칩이 될 항목이 없으면 줄 자체를 그리지 않는다. 이름을 모르는 블록은 라벨을 만들 수 없어 뺀다.
 */
export function ChatEvidenceChips({
  items,
  current,
  link,
}: {
  items: readonly ChatEvidenceItem[]
  current: ChatEpisodeRef
  link?: EvidenceLink
}) {
  const { t } = useTranslation()
  // 칩 글만 표시 번호다 — 가리기와 링크는 시즌 안 번호(`current`) 그대로다.
  const toDisplay = useDisplayEpisode()
  const shownEpisode = toDisplay(current).episode
  const blocks = evidenceChipBlocks(items, current).filter((blockType) =>
    i18n.exists(`guide.block.${blockType}`),
  )
  if (blocks.length === 0) return null
  return (
    <div className="flex w-full flex-wrap items-center gap-1.5">
      <span className="text-secondary text-sm leading-5 font-medium">
        {t('chat.evidence.label')}
      </span>
      {blocks.map((blockType) =>
        link === undefined ? (
          <EvidenceChip
            key={blockType}
            blockType={blockType}
            episode={shownEpisode}
          />
        ) : (
          <Link
            key={blockType}
            to="/anime/$animeId/guide/$season/$episode"
            params={{ animeId: link.animeId, ...current }}
            hash={blockType}
            onClick={link.onClick}
            className={`${CHIP_CLASS} hover:bg-overlay-hover`}
          >
            <EvidenceChipLabel blockType={blockType} episode={shownEpisode} />
          </Link>
        ),
      )}
    </div>
  )
}

const CHIP_CLASS =
  'border-border bg-surface text-primary flex items-center gap-1.5 rounded-full border py-1 pr-2.5 pl-2 text-sm leading-5 font-medium whitespace-nowrap'

function EvidenceChipLabel({
  blockType,
  episode,
}: {
  blockType: string
  episode: number
}) {
  const { t } = useTranslation()
  return (
    <>
      <BookIcon className="size-3 shrink-0" />
      {t('chat.evidence.chip', {
        block: t(`guide.block.${blockType}`),
        episode,
      })}
    </>
  )
}

const subscribeToNothing = () => () => {}

/**
 * 칩 하나 — 누르면 가이드의 `#<blockType>` 블록으로 스크롤하고 2초 동안 강조한다.
 *
 * 가이드 셸과의 계약은 블록 앵커(`id={block.type}`)뿐이다(SPEC §3.4). 지금 페이지에 그 앵커가
 * 없으면 칩을 비활성으로 둔다. 앵커 유무는 렌더가 끝난 문서에서 읽어야 한다 —
 * `useSyncExternalStore`가 커밋 뒤 한 번 더 읽어, 회차 이동과 같은 렌더에서 옛 문서를 본 값을 바로잡는다.
 */
function EvidenceChip({
  blockType,
  episode,
}: {
  blockType: string
  episode: number
}) {
  const hasAnchor = useSyncExternalStore(
    subscribeToNothing,
    () => document.getElementById(blockType) !== null,
  )

  function handleClick() {
    const target = document.getElementById(blockType)
    if (target === null) return
    target.scrollIntoView({ behavior: 'smooth', block: 'start' })
    // 강조는 대상 요소에 Web Animations로 건다 — `blocks/` 코드를 고치지 않는다.
    target.animate(
      [
        { outline: '2px solid var(--color-accent)', outlineOffset: '4px' },
        { outline: '2px solid transparent', outlineOffset: '4px' },
      ],
      { duration: 2000, easing: 'ease-out' },
    )
  }

  return (
    <button
      type="button"
      onClick={handleClick}
      disabled={!hasAnchor}
      className={`${CHIP_CLASS} enabled:hover:bg-overlay-hover disabled:opacity-40`}
    >
      <EvidenceChipLabel blockType={blockType} episode={episode} />
    </button>
  )
}
