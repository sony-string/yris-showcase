package com.yris.core.inquiry.dto.api.external.request;

/**
 * 접수 본문의 공통 표면 — 폼 종류마다 변형이 하나씩이다.
 *
 * <p>경로의 slug 가 판별자라 본문에 카테고리가 없다. 서버는 slug → 폼 종류 → 이 변형 중 하나로 역직렬화하고, 변형에 없는 속성이 오면 그 자리에서 실패한다 —
 * 폼 정의 밖의 값이 조용히 버려지지 않고 400 이 된다.
 *
 * <p>공통으로 드러내는 두 칸은 경로가 갈려도 처리가 같다: 허니팟은 어느 폼에나 있고, 회신 이메일은 회원 경로에서 오면 정의 밖 필드이고 비회원 경로에서는 카테고리가 필수
 * 여부를 정한다.
 */
public sealed interface InquirySubmissionRequest
    permits AnimeRequestSubmissionRequest,
        GuideErrorReportSubmissionRequest,
        FreeTextSubmissionRequest,
        TitledTextSubmissionRequest {

  /** 사람에게 보이지 않는 함정 — 빈 문자열이어야 한다. */
  String extra();

  /** 비회원 회신 이메일. 앞뒤 공백을 걷고 비면 {@code null}이다. */
  String replyEmail();
}
