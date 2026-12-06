import { useId, useState, type FormEvent } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Dialog } from '@astryxdesign/core/Dialog'
import { TextInput } from '@astryxdesign/core/TextInput'
import { createTierBoard } from '@/api/tier-list'
import { isApiError } from '@/lib/api-client'
import { currentLanguage } from '@/lib/i18n'
import { ensureTierIdentity } from './tier-identity'
import { PlusIcon } from './TierListIcons'
import { titleProblem } from './tier-title'

/** 만들기 창 — 1~40자 제목. 한도를 넘기면(429) 창 안에 알린다(SPEC-FDH-392-board-web §2 「목록」). */
function CreateBoardDialog({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation()
  const titleId = useId()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [title, setTitle] = useState('')
  const [isChecked, setIsChecked] = useState(false)
  const mutation = useMutation({
    mutationFn: async (value: string) => {
      // 방문자 번호 없이 만들면 「내 것」을 잃는다 — 사본이 없으면 먼저 받는다.
      await ensureTierIdentity(queryClient, currentLanguage())
      return createTierBoard(value)
    },
    onSuccess: (boardId) => {
      void queryClient.invalidateQueries({ queryKey: ['tier-boards', 'list'] })
      void navigate({ to: '/event/tierlists/$boardId', params: { boardId } })
    },
  })
  const problem = titleProblem(title)
  const isRateLimited =
    isApiError(mutation.error) && mutation.error.status === 429

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setIsChecked(true)
    if (problem === null && !mutation.isPending) mutation.mutate(title.trim())
  }

  return (
    <Dialog
      isOpen
      purpose="form"
      aria-labelledby={titleId}
      width="min(400px, calc(100vw - 3rem))"
      maxHeight="calc(100dvh - 3rem)"
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <form
        onSubmit={handleSubmit}
        className="-m-4 flex flex-col gap-3.5 px-5 pt-5.5 pb-5"
        noValidate
      >
        <h2 id={titleId} className="text-primary text-lg font-bold">
          {t('tierList.create.title')}
        </h2>
        <TextInput
          label={t('tierList.title.label')}
          value={title}
          onChange={(next) => setTitle(next)}
          placeholder={t('tierList.create.placeholder')}
          hasAutoFocus
          status={
            isChecked && problem !== null
              ? { type: 'error', message: t(`tierList.title.${problem}`) }
              : undefined
          }
        />
        {mutation.isError && (
          <p role="alert" className="text-error text-sm">
            {t(
              isRateLimited
                ? 'tierList.create.rateLimited'
                : 'tierList.create.failed',
            )}
          </p>
        )}
        <div className="flex gap-2">
          <Button width="100%" label={t('common.cancel')} onClick={onClose} />
          <Button
            type="submit"
            width="100%"
            variant="primary"
            label={t('tierList.create.submit')}
            isLoading={mutation.isPending}
          />
        </div>
      </form>
    </Dialog>
  )
}

/** 「내 티어표 만들기」 — 한 사람이 여러 장 만들 수 있다(R-1). */
export function MyTierBoardButton() {
  const { t } = useTranslation()
  const [isCreating, setIsCreating] = useState(false)

  return (
    <>
      <button
        type="button"
        className="bg-accent text-on-accent flex h-11 shrink-0 items-center gap-2 rounded-md px-4 text-sm font-bold hover:opacity-90 sm:h-12 sm:px-5.5 sm:text-base"
        onClick={() => setIsCreating(true)}
      >
        <PlusIcon className="size-4.5" />
        {t('tierList.list.create')}
      </button>
      {isCreating && <CreateBoardDialog onClose={() => setIsCreating(false)} />}
    </>
  )
}
