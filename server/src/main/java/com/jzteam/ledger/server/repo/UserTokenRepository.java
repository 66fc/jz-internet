package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.UserTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserTokenRepository extends JpaRepository<UserTokenEntity, Long> {

    Optional<UserTokenEntity> findByToken(String token);

    long countByExpiresAtGreaterThan(long now);

    long countByUserIdAndExpiresAtGreaterThan(Long userId, long now);

    /** 同一台设备重新登录时清掉它自己的旧令牌，其他设备的不动 */
    @Modifying
    @Query("delete from UserTokenEntity t where t.userId = :userId and t.deviceId = :deviceId")
    int deleteSameDevice(@Param("userId") Long userId, @Param("deviceId") String deviceId);

    /** 旧版客户端（不带 deviceId）仍按单槽位处理 */
    @Modifying
    @Query("delete from UserTokenEntity t where t.userId = :userId and t.deviceId is null")
    int deleteLegacyTokens(@Param("userId") Long userId);

    /** 改密码时把该账号所有设备踢下线 */
    @Modifying
    @Query("delete from UserTokenEntity t where t.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);

    @Modifying
    @Query("delete from UserTokenEntity t where t.expiresAt < :now")
    int deleteExpired(@Param("now") long now);
}
