import { promptCowatchLoginToJoin } from '@/hooks/use-room-join'

/**
 * 채팅 화면의 「로그인」(비회원 안내 카드·잠긴 「차단」) — 같이보기 로그인 창을 띄우고, 로그인하면 `returnTo`(지금 채팅
 * 화면)로 돌아온다. 회원은 아직 그 방 참여자가 아니라 채팅 화면이 방 모달로 보내고, 방 모달이 이 로그인이 남긴 일회용
 * 표시를 읽어 클릭 없이 채팅으로 참여해 채팅 화면으로 돌아온다(비번방은 비밀번호 칸에서 멈춘다).
 *
 * 띄운 창(PiP·새 창)은 원래 탭이 포털로 그린 화면이다. 거기서 눌러도 이 코드는 원래 탭에서 돌고 로그인 창도 원래 탭에
 * 뜨므로, 원래 탭을 앞으로 가져온다(브라우저가 허락하는 만큼). 띄운 창이 아니면 이미 앞에 있어 아무 일도 없다.
 */
export function promptChatLogin(roomId: string, returnTo: string): void {
  window.focus()
  promptCowatchLoginToJoin(roomId, returnTo, 'cowatch_chat')
}
