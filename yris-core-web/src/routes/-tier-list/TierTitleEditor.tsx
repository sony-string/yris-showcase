import { useState, type FormEvent } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { TextInput } from '@astryxdesign/core/TextInput'
import { renameTierBoard, tierBoardKey } from '@/api/tier-list'
import type { TierBoardSnapshot } from '@/schemas/tier-list'
import { titleProblem } from './tier-title'

interface TierTitleEditorProps {
  boardId: string
  title: string
  onClose: () => void
}

/** 주인만 여는 제목 칸 — 1~40자, 엔터로 저장한다. 실패하면 칸을 열어 둔 채 안내한다. */
export function TierTitleEditor({
  boardId,
  title,
  onClose,
}: TierTitleEditorProps) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const [value, setValue] = useState(title)
  const [isChecked, setIsChecked] = useState(false)
  const mutation = useMutation({
    mutationFn: (next: string) => renameTierBoard(boardId, next),
    onSuccess: (saved) => {
      queryClient.setQueryData<TierBoardSnapshot>(
        tierBoardKey(boardId),
        (current) => current && { ...current, title: saved },
      )
      onClose()
    },
  })
  const problem = titleProblem(value)

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setIsChecked(true)
    if (problem === null) mutation.mutate(value.trim())
  }

  const message =
    isChecked && problem !== null
      ? t(
          problem === 'empty'
            ? 'tierList.title.empty'
            : 'tierList.title.tooLong',
        )
      : mutation.isError
        ? t('tierList.title.failed')
        : undefined
  return (
    <form
      onSubmit={handleSubmit}
      className="flex w-full flex-wrap items-start gap-2"
    >
      <div className="min-w-0 flex-1 basis-60">
        <TextInput
          label={t('tierList.title.label')}
          isLabelHidden
          value={value}
          onChange={(next) => setValue(next)}
          hasAutoFocus
          status={
            message === undefined ? undefined : { type: 'error', message }
          }
        />
      </div>
      <Button
        type="submit"
        variant="primary"
        label={t('tierList.title.save')}
        isLoading={mutation.isPending}
      />
      <Button label={t('common.cancel')} variant="ghost" onClick={onClose} />
    </form>
  )
}
