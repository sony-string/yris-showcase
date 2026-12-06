import { Component, type ReactNode } from 'react'
import { BLOCK_RENDERERS } from '@/blocks/registry'
import type { BlockType } from '@/schemas/publish'
import { blockLabel } from '@/lib/block-labels'
import { PUBLISH_MESSAGES } from './messages'

interface BlockPreviewProps {
  blockType: BlockType
  payload: Record<string, unknown>
}

/**
 * 게시본 미리보기 — **사용자 웹이 쓰는 그 렌더러로** 그린다.
 *
 * 렌더러·스키마는 `yris-core-web/src/blocks/`에서 이식한 것이고 이 화면은 레지스트리를
 * 조회해 그대로 호출한다. 대조의 목적이 「지금 나가는 본문과 내보낼 본문이 사용자에게 어떻게
 * 달라 보이는가」라, 어드민이 봐야 하는 것은 사용자가 볼 화면 그 자체다.
 *
 * **카드 크롬은 여기서 그리지 않는다** — 사용자 웹은 `BlockContainer`가 흰 카드·헤더를
 * 지고 렌더러는 본문만 그린다. 대조 모달에서는 좌우 pane이 그 카드 자리라, 머리글만 여기서
 * 얹고 본문은 렌더러에 맡긴다.
 *
 * ⚠ **사용자 웹과 갈리는 지점이 둘 있다.** ① 필러 오버레이를 그리지 않는다 — 대조가 보는
 * 것은 게시 대상 payload 하나이고, 오버레이는 서빙 시점에 합쳐지는 별개 축이다.
 * ② 파싱이 실패해도 **숨기지 않는다** — 사용자 웹은 과소 렌더가 안전하지만(스포일러 방지),
 * 어드민은 「무엇이 어긋났는지」를 봐야 하므로 사유와 원문을 대신 보여 준다.
 */
export function BlockPreview({ blockType, payload }: BlockPreviewProps) {
  const entry = BLOCK_RENDERERS[blockType]
  if (!entry) return <PreviewFallback reason="unknown-type" payload={payload} />

  /*
   * ⚠ **게시본 payload는 봉투다** — `{ view, fillerOverlay? }`. 렌더러가 먹는 것은 알맹이인
   * `view`이므로 여기서 벗긴다.
   *
   * 사용자 웹에는 이 줄이 없다. 거기서는 core-api가 **서빙 시점에 이미 벗겨서** 알맹이만
   * 내려주기 때문이다(`GuideViewRepository.toBlock` — `payload.get("view")`, 없으면 예외).
   * 어드민은 `v_view_versions.payload`, 곧 DynamoDB에 올라갈 바이트를 그대로 받으므로 그
   * 벗기기를 이쪽이 대신 진다. 렌더러만 이식하고 이 줄을 빠뜨리면 봉투째로 파싱해 전 블록이
   * 「계약과 어긋남」으로 떨어진다.
   *
   * `view`가 없으면 `safeParse`가 실패해 아래 폴백이 받는다 — 그것이 곧 「올라가면 안 되는
   * payload」라는 신호라 따로 가르지 않는다.
   */
  const envelope = payload as { view?: unknown }
  const view = entry.schema.safeParse(envelope.view)
  if (!view.success) {
    return <PreviewFallback reason="schema-mismatch" payload={payload} />
  }

  const Renderer = entry.component

  return (
    <article className="flex flex-col gap-5">
      {/* 사용자 웹 `BlockContainer`의 머리글 — coral rule 28×3 · 영문 오버라인 · 제목. */}
      <header className="flex flex-col gap-1.5">
        <span
          aria-hidden
          className="bg-brand-coral h-[3px] w-7 rounded-[2px]"
        />
        <p className="text-brand-coral text-xs font-medium tracking-[1.5px] uppercase">
          {blockType.replace(/-/g, ' ')}
        </p>
        <h4 className="text-primary font-heading text-2xl font-bold">
          {blockLabel(blockType)}
        </h4>
      </header>

      <PreviewErrorBoundary payload={payload}>
        <Renderer view={view.data} fillerOverlay={null} />
      </PreviewErrorBoundary>
    </article>
  )
}

/**
 * 그릴 수 없는 판 — 사유를 적고 **원문을 그대로 보여 준다**.
 *
 * 사용자 웹은 이 상황에서 블록을 숨기지만(과소 렌더가 안전한 방향), 어드민이 이 모달을 여는
 * 이유가 「무엇이 나가는가」를 확인하는 것이라 숨기면 목적이 사라진다. 미리보기를 못 그린
 * 이유와 payload 원문을 같이 내어 판단은 사람이 하게 둔다.
 */
function PreviewFallback({
  reason,
  payload,
}: {
  reason: 'unknown-type' | 'schema-mismatch'
  payload: Record<string, unknown>
}) {
  return (
    <div className="flex flex-col gap-3">
      <p
        role="status"
        className="bg-brand-coral-tint border-brand-coral-soft text-brand-coral rounded-[10px] border px-3 py-2.5 text-[12.5px] font-bold"
      >
        {reason === 'unknown-type'
          ? PUBLISH_MESSAGES.previewUnknownType
          : PUBLISH_MESSAGES.previewSchemaMismatch}
      </p>
      <pre className="text-secondary max-h-[320px] overflow-auto text-[12px] leading-[1.6] whitespace-pre-wrap">
        {JSON.stringify(payload, null, 2)}
      </pre>
    </div>
  )
}

/** 파싱은 통과했는데 렌더가 던진 경우 — 같은 자리에서 사유와 원문으로 떨어진다. */
class PreviewErrorBoundary extends Component<
  { payload: Record<string, unknown>; children: ReactNode },
  { failed: boolean }
> {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  render() {
    if (!this.state.failed) return this.props.children
    return (
      <PreviewFallback reason="schema-mismatch" payload={this.props.payload} />
    )
  }
}
