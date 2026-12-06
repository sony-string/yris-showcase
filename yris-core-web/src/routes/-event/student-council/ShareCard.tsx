import { useEffect, useId } from 'react'
import type { RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import type { EventShare, EventShareStatus } from '../use-event-share'
import type { Heroine } from './quiz-data'
import { BODY_FONT, CARD, CHECK, DISPLAY_FONT } from './sc-theme'
import type { CreateResultImage } from './share/result-card'
import { ResultImageButton } from './share/ResultImageButton'
import { ShareButtons } from './share/ShareButtons'

interface ShareCardProps {
  /** 공유 주소 — 복사가 막혔을 때 주소 칸에 보인다. */
  url: string
  /** 공유 동작(`useEventShare`). */
  share: EventShare
  /** 결과 히로인 — 있으면(결과 화면) 맨 위에 「결과 이미지 저장」을 둔다. */
  heroine?: Heroine
  /** 결과 카드 이미지 만들기 — 테스트가 가짜를 넘긴다. */
  createImage?: CreateResultImage
}

/** 안내 줄 문구 — 잘된 일(청록 「✔」)과 막힌 일(분홍 글자). */
const NOTICE: Record<
  Exclude<EventShareStatus, 'idle'>,
  { key: string; isDone: boolean }
> = {
  copied: { key: 'event.share.copied', isDone: true },
  imageSaved: { key: 'event.share.imageSaved', isDone: true },
  failed: { key: 'event.share.copyFailed', isDone: false },
  kakaoFailed: { key: 'event.share.kakaoFailed', isDone: false },
  imageFailed: { key: 'event.share.imageFailed', isDone: false },
}

/**
 * 공유 카드 — 결과 화면이면 「결과 이미지 저장」, 그 아래 공유 수단 줄(카카오톡 · 공유하기 · X · 링크 복사), 맨 아래
 * 안내 줄(높이를 늘 잡아 두어 안내가 떠도 아래가 밀리지 않는다). 잘되면 청록 「✔」와 안내, 막히면 분홍 글자다.
 * 복사가 막히면 분홍 테두리 주소 칸을 펼쳐 전체 선택해 둔다 — 평소엔 버튼만으로 충분해 주소 칸을 두지 않는다.
 */
export function ShareCard({
  url,
  share,
  heroine,
  createImage,
}: ShareCardProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const notice = share.status === 'idle' ? null : NOTICE[share.status]

  return (
    <section
      aria-labelledby={headingId}
      className={`flex flex-col gap-4 p-5 shadow-[5px_5px_0_var(--sc-pink)] ${CARD}`}
    >
      <h2
        id={headingId}
        className={`m-0 text-[22px] leading-[1.2] ${DISPLAY_FONT}`}
      >
        {t('event.share.heading')}
      </h2>
      {heroine !== undefined && (
        <ResultImageButton
          heroine={heroine}
          share={share}
          createImage={createImage}
        />
      )}
      <ShareButtons share={share} />
      {share.status === 'failed' && (
        <AddressField url={url} inputRef={share.addressRef} />
      )}
      <p
        role="status"
        className={`m-0 flex min-h-5 items-center gap-1.5 text-[14px] leading-[1.4] font-black break-keep ${BODY_FONT} ${notice?.isDone === false ? 'text-(--sc-pink)' : 'text-(--sc-ink)'}`}
      >
        {notice?.isDone === true && (
          <span
            aria-hidden="true"
            className={`text-(--sc-teal) ${DISPLAY_FONT}`}
          >
            {CHECK}
          </span>
        )}
        {notice !== null && t(notice.key)}
      </p>
    </section>
  )
}

interface AddressFieldProps {
  url: string
  inputRef: RefObject<HTMLInputElement | null>
}

/** 복사가 막혔을 때 펼치는 주소 칸 — 뜨자마자 전체 선택해 바로 길게 눌러 복사하게 한다. */
function AddressField({ url, inputRef }: AddressFieldProps) {
  const { t } = useTranslation()

  useEffect(() => {
    inputRef.current?.focus()
    inputRef.current?.select()
  }, [inputRef])

  return (
    <div className="flex h-13 items-center rounded-[10px] border-3 border-(--sc-pink) bg-(--sc-paper) px-3">
      <input
        ref={inputRef}
        type="text"
        readOnly
        aria-label={t('event.share.address')}
        value={url}
        className={`min-w-0 flex-1 bg-transparent text-[13px] font-medium text-(--sc-ink) outline-none ${BODY_FONT}`}
      />
    </div>
  )
}
