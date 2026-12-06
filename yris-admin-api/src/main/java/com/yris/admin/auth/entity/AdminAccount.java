package com.yris.admin.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 어드민 로그인 계정.
 *
 * <p><strong>읽기 전용이다.</strong> 계정 행을 만들거나 고치는 코드 경로가 이 서비스에 없다 — 등록·교체는 운영자가 레포 밖에서 하고, 앱은 로그인마다 한
 * 행을 조회해 해시를 대조할 뿐이다. 그래서 생성자도 setter도 두지 않는다.
 *
 * <p>이 레포의 첫 엔티티다. 엔티티가 어느 논리 DB에 매핑되는지는 패키지 이름이 정하므로, 자기 논리 DB의 엔티티는 도메인 아래에 두고 남의 논리 DB 것만 형제 축으로
 * 가른다({@code yris-docs/context/backend/cross-database.md}). 이 배치가 그 선례가 되고, 어긋나면 매핑만 없는 채로 부팅에
 * 성공하므로 구조 룰이 함께 지킨다.
 *
 * @see com.yris.admin.architecture.EntityPackageTest
 */
@Entity
@Table(name = "admin_account")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAccount {

  @Id private String id;

  @Column(name = "password_hash", nullable = false)
  private String passwordHash;

  /** 값의 원천이 DB 기본값이라 앱은 받아 오기만 한다. */
  @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
  private Instant createdAt;
}
