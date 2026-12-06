/**
 * 대화창 본문의 스크롤 — 입력·안내가 화면보다 길어져도 대화창 안에서 내려가게 한다.
 *
 * Astryx Dialog는 머리와 내용을 세로로 쌓은 상자의 높이를 화면 비율로 묶고, 넘친 내용은 자르기만
 * 하고 스크롤하지 않는다. 그래서 내용 쪽(폼·확인 단계)을 남은 높이에 맞춰 줄이고(틀), 그 안의
 * 본문만 스크롤하게 하며(본문), 취소·적재 버튼 줄은 본문 밖 틀에 두어 늘 보이게 한다. 고정
 * 높이 상한을 쓰지 않는 이유는 대화창 상한이 화면 높이에 따라 달라 어느 값이든 어떤 화면에서는
 * 버튼이 잘리기 때문이다.
 */
export const DIALOG_SCROLL_FRAME_CLASS = 'flex min-h-0 flex-1 flex-col gap-4'

/** 본문 — 좌우·위아래 여백 한 칸은 입력 칸의 포커스 링이 스크롤 경계에 잘리지 않게 하는 자리다. */
export const DIALOG_SCROLL_BODY_CLASS =
  '-mx-1 flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-1 py-1'
