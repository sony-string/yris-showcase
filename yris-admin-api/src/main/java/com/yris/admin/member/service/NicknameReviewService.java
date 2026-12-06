package com.yris.admin.member.service;

import com.yris.admin.member.dto.interdomain.command.ConfirmNicknameReviewCommand;
import com.yris.admin.member.dto.interdomain.query.NicknameReviewPageQuery;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewPageResult;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult;
import com.yris.admin.member.exception.MemberException;
import org.springframework.stereotype.Service;

/**
 * 어드민 닉네임 검토 — 목록과 「문제없음 확인」.
 *
 * <p>core-api 가 회원 닉네임 저장 때 매긴 AI 점수({@code yris_core.nickname_ai_review})를 보여 주고, 어드민이 본 것을 확인됨으로
 * 남긴다. 차단된 시도는 core 에 저장되지 않으므로 여기 오지 않는다 — 목록은 «지금 닉네임» 하나씩이다.
 *
 * <p><strong>{@code member} 도메인에 둔 이유</strong>: 확인됨은 어드민 닉네임 변경({@link MemberNicknameWriter})과 같은
 * core 쓰기 트랜잭션 안에서도 바뀌어야 하고, 대상·기록 어휘({@code target_type=users})·{@code uid} 표기 검사·코드 표시·DB 실패 503
 * 이 회원 관리와 같다. 새 도메인으로 떼면 ArchUnit 룰 5(도메인 간 참조는 service → service·interdomain 만)에 맞추려고 그 넷을 공개
 * 계약으로 끌어올리거나 두 벌로 베껴야 한다.
 *
 * <p><strong>트랜잭션이 없다</strong>({@link MemberService}와 같다). 목록은 읽기 전용 core 경계 하나({@link
 * NicknameReviewReader}), 확인은 두 DB 경계를 겹쳐 여는 {@link NicknameReviewWriter}가 진다.
 */
@Service
public class NicknameReviewService {

  private final NicknameReviewReader nicknameReviewReader;
  private final NicknameReviewWriter nicknameReviewWriter;

  public NicknameReviewService(
      NicknameReviewReader nicknameReviewReader, NicknameReviewWriter nicknameReviewWriter) {
    this.nicknameReviewReader = nicknameReviewReader;
    this.nicknameReviewWriter = nicknameReviewWriter;
  }

  /**
   * 목록 한 페이지 — 활성 회원만, 최댓값 높은 순. 읽기만 하고 기록하지 않는다.
   *
   * @throws MemberException 파라미터 위반이면 DB 를 읽지 않고 {@code invalid-query}
   */
  public NicknameReviewPageResult page(NicknameReviewPageQuery query) {
    return nicknameReviewReader.page(NicknameReviewRequestValidator.list(query));
  }

  /**
   * 「문제없음 확인」 — 갱신된 한 줄을 돌려준다. 이미 확인된 행이면 그대로 돌려준다(멱등).
   *
   * @throws MemberException 본문 위반 400, 형식이 틀린 {@code uid}·없음·탈퇴 404, 점수 닉네임이 바뀌었으면 409
   */
  public NicknameReviewRowResult confirm(ConfirmNicknameReviewCommand command) {
    return nicknameReviewWriter.confirm(NicknameReviewRequestValidator.confirm(command));
  }
}
