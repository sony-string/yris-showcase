import { useEffect, useRef, useState } from 'react'
import type { MouseEvent } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { useTranslation } from 'react-i18next'
import { i18n } from '@/lib/i18n'
import type { GuideBlock } from '@/schemas/guide'
import { BlockTocButton } from './BlockTocButton'

/**
 * 블록 목차 — 응답 `blocks`의 type 목록을 앵커로 만든다(순서는 응답 그대로 — 셸은 재정렬하지
 * 않는다). 셸↔레지스트리 계약은 앵커 id 규칙 하나다: 블록 래퍼의 `id={block.type}`.
 *
 * 블록 카드와 같은 모양의 카드다. 한 줄에 블록 하나씩 번호와 이름을 싣는다.
 *
 * 본문 위에 선다. 넓은 화면(`xl`)에서 라우트가 허락하면(`isButtonAllowed` — 챗봇 패널이 닫혀 있을 때)
 * 스크롤을 따라오는 목차 버튼으로 접히고, 누르면 같은 줄들이 버튼 아래에 펼쳐진다(SPEC-FDH-401 §8 ·
 * `BlockTocButton`). 그 밖에는 카드째 본문 위에 서고 따라오지 않는다.
 *
 * 활성 줄은 **지금 화면 위쪽에 걸친 블록**이다 — 스크롤을 따라 바뀐다. 「위쪽」은 블록의
 * `scroll-mt-24`(96px) 아래부터 화면 높이 40% 지점까지의 띠이고, 그 띠에 걸친 블록 가운데 맨 위
 * 것을 고른다. 띠가 비면(Hero를 보는 중 · 블록 사이) 직전 줄을 그대로 둔다. 문서 맨 아래까지 내리면
 * 띠까지 못 올라오는 짧은 마지막 블록도 활성이다.
 *
 * 줄을 누르면 그 블록으로 짧게 미끄러져 이동한다. 브라우저의 부드러운 스크롤은 이동 시간을 정할 수
 * 없고 긴 문서에서 1.3초를 넘겨(실측) 직접 움직인다. 이동하는 동안에는 누른 줄을 활성으로
 * 고정한다 — 지나가는 블록마다 강조가 옮겨 다니지 않고, 문서 끝이라 띠까지 못 올라오는 블록도
 * 누른 줄이 활성으로 남는다. 미지 타입은 목차에서도 조용히 건너뛴다.
 */

/** 활성 블록을 고르는 띠 — 위 96px는 블록의 `scroll-mt-24`와 같은 값이다. */
const SPY_BAND = '-96px 0px -60% 0px'

/** 줄을 눌렀을 때 블록까지 이동하는 시간(ms) — 거리와 무관하게 같다. */
const CLICK_SCROLL_MS = 400

/** 도착한 뒤 마지막 교차 알림이 지나갈 때까지 고정을 더 쥐고 있는 시간(ms). */
const CLICK_HOLD_TAIL_MS = 100

/** 이 폭부터 목차가 버튼으로 접힌다(순위 열이 서는 폭과 같다). */
const TOC_BUTTON_QUERY = '(min-width: 1280px)'

export function BlockToc({
  blocks,
  isButtonAllowed,
}: {
  blocks: GuideBlock[]
  isButtonAllowed: boolean
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [activeType, setActiveType] = useState<string | null>(null)
  const isReducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)')
  const isWide = useMediaQuery(TOC_BUTTON_QUERY)
  const isHeldByClick = useRef(false)

  useEffect(() => {
    const inBand = new Set<string>()
    const observer = new IntersectionObserver(
      (records) => {
        for (const record of records) {
          if (record.isIntersecting) inBand.add(record.target.id)
          else inBand.delete(record.target.id)
        }
        if (isHeldByClick.current) return
        const top = blocks.find((block) => inBand.has(block.type))
        if (top) setActiveType(top.type)
      },
      { rootMargin: SPY_BAND },
    )
    for (const block of blocks) {
      const element = document.getElementById(block.type)
      if (element) observer.observe(element)
    }
    return () => observer.disconnect()
  }, [blocks])

  useEffect(() => {
    const lastType = blocks.findLast((block) =>
      i18n.exists(`guide.block.${block.type}`),
    )?.type
    if (lastType === undefined) return
    const handleScroll = () => {
      const root = document.documentElement
      if (isHeldByClick.current || root.scrollHeight <= window.innerHeight)
        return
      if (window.innerHeight + window.scrollY >= root.scrollHeight - 2)
        setActiveType(lastType)
    }
    window.addEventListener('scroll', handleScroll, { passive: true })
    return () => window.removeEventListener('scroll', handleScroll)
  }, [blocks])

  const entries = blocks.filter((block) =>
    i18n.exists(`guide.block.${block.type}`),
  )
  if (entries.length === 0) return null

  // `<Link>`를 쓰지 않는다 — 경로가 같은 링크 전부에 `aria-current="page"`를 붙여 활성 줄 표시를 덮는다.
  function handleEntryClick(event: MouseEvent, type: string) {
    // 새 탭 · 새 창으로 여는 클릭은 브라우저에 맡긴다.
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
    const target = document.getElementById(type)
    if (!target) return
    event.preventDefault()
    // 주소의 해시만 바꾼다 — 스크롤은 아래에서 직접 움직인다.
    void navigate({
      to: '.',
      hash: type,
      hashScrollIntoView: false,
      resetScroll: false,
    })
    setActiveType(type)
    isHeldByClick.current = true

    const startY = window.scrollY
    let startedAt: number | null = null
    const duration = isReducedMotion ? 0 : CLICK_SCROLL_MS
    const step = (now: number) => {
      startedAt ??= now
      const progress =
        duration === 0 ? 1 : Math.min(1, (now - startedAt) / duration)
      // 이동하는 동안 이미지가 늦게 자리를 잡아 블록이 밀릴 수 있어 도착점을 프레임마다 다시 잰다.
      const endY =
        window.scrollY +
        target.getBoundingClientRect().top -
        parseFloat(getComputedStyle(target).scrollMarginTop)
      window.scrollTo(0, startY + (endY - startY) * (1 - (1 - progress) ** 3))
      if (progress < 1) requestAnimationFrame(step)
      else
        window.setTimeout(() => {
          isHeldByClick.current = false
        }, CLICK_HOLD_TAIL_MS)
    }
    requestAnimationFrame(step)
  }

  if (isButtonAllowed && isWide) {
    return (
      <BlockTocButton
        entries={entries}
        activeType={activeType ?? entries[0].type}
        onEntryClick={handleEntryClick}
      />
    )
  }

  return (
    <nav
      aria-label={t('guide.toc.regionLabel')}
      className="bg-surface flex flex-col gap-1.5 rounded-2xl px-6 pt-5 pb-3 shadow-[0_2px_8px_0_var(--color-shadow)]"
    >
      {/* 블록 헤더의 영문 오버라인과 같은 표기다 — 이름은 `aria-label`이 진다. */}
      <p
        aria-hidden
        className="text-brand-coral text-[13px] font-medium tracking-[1.5px] uppercase"
      >
        Contents
      </p>
      <ol>
        {entries.map((block, index) => {
          const isActive = block.type === activeType
          return (
            <li
              key={block.type}
              className="border-border border-b last:border-b-0"
            >
              <a
                href={`#${block.type}`}
                aria-current={isActive || undefined}
                onClick={(event) => handleEntryClick(event, block.type)}
                className={`hover:bg-overlay-hover grid grid-cols-[1.75rem_minmax(0,1fr)] items-baseline gap-x-2 rounded-lg px-1.5 py-2.5 text-[15px] ${
                  isActive ? 'bg-muted' : ''
                }`}
              >
                <span
                  aria-hidden
                  className="text-secondary text-[13px] font-medium tabular-nums"
                >
                  {String(index + 1).padStart(2, '0')}
                </span>
                <span className="text-primary font-bold">
                  {t(`guide.block.${block.type}`)}
                </span>
              </a>
            </li>
          )
        })}
      </ol>
    </nav>
  )
}
