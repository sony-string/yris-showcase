import { Badge } from '@astryxdesign/core/Badge'
import type { EntityNames, Fact } from '@/schemas/fact-list'
import { FactFieldControl } from './FactFieldControl'
import { describeActor } from './PendingMarkers'
import { ROOT_PATH, errorKeyOf } from './fact-form-model'
import type { FormItem } from './fact-form-model'
import type { FactEditForm } from './use-fact-edit-form'

interface FactItemFieldsetProps {
  item: FormItem
  form: FactEditForm
  fact: Fact
  entityNames: EntityNames
  accountId: string | null
}

interface ItemBadge {
  key: string
  variant: 'warning' | 'error'
  label: string
}

/** 항목에 걸린 대기 명령 표시 — 고치기 대기·소화 실패·삭제 대기. */
function itemBadges(
  fact: Fact,
  path: string,
  accountId: string | null,
): ItemBadge[] {
  return fact.pendingCommands
    .filter(
      (command) =>
        command.scope === 'item' && (command.factPath ?? ROOT_PATH) === path,
    )
    .flatMap((command): ItemBadge[] => {
      if (command.action === 'remove') {
        return [
          {
            key: command.commandId,
            variant: 'warning',
            label: '삭제 대기 중 — 고치면 삭제가 거두어집니다',
          },
        ]
      }
      const pending: ItemBadge = {
        key: command.commandId,
        variant: 'warning',
        label: `대기 중 · ${describeActor(command.actorName, accountId)}`,
      }
      return command.digestFailure
        ? [
            pending,
            {
              key: `${command.commandId}-failed`,
              variant: 'error',
              label: '소화 실패 — 저장하면 이 명령을 대신합니다',
            },
          ]
        : [pending]
    })
}

/**
 * 항목 하나 — `<fieldset><legend>{항목 제목}</legend>`, 그 항목의 칸, 규칙 밖 칸(읽기 전용), 하위
 * 항목. 원소에 없는 칸은 빈 칸으로 보이고 채울 때만 보낸다.
 */
export function FactItemFieldset({
  item,
  form,
  fact,
  entityNames,
  accountId,
}: FactItemFieldsetProps) {
  const children = form.items.filter((other) => other.parent === item.path)
  const dirty = form.dirty.find((entry) => entry.path === item.path)
  const badges = itemBadges(fact, item.path, accountId)

  return (
    <fieldset className="border-border flex flex-col gap-3 rounded-[8px] border px-3 py-2.5">
      <legend className="text-primary px-1 text-[13px] font-bold">
        {item.title}
      </legend>
      {(badges.length > 0 || dirty?.isRevert) && (
        <div className="flex flex-wrap gap-2">
          {badges.map((badge) => (
            <Badge
              key={badge.key}
              variant={badge.variant}
              label={badge.label}
            />
          ))}
          {dirty?.isRevert && (
            <Badge variant="info" label="되돌림 — 대기 명령만 거둡니다" />
          )}
        </div>
      )}
      {item.rules.map((rule) => (
        <FactFieldControl
          key={rule.field}
          rule={rule}
          value={form.controls[item.path]?.[rule.field]}
          activeValue={form.seed.active[item.path]?.[rule.field]}
          error={form.errors[errorKeyOf(item.path, rule.field)] ?? null}
          entityNames={entityNames}
          onChange={(value) => form.setField(item.path, rule.field, value)}
        />
      ))}
      {item.outsideFields.map(({ field, value }) => (
        <div key={field} className="flex flex-col gap-0.5 text-[12.5px]">
          <span className="text-secondary">
            {field} — 규칙 밖 · 고칠 수 없음
          </span>
          <span className="text-primary">{JSON.stringify(value)}</span>
        </div>
      ))}
      {children.map((child) => (
        <FactItemFieldset
          key={child.path}
          item={child}
          form={form}
          fact={fact}
          entityNames={entityNames}
          accountId={accountId}
        />
      ))}
    </fieldset>
  )
}
