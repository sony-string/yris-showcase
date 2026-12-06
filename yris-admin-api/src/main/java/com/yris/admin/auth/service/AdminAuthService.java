package com.yris.admin.auth.service;

import com.yris.admin.auth.dto.interdomain.command.LoginCommand;
import com.yris.admin.auth.dto.interdomain.result.LoginResult;
import com.yris.admin.auth.entity.AdminAccount;
import com.yris.admin.auth.exception.InvalidCredentialsException;
import com.yris.admin.auth.repository.AdminAccountRepository;
import com.yris.admin.common.security.PasswordVerifier;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 대조.
 *
 * <p>로그인마다 표를 읽는다. 기동 시 한 번 읽어 캐시하면 비밀번호 교체가 재시작을 요구하고, 캐시와 표가 이중 원천이 된다.
 *
 * <p>이력을 남기지 않는다 — 성공도 실패도 어떤 저장소에도 쓰지 않고, 계정 ID를 담은 로그도 남기지 않는다.
 *
 * <p>DB 접근은 계정 단건 조회 하나뿐이고 쓰기가 없다. 그래도 트랜잭션 매니저 이름을 적는 것은 자기 DB도 예외가 아니다 — 생략하면 주 DataSource에 조용히
 * 붙어, 나중에 다른 논리 DB를 건드리는 코드가 들어왔을 때 롤백 경계만 틀어진 채로 통과한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "transactionManager", readOnly = true)
public class AdminAuthService {

  /**
   * 계정이 없을 때 대신 검증하는 해시.
   *
   * <p>아이디가 없다고 곧장 실패로 빠지면 그 분기만 눈에 띄게 빨라, 응답 시간만으로 어떤 아이디가 실재하는지 골라낼 수 있다. bcrypt는 일부러 느리게 만든 함수라
   * 그 차이가 특히 크게 드러난다. 그래서 없는 계정에도 같은 양의 계산을 시킨다.
   *
   * <p>코스트가 10인 것은 계정 표의 저장 해시와 반복 횟수를 맞추기 위해서다. 실계정이 이보다 낮으면 없는 아이디 쪽이 오히려 느려져, 방향만 뒤집힌 채 같은 단서가
   * 남는다.
   *
   * <p>값은 어떤 계정과도 대응하지 않는 임의 문자열로 만들었다. 그래도 이 해시와 우연히 맞는 입력이 로그인을 성립시키지 않도록, 아래 판정은 행의 실재 여부를 따로
   * 본다.
   */
  static final String ABSENT_ACCOUNT_HASH =
      "$2y$10$3K6J6oyB9Ht3B1a9OusZau2.gs.HnejeSFQdI8pHAXG3LCB6BgJIa";

  private final AdminAccountRepository adminAccountRepository;
  private final PasswordVerifier passwordVerifier;

  /**
   * 아이디·비밀번호가 계정 표와 맞는지 판정한다.
   *
   * <p>실패 사유를 나누지 않는다 — 부재와 불일치가 같은 예외로 끝나고, 두 경로가 지나는 코드도 같다.
   *
   * @throws InvalidCredentialsException 계정이 없거나 비밀번호가 맞지 않을 때
   */
  public LoginResult authenticate(LoginCommand command) {
    Optional<AdminAccount> account = adminAccountRepository.findById(command.accountId());
    String storedHash = account.map(AdminAccount::getPasswordHash).orElse(ABSENT_ACCOUNT_HASH);

    // 검증은 분기와 무관하게 항상 수행하고, 판정만 뒤에서 합친다.
    boolean passwordMatches = passwordVerifier.matches(command.password(), storedHash);
    if (account.isEmpty() || !passwordMatches) {
      throw new InvalidCredentialsException();
    }
    return new LoginResult(command.accountId());
  }
}
