package com.tmw.backend.identity.api;

import com.tmw.backend.identity.domain.AppUser;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface IdentityQueryApi {

    AppUser getUserReferenceById(UUID userId);

    AppUser getActiveUserById(UUID userId);

    AppUser getSystemUser();

    /** Tên đăng nhập theo mã người dùng. Mã không còn trong hệ thống thì không có trong kết quả. */
    Map<UUID, String> findUsernames(Collection<UUID> userIds);

    Optional<UUID> findUserIdByUsername(String username);
}