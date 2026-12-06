import { Component, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import {
  BLOCK_RENDERERS,
  type BlockRenderer,
  type BlockType,
} from '@/blocks/registry'
import { useLanguage } from '@/hooks/use-language'
import { i18n } from '@/lib/i18n'
import { reportBlockAnomaly } from '@/lib/observability'
import type { GuideBlock } from '@/schemas/guide'

/**
 * 블록 컨테이너 (FDH-118) — 응답 `blocks[]`를 순서 그대로 순회하며 레지스트리를 조회한다.
 *
 * 실패 방향은 전부 "과소 렌더"다(LD-4 · SD-5와 같은 방향):
 * - miss(미지 타입) → 스킵 + `unknown-type` 이벤트 — 무음 아님.
 * - `view` 파싱 실패 → 그 블록만 숨김 + `schema-mismatch` 이벤트 — 데이터 이상은 블록 단위
 *   격리이고, 전송 실패만 페이지 단위다(NFR-3).
 * - 렌더 크래시 → 블록 단위 ErrorBoundary가 같은 수준으로 격리한다.
 *
 * 응답에 없는 블록의 자리표시자는 만들지 않는다 — "원래 없는 블록"과 구분 불가가 계약이다(SD-5).
 * 앵커 `id={block.type}`가 셸 목차와의 유일한 계약이다.
 */
export function BlockContainer({
  blocks,
  episodeBadge,
}: {
  blocks: GuideBlock[]
  /** 카드 헤더 우측의 회차 기준 배지 문구(Figma GuideBlockHeader) — 라우트가 만든다. */
  episodeBadge?: string
}) {
  const { t } = useTranslation()
  return (
    <section
      aria-label={t('guide.blocks.regionLabel')}
      className="flex flex-col gap-6"
    >
      {blocks.map((block, index) => {
        // 같은 타입 2회 = 서버 계약 위반(SK 유일이라 불가한 형상 — SPEC §8 방어). 뒤 항목도
        // 그대로 렌더하되 앵커 id가 중복되므로 조기 신호만 남긴다.
        if (blocks.findIndex((other) => other.type === block.type) !== index) {
          reportBlockAnomaly(block.type, 'duplicate-type')
        }
        return (
          <BlockSlot
            key={`${block.type}-${index}`}
            block={block}
            episodeBadge={episodeBadge}
          />
        )
      })}
    </section>
  )
}

function BlockSlot({
  block,
  episodeBadge,
}: {
  block: GuideBlock
  episodeBadge?: string
}) {
  const { t } = useTranslation()
  const language = useLanguage()
  const entry: BlockRenderer | undefined =
    BLOCK_RENDERERS[block.type as BlockType]
  if (!entry) {
    reportBlockAnomaly(block.type, 'unknown-type')
    return null
  }

  const view = entry.schema.safeParse(block.view)
  if (!view.success) {
    reportBlockAnomaly(block.type, 'schema-mismatch')
    return null
  }

  // 필러 오버레이는 같은 블록 스키마를 view로 재사용한다(domain.md §2 · ai-pipeline §6.14).
  // FE는 필러 여부를 판정하지 않는다 — non-null이면 그린다(FR-8).
  let fillerView: unknown = null
  if (block.fillerOverlay !== null && block.fillerOverlay !== undefined) {
    const overlay = z
      .object({ view: entry.schema })
      .safeParse(block.fillerOverlay)
    if (overlay.success) {
      fillerView = overlay.data.view
    } else {
      // 오버레이만 깨졌으면 본편은 살린다 — 격리 단위는 언제나 "덜 보여주기"다.
      reportBlockAnomaly(block.type, 'schema-mismatch')
    }
  }

  const Renderer = entry.component
  const label = i18n.exists(`guide.block.${block.type}`)
    ? t(`guide.block.${block.type}`)
    : null

  // 카드 크롬·헤더는 Figma `GuideBlockHeader`(608:80) 정합 — coral rule 28×3 · 영문 오버라인
  // (블록 타입에서 파생 — 시안 표기와 일치) · 제목 24 Bold · 우측 회차 배지.
  // en에서는 제목이 오버라인과 같은 말이라 오버라인을 그리지 않는다 — 제목이 없는 타입만 예외다.
  const showOverline = language !== 'en' || label === null
  return (
    <BlockErrorBoundary type={block.type}>
      <section
        id={block.type}
        aria-label={label ?? block.type}
        className="bg-surface flex scroll-mt-24 flex-col gap-6 rounded-2xl p-6 shadow-[0_2px_8px_0_var(--color-shadow)] sm:p-8"
      >
        <div className="flex items-start gap-4">
          <div className="flex min-w-0 flex-1 flex-col gap-1.5">
            <span
              aria-hidden
              className="bg-brand-coral h-[3px] w-7 rounded-[2px]"
            />
            {showOverline ? (
              <p className="text-brand-coral text-[13px] font-medium tracking-[1.5px] uppercase">
                {block.type.replace(/-/g, ' ')}
              </p>
            ) : null}
            {label ? (
              <h2 className="text-primary font-heading text-[28px] leading-tight font-bold">
                {label}
              </h2>
            ) : null}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            {fillerView !== null ? (
              <span className="border-border text-accent rounded-full border px-3 py-1 text-[13px]">
                {t('guide.filler.badge')}
              </span>
            ) : null}
            {episodeBadge !== undefined ? (
              <span className="bg-body text-secondary rounded-full px-2.5 py-1 text-[13px] font-medium">
                {episodeBadge}
              </span>
            ) : null}
          </div>
        </div>
        <Renderer
          view={view.data}
          fillerOverlay={block.fillerOverlay ?? null}
        />
        {fillerView !== null ? (
          <details className="border-border rounded-md border p-3">
            <summary className="text-secondary cursor-pointer text-[15px]">
              {t('guide.filler.overlayLabel')}
            </summary>
            <div className="mt-3">
              <Renderer view={fillerView} fillerOverlay={null} />
            </div>
          </details>
        ) : null}
      </section>
    </BlockErrorBoundary>
  )
}

/** 파싱은 통과했는데 렌더가 던진 경우 — 케이스 4와 같은 격리 수준(그 블록만 숨김 + 이벤트). */
class BlockErrorBoundary extends Component<
  { type: string; children: ReactNode },
  { failed: boolean }
> {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  componentDidCatch() {
    reportBlockAnomaly(this.props.type, 'schema-mismatch')
  }

  render() {
    return this.state.failed ? null : this.props.children
  }
}
