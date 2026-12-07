package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.UserEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<UserEntity, Long> {

    Optional<UserEntity> findByUsername(String username);

    Optional<UserEntity> findByToken(String token);

    Page<UserEntity> findByUsernameContainingIgnoreCase(String username, Pageable pageable);

    long countByCreatedAtGreaterThanEqual(Long since);

    long countByPhoneEncIsNotNull();
}
