import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import type { CreateRoomForm } from '@/hooks/use-create-room-form'
import { isValidJoinCode } from '@/lib/cowatch-room-input'
import { AnimePicker } from './AnimePicker'
import { CowatchTextField } from './CowatchTextField'
import { EpisodeRangeFields } from './EpisodeRangeFields'
import { JoinNoticeField } from './JoinNoticeField'
import { OttCards } from './OttCards'
import { VisibilityCards } from './VisibilityCards'

interface CreateRoomFieldsProps {
  form: CreateRoomForm
  isTitleRejected: boolean
  onTitleEdit: () => void
  isDisabled: boolean
}

/**
 * 방 만들기 입력 — 작품·볼 OTT·보는 범위·방 제목·방 종류·(비번방이면) 비밀번호·입장 알림, 끝에 방장 종료 안내.
 *
 * 금칙어 거절과 빠진 작품 안내는 그 칸에 오류로 달고 포커스를 옮긴다. 비밀번호는 가리지 않고 규칙을 늘
 * 아래에 보이며, 형식이 틀린 동안 그 규칙을 오류색으로 바꾼다.
 */
export function CreateRoomFields({
  form,
  isTitleRejected,
  onTitleEdit,
  isDisabled,
}: CreateRoomFieldsProps) {
  const { t } = useTranslation()
  const animeRef = useRef<HTMLButtonElement>(null)
  const titleRef = useRef<HTMLInputElement>(null)
  const { form: values } = form
  const isPrivate = values.visibility === 'PRIVATE'
  const isPasswordWrong =
    values.password !== '' && !isValidJoinCode(values.password)

  useEffect(() => {
    if (form.isAnimeRemoved) animeRef.current?.focus()
  }, [form.isAnimeRemoved])

  useEffect(() => {
    if (isTitleRejected) titleRef.current?.focus()
  }, [isTitleRejected])

  return (
    <div className="flex flex-col gap-5">
      <AnimePicker
        onTriggerMount={(element) => {
          animeRef.current = element
        }}
        value={values.anime}
        onChange={form.pickAnime}
        guideAnimeId={
          values.anime === null ? null : (form.detail.data?.animeId ?? null)
        }
        isDisabled={isDisabled}
        error={
          form.isAnimeRemoved ? t('cowatch.create.anime.removed') : undefined
        }
      />
      <OttCards
        available={
          values.anime === null || form.detail.data === undefined
            ? null
            : form.available
        }
        value={values.provider}
        onChange={form.setProvider}
        isDisabled={
          isDisabled ||
          values.anime === null ||
          form.detail.data === undefined ||
          form.detail.isFetching ||
          form.detail.isError
        }
      />
      <EpisodeRangeFields
        detail={values.anime === null ? null : form.detail}
        provider={values.provider}
        startSeason={values.startSeason}
        startId={values.startId}
        endSeason={values.endSeason}
        endId={values.endId}
        onStartSeasonChange={form.setStartSeason}
        onStartChange={form.setStart}
        onEndSeasonChange={form.setEndSeason}
        onEndChange={form.setEnd}
        isReversed={form.isRangeReversed}
        isDisabled={isDisabled}
      />
      <CowatchTextField
        inputRef={titleRef}
        label={t('cowatch.create.roomTitle.label')}
        value={values.title}
        onChange={(next) => {
          form.setTitle(next)
          onTitleEdit()
        }}
        isDisabled={isDisabled}
        error={
          isTitleRejected ? t('cowatch.create.roomTitle.rejected') : undefined
        }
      />
      <VisibilityCards
        value={values.visibility}
        onChange={form.setVisibility}
        isDisabled={isDisabled}
      />
      {isPrivate && (
        <CowatchTextField
          label={t('cowatch.create.password.label')}
          value={values.password}
          onChange={form.setPassword}
          isDisabled={isDisabled}
          hint={isPasswordWrong ? undefined : t('cowatch.create.password.rule')}
          error={
            isPasswordWrong ? t('cowatch.create.password.rule') : undefined
          }
        />
      )}
      <JoinNoticeField
        value={values.joinNotice}
        onChange={form.setJoinNotice}
        isDisabled={isDisabled}
      />
      <p className="text-secondary text-sm font-medium">
        {t('cowatch.create.hostEndNotice')}
      </p>
    </div>
  )
}
