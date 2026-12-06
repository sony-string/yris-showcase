import { useId, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { episodesQueryOptions } from '@/lib/chatbot/api'
import { progressQueryOptions } from '@/lib/chatbot/api'
import checkIcon from '@/components/chat/check.svg'
import { ChatButton } from '@/components/chatbot/ChatButton'
import {
  ChatCloseIcon,
  ChevronDownIcon,
  LockIcon,
  SpinnerIcon,
} from '@/components/chatbot/ChatIcons'
import { ChatOverlay } from '@/components/chatbot/ChatOverlay'
import { compareEpisodes } from '@/components/chatbot/chat-rules'
import { displayEpisodeNumber } from '@/lib/chatbot/display-episode'
import { useAccount } from '@/hooks/use-account'
import { useLanguage } from '@/hooks/use-language'
import { useListbox } from '@/hooks/use-listbox'
import type { ChatEpisodeRef } from '@/schemas/chatbot'
import type { PickedBasis } from '@/stores/chatbot-store'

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
 * 회차는 번호만 보인다(회차 제목은 스포일러가 될 수 있다 — 회차 선택 모달과 같은 규칙).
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
  const { language } = useLanguage()
  const titleId = useId()
  const episodes = useQuery(episodesQueryOptions(animeId, language))
  // 진행도(읽음 이력)는 회원 것이다 — 비회원은 읽지 않는다.
  const isSignedIn = useAccount().state === 'signed-in'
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
          {t('chatbot.basisDialog.overline')}
        </p>
        <h3 id={titleId} className="text-primary text-xl font-bold">
          {t('chatbot.basisDialog.title')}
        </h3>
        <p className="text-secondary text-sm leading-5 font-medium">
          {t('chatbot.basisDialog.description')}
        </p>
      </div>

      {episodes.isError ? (
        <div className="flex flex-col items-start gap-3">
          <p className="text-primary text-base leading-5 font-medium">
            {t('chatbot.episodeDialog.error')}
          </p>
          <ChatButton className="h-9" onClick={() => void episodes.refetch()}>
            {t('chatbot.episodeDialog.retry')}
          </ChatButton>
        </div>
      ) : seasons === undefined ? (
        <p
          role="status"
          aria-label={t('chatbot.common.loading')}
          className="text-secondary flex min-h-24 items-center justify-center"
        >
          <SpinnerIcon className="size-5 motion-safe:animate-spin" />
        </p>
      ) : (
        <div className="flex flex-col gap-3">
          <SelectField
            label={t('chatbot.basisDialog.season')}
            value={selection.season}
            onChange={handleSeasonChange}
            options={seasons.map((item) => ({
              value: item.seasonNumber,
              label: t('chatbot.basisDialog.seasonOption', {
                n: item.seasonNumber,
              }),
              isDisabled: item.seasonNumber < floor.season,
            }))}
          />
          <SelectField
            label={t('chatbot.basisDialog.episode')}
            value={selection.episode}
            onChange={(episode) =>
              setPicked({ season: selection.season, episode, source: 'manual' })
            }
            options={(season?.episodes ?? []).map((item) => ({
              value: item.episodeNumber,
              label: t(
                selection.source === 'progress' &&
                  item.episodeNumber === selection.episode
                  ? 'chatbot.basisDialog.progressOption'
                  : 'chatbot.basisDialog.episodeOption',
                // 라벨은 표시 번호, 값은 시즌 안 번호다(FDH-371).
                {
                  n: displayEpisodeNumber(episodes.data, {
                    season: selection.season,
                    episode: item.episodeNumber,
                  }),
                },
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
              {t('chatbot.basisDialog.locked', {
                episode: displayEpisodeNumber(episodes.data, floor),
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
          {t('chatbot.basisDialog.useProgress')}
        </ChatButton>
        <ChatButton
          variant="primary"
          className="h-12 w-full"
          disabled={seasons === undefined}
          onClick={() => onConfirm(selection)}
        >
          {t('chatbot.basisDialog.confirm')}
        </ChatButton>
      </div>

      <button
        type="button"
        aria-label={t('chatbot.common.close')}
        data-dialog-close
        onClick={onClose}
        // 웹의 `bg-inverted text-on-dark` 대신 테마를 함께 따르는 짝을 쓴다 — 패널에는 다크 모드가 있고,
        // 거기서는 뒤집힌 바탕이 밝아져 늘 흰색인 on-dark 글자가 묻힌다.
        className="bg-accent text-on-accent absolute top-3.5 right-3.5 flex size-8 items-center justify-center rounded-full"
      >
        <ChatCloseIcon className="size-4" />
      </button>
    </ChatOverlay>
  )
}

/** 목록이 한 번에 보이는 높이 — 36px 항목 다섯 줄 반에 안쪽 여백과 테두리. 넘치면 목록 안에서 스크롤한다. */
const LIST_FULL_HEIGHT = 5.5 * 36 + 8 + 2

/**
 * 목록이 쓸 수 있는 자리 — 아래로는 챗봇 본문 끝까지, 위로는 대화 상자의 닫기 버튼 아래까지다.
 * 본문 밖은 스크림이 잘라 내고(스크림이 스크롤 영역이다), 닫기 버튼은 목록이 떠 있는 동안에도 보여야 한다.
 */
function listBounds(field: HTMLElement): { top: number; bottom: number } {
  const body = (
    field.closest('[data-chatbot-body]') ?? document.documentElement
  ).getBoundingClientRect()
  const close = field
    .closest('[role="dialog"]')
    ?.querySelector('[data-dialog-close]')
    ?.getBoundingClientRect()
  return { top: close?.bottom ?? body.top, bottom: body.bottom }
}

/**
 * 시안의 닫힌 셀렉트 모양에, 누르면 뜨는 목록을 패널이 직접 그린다(Figma `FDH12/SelectField` ·
 * `FDH12/SelectMenu` · `FDH12/SelectOption`) — 웹은 네이티브 `<select>`지만 패널에는 다크 모드가 있고
 * 네이티브 펼침 목록은 그것을 따르지 않는다(`useListbox`).
 *
 * 목록은 선택란과 같은 폭으로 바로 아래에 뜬다. 아래 자리가 모자라고 위가 더 넓으면 위로 펴고, 높이는
 * 남은 자리에 맞춘다(`listBounds`).
 */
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
  const labelId = useId()
  const listbox = useListbox({
    bounds: listBounds,
    fullHeight: LIST_FULL_HEIGHT,
  })
  const { open } = listbox
  const selected = options.find((option) => option.value === value)

  return (
    <div className="flex w-full flex-col gap-1">
      <span
        id={labelId}
        className="text-secondary text-sm leading-5 font-medium"
      >
        {label}
      </span>
      <div className="relative" {...listbox.rootProps}>
        <button
          {...listbox.triggerProps}
          aria-label={`${label}: ${selected?.label ?? ''}`}
          className={`bg-body text-primary flex h-11 w-full items-center gap-2 rounded-md border px-3 text-left text-base font-medium ${open ? 'border-border-strong' : 'border-border'}`}
        >
          <span className="min-w-0 flex-1 truncate">{selected?.label}</span>
          <ChevronDownIcon
            className={`text-secondary size-3 shrink-0 ${open ? 'rotate-180' : ''}`}
          />
        </button>
        {open && (
          <div
            {...listbox.listProps}
            aria-labelledby={labelId}
            // 안쪽 여백 4px + 항목 8px = 선택란의 12px — 항목 글자가 선택란 글자와 같은 자리에서 시작한다.
            className="bg-elevated border-border-elevated absolute inset-x-0 top-[calc(100%+4px)] z-10 overflow-y-auto rounded-[12px] border p-1 shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.13)] data-[up]:top-auto data-[up]:bottom-[calc(100%+4px)]"
          >
            {options.map((option) => (
              <button
                key={option.value}
                type="button"
                role="option"
                aria-selected={option.value === value}
                disabled={option.isDisabled}
                onClick={() => {
                  listbox.close()
                  onChange(option.value)
                }}
                // 고를 수 없는 회차는 같은 대화 상자의 꺼진 버튼(`ChatButton`)과 같은 흐림이다.
                className="text-primary enabled:hover:bg-hover focus-visible:bg-hover flex w-full items-center gap-2 rounded-[8px] p-2 text-left text-base leading-5 font-medium focus-visible:outline-none disabled:opacity-40"
              >
                <span className="min-w-0 flex-1 truncate">{option.label}</span>
                {option.value === value && (
                  <span
                    aria-hidden="true"
                    className="bg-primary size-3.5 shrink-0 [mask-size:100%_100%]"
                    style={{ maskImage: `url("${checkIcon}")` }}
                  />
                )}
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}
