import { useId, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { episodesQueryOptions } from '@/api/episodes'
import { progressQueryOptions } from '@/api/reading-history'
import { ChatButton } from '@/components/chat/ChatButton'
import {
  ChatCloseIcon,
  ChevronDownIcon,
  LockIcon,
  SpinnerIcon,
} from '@/components/chat/ChatIcons'
import { ChatOverlay } from '@/components/chat/ChatOverlay'
import { compareEpisodes } from '@/components/chat/chat-rules'
import {
  displayEpisodeNumber,
  itemDisplayNumber,
} from '@/hooks/use-display-episode'
import { useLanguage } from '@/hooks/use-language'
import { useAuthStore } from '@/stores/auth-store'
import type { ChatEpisodeRef } from '@/schemas/chat'
import type { PickedBasis } from '@/stores/chat-panel-store'

interface ChatBasisDialogProps {
  animeId: number
  /** 지금의 실효 기준 — 기본 선택이자 하한이다(그보다 앞 회차는 고를 수 없다). */
  floor: ChatEpisodeRef
  /** 하한이 그 대화의 답변 기준에서 왔는가 — 「새 대화」로만 낮출 수 있다는 안내를 보인다. */
  floorFromAnswer: boolean
  isOpen: boolean
  onConfirm: (picked: PickedBasis) => void
  onClose: () => void
}

/**
 * 「회차 변경」 모달 (Figma `2465:245` · `2782:831` · SD-11) — 어디까지의 내용으로 답할지 고른다.
 *
 * **서버를 부르지 않고 진행도도 바꾸지 않는다.** 고른 회차는 이 작품의 답변 범위일 뿐이다.
 * 「내가 본 곳까지」는 계정의 진행도를 읽어 회차 선택에 채우기만 하고, 확정은 아래 버튼이 한다.
 * 회차는 번호만 보인다(회차 제목은 스포일러가 될 수 있다 — 회차 선택 모달과 같은 규칙). 글은 표시 번호,
 * 값은 시즌 안 번호다(SPEC-FDH-371-core-web).
 */
export function ChatBasisDialog(props: ChatBasisDialogProps) {
  // 닫혀 있을 때는 조회도 선택 상태도 두지 않는다 — 열 때마다 지금의 실효 기준에서 다시 시작한다.
  return props.isOpen ? <BasisDialogBody {...props} /> : null
}

function BasisDialogBody({
  animeId,
  floor,
  floorFromAnswer,
  onConfirm,
  onClose,
}: ChatBasisDialogProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const titleId = useId()
  const isSignedIn = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const episodes = useQuery(episodesQueryOptions(animeId, language))
  const progress = useQuery({
    ...progressQueryOptions(animeId),
    enabled: isSignedIn,
  })
  // 사용자가 만진 선택만 든다 — 만지기 전에는 하한(지금의 실효 기준)이 선택이다.
  const [picked, setPicked] = useState<PickedBasis | null>(null)

  const selection: PickedBasis = picked ?? { ...floor, source: 'manual' }
  const seasons = episodes.data?.seasons
  const season = seasons?.find((item) => item.seasonNumber === selection.season)
  // 진행도가 없거나 지금의 실효 기준보다 앞이면 「내가 본 곳까지」는 고를 것이 없다.
  const reachable =
    progress.data && compareEpisodes(progress.data, floor) >= 0
      ? progress.data
      : null

  function handleSeasonChange(seasonNumber: number) {
    const first = seasons
      ?.find((item) => item.seasonNumber === seasonNumber)
      ?.episodes.find(
        (item) =>
          compareEpisodes(
            { season: seasonNumber, episode: item.episodeNumber },
            floor,
          ) >= 0,
      )
    setPicked({
      season: seasonNumber,
      episode: first?.episodeNumber ?? floor.episode,
      source: 'manual',
    })
  }

  return (
    <ChatOverlay labelledBy={titleId} onClose={onClose}>
      <div className="flex flex-col gap-1.5 pr-10">
        <p className="text-brand-coral text-sm leading-5 font-medium">
          {t('chat.basisDialog.overline')}
        </p>
        <h3 id={titleId} className="text-primary text-xl font-bold">
          {t('chat.basisDialog.title')}
        </h3>
        <p className="text-secondary text-sm leading-5 font-medium">
          {t('chat.basisDialog.description')}
        </p>
      </div>

      {episodes.isError ? (
        <div className="flex flex-col items-start gap-3">
          <p className="text-primary text-base leading-5 font-medium">
            {t('episodeDialog.error')}
          </p>
          <ChatButton className="h-9" onClick={() => void episodes.refetch()}>
            {t('episodeDialog.retry')}
          </ChatButton>
        </div>
      ) : seasons === undefined ? (
        <p
          role="status"
          aria-label={t('common.loading')}
          className="text-secondary flex min-h-24 items-center justify-center"
        >
          <SpinnerIcon className="size-5 motion-safe:animate-spin" />
        </p>
      ) : (
        <div className="flex flex-col gap-3">
          <SelectField
            label={t('chat.basisDialog.season')}
            value={selection.season}
            onChange={handleSeasonChange}
            options={seasons.map((item) => ({
              value: item.seasonNumber,
              label: t('chat.basisDialog.seasonOption', {
                n: item.seasonNumber,
              }),
              isDisabled: item.seasonNumber < floor.season,
            }))}
          />
          <SelectField
            label={t('chat.basisDialog.episode')}
            value={selection.episode}
            onChange={(episode) =>
              setPicked({ season: selection.season, episode, source: 'manual' })
            }
            options={(season?.episodes ?? []).map((item) => ({
              value: item.episodeNumber,
              label: t(
                selection.source === 'progress' &&
                  item.episodeNumber === selection.episode
                  ? 'chat.basisDialog.progressOption'
                  : 'chat.basisDialog.episodeOption',
                { n: itemDisplayNumber(item) },
              ),
              isDisabled:
                compareEpisodes(
                  { season: selection.season, episode: item.episodeNumber },
                  floor,
                ) < 0,
            }))}
          />
          {floorFromAnswer ? (
            <p className="text-secondary flex items-start gap-1.5 text-sm leading-5 font-medium">
              <LockIcon className="mt-0.5 size-4 shrink-0" />
              {t('chat.basisDialog.locked', {
                episode: displayEpisodeNumber(
                  episodes.data,
                  floor.season,
                  floor.episode,
                ),
              })}
            </p>
          ) : null}
        </div>
      )}

      <div className="flex flex-col gap-2">
        <ChatButton
          className="h-12 w-full"
          disabled={reachable === null}
          onClick={() => {
            if (reachable !== null) {
              setPicked({ ...reachable, source: 'progress' })
            }
          }}
        >
          {t('chat.basisDialog.useProgress')}
        </ChatButton>
        <ChatButton
          variant="primary"
          className="h-12 w-full"
          disabled={seasons === undefined}
          onClick={() => onConfirm(selection)}
        >
          {t('chat.basisDialog.confirm')}
        </ChatButton>
      </div>

      <button
        type="button"
        aria-label={t('common.close')}
        onClick={onClose}
        className="bg-inverted text-on-dark absolute top-3.5 right-3.5 flex size-8 items-center justify-center rounded-full"
      >
        <ChatCloseIcon className="size-4" />
      </button>
    </ChatOverlay>
  )
}

/** 시안의 닫힌 셀렉트 모양 — 펼침 목록은 네이티브 `<select>`에 맡긴다(시안에 펼친 프레임이 없다). */
function SelectField({
  label,
  value,
  options,
  onChange,
}: {
  label: string
  value: number
  options: { value: number; label: string; isDisabled: boolean }[]
  onChange: (value: number) => void
}) {
  return (
    <label className="flex w-full flex-col gap-1">
      <span className="text-secondary text-sm leading-5 font-medium">
        {label}
      </span>
      <span className="relative block">
        <select
          value={value}
          onChange={(event) => onChange(Number(event.target.value))}
          className="bg-body border-border text-primary h-11 w-full appearance-none rounded-md border pr-9 pl-3 text-base font-medium"
        >
          {options.map((option) => (
            <option
              key={option.value}
              value={option.value}
              disabled={option.isDisabled}
            >
              {option.label}
            </option>
          ))}
        </select>
        <ChevronDownIcon className="text-secondary pointer-events-none absolute top-1/2 right-3 size-3 -translate-y-1/2" />
      </span>
    </label>
  )
}
