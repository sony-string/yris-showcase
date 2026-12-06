import { Link, createFileRoute } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { useDocumentHead } from '@/hooks/use-document-head'
import { STORAGE_KEYS, readStored } from '@/lib/storage'
import { useEventNoticeSnackbar } from '../../-event/use-event-notice-snackbar'
import { EventFrame } from '../../-event-watch-type/EventFrame'
import { TypeEmblem } from '../../-event-watch-type/TypeEmblem'
import {
  WATCH_TYPES,
  typeBySlug,
} from '../../-event-watch-type/watch-type-data'
import {
  EV_BUTTON_PRIMARY,
  EV_HEADER_ACTION,
  WATCH_TYPE_PATH,
} from '../../-event-watch-type/watch-type-layout'

/**
 * 16유형 도감 — 유형 그림·호칭·한 줄을 격자(휴대폰 2열·PC 4열)로 늘어놓고, 칸마다 그 유형의 결과 화면으로 잇는다.
 *
 * 내 유형만 보는 게 아니라 「이거 완전 너」 하고 친구 유형을 찾아 보내게 하는 자리다. 이 브라우저에서 받은 유형이
 * 있으면 그 칸에 「내 유형」 표시를 단다. 정적 경로라 `/event/watch-type/$type`보다 먼저 잡힌다.
 */
export const Route = createFileRoute('/event_/watch-type/all')({
  preload: false,
  component: WatchTypeGalleryPage,
})

function WatchTypeGalleryPage() {
  const { t } = useTranslation()
  const mySlug = readStored(STORAGE_KEYS.eventWatchType)
  // 저장소 값이 지금 없는 유형(옛 슬러그 등)이면 결과가 없는 것으로 본다.
  const mine = mySlug === null ? null : typeBySlug(mySlug)
  // 설문 공지(#237) — 도감은 둘러보는 화면이라 표지처럼 5초 뒤에 띄운다(오른쪽 아래 — 이 이벤트의 자리).
  useEventNoticeSnackbar('cover', undefined, 'right')
  useDocumentHead({
    title: t('meta.eventWatchType.galleryTitle'),
    description: t('meta.eventWatchType.galleryDescription'),
    isIndexable: true,
  })

  return (
    <EventFrame
      isWide
      headerAction={
        mine === null ? (
          <Link to={WATCH_TYPE_PATH} search={{}} className={EV_HEADER_ACTION}>
            {t('event.watchType.frame.start')}
          </Link>
        ) : (
          <Link
            to="/event/watch-type/$type"
            params={{ type: mine.slug }}
            search={{}}
            className={EV_HEADER_ACTION}
          >
            {t('event.watchType.frame.myResult')}
          </Link>
        )
      }
    >
      <div className="flex flex-col items-center gap-2 text-center">
        <h1 className="text-[28px] leading-tight font-black">
          {t('event.watchType.gallery.title')}
        </h1>
        <p className="text-ev-ink-soft text-[15px] font-bold">
          {t('event.watchType.gallery.lead')}
        </p>
      </div>
      <ul className="grid grid-cols-2 gap-x-3 gap-y-5 lg:grid-cols-4 lg:gap-x-5 lg:gap-y-8">
        {WATCH_TYPES.map((type) => (
          <li key={type.code}>
            <Link
              to="/event/watch-type/$type"
              params={{ type: type.slug }}
              search={{}}
              className="focus-visible:outline-ev-accent flex flex-col gap-1.5 rounded-2xl text-center focus-visible:outline-2 focus-visible:outline-offset-4"
            >
              <span className="relative">
                <TypeEmblem type={type} size="fill" />
                {type.slug === mine?.slug && (
                  <span className="bg-ev-accent text-ev-on-accent absolute top-2 left-2 rounded-full px-2 py-0.5 text-xs font-black">
                    {t('event.watchType.gallery.mine')}
                  </span>
                )}
              </span>
              <span className="text-[15px] leading-tight font-black">
                {type.name}
              </span>
              <span className="text-ev-ink-soft text-xs leading-snug font-bold">
                {type.tagline}
              </span>
            </Link>
          </li>
        ))}
      </ul>
      <Link to={WATCH_TYPE_PATH} search={{}} className={EV_BUTTON_PRIMARY}>
        {mine === null
          ? t('event.watchType.gallery.start')
          : t('event.watchType.result.retry')}
      </Link>
    </EventFrame>
  )
}
