import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { TextInput } from '@astryxdesign/core'
import { animeHeaderQueryOptions } from '@/api/anime'
import {
  animeMetadataSummaryQueryOptions,
  correctAnimeTitleKo,
} from '@/api/anime-metadata'
import { AreaError } from '@/components/AreaError'
import { MetadataChip } from './MetadataChip'
import { MetadataDisclosure } from './MetadataDisclosure'
import { MetadataSection } from './MetadataSection'
import { OUTLINE_BUTTON, SOLID_BUTTON } from './controls'
import {
  METADATA_MESSAGES,
  describeCorrectionFailure,
  describeProvenance,
  formatAnimeTitleCounts,
  formatReadOnlyAxesLabel,
  provenanceTone,
} from './messages'
import { useMetadataRefresh } from './use-metadata-refresh'
import type { AnimeMetadataSummary } from '@/schemas/anime-metadata'

const SECTION_TITLE = '작품 제목'

/**
 * 비한국어 3축 — 이 탭에는 입력칸을 두지 않는다(FR-4). 원어·로마자는 고치는 곳이 없고, 영어는 작품
 * 관리에서 고친다(SD-3) — 영어 줄만 그쪽으로 가는 길을 단다.
 */
const READ_ONLY_AXES = [
  { key: 'native', label: '원어 native' },
  { key: 'romaji', label: '로마자 romaji' },
] as const

/** 줄 하나의 여백·구획선 — 카드 폭을 통째로 쓰는 조형이라 줄이 직접 진다(Figma `Row/*`). */
const ROW_CLASS =
  'border-border flex items-center gap-[14px] border-t px-[22px] py-[11px]'

/** 축 이름 칸 — 4축이 같은 폭을 써야 값 칸의 왼쪽 선이 맞는다. */
const AXIS_LABEL_CLASS = 'text-primary w-[132px] shrink-0 text-[12px] font-bold'

/**
 * 작품 제목 영역 — 한국어만 인라인 교정, 나머지 3축은 접힌 읽기 전용.
 *
 * 회차 축이 비어 있어도 한국어 입력은 열린다(US-1.4). 그 잔량을 푸는 채널이라 수집 완료를
 * 기다리게 하면 표면 자체가 무용해진다.
 */
export function AnimeTitleSection({ animeId }: { animeId: string }) {
  const { data, isPending, isError, refetch } = useQuery(
    animeMetadataSummaryQueryOptions(animeId),
  )
  const refresh = useMetadataRefresh(animeId)
  const queryClient = useQueryClient()
  const [draft, setDraft] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [isReadOnlyOpen, setReadOnlyOpen] = useState(false)

  const mutation = useMutation({
    mutationFn: (value: string) => correctAnimeTitleKo(animeId, value),
    onSuccess: () => {
      setDraft(null)
      setNotice(null)
      refresh()
      // 탭바 제목이 같은 파이프라인 값을 읽는다(US-2.3) — 그 조회는 이 화면의 3종 밖이라
      // 여기서 따로 무효화해야 교정 결과가 헤더에도 나타난다.
      void queryClient.invalidateQueries({
        queryKey: animeHeaderQueryOptions(Number(animeId)).queryKey,
      })
    },
    onError: (error) => setNotice(describeCorrectionFailure(error)),
  })

  function handleSave() {
    const value = draft ?? ''
    // 빈 값은 요청을 보내지 않는다 — 계약도 거부하지만 그때는 사유가 계약 거부로 읽힌다.
    if (value.trim().length === 0) {
      setNotice(METADATA_MESSAGES.blankValue)
      return
    }
    mutation.mutate(value)
  }

  if (isPending) {
    return (
      <TitleShell>
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {METADATA_MESSAGES.loading}
        </p>
      </TitleShell>
    )
  }

  if (isError) {
    return (
      <TitleShell>
        <div className="px-[22px] pb-5">
          <AreaError
            area={SECTION_TITLE}
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      </TitleShell>
    )
  }

  const koProvenance = describeProvenance(data.titles.ko.provenance)
  const isEditing = draft !== null

  return (
    <TitleShell countLabel={formatAnimeTitleCounts(1)}>
      <div className={`${ROW_CLASS} bg-muted`}>
        <span className={AXIS_LABEL_CLASS}>한국어 KO</span>
        <div className="flex min-w-0 flex-1 items-center gap-[10px]">
          {isEditing ? (
            <TextInput
              label="작품 한국어 제목"
              isLabelHidden
              size="sm"
              width="320px"
              value={draft}
              isDisabled={mutation.isPending}
              onChange={setDraft}
            />
          ) : (
            /* 읽기 상태에서도 입력칸 자리를 유지한다 — 교정을 누르면 이 자리가 그대로
             * 입력으로 바뀌는 조형이라(Figma `Input`), 자리가 없으면 줄이 흔들린다. */
            <p
              title={data.titles.ko.value ?? undefined}
              className="border-border bg-surface text-primary w-[320px] truncate rounded-[8px] border px-[11px] py-[7px] text-[13px]"
            >
              {data.titles.ko.value ?? '미확보'}
            </p>
          )}
          {koProvenance && (
            <MetadataChip tone={provenanceTone(data.titles.ko.provenance)}>
              {koProvenance}
            </MetadataChip>
          )}
        </div>
        {isEditing ? (
          <div className="flex shrink-0 gap-2">
            <button
              type="button"
              className={`${SOLID_BUTTON} w-[60px]`}
              disabled={mutation.isPending}
              onClick={handleSave}
            >
              저장
            </button>
            <button
              type="button"
              className={`${OUTLINE_BUTTON} w-[60px]`}
              onClick={() => {
                setDraft(null)
                setNotice(null)
              }}
            >
              취소
            </button>
          </div>
        ) : (
          <button
            type="button"
            className={`${OUTLINE_BUTTON} shrink-0`}
            aria-label="작품 한국어 제목 교정"
            onClick={() => setDraft(data.titles.ko.value ?? '')}
          >
            교정
          </button>
        )}
      </div>

      {notice && (
        <p
          role="status"
          className="border-border text-brand-coral border-t px-[22px] py-2 text-[13px]"
        >
          {notice}
        </p>
      )}

      <MetadataDisclosure
        tone="plain"
        label={formatReadOnlyAxesLabel(isReadOnlyOpen)}
        isOpen={isReadOnlyOpen}
        onToggle={() => setReadOnlyOpen((open) => !open)}
        // 갈림은 접힌 채로도 보여야 한다 — 펼쳐야 보이면 아무도 펼치지 않는다.
        badge={
          data.titles.englishDiverged ? (
            <MetadataChip tone="coral">영어 갈림</MetadataChip>
          ) : undefined
        }
      />
      {isReadOnlyOpen && (
        <dl>
          {READ_ONLY_AXES.map((axis) => (
            <div key={axis.key} className={ROW_CLASS}>
              <dt className={AXIS_LABEL_CLASS}>{axis.label}</dt>
              {/* 시안은 이 세 줄에도 「자동 수집」 칩을 달지만 달지 않는다 — 계약이 이 축의
               * 수집 방식을 내리지 않아(요약 응답의 provenance는 한국어에만 있다) 칩을 그리면
               * 화면이 없는 사실을 지어낸다(케이스 5 「한국어에만 수집 방식 배지」). */}
              <dd className="text-primary min-w-0 flex-1 truncate text-[13px]">
                {data.titles[axis.key] ?? '미확보'}
              </dd>
              <span className="text-secondary shrink-0 text-[12px]">
                교정할 수 없음
              </span>
            </div>
          ))}
          <div className={ROW_CLASS}>
            <dt className={AXIS_LABEL_CLASS}>영어 english</dt>
            <dd className="flex min-w-0 flex-1 items-center gap-[10px]">
              <EnglishTitleValue titles={data.titles} />
            </dd>
            <Link
              to="/anime/manage/$animeId"
              params={{ animeId }}
              className="text-brand-coral shrink-0 text-[12px] underline"
            >
              작품 관리에서 고치기
            </Link>
          </div>
        </dl>
      )}
    </TitleShell>
  )
}

/**
 * 영어 제목 — 수집값과 운영 DB 값이 갈렸으면 둘을 나란히 적는다(SD-3). 회차 칸의 두 값 표시와 같은
 * 조형이다. 판정은 서버의 `englishDiverged`이고 화면은 두 값을 비교하지 않는다.
 */
function EnglishTitleValue({
  titles,
}: {
  titles: AnimeMetadataSummary['titles']
}) {
  if (titles.englishDiverged) {
    return (
      <>
        <div className="flex min-w-0 flex-col gap-[3px]">
          <span className="text-primary min-w-0 truncate text-[13px]">{`수집값 ${titles.english ?? ''}`}</span>
          <span className="text-secondary min-w-0 truncate text-[13px]">{`운영 DB ${titles.englishServing ?? ''}`}</span>
        </div>
        <MetadataChip tone="coral">갈림</MetadataChip>
      </>
    )
  }
  // 잡 전 작품은 수집값이 없다 — 그때는 작품 관리에서 넣은 운영 DB 값을 보인다(회차 칸과 같은 접기).
  const value = titles.english ?? titles.englishServing
  return (
    <span
      className={`min-w-0 truncate text-[13px] ${value === null ? 'text-secondary' : 'text-primary'}`}
    >
      {value ?? '미확보'}
    </span>
  )
}

/** 로딩·오류·정상이 같은 머리를 쓴다 — 영역 이름과 꼬리표가 상태마다 달라지면 안 된다. */
function TitleShell({
  countLabel,
  children,
}: {
  countLabel?: string
  children: React.ReactNode
}) {
  return (
    <MetadataSection
      title={SECTION_TITLE}
      step={1}
      description={METADATA_MESSAGES.animeTitleSectionDescription}
      timing={METADATA_MESSAGES.animeTitleTiming}
      countLabel={countLabel}
    >
      {children}
    </MetadataSection>
  )
}
