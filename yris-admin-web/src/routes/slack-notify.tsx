import { createFileRoute } from '@tanstack/react-router'
import {
  CHAT_SLACK_NOTIFY_PATH,
  JOIN_SLACK_NOTIFY_PATH,
  ROOM_SLACK_NOTIFY_PATH,
  SIGNUP_SLACK_NOTIFY_PATH,
} from '@/api/slack-notify-settings'
import { SlackNotifySwitch } from '@/components/SlackNotifySwitch'

export const Route = createFileRoute('/slack-notify')({
  component: SlackNotifyPage,
})

/** 사이드바 메뉴 라벨과 h1이 이 문면이다. */
const TITLE = 'Slack 알림'

/** Slack 알림 스위치 화면 (SPEC-FDH-300 §2 스위치 화면) — 스위치마다 따로 불러오고 따로 바꾼다. */
function SlackNotifyPage() {
  return (
    <>
      {/* 제목은 사이드바 메뉴 라벨과 같은 문면을 유지한다 — 셸이 그 대응으로 서 있다(FDH-131). */}
      <h1 className="text-primary text-[26px] font-bold">{TITLE}</h1>
      <SlackNotifySwitch
        path={CHAT_SLACK_NOTIFY_PATH}
        label="같이보기 채팅 알림"
        description="켜면 같이보기 채팅이 올 때마다 Slack 채널에 방 정보(방 제목·작품·회차)를 보냅니다. 끄면 1분 안에 멈춥니다."
      />
      <SlackNotifySwitch
        path={ROOM_SLACK_NOTIFY_PATH}
        label="같이보기 방 생성·종료 알림"
        description="켜면 같이보기 방이 열리고 닫힐 때마다 Slack 채널에 방 정보를 보냅니다. 끄면 1분 안에 멈춥니다."
      />
      <SlackNotifySwitch
        path={JOIN_SLACK_NOTIFY_PATH}
        label="같이보기 방 참여 알림"
        description="켜면 같이보기 방에 새 참여가 생길 때마다 Slack 채널에 방 정보와 접속 수를 보냅니다. 참여자 정보는 보내지 않습니다. 끄면 1분 안에 멈춥니다."
      />
      <SlackNotifySwitch
        path={SIGNUP_SLACK_NOTIFY_PATH}
        label="회원가입 알림"
        description="켜면 회원가입이 있을 때마다 Slack 채널에 알립니다. 가입자 정보는 보내지 않습니다. 끄면 1분 안에 멈춥니다."
      />
    </>
  )
}
