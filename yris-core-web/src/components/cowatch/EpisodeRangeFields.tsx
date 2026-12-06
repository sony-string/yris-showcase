import { useId, useRef } from 'react'
import type { UseQueryResult } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Spinner } from '@astryxdesign/core/Spinner'
import { selectableSeasons } from '@/hooks/use-create-room-form'
import { useLanguage } from '@/hooks/use-language'
import { ottContext, type OttProvider } from '@/lib/cowatch-ott'
import type { CowatchTitleDetail } from '@/schemas/cowatch'
import { CowatchDropdown } from './CowatchDropdown'
import { FieldLabel } from './FieldLabel'

/** 회차 목록 폭(시안 2c). */
const EPISODE_LIST_WIDTH = 240

interface EpisodeRangeFieldsProps {
  /** 고른 작품의 상세 — 작품을 고르지 않았으면 null. */
  detail: UseQueryResult<CowatchTitleDetail, unknown> | null
  /** 볼 OTT — 아직 고르지 않았으면 null이고 네 칸을 끈다. */
  provider: OttProvider | null
  startSeason: number | null
  startId: number | null
  endSeason: number | null
  endId: number | null
  onStartSeasonChange: (season: number) => void
  onStartChange: (id: number | null) => void
  onEndSeasonChange: (season: number) => void
  onEndChange: (id: number | null) => void
  isReversed: boolean
  isDisabled: boolean
}

/**
 * 보는 범위 — 시작·끝을 각각 시즌 칸 + 회차 칸으로 고른다(네 칸). 회차 칸은 같은 쪽 시즌의 회차만
 * 보인다. 항목은 TMDB 시즌 번호와 화 번호만이다(방 OTT 주소·영상 코드는 화면에 두지 않는다). 고른 OTT
 * 링크가 없는 회차는 고를 수 없다(SPEC-FDH-409-web §3.4). OTT를 아직 고르지 않았으면 네 칸을 끄고 안내 줄이 OTT를
 * 먼저 고르라고 말한다.
 *
 * 「부터」·「까지」는 한국어면 칸 묶음 뒤, 영어면 앞(「From」·「to」)에 둔다 — 영어 어순이 「From A to
 * B」라 칸 뒤에 두면 문장이 안 된다. 범위가 거꾸로면 안내 자리에 오류 문구가 대신 나오고 끝 시즌·끝
 * 회차 칸이 그 문구를 가리킨다.
 *
 * 상세를 받는 동안(작품을 고른 직후와 서버가 작품·범위를 거절한 뒤 다시 받을 때 모두) 칸을 막는다.
 * 조회 라이브러리는 다시 받는 중에도 직전 응답을 들고 있어서, 그것만 보면 바뀌기 전 회차를 고를 수 있다.
 */
export function EpisodeRangeFields({
  detail,
  provider,
  startSeason,
  startId,
  endSeason,
  endId,
  onStartSeasonChange,
  onStartChange,
  onEndSeasonChange,
  onEndChange,
  isReversed,
  isDisabled,
}: EpisodeRangeFieldsProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const messageId = useId()
  const labelId = useId()
  const groupRef = useRef<HTMLDivElement>(null)
  const isFetching = detail?.isFetching === true
  const isFailed = detail?.isError === true && !isFetching
  const isFieldDisabled =
    isDisabled ||
    detail?.data === undefined ||
    isFetching ||
    isFailed ||
    provider === null
  // 고른 OTT 링크가 없는 회차와 그런 회차뿐인 시즌은 목록에 넣지 않는다.
  const seasons =
    detail?.data === undefined ? [] : selectableSeasons(detail.data, provider)
  const seasonOptions = seasons.map((season) => ({
    value: String(season.number),
    label: t('cowatch.create.range.season', { season: season.number }),
  }))

  function episodeOptions(seasonNumber: number | null) {
    const season = seasons.find(
      (candidate) => candidate.number === seasonNumber,
    )
    return (season?.episodes ?? []).map((episode) => ({
      value: String(episode.cowatchEpisodeId),
      label: t('cowatch.create.range.episode', { episode: episode.number }),
    }))
  }

  function side(
    kind: 'start' | 'end',
    seasonNumber: number | null,
    episodeId: number | null,
    onSeason: (season: number) => void,
    onEpisode: (id: number | null) => void,
  ) {
    const isInvalid = kind === 'end' && isReversed
    const episodes = episodeOptions(seasonNumber)
    const picked = episodes.find((option) => option.value === String(episodeId))
    return (
      <>
        <CowatchDropdown
          nameMode="field"
          label={t(`cowatch.create.range.${kind}Season`)}
          triggerText={
            seasonNumber === null
              ? ''
              : t('cowatch.create.range.season', { season: seasonNumber })
          }
          options={seasonOptions}
          value={seasonNumber === null ? null : String(seasonNumber)}
          onChange={(value) => onSeason(Number(value))}
          triggerWidthClass="w-26 shrink-0"
          isDisabled={isFieldDisabled}
          isInvalid={isInvalid}
          describedBy={isInvalid ? messageId : undefined}
        />
        <CowatchDropdown
          nameMode="field"
          label={t(`cowatch.create.range.${kind}Episode`)}
          triggerText={picked?.label ?? ''}
          options={episodes}
          value={picked === undefined ? null : picked.value}
          onChange={(value) => onEpisode(Number(value))}
          triggerWidthClass="w-22 shrink-0"
          // 시안 회차 목록은 폭 240으로 칸 왼쪽 끝에서 넓게 열린다 — 칸 폭(88)으로는 「방 OTT 링크 준비 중」이 붙은 항목이 좁다.
          listWidth={EPISODE_LIST_WIDTH}
          isDisabled={isFieldDisabled}
          isInvalid={isInvalid}
          describedBy={isInvalid ? messageId : undefined}
        />
      </>
    )
  }

  const joiner = (key: 'from' | 'to') => (
    <span className="text-secondary text-base font-medium">
      {t(`cowatch.create.range.${key}`)}
    </span>
  )
  const isKoreanOrder = language === 'ko'

  // 다시 시도 버튼은 다시 받는 동안 실패 줄과 함께 사라지고 칸들은 막힌다 — 포커스를 칸들의 묶음에 둔다.
  function handleRetry() {
    void detail?.refetch()
    groupRef.current?.focus()
  }

  return (
    <div
      ref={groupRef}
      role="group"
      aria-labelledby={labelId}
      tabIndex={-1}
      className="flex flex-col gap-2 outline-none"
    >
      <FieldLabel id={labelId}>{t('cowatch.create.range.label')}</FieldLabel>
      <div className="flex flex-wrap items-center gap-2">
        {!isKoreanOrder && joiner('from')}
        {side(
          'start',
          startSeason,
          startId,
          onStartSeasonChange,
          onStartChange,
        )}
        {joiner(isKoreanOrder ? 'from' : 'to')}
        {side('end', endSeason, endId, onEndSeasonChange, onEndChange)}
        {isKoreanOrder && joiner('to')}
        {isFetching && (
          <span role="status" aria-label={t('common.loading')}>
            <Spinner />
          </span>
        )}
      </div>
      {isFailed ? (
        <div className="flex items-center gap-2 text-base">
          <span role="alert" className="text-primary">
            {t('cowatch.create.range.error')}
          </span>
          <Button
            type="button"
            size="sm"
            variant="secondary"
            label={t('common.retry')}
            onClick={handleRetry}
          />
        </div>
      ) : (
        <p
          id={messageId}
          className={`text-sm ${
            isReversed ? 'text-error font-bold' : 'text-secondary font-medium'
          }`}
        >
          {isReversed
            ? t('cowatch.create.range.reversed')
            : t('cowatch.create.range.hint', {
                context: ottContext(provider),
              })}
        </p>
      )}
    </div>
  )
}
