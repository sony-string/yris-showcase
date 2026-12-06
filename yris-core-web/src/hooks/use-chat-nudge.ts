import { useEffect, useMemo, useState } from 'react'
import { useRouter } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import {
  nudgePrompt,
  nudgeTemplates,
  type NudgePrompt,
  type NudgeTemplates,
} from '@/components/chat/nudge-question'
import { useSiteFooterVisible } from '@/hooks/use-site-footer-visible'
import { track, type ChatNudgeBlock } from '@/lib/analytics'
import { scrollProgress, watchReadingScroll } from '@/lib/guide-scroll'
import { readStored, STORAGE_KEYS, writeStored } from '@/lib/storage'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { GuideBlock } from '@/schemas/guide'

/** 틀이 있는 블록이 없는 회차는 이 진행률에서 띄운다 — FDH-28 SD-1과 같은 식(맨 위 0 · 끝 1)이다. */
export const NUDGE_SCROLL_PROGRESS = 0.5

/** 강조가 떠 있는 시간 — 지나면 접고 다시 띄우지 않는다. */
export const NUDGE_VISIBLE_MS = 8000

/** 화면에 그려진 틀 있는 블록과 그 위쪽 끝(화면 기준 px) — 문서 순서다. */
export interface NudgeBlockPosition {
  type: ChatNudgeBlock
  top: number
}

/**
 * 뜨는 때의 순수 판정 — 띄우면 어느 블록에서 띄우는지(`null` = 회차 공통 질문), 아직이면 `null`이다.
 *
 * 틀 있는 블록이 그려져 있으면 화면 세로 가운데 선에 닿은(위쪽 끝이 가운데 선을 넘은) 블록 중 가장 위의
 * 것에서 띄운다 — 내려 읽을 때 먼저 가운데 선에 걸린 쪽이다. 그 전에는 진행률이 0.5를 넘어도 띄우지 않는다.
 * 틀 있는 블록이 없으면 진행률 0.5에서 띄운다.
 */
export function nudgeTrigger({
  blocks,
  viewportHeight,
  progress,
}: {
  blocks: readonly NudgeBlockPosition[]
  viewportHeight: number
  progress: number
}): { blockType: ChatNudgeBlock | null } | null {
  if (blocks.length === 0) {
    return progress >= NUDGE_SCROLL_PROGRESS ? { blockType: null } : null
  }
  const center = viewportHeight / 2
  const reached = blocks.filter((block) => block.top <= center)
  if (reached.length === 0) return null
  const first = reached.reduce((upper, block) =>
    block.top < upper.top ? block : upper,
  )
  return { blockType: first.type }
}

/**
 * 챗봇 첫 강조 (SPEC-FDH-306) — 가이드를 처음 읽는 사람에게 입력바를 한 번 강조하고 질문 하나를 건넨다.
 *
 * 대상은 이 브라우저에서 강조를 본 적도 패널을 연 적도 없는 사람이다(로그인 여부 무관 — `yris.chatNudge`가
 * 없음). 가이드가 준비되지 않은 회차(블록 0개)에서는 띄우지 않는다. 사용자가 내려 읽은 스크롤만 센다
 * (`watchReadingScroll` — FDH-28 SD-1과 같은 규칙). 패널이 열려 있거나 푸터가 보여 입력바가 숨은 동안에도
 * 띄우지 않는다.
 *
 * 뜨는 순간 기록을 남긴다 — 새로고침하거나 다른 회차로 가도 다시 뜨지 않는다. 8초가 지나거나 닫기를 누르거나
 * 패널이 열리면 접는다.
 *
 * @param pageKey 회차가 바뀌면 바뀌는 값 — 기록이 없으면 새 회차에서 다시 본다
 */
export function useChatNudge({
  animeId,
  pageKey,
  blocks,
}: {
  animeId: number
  pageKey: string
  blocks: readonly GuideBlock[]
}): { prompt: NudgePrompt | null; dismiss: () => void } {
  const { t } = useTranslation()
  const router = useRouter()
  const isFooterVisible = useSiteFooterVisible()
  const templates = useMemo(() => nudgeTemplates(blocks), [blocks])
  const [shown, setShown] = useState<{
    blockType: ChatNudgeBlock | null
  } | null>(null)
  const isReady = blocks.length > 0

  useEffect(() => {
    if (!isReady || isFooterVisible || isNudgeDone()) return
    const stop = watchReadingScroll(
      () => router.state.location.search,
      () => {
        if (useChatPanelStore.getState().openAnimeId === animeId) return
        const trigger = nudgeTrigger({
          blocks: nudgeBlockPositions(templates),
          viewportHeight: window.innerHeight,
          progress: scrollProgress(),
        })
        if (trigger === null) return
        stop()
        // 지켜보는 사이 패널을 열었다 닫았으면 이미 남아 있다.
        if (isNudgeDone()) return
        writeStored(STORAGE_KEYS.chatNudge, 'done')
        setShown({ blockType: trigger.blockType })
        track('chat_nudge_show', {
          chat_type: 'guide',
          anime_id: animeId,
          block_type: trigger.blockType ?? undefined,
        })
      },
    )
    return stop
  }, [animeId, pageKey, isReady, isFooterVisible, templates, router])

  // 패널이 열리면(질문 칩이든 입력바든) 접는다 — 닫은 뒤에도 다시 띄우지 않는다.
  useEffect(
    () =>
      useChatPanelStore.subscribe((state) => {
        if (state.openAnimeId === animeId) setShown(null)
      }),
    [animeId],
  )

  // 회차를 떠나면 접는다 — 돌아와도 기록이 남아 있어 다시 띄우지 않는다.
  useEffect(() => () => setShown(null), [pageKey])

  useEffect(() => {
    if (shown === null) return
    const timer = window.setTimeout(() => setShown(null), NUDGE_VISIBLE_MS)
    return () => window.clearTimeout(timer)
  }, [shown])

  return {
    prompt: shown === null ? null : nudgePrompt(shown.blockType, templates, t),
    dismiss: () => setShown(null),
  }
}

function isNudgeDone(): boolean {
  return readStored(STORAGE_KEYS.chatNudge) !== null
}

const NUDGE_SECTIONS = 'section#character-graph, section#world-memo'

/** 지금 그려진 블록 중 틀이 있는 것 — 블록 노출 설정으로 응답에 없거나 렌더러가 없는 블록은 빠진다. */
function nudgeBlockPositions(templates: NudgeTemplates): NudgeBlockPosition[] {
  return [...document.querySelectorAll<HTMLElement>(NUDGE_SECTIONS)].flatMap(
    (section) => {
      const type = section.id as ChatNudgeBlock
      return templates[type] === undefined
        ? []
        : [{ type, top: section.getBoundingClientRect().top }]
    },
  )
}
