package com.yris.admin.testsupport;

import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 계정 표에 넣을 테스트 행.
 *
 * <p>행을 앱이 만들 수 없으므로 테스트도 SQL로 직접 넣는다 — 운영자가 계정을 등록하는 경로와 같은 모양이다.
 *
 * <p><strong>해시 코스트는 10이다.</strong> 낮추면 테스트가 조금 빨라지는 대신 검사 대상이던 성질이 사라진다 — 근거는 {@link
 * com.yris.admin.auth.service.AdminAuthService}에 있다.
 */
public final class AdminAccountFixtures {

  /**
   * 등록된 계정 하나.
   *
   * @param id 로그인 ID
   * @param password 평문 — 테스트에서만 알 수 있는 값이고 저장되지 않는다
   * @param passwordHash 위 평문의 bcrypt 해시(코스트 10)
   */
  public record Account(String id, String password, String passwordHash) {}

  public static final Account KYP =
      new Account(
          "admin-example",
          "admin-example-secret-1",
          "$2y$10$Kth07dMBmXy.kmCVdBlMG.K88O475ybaRxiYyQMo2vPrCRLa.Ju3m");

  public static final Account LEE =
      new Account(
          "admin-example2",
          "admin-example2-secret-2",
          "$2y$10$rzTBzDwJv93VMHQqdrPAg.8EKR3bFXniwd.sUc4btykbSste5sgEq");

  public static final Account SON =
      new Account(
          "admin-example3",
          "admin-example3-secret-3",
          "$2y$10$1LG97QRH/SPMYchlpWGzne9QxphvNN4Ed/6OhuveIDb3WufDBU.Ye");

  /** 운영에서 등록될 계정 수와 같다. */
  public static final List<Account> ALL = List.of(KYP, LEE, SON);

  private AdminAccountFixtures() {}

  public static void insertAll(DataSource dataSource) {
    JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
    jdbcTemplate.update("DELETE FROM admin_account");
    for (Account account : ALL) {
      jdbcTemplate.update(
          "INSERT INTO admin_account (id, password_hash) VALUES (?, ?)",
          account.id(),
          account.passwordHash());
    }
  }

  public static void deleteAll(DataSource dataSource) {
    new JdbcTemplate(dataSource).update("DELETE FROM admin_account");
  }
}
