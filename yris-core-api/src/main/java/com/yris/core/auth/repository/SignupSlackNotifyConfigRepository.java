package com.yris.core.auth.repository;

import com.yris.core.auth.entity.SignupSlackNotifyConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SignupSlackNotifyConfigRepository
    extends JpaRepository<SignupSlackNotifyConfig, Short> {}
