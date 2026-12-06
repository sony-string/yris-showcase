package com.yris.core.auth.service;

import com.yris.core.auth.dto.interdomain.command.SubmittedConsentCommand;
import com.yris.core.auth.exception.ConsentIncompleteException;
import com.yris.core.policy.dto.interdomain.command.SubmitConsentsCommand;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.users.dto.interdomain.command.RegisterAccountCommand;
import com.yris.core.users.dto.interdomain.result.AccountResult;
import com.yris.core.users.service.UserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입 확정의 트랜잭션 단위 — {@code users} + {@code user_profiles} + {@code credential} + 이메일 행 + 동의 이력을 <b>한
 * 트랜잭션</b>으로 만든다(ARCH §6 D-2 · D-11 · §1 "동의 없는 계정 없음").
 *
 * <p>{@code AuthService}에서 떼어 낸 것은 트랜잭션 경계를 SPEC §5 그대로 두기 위해서다: DB 쓰기만 트랜잭션이고 토큰 발급·쿠키·Redis는
 * <b>커밋 후</b>다. 한 메서드에 합치면 자기 호출이 프록시를 타지 않아 경계가 흐려지거나, 커밋 전에 Redis를 건드리게 된다.
 *
 * <p>미달 시 예외를 던지는 것이 곧 롤백 지시다 — 계정만 남고 동의가 비는 상태가 구조적으로 불가능해진다(SC-4 · 케이스 8·9·12).
 */
@Service
@RequiredArgsConstructor
public class AccountRegistrationService {

  private final UserService userService;
  private final PolicyService policyService;

  @Transactional(transactionManager = "transactionManager")
  public AccountResult register(
      RegisterAccountCommand account, List<SubmittedConsentCommand> consents) {
    AccountResult created = userService.register(account);

    ConsentEvaluationResult evaluation =
        policyService.submitConsents(
            new SubmitConsentsCommand(
                created.userId(), PendingPolicies.toPolicyConsents(consents)));
    if (!evaluation.isSatisfied()) {
      throw new ConsentIncompleteException(PendingPolicies.from(evaluation));
    }
    return created;
  }
}
