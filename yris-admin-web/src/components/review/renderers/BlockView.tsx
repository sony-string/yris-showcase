import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import type { CardTarget } from '@/schemas/review'
import { factSubjectsOf } from '../fact-link'
import type { PickMode } from '../use-pick-mode'
import { CharacterGraphView } from './CharacterGraphView'
import { dashPatternOf } from './force-graph'
import { MaskedText } from './MaskedText'
import type { PreviewCard, PreviewField, PreviewModel } from './model'

/**
 * 블록 본문 조형 — 사용자 화면과 같은 문법으로 세운다.
 *
 * 머리(코랄 머리선 · 스몰캡 영문 라벨 · 큰 한글 제목 · 회차 칩)와 카드(회색 라운드 · 다크 번호
 * 원 · 볼드 제목 · 본문)는 열 종류가 공유하고, 배치만 블록마다 갈린다. 값 교정 지목 모드에서는
 * 고칠 수 있는 카드 전부가 빨간 점선으로 서고 상자 전체가 클릭 자리가 된다.
 *
 * 안내 문장은 머리 아래 **작은 회색 캡션**이다 — 본문 앞을 큰 문단으로 가로막는 리드는 줄거리를
 * 싣는 회차별 요약 하나뿐이다.
 */

interface BlockViewProps {
  model: PreviewModel
  /** 카드 지목 행(상세가 준 행 + 화면 보강) — 자리(`viewPath`)로 카드와 짝짓는다. */
  targetsByPath: Map<string, CardTarget>
  pickMode: PickMode
  /** 사실 보기 덮개가 가는 사실 목록의 작품·블록 — 사실 보기 모드에서만 쓴다. */
  factLink?: { animeId: string; blockType: string }
  /** 교정 대상 라벨의 앞자리 — 「회차별 요약 · 누락된 좌표」처럼 블록 이름을 붙인다. */
  blockLabel: string
  onCardSelect: (target: CardTarget, cardLabel: string) => void
}

interface PickableProps {
  label: string
  /** 상세가 이 자리를 지목 대상으로 주지 않았거나 고칠 필드가 없으면 평범한 상자로 선다. */
  target: CardTarget | undefined
  pickMode: PickMode
  factLink: BlockViewProps['factLink']
  className: string
  onSelect: (target: CardTarget, label: string) => void
  children: ReactNode
}

/**
 * 지목 오버레이를 얹은 카드 상자.
 *
 * 지목 모드가 아닐 때는 아무 표시도 없는 일반 카드다. 지목 모드에서는 상세가 지목 행을 준
 * 카드가 전부 클릭을 받고(고칠 값이 없는 카드는 어디서 고치는지 안내가 나간다), 그중 고칠 수
 * 있는 카드만 점선으로 선다. 내용 위에 투명한 버튼을 덮어 여백까지 눌러도 선택된다.
 */
function Pickable({
  label,
  target,
  pickMode,
  factLink,
  className,
  onSelect,
  children,
}: PickableProps) {
  const isClickable = pickMode === 'correction' && target !== undefined
  const subjects =
    pickMode === 'facts' && target !== undefined ? factSubjectsOf(target) : []
  // 고칠 필드가 없어도 지울 수 있는 카드(카드 삭제)는 고칠 수 있는 카드로 선다.
  const isEditable =
    isClickable && (target.editableFields.length > 0 || target.removable)

  return (
    <div
      className={`relative ${className} ${
        isEditable
          ? 'outline-brand-coral outline-1 outline-offset-2 outline-dashed'
          : ''
      }`}
    >
      {children}
      {subjects.length > 0 && factLink && (
        // 카드마다 미리 받지 않게 미리 불러오기를 끈다 — 운영 라우터는 손을 올리면 미리 받는다.
        <Link
          to="/anime/$animeId/facts"
          params={{ animeId: factLink.animeId }}
          search={{ block: factLink.blockType, subject: subjects }}
          preload={false}
          aria-label={`${label} — 사실 목록 열기`}
          className="focus-visible:outline-brand-coral absolute inset-0 z-10 rounded-[8px] outline-offset-2 focus-visible:outline-2"
        />
      )}
      {isClickable && (
        <button
          type="button"
          aria-label={`${label} — 값 교정 대상 선택`}
          className="absolute inset-0 z-10 rounded-[8px]"
          onClick={() => onSelect(target, label)}
        />
      )}
    </div>
  )
}

function CardTitle({ card }: { card: PreviewCard }) {
  return (
    <h4 className="text-primary text-[14px] leading-[1.429] font-bold">
      <MaskedText text={card.title ?? ''} />
    </h4>
  )
}

function CardBody({ card }: { card: PreviewCard }) {
  if (!card.body) return null
  return (
    <p className="text-secondary text-[14px] leading-[1.429] whitespace-pre-line">
      <MaskedText text={card.body} />
    </p>
  )
}

/** 한 진영 상자 — 세력 이름 아래에 「역할 · 인원」이 줄로 선다. */
function FieldSides({ field }: { field: PreviewField }) {
  return (
    <div className="grid grid-cols-[repeat(auto-fit,minmax(200px,1fr))] gap-3">
      {(field.sides ?? []).map((side) => (
        <div
          key={side.name}
          className="border-border flex flex-col gap-1.5 rounded-[8px] border p-3"
        >
          <b className="text-primary text-[14px] font-bold">
            <MaskedText text={side.name} />
          </b>
          {side.forces.map((force) => (
            <small
              key={force.role}
              className="grid grid-cols-[40px_minmax(0,1fr)] gap-2 text-[12px]"
            >
              <em className="text-secondary not-italic">{force.role}</em>
              <span className="text-primary break-words">
                <MaskedText text={force.members} />
              </span>
            </small>
          ))}
        </div>
      ))}
    </div>
  )
}

function FieldValue({ field }: { field: PreviewField }) {
  if (field.sides) return <FieldSides field={field} />
  if (field.chips) {
    return (
      <div className="flex flex-wrap gap-1.5">
        {field.chips.map((chip) => (
          <span key={chip} className={CHIP_CLASS}>
            <MaskedText text={chip} />
          </span>
        ))}
      </div>
    )
  }
  return (
    <span className={field.isPending ? 'text-secondary' : 'text-primary'}>
      <MaskedText text={field.value ?? ''} />
    </span>
  )
}

function CardFields({
  card,
  labelWidth = '92px',
}: {
  card: PreviewCard
  labelWidth?: string
}) {
  if (!card.fields || card.fields.length === 0) return null
  return (
    <dl className="grid gap-2.5">
      {card.fields.map((field) => (
        <div
          key={field.label}
          className="grid gap-3"
          style={{ gridTemplateColumns: `${labelWidth} minmax(0,1fr)` }}
        >
          <dt className="text-secondary text-[12px]">{field.label}</dt>
          <dd className="min-w-0 text-[14px] break-words">
            <FieldValue field={field} />
          </dd>
        </div>
      ))}
    </dl>
  )
}

/** 카드 하나만 렌더에 실패했을 때의 자리 — 나머지 카드는 그대로 산다. */
function RawCard({ card }: { card: PreviewCard }) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <p className="text-secondary text-[12px]">
        이 카드는 렌더하지 못해 원본 조각으로 세웁니다
      </p>
      <pre className="text-secondary overflow-x-auto text-[11px]">
        {JSON.stringify(card.raw, null, 2)}
      </pre>
    </div>
  )
}

const CHIP_CLASS =
  'text-secondary bg-muted rounded-full px-3 py-1 text-[12px] whitespace-nowrap'

/** 관계 유형·감정 선 범례 — 그래프가 쓰는 색·선 종류를 그대로 세운다. */
function GraphLegend({ model }: { model: PreviewModel }) {
  if (!model.legend || model.legend.length === 0) return null
  return (
    <div className="border-border text-secondary flex flex-wrap items-center gap-x-5 gap-y-2 border-t pt-4 text-[12px]">
      {model.legend.map((group) => (
        <div key={group.label} className="flex flex-wrap items-center gap-3">
          <b className="font-medium">{group.label}</b>
          {group.entries.map((entry) => (
            <span key={entry.label} className="flex items-center gap-1.5">
              <svg width="20" height="6" aria-hidden="true">
                <path
                  d={
                    entry.line === 'zigzag'
                      ? 'M0 3 L4 1 L8 5 L12 1 L16 5 L20 3'
                      : 'M0 3 L20 3'
                  }
                  fill="none"
                  stroke={entry.color ?? '#94a3b8'}
                  strokeWidth={3}
                  strokeDasharray={dashPatternOf(entry.line ?? 'solid')}
                />
              </svg>
              {entry.label}
            </span>
          ))}
        </div>
      ))}
    </div>
  )
}

/** 보드 열 머리의 색 — 값 정본은 사용자 화면의 증거/추론 보드다. */
const COLUMN_ACCENTS: Record<string, string> = {
  fact: '#2563eb',
  evidence: '#0f9d58',
  inference: '#9333ea',
  suspicion: '#aa2d00',
}

export function BlockView({
  model,
  targetsByPath,
  pickMode,
  factLink,
  blockLabel,
  onCardSelect,
}: BlockViewProps) {
  /** 카드 하나가 지목 상자에 넘길 값 — 라벨은 카드 제목, 교정 대상 이름은 블록 이름을 앞에 붙인다. */
  const pickProps = (card: { viewPath?: string; title?: string }) => ({
    label: card.title || '리드 문장',
    // 자리가 없는 카드(화면 문구로 굳힌 캡션)는 짝을 찾지 않는다 — 빈 문자열은 계약상 본문
    // 최상위라는 유효한 자리라, 결손을 빈 문자열로 접으면 둘이 한 키로 뭉친다.
    target:
      card.viewPath === undefined
        ? undefined
        : targetsByPath.get(card.viewPath),
    pickMode,
    factLink,
    onSelect: (target: CardTarget, label: string) =>
      onCardSelect(target, `${blockLabel} · ${label}`),
  })

  function cardContent(card: PreviewCard, index: number) {
    if (card.raw !== undefined) return <RawCard card={card} />

    if (model.layout === 'beats') {
      return (
        <>
          <span className="bg-accent text-on-accent grid h-6 w-6 place-items-center rounded-full text-[12px]">
            {index + 1}
          </span>
          <div className="flex min-w-0 flex-col gap-0.5">
            <CardTitle card={card} />
            <CardBody card={card} />
          </div>
        </>
      )
    }

    if (model.layout === 'people') {
      return (
        <>
          <span
            className="grid h-12 w-12 place-items-center rounded-full text-[17px] font-bold text-white"
            style={{ background: card.accent ?? '#64748b' }}
          >
            {(card.title ?? '·').slice(0, 1)}
          </span>
          <h4 className="text-primary text-[17px] font-bold">
            <MaskedText text={card.title ?? ''} />
          </h4>
          {card.chip && (
            <small className="text-secondary text-[12px]">{card.chip}</small>
          )}
          {card.tags && card.tags.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {card.tags.map((tag) => (
                <span key={tag} className={CHIP_CLASS}>
                  {tag}
                </span>
              ))}
            </div>
          )}
          <CardBody card={card} />
          <CardFields card={card} />
        </>
      )
    }

    if (model.layout === 'music') {
      return (
        <>
          <span
            className="grid h-12 w-12 place-items-center rounded-[8px] text-[12px] text-white"
            style={{
              background: 'linear-gradient(128deg, #7c5cd6 14%, #c98ab0 86%)',
            }}
          >
            {card.chip}
          </span>
          {/* 곡 제목은 줄 안에서 세로 가운데에 선다 — 주소 문자열은 세우지 않는다. */}
          <div className="flex min-w-0 items-center">
            <CardTitle card={card} />
          </div>
          <div className="flex gap-2">
            {(card.links ?? []).map((link) =>
              link.href ? (
                <a
                  key={link.label}
                  href={link.href}
                  target="_blank"
                  rel="noreferrer"
                  className="border-border text-primary rounded-[12px] border px-4 py-2 text-[13px]"
                >
                  {link.label} ↗
                </a>
              ) : (
                <span
                  key={link.label}
                  aria-disabled="true"
                  className="border-border text-secondary rounded-[12px] border px-4 py-2 text-[13px] opacity-50"
                >
                  {link.label} ↗
                </span>
              ),
            )}
          </div>
        </>
      )
    }

    if (model.layout === 'battle') {
      return (
        <>
          <div className="bg-muted flex items-center justify-between gap-4 p-4">
            <div className="min-w-0">
              <h4 className="text-primary text-[17px] font-bold">
                <MaskedText text={card.title ?? ''} />
              </h4>
              {card.eyebrow && (
                <small className="text-secondary block text-[12px]">
                  <MaskedText text={card.eyebrow} />
                </small>
              )}
            </div>
            <div className="flex items-center gap-4">
              <span className="text-secondary text-[12px] whitespace-nowrap">
                {card.chip}
              </span>
              {card.state && (
                <b
                  className={`rounded-full px-3 py-1 text-[12px] font-medium whitespace-nowrap ${
                    card.state.isOpen
                      ? 'bg-brand-coral text-white'
                      : 'bg-state-done-surface text-state-done-text'
                  }`}
                >
                  {card.state.label}
                </b>
              )}
            </div>
          </div>
          <div className="p-4">
            <CardFields card={card} labelWidth="104px" />
          </div>
        </>
      )
    }

    if (model.layout === 'table') {
      return (
        <>
          {(card.cells ?? []).map((cell, cellIndex) => (
            <span
              key={cellIndex}
              className={`min-w-0 pr-3 ${
                cellIndex === 0 ? 'text-primary' : 'text-secondary'
              }`}
            >
              <MaskedText text={cell} />
            </span>
          ))}
        </>
      )
    }

    // grid-outline · grid-filled · timeline · columns가 공유하는 카드 속.
    return (
      <>
        {card.eyebrow && (
          <span className="text-brand-coral text-[12px]">{card.eyebrow}</span>
        )}
        <div className="flex items-start justify-between gap-3">
          <CardTitle card={card} />
          {card.chip && <span className={CHIP_CLASS}>{card.chip}</span>}
        </div>
        <CardBody card={card} />
      </>
    )
  }

  function body() {
    if (model.layout === 'beats') {
      return (
        <ul className="grid gap-3">
          {model.cards.map((card, index) => (
            <li key={card.viewPath}>
              <Pickable
                {...pickProps(card)}
                className="bg-muted grid grid-cols-[24px_minmax(0,1fr)] items-start gap-4 rounded-[8px] p-4"
              >
                {cardContent(card, index)}
              </Pickable>
            </li>
          ))}
        </ul>
      )
    }

    if (model.layout === 'people') {
      return (
        <div className="flex flex-col gap-4">
          {model.graph && (
            <CharacterGraphView
              graph={model.graph}
              isPicking={pickMode !== null}
            />
          )}
          {/* 그래프 조작과 지목 클릭이 겹치지 않게, 인물 카드는 지목 모드(값 교정·사실 보기)에서만 편다. */}
          {pickMode !== null && (
            <ul className="grid gap-4 sm:grid-cols-2">
              {model.cards.map((card, index) => (
                <li key={card.viewPath}>
                  <Pickable
                    {...pickProps(card)}
                    className="border-border flex h-full flex-col gap-2 rounded-[8px] border p-4"
                  >
                    {cardContent(card, index)}
                  </Pickable>
                </li>
              ))}
            </ul>
          )}
          <GraphLegend model={model} />
        </div>
      )
    }

    if (model.layout === 'timeline') {
      return (
        <ul>
          {model.cards.map((card, index) => (
            <li
              key={card.viewPath}
              className="grid grid-cols-[12px_minmax(0,1fr)] gap-4 pb-6 last:pb-0"
            >
              <span className="relative block w-3">
                <i
                  className={`absolute top-0 left-0 block h-3 w-3 rounded-full border-2 ${
                    card.isCurrent
                      ? 'border-brand-coral bg-brand-coral'
                      : 'border-border bg-surface'
                  }`}
                />
                {index < model.cards.length - 1 && (
                  <i className="bg-border absolute top-4 bottom-[-4px] left-[5px] block w-0.5" />
                )}
              </span>
              <Pickable
                {...pickProps(card)}
                className="flex flex-col gap-2 rounded-[8px]"
              >
                <div className="flex items-center gap-2">
                  {card.chip && <span className={CHIP_CLASS}>{card.chip}</span>}
                  <CardTitle card={card} />
                  {card.isCurrent && (
                    <span className={CHIP_CLASS}>지금 여기</span>
                  )}
                </div>
                <CardBody card={card} />
              </Pickable>
            </li>
          ))}
        </ul>
      )
    }

    if (model.layout === 'music') {
      return (
        <ul className="grid gap-3">
          {model.cards.map((card, index) => (
            <li key={card.viewPath}>
              <Pickable
                {...pickProps(card)}
                className="border-border grid grid-cols-[48px_minmax(0,1fr)_auto] items-center gap-4 rounded-[8px] border px-4 py-3"
              >
                {cardContent(card, index)}
              </Pickable>
            </li>
          ))}
        </ul>
      )
    }

    if (model.layout === 'battle') {
      return (
        <ul className="grid gap-6">
          {model.cards.map((card, index) => (
            <li key={card.viewPath}>
              <Pickable
                {...pickProps(card)}
                className="border-border overflow-hidden rounded-[8px] border"
              >
                {cardContent(card, index)}
              </Pickable>
            </li>
          ))}
        </ul>
      )
    }

    if (model.layout === 'columns') {
      // 네 열이 고정이라 좁은 화면에서는 열을 접지 않고 가로로 민다.
      return (
        <div className="overflow-x-auto">
          <div className="grid grid-cols-[repeat(4,minmax(160px,1fr))] gap-3">
            {(model.columns ?? []).map((column) => (
              <section
                key={column.key}
                className="bg-muted flex flex-col gap-2 rounded-[8px] border-t-[3px] p-3"
                style={{
                  borderTopColor: COLUMN_ACCENTS[column.key] ?? '#94a3b8',
                }}
              >
                <header className="flex items-baseline justify-between gap-2 pb-1">
                  <h4 className="text-primary text-[14px] font-bold">
                    {column.label}
                  </h4>
                  <span className="text-secondary text-[12px]">
                    {column.cards.length}
                  </span>
                </header>
                {column.cards.map((card, index) => (
                  <Pickable
                    key={card.viewPath}
                    {...pickProps(card)}
                    className="border-border bg-surface flex flex-col gap-1 rounded-[8px] border p-3"
                  >
                    {cardContent(card, index)}
                  </Pickable>
                ))}
              </section>
            ))}
          </div>
        </div>
      )
    }

    if (model.layout === 'table') {
      return (
        <div className="border-border overflow-x-auto rounded-[8px] border">
          <div className="bg-muted text-secondary grid grid-cols-[0.8fr_1fr_1.8fr] p-3 text-[12px]">
            {(model.tableHeaders ?? []).map((header) => (
              <span key={header}>{header}</span>
            ))}
          </div>
          {model.cards.map((card, index) => (
            <Pickable
              key={card.viewPath}
              {...pickProps(card)}
              className="border-border grid grid-cols-[0.8fr_1fr_1.8fr] border-t p-3 text-[14px]"
            >
              {cardContent(card, index)}
            </Pickable>
          ))}
        </div>
      )
    }

    // grid-outline · grid-filled
    return (
      <ul className="grid gap-4 sm:grid-cols-2">
        {model.cards.map((card, index) => (
          <li key={card.viewPath}>
            <Pickable
              {...pickProps(card)}
              className={`flex h-full flex-col gap-1 rounded-[8px] p-4 ${
                model.layout === 'grid-filled'
                  ? 'bg-muted'
                  : 'border-border border'
              }`}
            >
              {cardContent(card, index)}
            </Pickable>
          </li>
        ))}
      </ul>
    )
  }

  return (
    <section className="bg-surface flex flex-col gap-6 rounded-[16px] p-8">
      <header className="flex items-start justify-between gap-4">
        <div className="min-w-0">
          <i className="bg-brand-coral mb-1.5 block h-[3px] w-7 rounded-sm" />
          <p className="text-brand-coral text-[12px] tracking-[0.18px]">
            {model.overline}
          </p>
          <h3 className="text-primary mt-1.5 text-[24px] leading-[1.333] font-bold">
            {model.title}
          </h3>
          {model.caption && (
            <Pickable
              {...pickProps({
                viewPath: model.caption.viewPath,
                title: '안내 문장',
              })}
              className="mt-1.5 inline-block rounded-[8px]"
            >
              <small className="text-secondary block text-[12px]">
                <MaskedText text={model.caption.text} />
              </small>
            </Pickable>
          )}
        </div>
        {model.badge && <b className={CHIP_CLASS}>{model.badge}</b>}
      </header>

      {model.lead && model.lead.text && (
        <Pickable
          {...pickProps({ viewPath: model.lead.viewPath })}
          className="rounded-[8px]"
        >
          <p className="text-primary text-[17px] leading-[1.412] font-medium">
            <MaskedText text={model.lead.text} />
          </p>
        </Pickable>
      )}

      {model.cards.length > 0 || model.columns ? (
        body()
      ) : (
        <p className="border-border text-secondary grid min-h-[120px] place-items-center rounded-[8px] border border-dashed text-[13px]">
          현재 경계에는 표시할 계약 항목이 없습니다
        </p>
      )}
    </section>
  )
}
