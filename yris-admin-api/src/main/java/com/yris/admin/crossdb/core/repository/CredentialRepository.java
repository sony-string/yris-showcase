package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.Credential;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_core.credential} 읽기 — 회원 상세의 로그인 수단(FDH-296). */
public interface CredentialRepository extends JpaRepository<Credential, Long> {

  /** 계정당 한 행이 불변식이고, 판정은 부르는 쪽이 한다. */
  List<Credential> findAllByUserId(Long userId);
}
