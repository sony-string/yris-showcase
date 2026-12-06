import { useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { DoneCheckIcon } from '@/components/CowatchIcons'
import { useAnimeTitle } from '@/lib/anime-title'
import { ottContext, roomOtt } from '@/lib/cowatch-ott'
import { formatEpisodeRange } from '@/lib/cowatch-room-labels'
import { shareUrl } from '@/lib/share-link'
import type { RoomSnapshot } from '@/schemas/cowatch'
import { SECONDARY_SURFACE } from './modal-styles'

interface CreateRoomDoneProps {
  room: RoomSnapshot
  isEntering: boolean
  onEnter: () => void
  onClose: () => void
}

type CopyState = 'idle' | 'copied' | 'failed'

/** 「방 입장하기」 안내 줄 — 방 OTT 문장이다. */
const STEP_ENTER = 'cowatch.create.done.stepEnter'

const STEP_KEYS = [
  STEP_ENTER,
  'cowatch.create.done.stepShare',
  'cowatch.create.done.stepEmpty',
] as const

/**
 * 방이 만들어졌다(완료 화면) — 체크 표시와 한 줄 안내, 요약 상자(방 제목 / 작품 · 범위 · 방 종류 · 방 OTT),
 * 안내 세 줄, 주소 상자(링크 복사), 「목록으로」·「방 입장하기」.
 *
 * 주소에는 비밀번호를 싣지 않는다. 주소는 읽기 전용 입력이라, 복사가 거부되면 안내를 보이고 주소를
 * 전체 선택해 직접 복사하게 한다. 「방 입장하기」는 입장 요청 없이 확장에 넘긴다 — 만든 사람은 이미
 * 참여자다. 「목록으로」는 X와 같은 닫기다.
 *
 * 한 줄 안내와 「방 입장하기」 안내 줄은 방 OTT 문장이다(SD-3). 방 OTT를 모르면 요약에 OTT를 붙이지 않고 안내는
 * 두 이름 문장이다.
 */
export function CreateRoomDone({
  room,
  isEntering,
  onEnter,
  onClose,
}: CreateRoomDoneProps) {
  const { t } = useTranslation()
  const animeTitle = useAnimeTitle(room.anime.title)
  const addressRef = useRef<HTMLInputElement>(null)
  const [copy, setCopy] = useState<CopyState>('idle')
  const address = shareUrl(`/cowatch/rooms/${room.roomId}`)
  const provider = roomOtt(room.provider)
  const context = ottContext(provider)
  const summary = [
    animeTitle,
    formatEpisodeRange(room.episodeRange, t),
    t(
      room.visibility === 'PRIVATE'
        ? 'cowatch.create.done.private'
        : 'cowatch.create.done.public',
    ),
    ...(provider === null ? [] : [t(`cowatch.ott.${provider}`)]),
  ].join(' · ')

  async function handleCopyClick() {
    try {
      await navigator.clipboard.writeText(address)
      setCopy('copied')
    } catch {
      setCopy('failed')
      addressRef.current?.focus()
      addressRef.current?.select()
    }
  }

  return (
    <div className="flex flex-col gap-5">
      <div className="flex flex-col items-center gap-2">
        <DoneCheckIcon className="text-success size-11" />
        <p className="text-secondary text-base">
          {t('cowatch.create.done.lead', { context })}
        </p>
      </div>
      <div className="bg-body flex flex-col gap-1.5 rounded-md px-4 py-3.5">
        <p
          data-clarity-mask="true"
          className="text-primary text-[15px] font-bold wrap-anywhere"
        >
          {room.title}
        </p>
        <p className="text-secondary text-sm">{summary}</p>
      </div>
      <ul className="text-secondary m-0 flex list-none flex-col gap-1 p-0 text-[13px]">
        {STEP_KEYS.map((key) => (
          <li key={key}>
            · {t(key, { context: key === STEP_ENTER ? context : undefined })}
          </li>
        ))}
      </ul>
      {/* 주소 상자 → 복사 안내 줄 → 버튼 줄. 안내 줄은 비어 있어도 시안의 상자·버튼 사이 간격(28)만큼
          자리를 잡아 두고 그 안에 문구를 띄운다 — 문구가 생길 때 모달 높이가 늘어 가운데 정렬된 모달이
          위로 움직이지 않게. */}
      <div className="flex flex-col">
        <div className="border-border focus-within:border-accent focus-within:inset-ring-accent-muted flex items-center gap-2 rounded-[10px] border px-3 py-2.5 focus-within:inset-ring-2">
          <input
            ref={addressRef}
            type="text"
            readOnly
            aria-label={t('cowatch.create.done.address')}
            value={address}
            className="text-primary min-w-0 flex-1 bg-transparent text-[13px] outline-none"
          />
          <button
            type="button"
            onClick={() => void handleCopyClick()}
            className="bg-body text-primary hover:bg-overlay-hover shrink-0 rounded-sm px-2.5 py-1.5 text-sm font-bold"
          >
            {t('cowatch.create.done.copy')}
          </button>
        </div>
        <p role="status" className="text-secondary min-h-7 pt-1 text-sm">
          {copy === 'copied' && t('cowatch.create.done.copied')}
          {copy === 'failed' && t('cowatch.create.done.copyFailed')}
        </p>
        <div className="flex justify-end gap-2">
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.create.done.toList')}
            className={`h-11 rounded-md px-4 text-base font-bold ${SECONDARY_SURFACE}`}
            onClick={onClose}
          />
          <Button
            type="button"
            variant="primary"
            label={t('cowatch.create.done.enter')}
            className="h-11 rounded-md px-4 text-base font-bold"
            isLoading={isEntering}
            onClick={onEnter}
          />
        </div>
      </div>
    </div>
  )
}
