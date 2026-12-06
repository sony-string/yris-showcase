import { useTranslation } from 'react-i18next'
import { browser } from 'wxt/browser'
import { BookIcon } from '@/components/chatbot/ChatIcons'
import { evidenceChipBlocks } from '@/components/chatbot/chat-rules'
import { useDisplayEpisode } from '@/lib/chatbot/display-episode'
import { env } from '@/lib/env'
import { i18n } from '@/lib/i18n'
import type { ChatEpisodeRef, ChatEvidenceItem } from '@/schemas/chatbot'

/**
 * 근거 칩 줄 (Figma `FDH12/EvidenceChip` 2461:54660 · SD-10) — 지금 보는 회차의 층 1 근거만 칩이
 * 되고, 방이 다른 회차로 가면 이미 그린 답변의 칩도 그 회차 기준으로 다시 가려진다.
 * 칩이 될 항목이 없으면 줄 자체를 그리지 않는다. 이름을 모르는 블록은 라벨을 만들 수 없어 뺀다.
 */
export function ChatEvidenceChips({
  animeId,
  items,
  current,
}: {
  animeId: number
  items: readonly ChatEvidenceItem[]
  current: ChatEpisodeRef
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  const blocks = evidenceChipBlocks(items, current).filter((blockType) =>
    i18n.exists(`chatbot.guide.block.${blockType}`),
  )
  if (blocks.length === 0) return null
  return (
    <div className="flex w-full flex-wrap items-center gap-1.5">
      <span className="text-secondary text-sm leading-5 font-medium">
        {t('chatbot.evidence.label')}
      </span>
      {blocks.map((blockType) => (
        <EvidenceChip
          key={blockType}
          blockType={blockType}
          guideUrl={`${env.webBaseUrl}/anime/${animeId}/guide/${current.season}/${current.episode}`}
          episode={toDisplay(current).episode}
        />
      ))}
    </div>
  )
}

/**
 * 칩 하나 — 누르면 지금 보는 회차의 웹 가이드를 새 탭으로 연다(SPEC-ext-chatbot-tab §2 「근거 칩」 ·
 * PRD-ext-chatbot SD-4). 패널에는 가이드 본문이 없어 웹처럼 블록으로 스크롤하지 못한다. 그래서 웹의
 * "이 페이지에 그 블록이 없으면 비활성" 규칙도 없다 — 칩은 항상 누를 수 있다.
 */
function EvidenceChip({
  blockType,
  guideUrl,
  episode,
}: {
  blockType: string
  guideUrl: string
  /** 라벨의 회차 — 표시 번호다(FDH-371). 주소는 `guideUrl`의 시즌 안 번호. */
  episode: number
}) {
  const { t } = useTranslation()

  function handleClick() {
    // 패널의 다른 웹 이동과 같은 방식이다(`lib/handoff/web-lobby.ts`) — 패널과 넷플릭스 탭은 그대로 둔다.
    void Promise.resolve(browser.tabs.create({ url: guideUrl })).catch(() => {})
  }

  return (
    <button
      type="button"
      onClick={handleClick}
      className="border-border bg-surface text-primary enabled:hover:bg-overlay-hover flex items-center gap-1.5 rounded-full border py-1 pr-2.5 pl-2 text-sm leading-5 font-medium whitespace-nowrap disabled:opacity-40"
    >
      <BookIcon className="size-3 shrink-0" />
      {t('chatbot.evidence.chip', {
        block: t(`chatbot.guide.block.${blockType}`),
        episode,
      })}
    </button>
  )
}
