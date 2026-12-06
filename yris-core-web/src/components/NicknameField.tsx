import { useTranslation } from 'react-i18next'
import { Banner } from '@astryxdesign/core/Banner'
import { InputGroup, InputGroupText } from '@astryxdesign/core/InputGroup'
import { TextInput } from '@astryxdesign/core/TextInput'
import { Token } from '@astryxdesign/core/Token'
import { useLanguage } from '@/hooks/use-language'
import {
  profileSaveErrorText,
  type ProfileSaveError,
} from '@/lib/profile-save-errors'
import { nicknameErrorKey } from '@/schemas/user-profile'

/**
 * 닉네임 입력 — **퍼널 2/2와 `/profile`이 공유한다**(SPEC-FDH-128-fe §3.1).
 *
 * 두 화면이 각자 검증하면 허용 문자 규칙이 두 벌이 되고, 그 어긋남은 "가입에선 통과했는데
 * 수정에선 막힌다"로 드러난다. 검증·밴드·식별 코드 표시를 이 파일 하나에 둔다.
 *
 * 밴드는 두 원천을 합친다: 화면 검증(`nicknameErrorKey`)과 서버가 돌려준 사유(`error` —
 * 422 금칙어·400 문자·429 변경 쿨다운·503 검사 불가). **서버 쪽이 우선**이다 — 화면이 통과시킨
 * 값을 서버가 막은 상황이라 화면 판정을 다시 보여 주면 사용자가 무엇을 고쳐야 할지 알 수 없다(§3.4).
 *
 * 식별 코드는 두 모양 중 하나로 붙는다. 퍼널은 입력칸 아래 미리보기 칩(`previewCode`)이고,
 * 프로필은 입력칸 안 오른쪽 덧붙임(`codeSuffix`)이다. 프로필에선 코드가 이미 발급된 값이라
 * 이름과 한 칸에 두고, 퍼널에선 "이렇게 붙는다"를 보여 주는 예시라 칩으로 따로 둔다.
 */

interface NicknameFieldProps {
  value: string
  /** 서버가 돌려준 사유(§3.4). 화면 검증 결과보다 우선한다. */
  error?: ProfileSaveError
  /** 미리보기 칩에 붙일 현재 식별 코드. 없으면 칩을 그리지 않는다(이름 조회 전 — §3.3). */
  previewCode?: string
  /** 입력칸 안 오른쪽에 `#`을 붙여 보일 식별 코드(프로필). 주면 칩 대신 이것을 쓴다. */
  codeSuffix?: string
  onChange: (value: string) => void
}

export function NicknameField({
  value,
  error,
  previewCode,
  codeSuffix,
  onChange,
}: NicknameFieldProps) {
  const { t } = useTranslation()
  const language = useLanguage()

  const localErrorKey = nicknameErrorKey(value)
  const errorText = error
    ? profileSaveErrorText(error, t, language)
    : localErrorKey && t(localErrorKey)
  const status = errorText ? { type: 'error' as const } : undefined
  const hasPreview =
    codeSuffix === undefined && value !== '' && previewCode !== undefined

  return (
    <div className="flex flex-col gap-2">
      {codeSuffix === undefined ? (
        <TextInput
          label={t('profile.field.nickname')}
          placeholder={t('profile.field.nicknamePlaceholder')}
          value={value}
          status={status}
          onChange={onChange}
        />
      ) : (
        // 그룹 라벨이 보이는 라벨이고, 안쪽 입력의 라벨은 숨긴다 — 같은 이름이 두 번 보이지 않게
        // 하면서 입력칸 자체도 접근 가능한 이름을 갖는다(InputGroup 권장 형태).
        <InputGroup
          label={t('profile.field.nickname')}
          size="lg"
          status={status}
        >
          <TextInput
            label={t('profile.field.nickname')}
            isLabelHidden
            placeholder={t('profile.field.nicknamePlaceholder')}
            value={value}
            onChange={onChange}
          />
          <InputGroupText data-clarity-mask="true">
            #{codeSuffix}
          </InputGroupText>
        </InputGroup>
      )}

      {errorText && (
        <Banner status="error" title={errorText} container="section" />
      )}

      {/* Token은 data-* 속성을 DOM에 넘기지 않아 감싼 쪽에 마스킹을 건다. */}
      {hasPreview && (
        <span data-clarity-mask="true">
          <Token
            color="gray"
            label={t('funnel.nickname.preview', {
              nickname: value,
              code: previewCode,
            })}
          />
        </span>
      )}
    </div>
  )
}
