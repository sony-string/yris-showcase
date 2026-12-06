package com.yris.core.policy.repository;

import com.yris.core.policy.entity.Policy;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyRepository extends JpaRepository<Policy, Long> {

  Optional<Policy> findBySlug(String slug);
}
