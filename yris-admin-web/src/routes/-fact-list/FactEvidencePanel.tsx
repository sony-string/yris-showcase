import { useEffect } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core/Button'
import { factEvidenceQueryOptions } from '@/api/fact-list'
import { ApiError } from '@/lib/fetch-client'
import type { Fact, FactEvidence } from '@/schemas/fact-list'
import { FACT_LIST_MESSAGES } from './messages'

interface FactEvidencePanelProps {
  animeId: number
  block: string
  fact: Fact
  factName: string
  /** 사실이 그사이 바뀌었을 때(404) 그 대상을 다시 받는다. */
  onFactChanged: () => void
}

const EVIDENCE_KIND_LABELS: Record<string, string> = {
  wiki_lines: '위키 살균 문장',
  synopsis_sentences: '자막 줄거리 문장',
}

function ExternalLink({ href, label }: { href: string; label: string }) {
  return (
    <a
      href={href}
      target="_blank"
      rel="noreferrer"
      className="text-brand-coral font-bold"
    >
      {label}
    </a>
  )
}

function Lines({ lines }: { lines: FactEvidence['lines'] }) {
  if (!lines || lines.length === 0) return null
  return (
    <ul className="flex flex-col gap-1">
      {lines.map((line) => (
        <li key={`${line.line}:${line.text}`} className="text-primary">
          {line.text}
        </li>
      ))}
    </ul>
  )
}

function refText(ref: unknown) {
  if (typeof ref === 'object' && ref !== null && 'content' in ref) {
    const content = (ref as { content: unknown }).content
    if (typeof content === 'string') return content
  }
  return JSON.stringify(ref)
}

/** 자막 파생 사실 근거 — 상태와 무관하게 그리고, 원천 판이 바뀌었으면 보조 글만 붙인다. */
function EnrichmentEvidence({ evidence }: { evidence: FactEvidence }) {
  const isChanged =
    evidence.state === 'source_changed' ||
    evidence.state.startsWith('unrecorded_')
  return (
    <div className="flex flex-col gap-1">
      <p className="text-secondary">자막 파생 사실 문장</p>
      {evidence.enrichment && (
        <>
          <p className="text-primary">{evidence.enrichment.candidateContent}</p>
          {evidence.enrichment.refFacts.length > 0 && (
            <>
              <p className="text-secondary">
                {FACT_LIST_MESSAGES.evidenceRefFacts}
              </p>
              <ul className="flex flex-col gap-1">
                {evidence.enrichment.refFacts.map((ref, index) => (
                  <li key={index} className="text-primary">
                    {refText(ref)}
                  </li>
                ))}
              </ul>
            </>
          )}
        </>
      )}
      {isChanged && (
        <p className="text-secondary">
          {FACT_LIST_MESSAGES.evidenceEnrichmentChanged}
        </p>
      )}
    </div>
  )
}

/** 위키·자막 줄거리 근거 — 상태가 문장을 그릴지 정한다. 서버가 문장을 실어 와도 상태가 이긴다. */
function SentenceEvidence({ evidence }: { evidence: FactEvidence }) {
  const kindLabel = EVIDENCE_KIND_LABELS[evidence.evidenceKind]
  const currentUrl = evidence.wiki?.currentUrl ?? null
  const recordedUrl = evidence.wiki?.recordedUrl ?? null

  switch (evidence.state) {
    case 'unchanged':
    case 'unrecorded_trusted':
      return (
        <div className="flex flex-col gap-1">
          {kindLabel && <p className="text-secondary">{kindLabel}</p>}
          <Lines lines={evidence.lines} />
          {evidence.state === 'unrecorded_trusted' && (
            <p className="text-secondary">
              {FACT_LIST_MESSAGES.evidenceTrusted}
            </p>
          )}
          {currentUrl && (
            <ExternalLink
              href={currentUrl}
              label={FACT_LIST_MESSAGES.wikiDocument}
            />
          )}
        </div>
      )
    case 'source_changed':
      return (
        <div className="flex flex-col gap-1">
          <p className="text-error font-bold">
            {FACT_LIST_MESSAGES.evidenceSourceChanged}
          </p>
          {recordedUrl ? (
            <ExternalLink
              href={recordedUrl}
              label={FACT_LIST_MESSAGES.wikiRecorded}
            />
          ) : (
            currentUrl && (
              <ExternalLink
                href={currentUrl}
                label={FACT_LIST_MESSAGES.wikiCurrent}
              />
            )
          )}
        </div>
      )
    case 'synopsis_replaced':
      return (
        <div className="flex flex-col gap-1">
          <p className="text-secondary font-bold">
            {FACT_LIST_MESSAGES.evidenceSynopsisReplaced}
          </p>
          <Lines lines={evidence.lines} />
        </div>
      )
    case 'unrecorded_untrusted':
      return (
        <div className="flex flex-col gap-1">
          <p className="text-secondary font-bold">
            {FACT_LIST_MESSAGES.evidenceUntrusted}
          </p>
          {currentUrl && (
            <ExternalLink
              href={currentUrl}
              label={FACT_LIST_MESSAGES.wikiCurrent}
            />
          )}
        </div>
      )
    default:
      return (
        <div className="flex flex-col gap-1">
          {kindLabel && <p className="text-secondary">{kindLabel}</p>}
          <Lines lines={evidence.lines} />
          <p className="text-secondary">{evidence.state}</p>
        </div>
      )
  }
}

function EvidenceBody({ evidence }: { evidence: FactEvidence }) {
  if (evidence.evidenceKind === 'enrichment') {
    return <EnrichmentEvidence evidence={evidence} />
  }
  if (evidence.evidenceKind === 'none') {
    return <p className="text-secondary">{FACT_LIST_MESSAGES.evidenceNone}</p>
  }
  return <SentenceEvidence evidence={evidence} />
}

/** 근거 패널 — 열 때 그 사실의 근거를 읽는다. 자막 원문은 응답에 없어 어디에도 그리지 않는다. */
export function FactEvidencePanel({
  animeId,
  block,
  fact,
  factName,
  onFactChanged,
}: FactEvidencePanelProps) {
  const { data, isPending, isError, error, refetch } = useQuery(
    factEvidenceQueryOptions(animeId, {
      episode: fact.episode,
      block,
      foldKey: fact.foldKey,
      ordinal: fact.ordinal,
    }),
  )
  const isFactChanged =
    error instanceof ApiError && error.type === 'fact-not-found'

  useEffect(() => {
    if (isFactChanged) onFactChanged()
  }, [isFactChanged, onFactChanged])

  return (
    <section
      aria-label={`${factName} 근거`}
      className="bg-muted flex flex-col gap-2 rounded-[8px] px-3 py-2 text-[12.5px]"
    >
      {isPending && (
        <p className="text-secondary">{FACT_LIST_MESSAGES.loadingShort}</p>
      )}
      {isFactChanged && (
        <p className="text-secondary">
          {FACT_LIST_MESSAGES.evidenceFactChanged}
        </p>
      )}
      {isError && !isFactChanged && (
        <div className="flex items-center gap-2">
          <p className="text-secondary">
            {FACT_LIST_MESSAGES.evidenceLoadFailed}
          </p>
          <Button
            variant="secondary"
            size="sm"
            label="다시 시도"
            aria-label={`${factName} 사실 근거 다시 시도`}
            onClick={() => {
              void refetch()
            }}
          />
        </div>
      )}
      {data && (
        <>
          {data.preCorrection && (
            <p className="text-primary font-bold">
              {FACT_LIST_MESSAGES.evidencePreCorrection}
            </p>
          )}
          <EvidenceBody evidence={data} />
        </>
      )}
    </section>
  )
}
